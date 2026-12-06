package net.ryuya_dev.oneuihometweaks

import android.content.Context
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.OneUiSyntheticsDexResolvers
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleField
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import io.github.libxposed.api.XposedInterface.Chain
import java.lang.reflect.Method
import java.util.HashSet
import java.util.WeakHashMap
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import kotlin.math.log

/*
 * BZI9 Compose contract. Changes immutable layout arguments, never snapshot state or final fields.
 */
class QuickPanelAndroid17(owner: QuickPanelHooks, loader: ClassLoader?) : QuickPanelHooks.Adapter {
    private val owner: QuickPanelHooks
    private var legacyLayout: QuickPanelLegacyLayout? = null

    @JvmRecord
    private data class BarFrame(val kind: Int, val nativeDp: Float, val grouped: Boolean) {
        override fun toString(): String =
            "BarFrame[kind=$kind, nativeDp=$nativeDp, grouped=$grouped]"
    }

    private val groupedScopes: MutableMap<Any?, Boolean?> = WeakHashMap<Any?, Boolean?>()
    private val previewScopes: MutableMap<Any?, Int?> = WeakHashMap<Any?, Int?>()
    private val barFrame: ThreadLocal<QuickPanelAndroid17.BarFrame?> =
        ThreadLocal<QuickPanelAndroid17.BarFrame?>()
    private val buttonKind: ThreadLocal<Int?> = ThreadLocal<Int?>()
    private val evidence: MutableSet<String?> = HashSet<String?>()
    private val reportedSizes = FloatArray(4) { Float.NaN }
    private val reportedNativeSizes = FloatArray(4) { Float.NaN }
    private var legacySliderDimension = 0
    private val nativeButtonModifiers: MutableMap<Any?, Any?> = WeakHashMap<Any?, Any?>()
    private val requiredWidth: Method
    private val requiredHeight: Method
    private val then: Method
    private val emptyModifier: Any

    init {
        this.owner = owner
        val modifier = DexSymbols.findClass("androidx.compose.ui.Modifier", false, loader)
        emptyModifier = modifier.compatibleField("Companion").get(null)
        then = modifier.compatibleMethod("then", modifier)
        val sizes = DexSymbols.findClass("androidx.compose.foundation.layout.SizeKt", false, loader)
        requiredWidth =
            sizes.compatibleDeclaredMethod(
                "requiredWidth-3ABfNKs",
                modifier,
                Float::class.javaPrimitiveType,
            )
        this.requiredHeight =
            sizes.compatibleDeclaredMethod(
                "requiredHeight-3ABfNKs",
                modifier,
                Float::class.javaPrimitiveType,
            )
        installButtons(loader, modifier, sizes)
        installBars(loader, modifier)
        try {
            legacyLayout = QuickPanelLegacyLayout(owner, loader)
        } catch (error: Throwable) {
            owner.stopLegacy(error)
        }
    }

    fun previewScope(scope: Any?, kind: Int, grouped: Boolean) {
        previewScopes.put(scope, kind)
        if (grouped) groupedScopes.put(scope, true)
    }

    @Throws(Exception::class)
    fun previewEntries(): MutableList<*>? {
        return if (legacyLayout == null) java.util.List.of<Any?>()
        else legacyLayout!!.previewEntries()
    }

    @Throws(Exception::class)
    private fun installButtons(loader: ClassLoader?, modifier: Class<*>?, sizes: Class<*>) {
        val size =
            sizes.compatibleDeclaredMethod("size-3ABfNKs", modifier, Float::class.javaPrimitiveType)
        val requiredSize =
            sizes.compatibleDeclaredMethod(
                "requiredSize-3ABfNKs",
                modifier,
                Float::class.javaPrimitiveType,
            )
        val tile =
            DexSymbols.findClass(
                "com.android.systemui.samsung.quicksetting.domain.model.items.QuickTile",
                false,
                loader,
            )
        val spec = tile.compatibleDeclaredField("spec")
        val companion =
            QuickPanelAndroid17.named(
                DexSymbols.findClass(
                    QuickPanelAndroid17.TILES + "CompanionQuickTileKt",
                    false,
                    loader,
                ),
                "CompanionQuickTile",
                6,
            )
        if (
            companion!!.getParameterTypes()[2] != tile ||
                companion!!.getParameterTypes()[4] != Int::class.javaPrimitiveType
        )
            throw UnsupportedOperationException("Companion tile contract")
        owner.add(
            ModernHook.aroundMethod(
                companion,
                ModernHook.Around { chain: Chain? ->
                    val call = checkNotNull(chain)
                    if (!owner.needsRefresh()) return@Around call.proceed()
                    val kind = buttonIndex(spec.get(call.args[2]))
                    val previous = buttonKind.get()
                    try {
                        if (kind < 0 || !owner.needsSizeRefresh(kind)) {
                            if (previous != null) buttonKind.remove()
                            return@Around call.proceed()
                        }
                        buttonKind.set(kind)
                        val args = call.args.toTypedArray()
                        args[4] = args[4] as Int or 1
                        return@Around call.proceed(args)
                    } finally {
                        QuickPanelAndroid17.restore<Int?>(buttonKind, previous)
                    }
                },
            )
        )
        val scale =
            DexSymbols.findClass("androidx.compose.ui.draw.ScaleKt", false, loader)
                .compatibleDeclaredMethod(
                    "scale",
                    modifier,
                    Float::class.javaPrimitiveType,
                    Float::class.javaPrimitiveType,
                )
        val quickTile =
            QuickPanelAndroid17.named(
                DexSymbols.findClass(QuickPanelAndroid17.TILES + "QuickTileKt", false, loader),
                "QuickTile",
                8,
            )
        val scalePrefixes = arrayOfNulls<Any>(2)
        val scalePercentages = IntArray(2)
        owner.add(
            ModernHook.aroundMethod(
                quickTile!!,
                ModernHook.Around { chain: Chain? ->
                    val call = checkNotNull(chain)
                    if (!owner.needsRefresh()) return@Around call.proceed()
                    val kind = buttonIndex(spec.get(call.args[2]))
                    if (kind < 0 || !owner.needsSizeRefresh(kind)) return@Around call.proceed()
                    val args = call.args.toTypedArray()
                    args[6] = args[6] as Int or 1
                    val supplied = args[1]
                    val nativeModifier =
                        if ((args[7] as Int and 1) != 0) emptyModifier
                        else nativeButtonModifiers.getOrDefault(supplied, supplied)
                    if (nativeModifier !== supplied) {
                        args[1] = nativeModifier
                        args[6] = ComposeRecomposeFlags.tileModifierChanged(
                            args[6] as Int, (args[7] as Int and 1) != 0,
                        )
                        args[7] = args[7] as Int and 1.inv()
                    }
                    val percent = owner.size(kind)
                    if (percent != 100) {
                        val index = kind - 2
                        if (scalePercentages[index] != percent) {
                            val ratio = percent / 100f
                            scalePrefixes[index] = scale.invoke(null, emptyModifier, ratio, ratio)
                            scalePercentages[index] = percent
                        }
                        val scaled = scalePrefixes[index]
                        args[1] = then.invoke(scaled, nativeModifier)
                        nativeButtonModifiers[args[1]] = nativeModifier
                        args[6] = ComposeRecomposeFlags.tileModifierChanged(
                            args[6] as Int, (args[7] as Int and 1) != 0,
                        )
                        args[7] = args[7] as Int and 1.inv()
                        evidence(kind, 100f, percent.toFloat())
                    }
                    call.proceed(args)
                },
            )
        )
        if (!ModernHook.deoptimize(quickTile!!))
            throw UnsupportedOperationException("Grid tile call site")
        val grid =
            DexSymbols.findClass(
                "com.android.systemui.samsung.quicksetting.ui.base.spannablegrid.SpannableGridTileKt",
                false,
                loader,
            )
        for (call in grid.getDeclaredMethods()) {
            if (call.compatibleName() == "SpannableGridTile" && !ModernHook.deoptimize(call))
                throw UnsupportedOperationException("Grid caller")
        }
        owner.add(
            ModernHook.hookMethod(
                size,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        val kind = buttonKind.get()
                        if (kind == null || owner.size(kind) == 100) return
                        val nativeDp: Float = p.args[1] as Float
                        if (!java.lang.Float.isFinite(nativeDp) || nativeDp <= 0) return
                        val target: Float =
                            if (owner.legacy())
                                QuickPanelPolicy.legacyDimension(nativeDp, owner.size(kind))
                            else QuickPanelPolicy.dimension(nativeDp, owner.size(kind))
                        try {
                            val sized = requiredSize.invoke(null, emptyModifier, target)
                            p.setResult(then.invoke(sized, p.args[0]))
                            evidence(kind, nativeDp, target)
                        } catch (error: Throwable) {
                            owner.stopLegacy(error)
                        }
                    }
                },
            )
        )
        val dex = OneUiSyntheticsDexResolvers.resolveQuickPanelA17()
        for (caller in
            arrayOf<String>(
                dex?.brightBarCaller ?: (QuickPanelAndroid17.TILES + "BrightBarWithTileKt\$\$ExternalSyntheticLambda10"),
                dex?.volumeBarCaller ?: (QuickPanelAndroid17.TILES + "VolumeBarWithTileKt\$\$ExternalSyntheticLambda2"),
            )) {
            val call =
                DexSymbols.findClass(caller, false, loader)
                    .compatibleDeclaredMethod("invoke", Any::class.java, Any::class.java)
            if (!ModernHook.deoptimize(call))
                throw UnsupportedOperationException("Companion caller")
        }
        if (!ModernHook.deoptimize(companion)) throw UnsupportedOperationException("Tile call site")
    }

    @Throws(Exception::class)
    private fun installBars(loader: ClassLoader?, modifier: Class<*>?) {
        val dex = OneUiSyntheticsDexResolvers.resolveQuickPanelA17()
        // IconProgressBar の BoxWithConstraints コンテンツクロージャを DexKit で解決する。
        val content =
            DexSymbols.findClass(
                dex?.progressBarContent ?: (QuickPanelAndroid17.TILES + "IconProgressBarKt\$\$ExternalSyntheticLambda8"),
                false,
                loader,
            )
        val kindField = content.compatibleDeclaredField(dex?.kindField ?: "f\$31")
        if (
            kindField.getType() != Int::class.javaPrimitiveType ||
                content.compatibleDeclaredField("f\$1").getType() !=
                    Float::class.javaPrimitiveType ||
                content.compatibleDeclaredField(dex?.modifierField ?: "f\$2").getType() != modifier
        )
            throw UnsupportedOperationException("Slider closure contract")
        val verticalField = content.compatibleDeclaredField(dex?.verticalField ?: "f\$0")
        val scopeField = content.compatibleDeclaredField(dex?.scopeField ?: "f\$8")
        val contextField = content.compatibleDeclaredField(dex?.contextField ?: "f\$20")
        val constraints =
            DexSymbols.findClass(
                "androidx.compose.foundation.layout.BoxWithConstraintsScopeImpl",
                false,
                loader,
            )
        val maxWidth = constraints.compatibleDeclaredMethod(dex?.maxWidthMethod ?: "getMaxWidth-D9Ej5fM")
        val maxHeight = constraints.compatibleDeclaredMethod(dex?.maxHeightMethod ?: "getMaxHeight-D9Ej5fM")
        val invoke =
            content.compatibleDeclaredMethod(
                "invoke",
                Any::class.java,
                Any::class.java,
                Any::class.java,
            )
        owner.add(
            ModernHook.aroundMethod(
                invoke,
                ModernHook.Around { chain: Chain? ->
                    val call = checkNotNull(chain)
                    if (!owner.needsRefresh()) return@Around call.proceed()
                    val previous = barFrame.get()
                    try {
                        val receiver = call.thisObject
                        val discriminator = kindField.getInt(receiver)
                        var kind: Int =
                            if (discriminator == 100) 0 else if (discriminator == 150) 1 else -1
                        val scope = scopeField.get(receiver)
                        val previewKind = previewScopes[scope]
                        if (previewKind != null) kind = previewKind
                        if (kind >= 0 && owner.needsSizeRefresh(kind)) {
                            val args = call.args.toTypedArray()
                            var dp: Float =
                                (if (verticalField.get(receiver) as Boolean) maxWidth
                                    else maxHeight)
                                    .invoke(args[0]) as Float
                            val grouped = owner.legacy() && groupedScopes.containsKey(scope)
                            if (grouped) {
                                val context: Context? =
                                    contextField.get(receiver) as Context?
                                val resources = context!!.getResources()
                                if (legacySliderDimension == 0) {
                                    legacySliderDimension = resources.getIdentifier(
                                        "sec_style_qs_slider_tile_size",
                                        "dimen",
                                        "com.android.systemui",
                                    )
                                }
                                if (legacySliderDimension == 0)
                                    throw UnsupportedOperationException("Legacy bar dimension")
                                dp =
                                    resources.getDimension(legacySliderDimension) /
                                        resources.getDisplayMetrics().density
                            }
                            barFrame.set(QuickPanelAndroid17.BarFrame(kind, dp, grouped))
                            args[2] = args[2] as Int or 1
                            return@Around call.proceed(args)
                        }
                        if (previous != null) barFrame.remove()
                        return@Around call.proceed()
                    } finally {
                        QuickPanelAndroid17.restore<QuickPanelAndroid17.BarFrame?>(
                            barFrame,
                            previous,
                        )
                    }
                },
            )
        )
        val bar =
            QuickPanelAndroid17.named(
                DexSymbols.findClass(
                    QuickPanelAndroid17.TILES + "BidirectionalBarKt",
                    false,
                    loader,
                ),
                "BidirectionalBar-Ld4roP0",
                19,
            )
        val signature = bar!!.getParameterTypes()
        if (
            signature[0] != modifier ||
                signature[2] != Long::class.javaPrimitiveType ||
                signature[3] != Float::class.javaPrimitiveType ||
                signature[4] != Boolean::class.javaPrimitiveType
        )
            throw UnsupportedOperationException("Bar contract")
        owner.add(
            ModernHook.hookMethod(
                bar,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        val frame = barFrame.get()
                        if (frame == null || (owner.size(frame.kind) == 100 && !frame.grouped))
                            return
                        val kind = frame.kind
                        try {
                            val nativeDp = frame.nativeDp
                            if (!java.lang.Float.isFinite(nativeDp) || nativeDp <= 0) return
                            if (evidence.add("geometry:" + kind))
                                HookEntry.log(
                                    ("QUICK_PANEL_GEOMETRY kind=" +
                                        kind +
                                        " size=" +
                                        p.args[2] +
                                        " dp=" +
                                        nativeDp +
                                        " vertical=" +
                                        p.args[4])
                                )
                            val targetDp: Float =
                                if (frame.grouped)
                                    QuickPanelPolicy.legacyDimension(nativeDp, owner.size(kind))
                                else QuickPanelPolicy.dimension(nativeDp, owner.size(kind))
                            val vertical: Boolean = p.args[4] as Boolean
                            var next =
                                (if (vertical) requiredWidth else requiredHeight).invoke(
                                    null,
                                    emptyModifier,
                                    targetDp,
                                )
                            next = then.invoke(next, p.args[0])
                            val packed =
                                QuickPanelPolicy.thickness(
                                    p.args[2] as Long,
                                    vertical,
                                    targetDp / nativeDp,
                                )
                            p.args[0] = next
                            p.args[2] = packed
                            p.args[3] = targetDp
                            evidence(kind, nativeDp, targetDp)
                        } catch (error: Throwable) {
                            owner.fail(error)
                        }
                    }
                },
            )
        )
        if (!ModernHook.deoptimize(invoke)) throw UnsupportedOperationException("Bar call site")
        // Reopening the panel recomposes each native item; changed sizes must reach the inner
        // content.
        for (name in
            arrayOf<String>("BrightBar", "VolumeBar", "BrightBarWithTile", "VolumeBarWithTile")) {
            val root =
                QuickPanelAndroid17.named(
                    DexSymbols.findClass(QuickPanelAndroid17.TILES + name + "Kt", false, loader),
                    name,
                    5,
                )
            val kind = if (name.startsWith("Bright")) 0 else 1
            val grouped = name.endsWith("WithTile")
            owner.add(
                ModernHook.hookMethod(
                    root!!,
                    object : ModernHook.Callback() {
                        override fun beforeHookedMethod(p: ModernHook.Param) {
                            if (grouped && owner.legacy())
                                groupedScopes.put(p.args[0], true)
                            if (owner.needsSizeRefresh(kind)) p.args[4] = p.args[4] as Int or 1
                        }
                    },
                )
            )
        }
    }

    private fun evidence(kind: Int, from: Float, to: Float) {
        if (reportedSizes[kind] == to && reportedNativeSizes[kind] == from) return
        reportedSizes[kind] = to
        reportedNativeSizes[kind] = from
        val value: String = kind.toString() + ":" + from + ":" + to
        if (evidence.size < 64 && evidence.add(value)) HookEntry.log("QUICK_PANEL_SIZE " + value)
    }

    override fun refresh() {
        /* Native presenting state remeasures on the next panel opening. */
    }

    override fun close() {
        barFrame.remove()
        buttonKind.remove()
    }

    companion object {
        private const val TILES: String = "com.android.systemui.samsung.quicksetting.ui.tiles."

        private fun buttonIndex(spec: Any?): Int = when (spec) {
            "UiModeNight" -> 2
            "SoundMode" -> 3
            else -> -1
        }

        @JvmStatic
        private fun <T> restore(local: ThreadLocal<T?>, value: T?) {
            if (value == null) local.remove() else local.set(value)
        }

        @JvmStatic
        @Throws(NoSuchMethodException::class)
        private fun named(type: Class<*>, name: String?, count: Int): Method? {
            var method: Method? = null
            for (candidate in type.getDeclaredMethods()) {
                if (candidate.compatibleName() != name || candidate.getParameterCount() != count)
                    continue
                if (method != null) throw NoSuchMethodException("Ambiguous " + name)
                method = candidate
            }
            if (method == null) throw NoSuchMethodException(type.compatibleName() + "#" + name)
            return method
        }
    }
}
