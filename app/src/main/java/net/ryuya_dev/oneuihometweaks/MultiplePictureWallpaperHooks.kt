package net.ryuya_dev.oneuihometweaks

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * `MultiplePictureWallpaper`（`jp.kamesan.android.multiple_picture_wallpaper_2`）の
 * 常時縦向き固定と、回転・サイズ変更時の黒画面・引き伸ばし崩れを解消する任意ホストフック。
 *
 * 難読化されたアプリ内部クラスには一切依存せず、Android フレームワーク標準の
 * `WallpaperService.Engine`・`BaseSurfaceHolder`・`Canvas` / `BaseRecordingCanvas` のみをフックする。
 *
 * 主な改善点:
 * - Samsung 純正 `ImageWallpaper` と同一の `WallpaperService.Engine.semSetFixedOrientation(true, ...)` を
 *   プレビュー以外の実壁紙エンジンへ適用し、横向きアプリ起動中や横→縦ホーム復帰中でも
 *   壁紙ウィンドウ自体が横向きへ回転しない（常に縦向き維持）ようにする。
 * - 非 Samsung 環境や解像度変更等で万一サイズ変化が起きた場合も、キャッシュ壁紙による
 *   黒画面フォールバックおよびアスペクト比歪み補正で安全に保護する。
 *
 * 安全設計:
 * - アプリ未インストール時: LSPosed スコープ対象が存在しないため本フックは一切ロードされない。
 * - アプリが壁紙に設定されていない場合: `WallpaperService.Engine` の `SurfaceHolder` のみを追跡するため、
 *   設定画面 UI の描画には干渉せず、エンジン未起動時は何も実行しない。
 * - 単色壁紙や未描画状態: 実ビットマップキャッシュが空のときは一切介入しない。
 */
internal object MultiplePictureWallpaperHooks {
    const val PACKAGE_NAME = "jp.kamesan.android.multiple_picture_wallpaper_2"

    private const val BASE_SURFACE_HOLDER = "com.android.internal.view.BaseSurfaceHolder"
    private const val BASE_RECORDING_CANVAS = "android.graphics.BaseRecordingCanvas"
    private const val FALLBACK_LOG_INTERVAL_MS = 1_000L

    private val main = Handler(Looper.getMainLooper())
    private val holdersLock = Any()
    private val trackedHolders = IdentityHashMap<SurfaceHolder, HolderState>()
    private val fixedOrientationEngines =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<WallpaperService.Engine, Boolean>()))
    private val activeFrame = ThreadLocal<ActiveFrame?>()
    private val fallbackPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    @Volatile private var started = false
    @Volatile private var lastFallbackLogMs = 0L
    @Volatile private var lastStretchFixLogMs = 0L
    @Volatile private var semSetFixedOrientationMethod: Method? = null
    @Volatile private var fixedOrientationField: Field? = null
    @Volatile private var holderOuterEngineField: Field? = null
    @Volatile private var holderOuterFieldResolved = false

    private data class CachedWallpaper(
        val bitmap: Bitmap,
        val key: WallpaperBitmapKey,
    )

    private class HolderState {
        val policy = WallpaperResizeCachePolicy()
        var portrait: CachedWallpaper? = null
        var landscape: CachedWallpaper? = null
        var square: CachedWallpaper? = null
        var latestOrientation: WallpaperSurfaceOrientation? = null

        fun updateCacheIfChanged(canvasWidth: Int, canvasHeight: Int, source: Bitmap) {
            if (source.isRecycled || source.width <= 1 || source.height <= 1) return
            // キャンバスとアスペクト比が大きく乖離した古い向きのビットマップでキャッシュを汚染しない。
            if (
                WallpaperResizeCachePolicy.isAspectRatioDistorted(
                    srcWidth = source.width.toDouble(),
                    srcHeight = source.height.toDouble(),
                    dstWidth = canvasWidth.toDouble(),
                    dstHeight = canvasHeight.toDouble(),
                )
            ) {
                return
            }
            val orientation = WallpaperResizeCachePolicy.classifyOrientation(canvasWidth, canvasHeight)
            val newKey = WallpaperBitmapKey(
                identityHash = System.identityHashCode(source),
                generationId = source.generationId,
                width = source.width,
                height = source.height,
            )
            val existing = when (orientation) {
                WallpaperSurfaceOrientation.PORTRAIT -> portrait
                WallpaperSurfaceOrientation.LANDSCAPE -> landscape
                WallpaperSurfaceOrientation.SQUARE -> square
            }
            if (existing != null && existing.key == newKey && !existing.bitmap.isRecycled) {
                latestOrientation = orientation
                return
            }
            val copied = copyToReusableSoftwareBitmap(source) ?: return
            val entry = CachedWallpaper(copied, newKey)
            when (orientation) {
                WallpaperSurfaceOrientation.PORTRAIT -> portrait = entry
                WallpaperSurfaceOrientation.LANDSCAPE -> landscape = entry
                WallpaperSurfaceOrientation.SQUARE -> square = entry
            }
            latestOrientation = orientation
        }

        fun selectAspectMatchingBitmap(targetWidth: Int, targetHeight: Int): Bitmap? {
            fun validPair(entry: CachedWallpaper?): Pair<Bitmap, Pair<Int, Int>>? {
                val bmp = entry?.bitmap ?: return null
                if (bmp.isRecycled || bmp.width <= 1 || bmp.height <= 1) return null
                return bmp to (bmp.width to bmp.height)
            }
            return WallpaperResizeCachePolicy.selectAspectMatchingCandidate(
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                portrait = validPair(portrait),
                landscape = validPair(landscape),
                square = validPair(square),
            )
        }

        fun selectFallbackBitmap(targetWidth: Int, targetHeight: Int): Bitmap? {
            fun validPair(entry: CachedWallpaper?): Pair<Bitmap, Pair<Int, Int>>? {
                val bmp = entry?.bitmap ?: return null
                if (bmp.isRecycled || bmp.width <= 1 || bmp.height <= 1) return null
                return bmp to (bmp.width to bmp.height)
            }
            return WallpaperResizeCachePolicy.selectFallbackCandidate(
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                portrait = validPair(portrait),
                landscape = validPair(landscape),
                square = validPair(square),
                latestOrientation = latestOrientation,
            )
        }

        fun clear() {
            // ハードウェアアクセラレーション描画中の RenderThread 参照と競合しないよう、
            // 即時 recycle() せず参照を切って GC に解放を委ねる。
            portrait = null
            landscape = null
            square = null
            latestOrientation = null
            policy.reset()
        }
    }

    private class ActiveFrame(
        val holder: SurfaceHolder,
        val state: HolderState,
        val canvas: Canvas,
        val width: Int,
        val height: Int,
        val nowMs: Long,
    ) {
        var drewBitmap: Boolean = false
        var drewColor: Boolean = false
        var drewOpaqueBlack: Boolean = false
        var injectingFallback: Boolean = false
        var correctedDistortion: Boolean = false
        var capturedSource: Bitmap? = null
    }

    /**
     * 対象壁紙プロセスでフックをインストールする。
     */
    fun start() {
        if (started) return
        val scope = SystemUiHookScope { HookEntry.log("MPW_HOOK_SCOPE $it") }
        try {
            scope.onRetire(::clearAllState)
            // 初回も再読み込み時もホストの Context は渡されないため、第1層だけを適用する。
            val classes = ModernHook.collectHookedClasses {
                SystemUiHookScopes.bind(scope) { installHooks() }
            }
            ModernHook.deoptimizeClassesLayer1(*classes.toTypedArray())
            check(SystemUiHookScopes.trySwitch(scope) { it?.close() })
            started = true
            HookEntry.log("MPW_RESIZE_FIX_READY pid=${Process.myPid()}")
        } catch (error: Throwable) {
            if (!SystemUiHookScopes.tryRetire {}) scope.close()
            HookEntry.log("MPW_RESIZE_FIX_UNAVAILABLE ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    /**
     * ホットリロード世代交代時に現在のフック世代を安全に引退させる。
     */
    fun handOff(save: (Array<*>) -> Unit): Boolean = MainThreadReload.run(main) {
        if (!started) return@run false
        if (!SystemUiHookScopes.tryRetire { save(arrayOf(PACKAGE_NAME)) }) {
            return@run false
        }
        started = false
        true
    }

    /**
     * ホットリロード後に新しい世代のフックを再インストールする。
     */
    fun resume(state: Array<*>, discardPrevious: () -> Unit) {
        check(state.getOrNull(0) == PACKAGE_NAME)
        check(MainThreadReload.run(main) {
            start()
            discardPrevious()
            HookEntry.log(
                "ONEUI_MODS_HOT_RELOAD package=${BuildConfig.APPLICATION_ID} " +
                    "version=${BuildConfig.VERSION_CODE} pid=${Process.myPid()}",
            )
            true
        }) { "MultiplePictureWallpaper main thread was unavailable for hook setup" }
    }

    private fun clearAllState() {
        synchronized(holdersLock) {
            trackedHolders.values.forEach { it.clear() }
            trackedHolders.clear()
        }
        fixedOrientationEngines.clear()
        activeFrame.remove()
    }

    private fun getOrCreateState(holder: SurfaceHolder): HolderState = synchronized(holdersLock) {
        trackedHolders[holder] ?: HolderState().also { trackedHolders[holder] = it }
    }

    private fun findState(holder: SurfaceHolder): HolderState? = synchronized(holdersLock) {
        trackedHolders[holder]
    }

    private fun removeState(holder: SurfaceHolder) {
        val removed = synchronized(holdersLock) { trackedHolders.remove(holder) }
        removed?.clear()
    }

    private fun installHooks() {
        val engineClass = WallpaperService.Engine::class.java
        val holderClass = DexSymbols.findClass(BASE_SURFACE_HOLDER, false, engineClass.classLoader)

        // Samsung 純正 ImageWallpaper が使用する固定縦向き API を解決する（非 Samsung 環境では安全にスキップ）。
        semSetFixedOrientationMethod = runCatching {
            engineClass.compatibleDeclaredMethod(
                "semSetFixedOrientation",
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            ).apply { isAccessible = true }
        }.getOrNull()
        fixedOrientationField = runCatching {
            engineClass.declaredFields
                .firstOrNull { it.name == "mIsFixedOrientationRequested" && it.type == Boolean::class.javaPrimitiveType }
                ?.apply { isAccessible = true }
        }.getOrNull()
        HookEntry.log(
            "MPW_FIXED_ORIENTATION_API method=${semSetFixedOrientationMethod != null} " +
                "field=${fixedOrientationField != null}",
        )

        // エンジン生成・サーフェス作成・可視化・サイズ変更の各契機で固定縦向きを保証する。
        ModernHook.findAndHookMethod(
            engineClass,
            "onCreate",
            SurfaceHolder::class.java,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    val engine = param.thisObject as? WallpaperService.Engine ?: return
                    ensureFixedPortraitOrientation(engine, allowSurfaceUpdate = false)
                }
            },
        )
        ModernHook.findAndHookMethod(
            engineClass,
            "onVisibilityChanged",
            Boolean::class.javaPrimitiveType,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val engine = param.thisObject as? WallpaperService.Engine ?: return
                    ensureFixedPortraitOrientation(engine, allowSurfaceUpdate = true)
                }
            },
        )

        // WallpaperService.Engine のライフサイクルをフックし、壁紙用 SurfaceHolder のみを追跡する。
        ModernHook.findAndHookMethod(
            engineClass,
            "onSurfaceCreated",
            SurfaceHolder::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val engine = param.thisObject as? WallpaperService.Engine
                    if (engine != null) {
                        ensureFixedPortraitOrientation(engine, allowSurfaceUpdate = true)
                    }
                    val holder = param.args[0] as? SurfaceHolder ?: return
                    getOrCreateState(holder)
                }
            },
        )
        ModernHook.findAndHookMethod(
            engineClass,
            "onSurfaceChanged",
            SurfaceHolder::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val engine = param.thisObject as? WallpaperService.Engine
                    if (engine != null) {
                        ensureFixedPortraitOrientation(engine, allowSurfaceUpdate = true)
                    }
                    val holder = param.args[0] as? SurfaceHolder ?: return
                    val width = param.args[2] as? Int ?: return
                    val height = param.args[3] as? Int ?: return
                    val state = getOrCreateState(holder)
                    synchronized(state) {
                        state.policy.onSurfaceChanged(width, height, SystemClock.uptimeMillis())
                    }
                }
            },
        )
        ModernHook.findAndHookMethod(
            engineClass,
            "onSurfaceDestroyed",
            SurfaceHolder::class.java,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    val holder = param.args[0] as? SurfaceHolder ?: return
                    removeState(holder)
                }
            },
        )

        // BaseSurfaceHolder のロック/アンロックをフックし、1フレーム単位の描画内容を観測する。
        val lockCallback = object : ModernHook.Callback() {
            override fun afterHookedMethod(param: ModernHook.Param) {
                if (param.hasThrowable()) return
                val holder = param.thisObject as? SurfaceHolder ?: return
                val canvas = param.getResult() as? Canvas ?: return
                // WallpaperService.Engine に紐付かない一般の SurfaceView 等は対象外とする。
                // ホットリロード直後で onSurfaceCreated を未通過の既存エンジンも確実に捕捉する。
                val state = findState(holder) ?: if (isWallpaperEngineHolder(holder)) {
                    getOrCreateState(holder)
                } else {
                    return
                }
                // ホットリロード直後の既存エンジンにも非同期で固定縦向きを反映する（サーフェスロック中は呼ばない）。
                extractOuterEngine(holder)?.let { engine ->
                    if (!fixedOrientationEngines.contains(engine)) {
                        main.post { ensureFixedPortraitOrientation(engine, allowSurfaceUpdate = true) }
                    }
                }
                val width = canvas.width
                val height = canvas.height
                val nowMs = SystemClock.uptimeMillis()
                synchronized(state) {
                    state.policy.onFrameStarted(width, height, nowMs)
                }
                activeFrame.set(ActiveFrame(holder, state, canvas, width, height, nowMs))
            }
        }
        ModernHook.findAndHookMethod(holderClass, "lockCanvas", lockCallback)
        ModernHook.findAndHookMethod(holderClass, "lockCanvas", Rect::class.java, lockCallback)
        ModernHook.findAndHookMethod(holderClass, "lockHardwareCanvas", lockCallback)

        ModernHook.findAndHookMethod(
            holderClass,
            "unlockCanvasAndPost",
            Canvas::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val frame = activeFrame.get() ?: return
                    if (frame.holder !== param.thisObject || frame.canvas !== param.args[0]) return
                    try {
                        finishObservedFrame(frame)
                    } catch (error: Throwable) {
                        HookEntry.log("MPW_FRAME_FINISH_WARN ${error.javaClass.simpleName}: ${error.message}")
                    } finally {
                        activeFrame.remove()
                    }
                }
            },
        )

        // ソフトウェア Canvas とハードウェア RecordingCanvas（BaseRecordingCanvas）の両方をフックする。
        hookCanvasDrawMethods(Canvas::class.java)
        runCatching {
            val baseRecording = DexSymbols.findClass(BASE_RECORDING_CANVAS, false, Canvas::class.java.classLoader)
            hookCanvasDrawMethods(baseRecording)
        }.onFailure {
            HookEntry.log("MPW_RECORDING_CANVAS_WARN ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun hookCanvasDrawMethods(canvasClass: Class<*>) {
        val floatType = Float::class.javaPrimitiveType!!
        val intType = Int::class.javaPrimitiveType!!

        hookOptionalMethod(
            canvasClass,
            "drawBitmap",
            Bitmap::class.java,
            floatType,
            floatType,
            Paint::class.java,
        ) { param ->
            val frame = activeFrame.get() ?: return@hookOptionalMethod
            if (frame.canvas !== param.thisObject || frame.injectingFallback) return@hookOptionalMethod
            val bmp = param.args[0] as? Bitmap ?: return@hookOptionalMethod
            if (bmp.isRecycled || bmp.width <= 1 || bmp.height <= 1) return@hookOptionalMethod
            val left = param.args[1] as? Float ?: return@hookOptionalMethod
            val top = param.args[2] as? Float ?: return@hookOptionalMethod
            val paint = param.args[3] as? Paint
            recordBitmapDraw(
                frame = frame,
                bitmap = bmp,
                dstLeft = left,
                dstTop = top,
                dstRight = left + bmp.width,
                dstBottom = top + bmp.height,
                paintAlpha = paint?.alpha ?: 255,
            )
        }

        hookOptionalMethod(
            canvasClass,
            "drawBitmap",
            Bitmap::class.java,
            Rect::class.java,
            Rect::class.java,
            Paint::class.java,
        ) { param ->
            val frame = activeFrame.get() ?: return@hookOptionalMethod
            if (frame.canvas !== param.thisObject || frame.injectingFallback) return@hookOptionalMethod
            val bmp = param.args[0] as? Bitmap ?: return@hookOptionalMethod
            val dst = param.args[2] as? Rect ?: return@hookOptionalMethod
            if (bmp.isRecycled || bmp.width <= 1 || bmp.height <= 1) return@hookOptionalMethod
            if (
                interceptStretchedDraw(
                    frame = frame,
                    param = param,
                    bitmap = bmp,
                    dstLeft = dst.left.toFloat(),
                    dstTop = dst.top.toFloat(),
                    dstRight = dst.right.toFloat(),
                    dstBottom = dst.bottom.toFloat(),
                )
            ) {
                return@hookOptionalMethod
            }
            val paint = param.args[3] as? Paint
            recordBitmapDraw(
                frame = frame,
                bitmap = bmp,
                dstLeft = dst.left.toFloat(),
                dstTop = dst.top.toFloat(),
                dstRight = dst.right.toFloat(),
                dstBottom = dst.bottom.toFloat(),
                paintAlpha = paint?.alpha ?: 255,
            )
        }

        hookOptionalMethod(
            canvasClass,
            "drawBitmap",
            Bitmap::class.java,
            Rect::class.java,
            RectF::class.java,
            Paint::class.java,
        ) { param ->
            val frame = activeFrame.get() ?: return@hookOptionalMethod
            if (frame.canvas !== param.thisObject || frame.injectingFallback) return@hookOptionalMethod
            val bmp = param.args[0] as? Bitmap ?: return@hookOptionalMethod
            val dst = param.args[2] as? RectF ?: return@hookOptionalMethod
            if (bmp.isRecycled || bmp.width <= 1 || bmp.height <= 1) return@hookOptionalMethod
            if (
                interceptStretchedDraw(
                    frame = frame,
                    param = param,
                    bitmap = bmp,
                    dstLeft = dst.left,
                    dstTop = dst.top,
                    dstRight = dst.right,
                    dstBottom = dst.bottom,
                )
            ) {
                return@hookOptionalMethod
            }
            val paint = param.args[3] as? Paint
            recordBitmapDraw(
                frame = frame,
                bitmap = bmp,
                dstLeft = dst.left,
                dstTop = dst.top,
                dstRight = dst.right,
                dstBottom = dst.bottom,
                paintAlpha = paint?.alpha ?: 255,
            )
        }

        hookOptionalMethod(
            canvasClass,
            "drawBitmap",
            Bitmap::class.java,
            Matrix::class.java,
            Paint::class.java,
        ) { param ->
            val frame = activeFrame.get() ?: return@hookOptionalMethod
            if (frame.canvas !== param.thisObject || frame.injectingFallback) return@hookOptionalMethod
            val bmp = param.args[0] as? Bitmap ?: return@hookOptionalMethod
            if (bmp.isRecycled || bmp.width <= 1 || bmp.height <= 1) return@hookOptionalMethod
            frame.drewBitmap = true
            val paint = param.args[2] as? Paint
            if ((paint?.alpha ?: 255) >= 230 && frame.capturedSource == null) {
                frame.capturedSource = bmp
            }
        }

        val colorObserver: (ModernHook.Param) -> Unit = { param ->
            val frame = activeFrame.get()
            if (frame != null && frame.canvas === param.thisObject && !frame.injectingFallback) {
                frame.drewColor = true
                val color = param.args.getOrNull(0) as? Int
                val mode = param.args.getOrNull(1)
                val isClearMode = mode == PorterDuff.Mode.CLEAR || mode == BlendMode.CLEAR
                if (isClearMode || (color != null && WallpaperResizeCachePolicy.isOpaqueBlackColor(color))) {
                    frame.drewOpaqueBlack = true
                }
            }
        }
        hookOptionalMethod(canvasClass, "drawColor", intType, onBefore = colorObserver)
        hookOptionalMethod(canvasClass, "drawColor", intType, PorterDuff.Mode::class.java, onBefore = colorObserver)
        hookOptionalMethod(canvasClass, "drawColor", intType, BlendMode::class.java, onBefore = colorObserver)
        hookOptionalMethod(canvasClass, "drawARGB", intType, intType, intType, intType) { param ->
            val frame = activeFrame.get()
            if (frame != null && frame.canvas === param.thisObject && !frame.injectingFallback) {
                frame.drewColor = true
                val a = (param.args[0] as? Int) ?: return@hookOptionalMethod
                val r = (param.args[1] as? Int) ?: return@hookOptionalMethod
                val g = (param.args[2] as? Int) ?: return@hookOptionalMethod
                val b = (param.args[3] as? Int) ?: return@hookOptionalMethod
                if (a >= 240 && r <= 16 && g <= 16 && b <= 16) {
                    frame.drewOpaqueBlack = true
                }
            }
        }
        hookOptionalMethod(canvasClass, "drawRGB", intType, intType, intType) { param ->
            val frame = activeFrame.get()
            if (frame != null && frame.canvas === param.thisObject && !frame.injectingFallback) {
                frame.drewColor = true
                val r = (param.args[0] as? Int) ?: return@hookOptionalMethod
                val g = (param.args[1] as? Int) ?: return@hookOptionalMethod
                val b = (param.args[2] as? Int) ?: return@hookOptionalMethod
                if (r <= 16 && g <= 16 && b <= 16) {
                    frame.drewOpaqueBlack = true
                }
            }
        }
    }

    private fun hookOptionalMethod(
        owner: Class<*>,
        name: String,
        vararg params: Class<*>,
        onBefore: (ModernHook.Param) -> Unit,
    ) {
        val method = runCatching { owner.compatibleDeclaredMethod(name, *params) }.getOrNull() ?: return
        method.isAccessible = true
        ModernHook.hookMethod(
            method,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    onBefore(param)
                }
            },
        )
    }

    /**
     * 回転直後にアプリ本体が古い向きのビットマップを新向きのキャンバス全面へアスペクト比無視で
     * 引き伸ばし描画しようとした場合、正常向きのキャッシュ壁紙または CenterCrop 元矩形へ差し替える。
     *
     * アプリ側が再利用している `src` の `Rect` インスタンス自体は絶対に破壊せず、常に新しい `Rect` を渡す。
     */
    private fun interceptStretchedDraw(
        frame: ActiveFrame,
        param: ModernHook.Param,
        bitmap: Bitmap,
        dstLeft: Float,
        dstTop: Float,
        dstRight: Float,
        dstBottom: Float,
    ): Boolean {
        if (
            !WallpaperResizeCachePolicy.isFullScreenDestination(
                canvasWidth = frame.width,
                canvasHeight = frame.height,
                dstLeft = dstLeft,
                dstTop = dstTop,
                dstRight = dstRight,
                dstBottom = dstBottom,
            )
        ) {
            return false
        }
        val dstWidth = (dstRight - dstLeft).toDouble()
        val dstHeight = (dstBottom - dstTop).toDouble()
        val rawSrc = param.args[1] as? Rect
        val srcLeft = rawSrc?.left?.coerceIn(0, bitmap.width) ?: 0
        val srcTop = rawSrc?.top?.coerceIn(0, bitmap.height) ?: 0
        val srcRight = rawSrc?.right?.coerceIn(srcLeft, bitmap.width) ?: bitmap.width
        val srcBottom = rawSrc?.bottom?.coerceIn(srcTop, bitmap.height) ?: bitmap.height
        val srcWidth = srcRight - srcLeft
        val srcHeight = srcBottom - srcTop
        if (
            !WallpaperResizeCachePolicy.isAspectRatioDistorted(
                srcWidth = srcWidth.toDouble(),
                srcHeight = srcHeight.toDouble(),
                dstWidth = dstWidth,
                dstHeight = dstHeight,
            )
        ) {
            return false
        }

        val dstWidthInt = dstWidth.roundToInt().coerceAtLeast(1)
        val dstHeightInt = dstHeight.roundToInt().coerceAtLeast(1)
        val cleanCached = synchronized(frame.state) {
            frame.state.selectAspectMatchingBitmap(dstWidthInt, dstHeightInt)
        }
        val mode: String
        if (cleanCached != null && !cleanCached.isRecycled && cleanCached.width > 1 && cleanCached.height > 1) {
            val crop = WallpaperResizeCachePolicy.computeCenterCropSrcRect(
                srcWidth = cleanCached.width,
                srcHeight = cleanCached.height,
                dstWidth = dstWidthInt,
                dstHeight = dstHeightInt,
            )
            param.args[0] = cleanCached
            param.args[1] = Rect(crop.left, crop.top, crop.right, crop.bottom)
            mode = "cache"
        } else {
            val crop = WallpaperResizeCachePolicy.computeCenterCropSrcRect(
                srcLeft = srcLeft,
                srcTop = srcTop,
                srcRight = srcRight,
                srcBottom = srcBottom,
                dstWidth = dstWidthInt,
                dstHeight = dstHeightInt,
            )
            param.args[1] = Rect(crop.left, crop.top, crop.right, crop.bottom)
            mode = "crop"
        }

        frame.drewBitmap = true
        frame.correctedDistortion = true
        if (frame.nowMs - lastStretchFixLogMs >= FALLBACK_LOG_INTERVAL_MS) {
            lastStretchFixLogMs = frame.nowMs
            HookEntry.log(
                "MPW_STRETCH_FIX src=${srcWidth}x${srcHeight} dst=${dstWidthInt}x${dstHeightInt} mode=$mode",
            )
        }
        return true
    }

    private fun recordBitmapDraw(
        frame: ActiveFrame,
        bitmap: Bitmap,
        dstLeft: Float,
        dstTop: Float,
        dstRight: Float,
        dstBottom: Float,
        paintAlpha: Int,
    ) {
        frame.drewBitmap = true
        if (
            WallpaperResizeCachePolicy.isFullScreenWallpaperCandidate(
                canvasWidth = frame.width,
                canvasHeight = frame.height,
                dstLeft = dstLeft,
                dstTop = dstTop,
                dstRight = dstRight,
                dstBottom = dstBottom,
                paintAlpha = paintAlpha,
            )
        ) {
            frame.capturedSource = bitmap
        }
    }

    private fun finishObservedFrame(frame: ActiveFrame) {
        val state = frame.state
        if (frame.drewBitmap) {
            // 歪みを応急補正したフレームでは再デコード完了扱いにせず、キャッシュも更新しない。
            if (frame.correctedDistortion) return
            val captured = frame.capturedSource
            synchronized(state) {
                state.policy.onRealBitmapDrawn(frame.width, frame.height)
                if (captured != null) {
                    state.updateCacheIfChanged(frame.width, frame.height, captured)
                }
            }
            return
        }
        if (!frame.drewColor) return

        val fallbackBitmap = synchronized(state) {
            if (
                !state.policy.shouldUseFallback(
                    canvasWidth = frame.width,
                    canvasHeight = frame.height,
                    nowMs = frame.nowMs,
                    isOpaqueBlackColor = frame.drewOpaqueBlack,
                )
            ) {
                return@synchronized null
            }
            state.selectFallbackBitmap(frame.width, frame.height)
        } ?: return

        if (fallbackBitmap.isRecycled || fallbackBitmap.width <= 1 || fallbackBitmap.height <= 1) return

        val crop = WallpaperResizeCachePolicy.computeCenterCropSrcRect(
            srcWidth = fallbackBitmap.width,
            srcHeight = fallbackBitmap.height,
            dstWidth = frame.width,
            dstHeight = frame.height,
        )
        val srcRect = Rect(crop.left, crop.top, crop.right, crop.bottom)
        val dstRect = Rect(0, 0, frame.width, frame.height)
        frame.injectingFallback = true
        try {
            frame.canvas.drawBitmap(fallbackBitmap, srcRect, dstRect, fallbackPaint)
        } finally {
            frame.injectingFallback = false
        }
        if (frame.nowMs - lastFallbackLogMs >= FALLBACK_LOG_INTERVAL_MS) {
            lastFallbackLogMs = frame.nowMs
            HookEntry.log(
                "MPW_RESIZE_FALLBACK surface=${frame.width}x${frame.height} " +
                    "cached=${fallbackBitmap.width}x${fallbackBitmap.height} black=${frame.drewOpaqueBlack}",
            )
        }
    }

    private fun copyToReusableSoftwareBitmap(source: Bitmap): Bitmap? = runCatching {
        if (source.isRecycled) return null
        val targetConfig = when (source.config) {
            Bitmap.Config.RGB_565 -> Bitmap.Config.RGB_565
            else -> Bitmap.Config.ARGB_8888
        }
        source.copy(targetConfig, false)
    }.getOrNull()

    /**
     * プレビュー以外の実壁紙エンジンに Samsung フレームワークの固定縦向きフラグ
     * （`mIsFixedOrientationRequested = true` → `LayoutParams.semAddExtensionFlags(8)`）を適用する。
     *
     * 1エンジンあたり1回のみ適用するため、`updateSurface` 経由の再入・無限ループは発生しない。
     */
    private fun ensureFixedPortraitOrientation(
        engine: WallpaperService.Engine,
        allowSurfaceUpdate: Boolean,
    ) {
        if (engine.isPreview) return
        val method = semSetFixedOrientationMethod
        val field = fixedOrientationField
        if (method == null && field == null) return
        val alreadySet = runCatching { field?.getBoolean(engine) == true }.getOrDefault(false)
        if (alreadySet) {
            fixedOrientationEngines.add(engine)
            return
        }
        if (!fixedOrientationEngines.add(engine)) return
        // semSetFixedOrientation 自身が内部で mCreated を確認するため、allowSurfaceUpdate をそのまま渡せる。
        runCatching {
            if (method != null) {
                method.invoke(engine, true, allowSurfaceUpdate)
            } else {
                field?.setBoolean(engine, true)
            }
            HookEntry.log("MPW_FIXED_ORIENTATION_APPLIED update=$allowSurfaceUpdate")
        }.onFailure { error ->
            fixedOrientationEngines.remove(engine)
            HookEntry.log(
                "MPW_FIXED_ORIENTATION_WARN ${error.javaClass.simpleName}: ${error.message}",
            )
        }
    }

    private fun extractOuterEngine(holder: SurfaceHolder): WallpaperService.Engine? {
        if (!isWallpaperEngineHolder(holder)) return null
        if (!holderOuterFieldResolved) {
            holderOuterFieldResolved = true
            holderOuterEngineField = runCatching {
                holder.javaClass.declaredFields.firstOrNull { field ->
                    WallpaperService.Engine::class.java.isAssignableFrom(field.type)
                }?.apply { isAccessible = true }
            }.getOrNull()
        }
        return runCatching { holderOuterEngineField?.get(holder) as? WallpaperService.Engine }.getOrNull()
    }

    private fun isWallpaperEngineHolder(holder: SurfaceHolder): Boolean =
        holder.javaClass.name.startsWith("android.service.wallpaper.WallpaperService\$Engine")

    /**
     * 現在プロセスが本フック対象の `MultiplePictureWallpaper` 自身かを判定する。
     */
    fun isTargetProcess(processName: String?): Boolean = processName == PACKAGE_NAME

    /**
     * 対象アプリが未設定の場合や設定画面など、壁紙エンジン以外の文脈で誤動作しないことを保証する。
     */
    fun shouldAttachToPackage(packageName: String?, processName: String?): Boolean =
        packageName == PACKAGE_NAME && processName == PACKAGE_NAME && Application.getProcessName() == PACKAGE_NAME
}
