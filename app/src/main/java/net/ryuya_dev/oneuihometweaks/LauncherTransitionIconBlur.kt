package net.ryuya_dev.oneuihometweaks

import android.app.Application
import android.os.Build
import android.view.View
import android.view.ViewGroup
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField

/**
 * ホーム画面復帰アニメーション中に純正 `BlurAnimator` が全アイコン・ウィジェットへ適用する
 * 個別 `RenderEffect` ブラー（`iconBlur`）をスキップし、壁紙ブラーのみを滑らかに維持するフック。
 *
 * 純正 `BlurAnimator` はホーム着地時に表示中の全アイコン・ウィジェットへ個別に `RenderEffect` を掛けるため、
 * 約 50 枚のレイヤー再描画と 7〜8 フレームに渡るホーム全体の白ボケが発生する。
 * `start` 完了直後に `visibleChildViews` を空へ差し替えることで、壁紙ブラーの演出を損なわずに
 * アイコン・ウィジェットのボケと初回フレームの GPU 確保負荷を解消する。
 */
internal object LauncherTransitionIconBlur {
    const val KEY = "home_skip_icon_blur"
    const val DEFAULT_ENABLED = false

    private const val ANIMATOR = "com.honeyspace.transition.anim.BlurAnimator"

    @Volatile private var enabled: Boolean = false

    fun setEnabled(active: Boolean) {
        enabled = active
    }

    fun install(app: Application, loader: ClassLoader) {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            val animator = DexSymbols.findClass(ANIMATOR, loader)
            val start = animator.declaredMethods.singleOrNull {
                it.name == "start" &&
                    it.parameterTypes.size == 3 &&
                    it.parameterTypes[0] == ViewGroup::class.java &&
                    it.parameterTypes[2] == Boolean::class.javaPrimitiveType
            } ?: return
            val children = animator.compatibleDeclaredField("visibleChildViews").apply { isAccessible = true }
            check(List::class.java.isAssignableFrom(children.type))
            ModernHook.aroundMethod(start) { chain ->
                val result = chain.proceed()
                // 壁紙ブラー（spaceRootView.semSetBlurInfo）はそのまま動かし、
                // 設定が有効なときだけアイコン・ウィジェット側の対象一覧を空にする。
                if (enabled) {
                    chain.thisObject?.let { children.set(it, mutableListOf<View>()) }
                }
                result
            }
            ModernHook.onGenerationRetired {
                enabled = false
            }
            HookEntry.log("LAUNCHER_SKIP_ICON_BLUR_READY")
        } catch (error: Exception) {
            HookEntry.log("LAUNCHER_SKIP_ICON_BLUR_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        } catch (error: LinkageError) {
            HookEntry.log("LAUNCHER_SKIP_ICON_BLUR_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        }
    }
}
