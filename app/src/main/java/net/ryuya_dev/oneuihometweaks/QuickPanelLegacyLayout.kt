package net.ryuya_dev.oneuihometweaks

import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleField
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import java.lang.Boolean as JavaBoolean
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.ArrayList
import java.util.HashMap
import java.util.HashSet
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.jvm.JvmField
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic

/** 世代が変わったらマップごと交換し、解決中の旧世代の値を新世代に書き込ませない。 */
internal class LegacyFieldCache(private val name: String) {
    private class Fields(val generation: Long) {
        val values = ConcurrentHashMap<Class<*>, Field>()
    }

    @Volatile private var fields = Fields(-1)

    fun get(owner: Class<*>): Field {
        val generation = DexSymbols.generation
        val current = fields.takeIf { it.generation == generation } ?: replace(generation)
        return current.values.getOrPut(owner) { owner.compatibleField(name) }
    }

    @Synchronized private fun replace(generation: Long): Fields {
        if (fields.generation != generation) fields = Fields(generation)
        return fields
    }
}

/** 編集中は変換済みの表示リストを返さず、毎回フローの現在値を確認する。 */
internal class LegacyPresentationCache {
    private var lastSource: MutableList<*>? = null
    private var lastResult: MutableList<*>? = null
    private var cachedEditFlow = WeakReference<Any?>(null)
    private var lastGeneration = -1L

    inline fun read(
        value: MutableList<*>,
        generation: Long,
        findFlow: () -> Any?,
        editing: (Any) -> Boolean,
        present: () -> MutableList<*>,
    ): MutableList<*> {
        val same = value === lastSource && lastGeneration == generation
        val cached = if (same) cachedEditFlow.get() else null
        val flow = cached ?: findFlow()
        if (flow != null && editing(flow)) return value
        if (!same) {
            lastResult = present()
            lastSource = value
            lastGeneration = generation
        }
        if (cached == null && (flow != null || !same)) cachedEditFlow = WeakReference(flow)
        return checkNotNull(lastResult)
    }
}

/* BZI9 の純正 BarWithTile を表示用リストから再利用する。 */
class QuickPanelLegacyLayout(owner: QuickPanelHooks, loader: ClassLoader?) {
    private val owner: QuickPanelHooks
    private var previewState: Any? = null
    private val viewModel = LegacyFieldCache("viewModel")
    private val sceneViewModel = LegacyFieldCache("sceneViewModel")
    private val delegate = LegacyFieldCache("\$\$delegate_0")
    private val editMode = LegacyFieldCache("editMode")
    private val categoryField = LegacyFieldCache("category")
    private val item: Field
    private val width: Field
    private val height: Field
    private val offset: Field
    private val id: Field
    private val spec: Field
    private val type: Method
    private val copy: Method
    private val stateValue: Method
    private val flowValue: Method
    private val stateInterface: Class<*>
    private val quickTile: Class<*>
    private val brightGroup: Constructor<*>
    private val volumeGroup: Constructor<*>
    private val states: LinkedHashMap<Any?, Any?> = LinkedHashMap<Any?, Any?>()
    private val groups: LinkedHashMap<QuickPanelLegacyLayout.Key?, Any?> =
        LinkedHashMap<QuickPanelLegacyLayout.Key?, Any?>()
    private val aliases: MutableMap<String?, Any?> = ConcurrentHashMap<String?, Any?>()

    @JvmRecord
    private data class Key(val bar: Any?, val button: Any?, val width: Int, val height: Int) {
        override fun toString(): String =
            "Key[bar=$bar, button=$button, width=$width, height=$height]"
    }

    init {
        this.owner = owner
        val panelItem =
            DexSymbols.findClass(QuickPanelLegacyLayout.MODEL + "QSPanelItem", false, loader)
        val gridItem =
            DexSymbols.findClass(QuickPanelLegacyLayout.MODEL + "items.GridTileItem", false, loader)
        val assigned =
            DexSymbols.findClass(
                QuickPanelLegacyLayout.MODEL + "items.IdAssignedGridTileItem",
                false,
                loader,
            )
        quickTile =
            DexSymbols.findClass(QuickPanelLegacyLayout.MODEL + "items.QuickTile", false, loader)
        item = panelItem.compatibleDeclaredField("gridTileItem")
        width = panelItem.compatibleDeclaredField("spanWidth")
        height = panelItem.compatibleDeclaredField("spanHeight")
        offset = panelItem.compatibleDeclaredField("spanOffset")
        id = assigned.compatibleDeclaredField("id")
        spec = quickTile.compatibleDeclaredField("spec")
        type = gridItem.compatibleMethod("getType")
        copy = (QuickPanelLegacyLayout.named(panelItem, "copy-1u2huiI\$default", 12))!!
        brightGroup =
            (QuickPanelLegacyLayout.constructor(
                DexSymbols.findClass(
                    QuickPanelLegacyLayout.MODEL + "items.BrightBarWithTile",
                    false,
                    loader,
                ),
                6,
            ))!!
        volumeGroup =
            (QuickPanelLegacyLayout.constructor(
                DexSymbols.findClass(
                    QuickPanelLegacyLayout.MODEL + "items.VolumeBarWithTile",
                    false,
                    loader,
                ),
                7,
            ))!!
        stateInterface = DexSymbols.findClass("androidx.compose.runtime.State", false, loader)
        stateValue = stateInterface.compatibleMethod("getValue")
        flowValue =
            DexSymbols.findClass("kotlinx.coroutines.flow.StateFlow", false, loader)
                .compatibleMethod("getValue")
        val scene =
            DexSymbols.findClass(
                QuickPanelLegacyLayout.PANEL + "QuickSettingSceneViewModel",
                false,
                loader,
            )
        installAlias(owner, scene, "getItemSpanOffset-Bjo55l4", false)
        installAlias(owner, scene, "getItemSpanSize-YEO4UFw", true)
        val store =
            DexSymbols.findClass(QuickPanelLegacyLayout.PANEL + "PanelItemStoreImpl", false, loader)
        owner.add(
            ModernHook.aroundMethod(store.compatibleDeclaredMethod("getItem", String::class.java)) { chain ->
                if (!owner.legacy()) return@aroundMethod chain.proceed()
                val key = chain.getArg(0) as? String ?: return@aroundMethod chain.proceed()
                aliases[key] ?: chain.proceed()
            }
        )
        val panel =
            DexSymbols.findClass(
                QuickPanelLegacyLayout.PANEL + "QuickSettingTilePanelKt",
                false,
                loader,
            )
        val render =
            QuickPanelLegacyLayout.named(panel, "QuickSettingTilePanelScrollableGrid-OzltmbE", 14)
        if (
            render!!.parameterTypes[3] != stateInterface ||
                render.parameterTypes[11].name != "androidx.compose.runtime.Composer" ||
                render.parameterTypes[12] != Int::class.javaPrimitiveType ||
                render.parameterTypes[13] != Int::class.javaPrimitiveType
        )
            throw UnsupportedOperationException("Panel state contract")
        owner.add(
            ModernHook.aroundMethod(render) { chain ->
                val args = try {
                    val supplied = chain.getArg(3)!!
                    val original = unwrap(supplied)
                    previewState = original
                    if (!owner.needsLegacyRefresh()) null
                    else {
                        val state = if (owner.legacy()) wrap(original, loader) else original
                        val flags = chain.getArg(12) as Int
                        val changed = ComposeRecomposeFlags.panelStateChanged(flags)
                        if (state === supplied && flags == changed) null
                        else chain.args.toTypedArray().also {
                            it[3] = state
                            it[12] = changed
                        }
                    }
                } catch (error: Throwable) {
                    owner.stopLegacy(error)
                    null
                }
                if (args == null) chain.proceed() else chain.proceed(args)
            }
        )
        val root = QuickPanelLegacyLayout.named(panel, "QuickSettingTilePanel", 7)
        for (name in arrayOf<String>("BrightBarWithTile", "VolumeBarWithTile")) {
            val draw =
                QuickPanelLegacyLayout.named(
                    DexSymbols.findClass(
                        "com.android.systemui.samsung.quicksetting.ui.tiles." + name + "Kt",
                        false,
                        loader,
                    ),
                    name,
                    5,
                )
            if (!ModernHook.deoptimize(draw!!))
                throw UnsupportedOperationException("Legacy group call site")
        }
        if (!ModernHook.deoptimize(root!!))
            throw UnsupportedOperationException("Panel render call site")
    }

    @Throws(Exception::class)
    private fun installAlias(
        owner: QuickPanelHooks,
        scene: Class<*>,
        name: String?,
        size: Boolean,
    ) {
        owner.add(
            ModernHook.aroundMethod(scene.compatibleDeclaredMethod(name, String::class.java)) { chain ->
                if (!owner.legacy()) return@aroundMethod chain.proceed()
                val key = chain.getArg(0) as? String ?: return@aroundMethod chain.proceed()
                val entry = aliases[key] ?: return@aroundMethod chain.proceed()
                try {
                    return@aroundMethod if (size) pack(width.getInt(entry), height.getInt(entry))
                        else offset.getLong(entry)
                } catch (error: Throwable) {
                    owner.stopLegacy(error)
                }
                chain.proceed()
            }
        )
    }

    @Throws(Exception::class)
    fun previewEntries(): MutableList<*>? {
        val value: Any? = if (previewState == null) null else stateValue.invoke(previewState)
        if (value !is MutableList<*>) return java.util.List.of<Any?>()
        return if (owner.legacy()) present(value) else value
    }

    private fun unwrap(value: Any): Any {
        if (Proxy.isProxyClass(value.javaClass)) {
            val handler = Proxy.getInvocationHandler(value)
            if (handler is QuickPanelLegacyLayout.Presentation) return handler.source
        }
        return value
    }

    private fun wrap(source: Any, loader: ClassLoader?): Any? {
        val existing = states.get(source)
        if (existing != null) return existing
        val proxy =
            Proxy.newProxyInstance(
                loader,
                arrayOf<Class<*>?>(stateInterface),
                Presentation(source),
            )
        states.put(source, proxy)
        if (states.size > 4) states.remove(states.keys.iterator().next())
        return proxy
    }

    private inner class Presentation(source: Any) : StatePresentationHandler() {
        @JvmField val source: Any
        private val cache = LegacyPresentationCache()

        init {
            this.source = source
        }

        override fun readValue(): Any? {
            val value = stateValue.invoke(source)
            if (!owner.legacy() || value !is MutableList<*>) return value
            return try {
                cache.read(value, DexSymbols.generation, { editFlow(value) },
                    { JavaBoolean.TRUE == flowValue.invoke(it) }, { present(value) })
            } catch (error: Throwable) {
                owner.stopLegacy(error)
                value
            }
        }
    }

    @Throws(Exception::class)
    private fun editFlow(source: MutableList<*>): Any? {
        for (entry in source) {
            val tile = item.get(entry)
            val name: String? = type.invoke(tile) as String?
            if (name != "BrightBar" && name != "VolumeBar") continue
            val vm = viewModel.get(tile.javaClass).get(tile)
            val scene = sceneViewModel.get(vm.javaClass).get(vm)
            val editor = delegate.get(scene.javaClass).get(scene)
            return editMode.get(editor.javaClass).get(editor)
        }
        return null
    }

    @Throws(Exception::class)
    private fun present(source: MutableList<*>): MutableList<*> {
        val cells = ArrayList<QuickPanelPairing.Cell?>()
        for (i in source.indices) {
            val entry = source.get(i)
            val tile = item.get(entry)
            val name: String? = type.invoke(tile) as String?
            val location = offset.getLong(entry)
            cells.add(
                QuickPanelPairing.Cell(
                    i,
                    name,
                    if (quickTile.isInstance(tile)) spec.get(tile) as String? else "",
                    (location shr 32).toInt(),
                    location.toInt(),
                    width.getInt(entry),
                    height.getInt(entry),
                )
            )
        }
        val pairs = QuickPanelPairing.pairs(cells)
        if (pairs.isEmpty()) return source
        val replacements = HashMap<Int?, Any?>()
        val removed = HashSet<Int?>()
        for (pair in pairs) {
            val barEntry = source.get(pair!!.bar)
            val bar = item.get(barEntry)
            val button = item.get(source.get(pair!!.button))
            val key = QuickPanelLegacyLayout.Key(bar, button, pair!!.width, pair!!.height)
            var group = groups.get(key)
            if (group == null) {
                val vm = viewModel.get(bar.javaClass).get(bar)
                val category = categoryField.get(bar.javaClass.superclass!!).get(bar)
                val bright: Boolean = type.invoke(bar) == "BrightBar"
                group =
                    if (bright)
                        brightGroup.newInstance(
                            vm,
                            QuickPanelLegacyLayout.pack(pair!!.width, pair!!.height),
                            "BrightBarWithTile",
                            button,
                            category,
                            null,
                        )
                    else
                        volumeGroup.newInstance(
                            vm,
                            QuickPanelLegacyLayout.pack(pair!!.width, pair!!.height),
                            "VolumeBarWithTile",
                            button,
                            category,
                            null,
                            null,
                        )
                groups.put(key, group)
                if (groups.size > 8) {
                    val evicted = groups.remove(groups.keys.iterator().next())
                    aliases.remove(id.get(evicted) as String?)
                }
            }
            val entry =
                copy.invoke(
                    null,
                    barEntry,
                    group,
                    pair!!.width,
                    pair!!.height,
                    QuickPanelLegacyLayout.pack(pair!!.x, pair!!.y),
                    0,
                    null,
                    null,
                    false,
                    false,
                    false,
                    16368,
                )
            replacements.put(pair!!.bar, entry)
            removed.add(pair!!.button)
            aliases.put(id.get(group) as String?, entry)
        }
        val result = ArrayList<Any?>(source.size - removed.size)
        for (i in source.indices) if (!removed.contains(i))
            result.add(replacements.getOrDefault(i, source.get(i)))
        return result
    }

    companion object {
        private const val MODEL: String = "com.android.systemui.samsung.quicksetting.domain.model."
        private const val PANEL: String = "com.android.systemui.samsung.quicksetting.ui.panel."

        @JvmStatic
        private fun pack(x: Int, y: Int): Long {
            return (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
        }

        @JvmStatic
        @Throws(NoSuchMethodException::class)
        private fun constructor(type: Class<*>, count: Int): Constructor<*>? {
            for (candidate in type.getDeclaredConstructors()) if (
                candidate.getParameterCount() == count
            ) {
                candidate.setAccessible(true)
                return candidate
            }
            throw NoSuchMethodException(type.compatibleName())
        }

        @JvmStatic
        @Throws(NoSuchMethodException::class)
        private fun named(type: Class<*>, name: String?, count: Int): Method? {
            for (candidate in type.getDeclaredMethods()) if (
                candidate.compatibleName() == name && candidate.getParameterCount() == count
            )
                return candidate
            throw NoSuchMethodException(type.compatibleName() + "#" + name)
        }
    }
}
