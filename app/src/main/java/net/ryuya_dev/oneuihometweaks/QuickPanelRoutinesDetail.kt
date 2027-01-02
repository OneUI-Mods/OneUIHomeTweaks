package net.ryuya_dev.oneuihometweaks

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import android.os.Looper
import android.os.PatternMatcher
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ThreadPoolExecutor

/**
 * BZI9 のタイル合成時、操作ラベルの決定に詳細ビューの有無を問い合わせる。
 * ルーチンは空状態でもビューを返すので、初回の確認後は同じ接続での再生成を避ける。
 */
internal class QuickPanelRoutinesDetail(
    private val app: Context,
    private val worker: ThreadPoolExecutor,
    loader: ClassLoader?,
) {
    private data class Gate(val enabled: Boolean, val generation: Long)

    private data class DetailAvailability(
        val adapter: WeakReference<Any>,
        val binder: WeakReference<IBinder>,
        val generation: Long,
    )

    @Volatile private var gate = Gate(false, 0)
    private val composingTile = ThreadLocal<Any>()
    private val available = WeakHashMap<Any, DetailAvailability>()
    private val handles = mutableListOf<ModernHook.Handle>()
    @Volatile private var retired = false
    private var enabledByConfig = false // クイックパネルのワーカー専用。
    private var reportedHit = false // SystemUI のメインスレッド専用。

    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            runCatching { worker.execute { refreshGate() } }
        }
    }

    init {
        val customTile = DexSymbols.findClass("com.android.systemui.qs.external.CustomTile", false, loader)
        val component = customTile.compatibleDeclaredField("mComponent")
        val detailAdapter = customTile.compatibleDeclaredField("mDetailAdapter")
        val archivedDetailView = customTile.compatibleDeclaredField("mDetailView")
        val supportsDetail = customTile.compatibleDeclaredField("mIsSupportDetailView")
        val lifecycle = customTile.compatibleDeclaredField("mService")
        val asBinder = lifecycle.type.compatibleDeclaredMethod("asBinder")
        check(component.type == ComponentName::class.java && asBinder.returnType == IBinder::class.java)

        val tileModel = DexSymbols.findClass(
            "com.android.systemui.samsung.quicksetting.domain.model.items.QuickTile", false, loader,
        )
        val underlyingTile = tileModel.compatibleDeclaredField("tile")
        val tileComposable = DexSymbols.findClass(
            "com.android.systemui.samsung.quicksetting.ui.tiles.QuickTileKt", false, loader,
        ).declaredMethods.single { method ->
            method.name == "QuickTile" && method.parameterCount == 8 && method.parameterTypes[2] == tileModel
        }
        val lookup = customTile.compatibleDeclaredMethod("getDetailAdapter")
        val mainLooper = Looper.getMainLooper()
        try {
            handles += ModernHook.aroundMethod(tileComposable) { chain ->
                if (!gate.enabled || Looper.myLooper() !== mainLooper) return@aroundMethod chain.proceed()
                val tile = underlyingTile.get(chain.getArg(2))
                if (!customTile.isInstance(tile) || component.get(tile) != ROUTINES_TILE) {
                    return@aroundMethod chain.proceed()
                }
                val previous = composingTile.get()
                composingTile.set(tile)
                try {
                    chain.proceed()
                } finally {
                    if (previous == null) composingTile.remove() else composingTile.set(previous)
                }
            }
            handles += ModernHook.aroundMethod(lookup) { chain ->
                val tile = chain.thisObject ?: return@aroundMethod chain.proceed()
                val policy = gate
                if (!policy.enabled || composingTile.get() !== tile) return@aroundMethod chain.proceed()
                if (archivedDetailView.get(tile) != null) return@aroundMethod chain.proceed()
                val adapter = detailAdapter.get(tile)
                val manager = lifecycle.get(tile)
                val binder = manager?.let { asBinder.invoke(it) as? IBinder }
                if (adapter == null || !supportsDetail.getBoolean(tile) || binder?.isBinderAlive != true) {
                    available.remove(tile)
                    return@aroundMethod chain.proceed()
                }
                val cached = available[tile]
                if (cached?.generation == policy.generation &&
                    cached.adapter.get() === adapter && cached.binder.get() === binder
                ) {
                    if (!reportedHit) {
                        reportedHit = true
                        HookEntry.log("QUICK_PANEL_ROUTINES_DETAIL_REUSED")
                    }
                    return@aroundMethod adapter
                }

                // サービス開始を含む初回の純正処理を残す。詳細の生成やクリックは合成の対象外。
                val result = chain.proceed()
                if (result === adapter && asBinder.invoke(manager) === binder &&
                    binder.isBinderAlive && gate == policy
                ) {
                    available[tile] = DetailAvailability(WeakReference(adapter), WeakReference(binder), policy.generation)
                } else {
                    available.remove(tile)
                }
                result
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
                addDataSchemeSpecificPart(ROUTINES_TILE.packageName, PatternMatcher.PATTERN_LITERAL)
            }
            ModernHook.afterGenerationActivation {
                if (!retired) try {
                    app.registerReceiver(packageChanges, filter, null, null, Context.RECEIVER_EXPORTED)
                } catch (error: RuntimeException) {
                    close()
                    HookEntry.log("QUICK_PANEL_ROUTINES_DETAIL_UNAVAILABLE $error")
                }
            }
        } catch (error: Exception) {
            handles.forEach { it.unhook() }
            throw error
        }
    }

    fun setEnabled(value: Boolean) {
        if (retired || enabledByConfig == value) return
        enabledByConfig = value
        refreshGate()
    }

    fun close() {
        if (retired) return
        retired = true
        handles.forEach { it.unhook() }
        runCatching { app.unregisterReceiver(packageChanges) }
    }

    @Suppress("DEPRECATION")
    private fun refreshGate() {
        // 固定 versionCode 縛りを廃止し、Routines パッケージ存在とフック側の契約検証で判定する。
        val supported = !retired && enabledByConfig && runCatching {
            app.packageManager.getPackageInfo(ROUTINES_TILE.packageName, 0)
            true
        }.getOrDefault(false)
        gate = Gate(supported, gate.generation + 1)
    }

    private companion object {
        val ROUTINES_TILE = ComponentName(
            "com.samsung.android.app.routines",
            "com.samsung.android.app.routines.LifestyleModeTile",
        )
        const val ROUTINES_VERSION = 510209000L
    }
}
