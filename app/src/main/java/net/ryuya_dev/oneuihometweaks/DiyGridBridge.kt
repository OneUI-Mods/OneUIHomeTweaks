package net.ryuya_dev.oneuihometweaks

import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import android.graphics.PointF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import dev.ryuya.xposedkit.snapshotKeys
import dev.ryuya.xposedkit.snapshotPairs
import dev.ryuya.xposedkit.snapshotValues
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleName
import java.lang.Boolean as JavaBoolean
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.HashSet
import java.util.IdentityHashMap
import java.util.LinkedHashMap
import java.util.Map
import java.util.TreeMap
import java.util.WeakHashMap
import kotlin.jvm.JvmField
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import kotlin.math.log
import kotlin.math.round

/* ウィジェット、DIY モード、保存位置を変えずにアイコンの表示座標を補正する。 */
class DiyGridBridge {
    internal var widgetPlacementGuard: DiyWidgetPlacementGuard? = null
    private val main: Handler = Handler(Looper.getMainLooper())
    private val hooks: MutableList<ModernHook.Handle?> = ArrayList<ModernHook.Handle?>()
    private val states: MutableMap<Any?, DiyGridBridge.State?> =
        WeakHashMap<Any?, DiyGridBridge.State?>()
    private val layouts: MutableMap<ViewGroup?, DiyGridBridge.State?> =
        WeakHashMap<ViewGroup?, DiyGridBridge.State?>()
    /** アプリやフォルダーなど実クラスごとに解決し、描画中のキー文字列生成を避ける。 */
    private class Accessor(private val name: String, private vararg val signature: Class<*>?) {
        private val resolved = IdentityHashMap<Class<*>, Method>()
        private var generation = -1L

        fun method(owner: Any): Method {
            val epoch = DexSymbols.generation
            if (epoch != generation) {
                resolved.clear()
                generation = epoch
            }
            val actual = owner.javaClass
            resolved[actual]?.let { return it }
            var type: Class<*>? = actual
            while (type != null) {
                try {
                    val method = type.compatibleDeclaredMethod(name, *signature).apply { isAccessible = true }
                    resolved[actual] = method
                    return method
                } catch (_: NoSuchMethodException) {
                    type = type.superclass
                }
            }
            throw NoSuchMethodException("${actual.name}#$name")
        }
    }

    private val itemId = Accessor("getId")
    private val pageId = Accessor("getPageId")
    private val spanX = Accessor("getSpanX")
    private val spanY = Accessor("getSpanY")
    private val portX = Accessor("getPortX")
    private val portY = Accessor("getPortY")
    private val landscape = Accessor("getLand")
    private val scale = Accessor("getScale")
    private val padding = Accessor("getInnerPadding", Point::class.java)
    private val childById = Accessor("getChildWithId", Int::class.javaPrimitiveType)
    private val setup = Accessor("setup", Point::class.java, Float::class.javaPrimitiveType)
    private val getters = mutableMapOf<String, Accessor>()
    private val methods: MutableMap<String?, Method?> = HashMap<String?, Method?>()
    private val moveRemainders: MutableMap<Any?, PointF?> = WeakHashMap<Any?, PointF?>()
    private val pageLayoutChanges =
        View.OnLayoutChangeListener {
            view,
            left,
            top,
            right,
            bottom,
            oldLeft,
            oldTop,
            oldRight,
            oldBottom ->
            if (!ready || !enabled || failed) return@OnLayoutChangeListener
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                queueRender()
            } else {
                // ページの寸法が同じでも、子のウィジェットだけが移動・伸縮することがある。
                val guard = widgetPlacementGuard ?: return@OnLayoutChangeListener
                if (view is ViewGroup && view.isAttachedToWindow && guard.checksGridProjection() &&
                    layouts[view]?.updateWidgetSignature(view, guard) == true
                ) queueRender()
            }
        }

    private var editing: Boolean = false
    private var editLogCount: Int = 0
    private var workspace: WeakReference<ViewGroup?> = WeakReference<ViewGroup?>(null)
    private var layoutType: Class<*>? = null
    private var modelType: Class<*>? = null
    private val iconTypes: MutableSet<Class<*>?> = HashSet<Class<*>?>()
    private var enabled: Boolean = false
    private var starting: Boolean = false
    private var ready: Boolean = false
    private var failed: Boolean = false
    private var gathering: Boolean = false
    private var rendering: Boolean = false
    private var projectionDepth: Int = 0
    private var geometryReadOwner: Any? = null
    private var homeGeometryReadsReady = false
    private var recoveryReported = false
    private var diagnostic: String = "off"
    private val observedGeometry = WorkspaceGeometry()
    private var observedPage = -1
    private var changed: Runnable = Runnable {}
    private val render: Runnable = Runnable { this.renderNow() }

    @JvmRecord
    data class PreparedSave(val context: Context?, val owner: Any?, val plan: GridSavePlan?) {
        override fun toString(): String = "PreparedSave[context=$context, owner=$owner, plan=$plan]"
    }

    @Throws(ReflectiveOperationException::class)
    fun prepareSave(): DiyGridBridge.PreparedSave? {
        val root = workspace.get()
        check(
            !(!DiyGridBridge.onMain() ||
                !ready ||
                !enabled ||
                failed ||
                editing ||
                root == null ||
                !root.isAttachedToWindow()),
        ) {
            "Grid not ready"
        }
        collect(root)
        val owners =
            Collections.newSetFromMap<DiyGridBridge.State?>(
                IdentityHashMap<DiyGridBridge.State?, Boolean?>(),
            )
        for ((layout, state) in layouts.snapshotPairs()) {
            if (layout == null || state == null || !layout.isAttachedToWindow || !state.valid()) continue
            check(number(layout, "getSelectedItemsCount") == 0) { "Editor selection active" }
            owners.add(state)
        }
        check(owners.size == 1) { "Ambiguous home model" }
        val state = checkNotNull(owners.iterator().next()) { "Home grid owner unavailable" }
        state.capture()
        check(state.valid()) { "Home grid geometry is not ready" }
        state.dirty = true
        state.plan()
        val vm = state.vm.get()
        checkNotNull(vm) { "Home model unavailable" }
        val info =
            DexSymbols.findClass(
                "com.honeyspace.ui.honeypots.freegrid.domain.model.FreeEditInfo",
                false,
                vm.javaClass.getClassLoader(),
            )
        info.getDeclaredConstructor(
            Int::class.javaPrimitiveType,
            Int::class.javaObjectType,
            Int::class.javaObjectType,
            Int::class.javaObjectType,
            Int::class.javaObjectType,
            Int::class.javaObjectType,
            Float::class.javaObjectType,
            Float::class.javaObjectType,
            Int::class.javaObjectType,
            Boolean::class.javaPrimitiveType,
        )
        vm.javaClass.compatibleDeclaredMethod(
            "updateFreeGridProperty",
            MutableList::class.java,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        val entries = ArrayList<GridSavePlan.Entry?>()
        for (reference in state.models.values) {
            val model = reference!!.get()
            check(
                !(model == null || !eligible(model) || JavaBoolean.TRUE == call(model, "getLand")),
            ) {
                "Incomplete model snapshot"
            }
            val id = number(model, "getId")
            checkNotNull(state.positions[id]) { "Page cannot fit normal grid" }
            // 空きセルがすべて拒否されたアイコンは、明示保存でも表示と同じく元の位置を保つ。
            val slot = state.position(model)
            val oldX = number(model, "getPortX")
            val oldY = number(model, "getPortY")
            val original = call(model, "getToFreeEditInfo")
            check(JavaBoolean.TRUE != call(original!!, "getDelete")) {
                "Hidden item cannot be saved"
            }
            entries.add(
                GridSavePlan.Entry(
                    id,
                    number(model, "getPageId"),
                    oldX,
                    oldY,
                    slot?.x ?: oldX,
                    slot?.y ?: oldY,
                    (state.grid.toString() +
                        ":" +
                        state.cell +
                        ":" +
                        state.source(model) +
                        ":" +
                        call(model, "getScale") +
                        ":" +
                        call(model, "getAngle")),
                ),
            )
        }
        return DiyGridBridge.PreparedSave(root.getContext(), vm, GridSavePlan(entries))
    }

    @Throws(ReflectiveOperationException::class)
    fun applySave(prepared: DiyGridBridge.PreparedSave, rollback: Boolean) {
        check(DiyGridBridge.onMain()) { "Main thread only" }
        val owner = prepared.owner
        val info =
            DexSymbols.findClass(
                "com.honeyspace.ui.honeypots.freegrid.domain.model.FreeEditInfo",
                false,
                owner!!.javaClass.getClassLoader(),
            )
        val constructor =
            info.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                Float::class.javaObjectType,
                Float::class.javaObjectType,
                Int::class.javaObjectType,
                Boolean::class.javaPrimitiveType,
            )
        val updates = ArrayList<Any?>()
        for (entry in prepared.plan!!.entries!!) if (entry!!.changed())
            updates.add(
                constructor.newInstance(
                    entry.id,
                    null,
                    if (rollback) entry.oldX else entry.x,
                    if (rollback) entry.oldY else entry.y,
                    null,
                    null,
                    null,
                    null,
                    null,
                    false,
                ),
            )
        // 渡すのは座標だけで、履歴と永続化は標準処理に任せる。
        call(
            owner!!,
            "updateFreeGridProperty",
            arrayOf<Class<*>?>(
                MutableList::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            ),
            updates,
            false,
            true,
        )
        for (state in states.snapshotValues()) {
            if (state != null && state.vm.get() === owner) state.dirty = true
        }
        queueRender()
    }

    fun setChanged(listener: Runnable) {
        changed = listener
    }

    fun diagnostic(): String {
        return diagnostic
    }

    internal fun widgetPlacementChanged() {
        for (state in states.snapshotValues()) state?.dirty = true
        if (enabled && ready && !failed) queueRender()
    }

    internal fun idleForHotReload() = !starting && !editing && !rendering && projectionDepth == 0

    internal fun closeForReload() {
        enabled = false
        main.removeCallbacksAndMessages(null)
        restoreNativeViews()
        for (layout in layouts.snapshotKeys().filterNotNull()) layout.removeOnLayoutChangeListener(pageLayoutChanges)
        layouts.clear()
        states.clear()
    }

    fun setEnabled(on: Boolean) {
        if (failed || enabled == on) return
        enabled = on
        moveRemainders.clear()
        if (on) {
            ensureReady()
            if (ready) queueRender()
        } else {
            report("off")
            queueRender()
        }
    }

    fun observe(view: ViewGroup) {
        val replaced: Boolean = workspace.get() !== view
        if (replaced) workspace = WeakReference(view)
        if (!ready) {
            if (enabled) ensureReady()
            return
        }
        try {
            val page = number(view, "getCurrentPage")
            val geometryChanged = observedGeometry.update(view)
            if (!replaced && !geometryChanged && page == observedPage) return
            observedPage = page
            collect(view)
            queueRender()
        } catch (error: Throwable) {
            disable(error)
        }
    }

    private fun ensureReady() {
        val view = workspace.get()
        if (starting || ready || failed || view == null) return
        starting = true
        report("loading")
        val host = view.getContext()
        val loader = view.javaClass.getClassLoader()
        // ホーム起動とタッチ処理を止めないよう、DEX の検証と最適化解除は別スレッドで行う。
        Thread(
                Runnable {
                    try {
                        val apk =
                            host
                                .getPackageManager()
                                .getApplicationInfo("com.samsung.android.app.homestar", 0)
                                .sourceDir
                        val layout =
                            DexSymbols.findClass(
                                "com.honeyspace.ui.honeypots.freegrid.presentation.FreeGridCellLayout",
                                false,
                                loader,
                            )
                        val model =
                            DexSymbols.findClass(
                                "com.honeyspace.ui.honeypots.freegrid.domain.model.FreeGridItem",
                                false,
                                loader,
                            )
                        val vm =
                            DexSymbols.findClass(
                                "com.honeyspace.ui.honeypots.freegrid.viewmodel.FreeGridViewModel",
                                false,
                                loader,
                            )
                        val params =
                            DexSymbols.findClass(
                                layout.compatibleName() + "\$FreeGridLayoutParams",
                                false,
                                loader,
                            )
                        val searchable =
                            DexSymbols.findClass(
                                "com.honeyspace.sdk.transition.SearchableView",
                                false,
                                loader,
                            )
                        val viewItemId = searchable.compatibleDeclaredMethod("getItemId")
                        if (viewItemId.getReturnType() != Int::class.javaPrimitiveType)
                            throw UnsupportedOperationException("DIY view identity changed")
                        if (
                            !ViewGroup::class.java.isAssignableFrom(layout) ||
                                !LayoutParams::class.java.isAssignableFrom(params)
                        )
                            throw UnsupportedOperationException("DIY layout types changed")
                        val create = layout.compatibleDeclaredMethod("createLayoutParams", model)
                        val items = vm.compatibleDeclaredMethod("getItems")
                        val geometry = vm.compatibleDeclaredMethod("getItemPositionData")
                        geometry.setAccessible(true)
                        if (
                            geometry
                                .getReturnType()
                                .compatibleDeclaredMethod("isLand")
                                .getReturnType() != Boolean::class.javaPrimitiveType
                        )
                            throw UnsupportedOperationException("DIY geometry orientation changed")
                        params.compatibleDeclaredMethod(
                            "setup",
                            Point::class.java,
                            Float::class.javaPrimitiveType,
                        )
                        model.compatibleDeclaredMethod("getPortX")
                        model.compatibleDeclaredMethod("getPortY")
                        for (name in
                            arrayOf<String>("App", "Folder", "Shortcut", "DeepShortcut")) iconTypes
                            .add(
                                DexSymbols.findClass(
                                    model.compatibleName() + "$" + name,
                                    false,
                                    loader,
                                ),
                            )
                        val sticker =
                            DexSymbols.findClass(
                                "com.honeyspace.ui.honeypots.sticker.StickerView",
                                false,
                                loader,
                            )
                        val frame =
                            DexSymbols.findClass(
                                "com.honeyspace.ui.honeypots.sticker.FrameControlStickerView",
                                false,
                                loader,
                            )
                        // 編集フックを登録する前にすべての編集契約を検証する。
                        val prepare = layout.compatibleDeclaredMethod("prepareSyncPosition", frame)
                        val sync = layout.compatibleDeclaredMethod("syncPosition", frame)
                        val translate =
                            layout.compatibleDeclaredMethod(
                                "translateTarget",
                                sticker,
                                Float::class.javaPrimitiveType,
                                Float::class.javaPrimitiveType,
                                Boolean::class.javaPrimitiveType,
                            )
                        val drop =
                            vm.compatibleDeclaredMethod(
                                "updateToDropPoint",
                                model,
                                Point::class.java,
                                Int::class.javaPrimitiveType,
                                Point::class.java,
                            )
                        layout.compatibleDeclaredMethod("fitTargetView", sticker)
                        frame.compatibleDeclaredMethod("getTargetPosition")
                        val targetDiff = frame.compatibleDeclaredField("targetPositionDiff")
                        if (targetDiff.getType() != PointF::class.java)
                            throw UnsupportedOperationException("DIY edit pointer contract changed")
                        targetDiff.setAccessible(true)
                        DexEvidence.deoptimizeDiyPositions(apk, loader)
                        if (Build.VERSION.SDK_INT >= 37) installHomeGeometryReads(vm, geometry)
                        layoutType = layout
                        modelType = model
                        hooks.add(
                            ModernHook.hookMethod(
                                prepare,
                                object : ModernHook.Callback() {
                                    override fun beforeHookedMethod(p: ModernHook.Param) {
                                        if (DiyGridBridge.onMain()) {
                                            moveRemainders.remove(p.args[0])
                                            editLogCount = 0
                                        }
                                    }
                                },
                            ),
                        )
                        for (edit in arrayOf<Method?>(sync, translate)) {
                            val isSync: Boolean = edit === sync
                            hooks.add(
                                ModernHook.hookMethod(
                                    edit!!,
                                    object : ModernHook.Callback() {
                                        override fun beforeHookedMethod(p: ModernHook.Param) {
                                            if (
                                                !ready ||
                                                    !enabled ||
                                                    failed ||
                                                    editing ||
                                                    !DiyGridBridge.onMain()
                                            )
                                                return
                                            try {
                                                val owner = p.thisObject as ViewGroup
                                                register(owner)
                                                val state = layouts.get(owner)
                                                if (state == null || !state.valid()) return
                                                val control: Any? = p.args[0]
                                                val ref =
                                                    state.models.get(number(control!!, "getId"))
                                                val item: Any? =
                                                    if (ref == null) null else ref.get()
                                                if (item == null || !eligible(item)) return
                                                val target = call(control, "getTargetView") as? View ?: return
                                                if (target.parent !== owner) return
                                                val lp = target.layoutParams
                                                val rest =
                                                    moveRemainders.getOrDefault(control, PointF())
                                                val requested: PointF?
                                                if (isSync) {
                                                    // 標準の getTargetPosition は整数に切り捨てるため、浮動小数点の入力から移動量を求めて微小な動きを残す。
                                                    val diff: PointF? =
                                                        targetDiff.get(control) as PointF?
                                                    val handle: View? =
                                                        call(control!!, "getControlView") as View?
                                                    requested =
                                                        PointF(
                                                            handle!!.getTranslationX() - diff!!.x,
                                                            handle!!.getTranslationY() - diff!!.y,
                                                        )
                                                } else
                                                    requested =
                                                        PointF(
                                                            number(lp, "getCellX") +
                                                                p.args[1] as Float,
                                                            number(lp, "getCellY") +
                                                                p.args[2] as Float,
                                                        )
                                                val intended =
                                                    PointF(
                                                        requested.x + rest!!.x,
                                                        requested.y + rest!!.y,
                                                    )
                                                val raw =
                                                    Point(
                                                        Math.round(intended.x),
                                                        Math.round(intended.y),
                                                    )
                                                val snapped = state.snap(
                                                    item, number(item, "getPageId"), raw,
                                                    widgetPlacementGuard?.takeIf { it.checksGridProjection() }?.let { guard ->
                                                        { _, slot -> guard.permitsIconAt(owner, target, Point(slot.x, slot.y)) }
                                                    },
                                                )
                                                if (snapped == null) return
                                                if (editLogCount++ < 4)
                                                    HookEntry.log(
                                                        ("DIY_GRID_EDIT " +
                                                            (if (isSync) "sync" else "translate") +
                                                            " type=" +
                                                            item.javaClass.getSimpleName() +
                                                            " requested=" +
                                                            requested +
                                                            " remainder=" +
                                                            rest +
                                                            " snapped=" +
                                                            snapped),
                                                    )
                                                editing = true
                                                try {
                                                    call(
                                                        lp,
                                                        "setup",
                                                        arrayOf<Class<*>?>(
                                                            Point::class.java,
                                                            Float::class.javaPrimitiveType,
                                                        ),
                                                        snapped,
                                                        call(lp, "getScale"),
                                                    )
                                                    target.requestLayout()
                                                    // 編集枠はアイコンに合わせ、セル未満の移動量を次のイベントに引き継ぐ。
                                                    if (isSync || JavaBoolean.TRUE == p.args[3])
                                                        call(
                                                            owner,
                                                            "fitTargetView",
                                                            arrayOf<Class<*>?>(sticker),
                                                            control,
                                                        )
                                                    moveRemainders.put(
                                                        control,
                                                        PointF(
                                                            intended.x - snapped.x,
                                                            intended.y - snapped.y,
                                                        ),
                                                    )
                                                    p.setResult(null)
                                                } finally {
                                                    editing = false
                                                }
                                            } catch (error: Throwable) {
                                                disable(error)
                                            }
                                        }
                                    },
                                ),
                            )
                        }
                        hooks.add(
                            ModernHook.hookMethod(
                                drop,
                                object : ModernHook.Callback() {
                                    override fun beforeHookedMethod(p: ModernHook.Param) {
                                        if (
                                            !ready ||
                                                !enabled ||
                                                failed ||
                                                !DiyGridBridge.onMain() ||
                                                !eligible(p.args[0]!!)
                                        )
                                            return
                                        try {
                                            val desired: Point? = p.args[1] as Point?
                                            if (desired!!.x == -1 || desired!!.y == -1)
                                                return // 標準処理の番兵値。

                                            val state = states.get(p.thisObject)
                                            if (state == null || !state.valid()) return
                                            val snapped = state.snap(
                                                p.args[0]!!, p.args[2] as Int, desired,
                                                widgetPlacementGuard?.takeIf { it.checksGridProjection() }?.let { guard ->
                                                    { _, slot -> guard.permitsSnappedDrop(p.thisObject, Point(slot.x, slot.y)) }
                                                },
                                            )
                                            if (snapped != null) p.args[1] = snapped
                                        } catch (error: Throwable) {
                                            disable(error)
                                        }
                                    }

                                    override fun afterHookedMethod(p: ModernHook.Param) {
                                        if (!ready || failed || !DiyGridBridge.onMain()) return
                                        val state = states.get(p.thisObject)
                                        if (state != null) state.dirty = true
                                        queueRender()
                                    }
                                },
                            ),
                        )
                        hooks.add(
                            ModernHook.hookMethod(
                                layout.compatibleDeclaredMethod(
                                    "createLayoutParams",
                                    View::class.java,
                                    Int::class.javaPrimitiveType,
                                    Int::class.javaPrimitiveType,
                                    Int::class.javaPrimitiveType,
                                    Int::class.javaPrimitiveType,
                                    Float::class.javaPrimitiveType,
                                    Boolean::class.javaPrimitiveType,
                                ),
                                object : ModernHook.Callback() {
                                    override fun afterHookedMethod(p: ModernHook.Param) {
                                        if (
                                            !ready ||
                                                !enabled ||
                                                failed ||
                                                !DiyGridBridge.onMain() ||
                                                p.hasThrowable()
                                        )
                                            return
                                        try {
                                            register(p.thisObject as ViewGroup)
                                            val state = layouts.get(p.thisObject)
                                            val view: View? = p.args[0] as View?
                                            if (
                                                state == null ||
                                                    !searchable.isInstance(view) ||
                                                    !state.valid()
                                            )
                                                return
                                            val ref =
                                                state.models.get(viewItemId.invoke(view) as Int?)
                                            val item: Any? = if (ref == null) null else ref.get()
                                            val slot: GridSnapPlan.Slot? =
                                                if (item == null) null else state.position(item)
                                            if (slot != null)
                                                call(
                                                    p.getResult()!!,
                                                    "setup",
                                                    arrayOf<Class<*>?>(
                                                        Point::class.java,
                                                        Float::class.javaPrimitiveType,
                                                    ),
                                                    Point(slot.x, slot.y),
                                                    p.args[5],
                                                )
                                        } catch (error: Throwable) {
                                            disable(error)
                                        }
                                    }
                                },
                            ),
                        )
                        // 座標フックより先に監視を開始する。準備が完了するまで各取得処理は標準値を返す。
                        hooks.add(
                            ModernHook.hookMethod(
                                create,
                                object : ModernHook.Callback() {
                                    override fun beforeHookedMethod(p: ModernHook.Param) {
                                        if (!ready || failed || !DiyGridBridge.onMain()) return
                                        try {
                                            register(p.thisObject as ViewGroup)
                                            enterProjection(p)
                                        } catch (error: Throwable) {
                                            disable(error)
                                        }
                                    }

                                    override fun afterHookedMethod(p: ModernHook.Param) {
                                        leaveProjection(p)
                                    }
                                },
                            ),
                        )
                        // 座標の補正は検証済みの表示処理に限定し、保存、移行、向きの補正、直列化では元の座標を保つ。
                        hooks.add(
                            ModernHook.hookMethod(
                                layout.compatibleDeclaredMethod(
                                    "updateViewWithoutReattach",
                                    View::class.java,
                                    model,
                                ),
                                object : ModernHook.Callback() {
                                    override fun beforeHookedMethod(p: ModernHook.Param) {
                                        enterProjection(p)
                                    }

                                    override fun afterHookedMethod(p: ModernHook.Param) {
                                        leaveProjection(p)
                                    }
                                },
                            ),
                        )
                        hooks.add(
                            ModernHook.hookMethod(
                                vm.compatibleDeclaredMethod(
                                    "includePoint",
                                    model,
                                    Point::class.java,
                                ),
                                object : ModernHook.Callback() {
                                    override fun beforeHookedMethod(p: ModernHook.Param) {
                                        enterProjection(p)
                                    }

                                    override fun afterHookedMethod(p: ModernHook.Param) {
                                        leaveProjection(p)
                                    }
                                },
                            ),
                        )
                        hooks.add(
                            ModernHook.hookMethod(
                                items,
                                object : ModernHook.Callback() {
                                    override fun afterHookedMethod(p: ModernHook.Param) {
                                        if (
                                            !ready ||
                                                failed ||
                                                gathering ||
                                                p.hasThrowable() ||
                                                !DiyGridBridge.onMain()
                                        )
                                            return
                                        val state = states.get(p.thisObject)
                                        run {
                                            val patternPrefix0 = state != null
                                            val list =
                                                if (patternPrefix0) p.getResult() as? Iterable<*>
                                                else null
                                            if (patternPrefix0 && list != null)
                                                try {
                                                    state.bind(list)
                                                    if (state.dirty) queueRender()
                                                } catch (error: Throwable) {
                                                    disable(error)
                                                }
                                        }
                                    }
                                },
                            ),
                        )
                        for (coordinate in arrayOf<String>("getX", "getY")) {
                            val getter = model.compatibleDeclaredMethod(coordinate)
                            if (getter.getReturnType() != Int::class.javaPrimitiveType)
                                throw UnsupportedOperationException("DIY coordinates changed")
                            hooks.add(
                                ModernHook.hookMethod(
                                    getter,
                                    object : ModernHook.Callback() {
                                        override fun afterHookedMethod(p: ModernHook.Param) {
                                            val item = p.thisObject ?: return
                                            if (
                                                !ready ||
                                                    !enabled ||
                                                    failed ||
                                                    p.hasThrowable() ||
                                                    !DiyGridBridge.onMain() ||
                                                    projectionDepth == 0 ||
                                                    !eligible(item)
                                            )
                                                return
                                            try {
                                                for (state in states.snapshotValues()) {
                                                    if (state == null) continue
                                                    val current = state.models[number(item, "getId")]?.get()
                                                    if (current !== item || !state.valid()) continue
                                                    val slot = state.position(item)
                                                    if (slot != null)
                                                        p.setResult(
                                                            if (coordinate == "getX") slot.x
                                                            else slot.y,
                                                        )
                                                    return
                                                }
                                            } catch (error: Throwable) {
                                                disable(error)
                                            }
                                        }
                                    },
                                ),
                            )
                        }
                        main.post(
                            Runnable {
                                if (failed) return@Runnable
                                ready = true
                                starting = false
                                val current = workspace.get()
                                if (current != null) collect(current)
                                queueRender()
                            },
                        )
                    } catch (error: Throwable) {
                        main.post { starting = false; disable(error) }
                    }
                },
                "OneUiDiyGridEvidence",
            )
            .start()
    }

    private fun enterProjection(p: ModernHook.Param) {
        if (!enabled || !ready || failed || !DiyGridBridge.onMain()) return
        projectionDepth++
        p.setObjectExtra("diy-grid-ui", true)
    }

    private fun leaveProjection(p: ModernHook.Param) {
        if (JavaBoolean.TRUE == p.getObjectExtra("diy-grid-ui")) projectionDepth--
    }

    private fun eligible(model: Any): Boolean {
        return iconTypes.contains(model.javaClass)
    }

    private fun collect(root: ViewGroup) {
        try {
            if (layoutType!!.isInstance(root)) register(root)
            for (i in 0 until root.getChildCount()) run {
                val group = root.getChildAt(i) as? ViewGroup
                if (group != null) collect(group)
            }
        } catch (error: Throwable) {
            disable(error)
        }
    }

    @Throws(ReflectiveOperationException::class)
    private fun register(layout: ViewGroup) {
        val existing = layouts.get(layout)
        if (existing != null) {
            existing.noteViewport(layout)
            return
        }
        val vm = call(layout, "getViewModel")
        var state = states.get(vm)
        if (state == null) {
            state = State(vm, layout)
            states.put(vm, state)
        }
        layouts.put(layout, state)
        layout.addOnLayoutChangeListener(pageLayoutChanges)
        state!!.noteViewport(layout)
        state!!.capture()
        queueRender()
    }

    private fun queueRender() {
        if (rendering && !failed) return
        main.removeCallbacks(render)
        main.post(render)
    }

    private fun renderNow() {
        if (!ready || rendering) return
        if (failed) {
            restoreNativeViews()
            return
        }
        rendering = true
        try {
            var count: Int = 0
            var invalidGeometry: Int = 0
            val captured =
                Collections.newSetFromMap<DiyGridBridge.State?>(
                    IdentityHashMap<DiyGridBridge.State?, Boolean?>(),
                )
            val attached = layouts.snapshotPairs()
            for ((layout, state) in attached) {
                if (layout == null || state == null || !layout.isAttachedToWindow) continue
                if (captured.add(state)) state.capture()
                widgetPlacementGuard?.let { state.updateWidgetSignature(layout, it) }
            }
            for ((layout, state) in attached) {
                if (layout == null || state == null || !layout.isAttachedToWindow) continue
                if (enabled && !state.geometryFitsViewport()) {
                    if (layout.width > 0 && layout.height > 0) {
                        invalidGeometry++
                        state.reportGeometryMismatch()
                    }
                } else state.lastRejectedGeometry = ""
                val use: Boolean = enabled && !failed && state.valid()
                if (use) state.plan()
                for ((id, reference) in ArrayList(state.models.entries)) {
                    val model = reference?.get() ?: continue
                    if (!eligible(model)) continue
                    val child = childById.method(layout).invoke(layout, id)
                    if (child !is View || child.getParent() !== layout) continue
                    val slot: GridSnapPlan.Slot? = if (use) state.position(model, layout, child) else null
                    val point: Point? =
                        if (slot == null) Point(number(model, "getX"), number(model, "getY"))
                        else Point(slot.x, slot.y)
                    // 表示位置と編集座標が一致するよう、標準のレイアウトパラメーターを更新する。
                    val params = child.layoutParams
                    setup.method(params).invoke(params, point, call(model, "getScale"))
                    child.requestLayout()
                    if (slot != null) count++
                }
            }
            if (!failed) {
                val next: String?
                if (!enabled) next = "off"
                else if (count > 0) next = "active icons=" + count
                else if (invalidGeometry > 0) next = "waiting: native grid geometry mismatch"
                else next = "waiting"
                report(next)
            }
        } catch (error: Throwable) {
            disable(error)
        } finally {
            rendering = false
        }
    }

    /** ホームのコンテキストは読み取り専用の再試行時だけ指定し、ホストの呼び出しは変えない。 */
    private fun installHomeGeometryReads(vm: Class<*>, geometry: Method) {
        val staged = ArrayList<ModernHook.Handle>()
        try {
            val sizeMethod = vm.compatibleDeclaredMethod("getCellLayoutSizeBasedOnWorkspace")
            val positionMethod =
                vm.compatibleDeclaredMethod("getCellLayoutPositionBasedOnWorkspace")
            check(
                sizeMethod.returnType == Size::class.java &&
                    positionMethod.returnType == Point::class.java,
            )
            for (method in listOf(sizeMethod, positionMethod)) {
                staged.add(
                    ModernHook.hookMethod(
                        method,
                        object : ModernHook.Callback() {
                            override fun beforeHookedMethod(p: ModernHook.Param) {
                                if (
                                    !onMain() ||
                                        geometryReadOwner == null ||
                                        p.thisObject !== geometryReadOwner
                                )
                                    return
                                val owner = requireNotNull(p.thisObject)
                                val info = call(owner, "getCellLayoutInfo")
                                val homeContext = call(owner, "getUiStateContext") as Context
                                val homeGrid = call(owner, "getWorkspaceUIGrid") as Point
                                val size = method == sizeMethod
                                val result =
                                    if (size)
                                        call(
                                            requireNotNull(info),
                                            "getSize",
                                            arrayOf(
                                                Context::class.java,
                                                Point::class.java,
                                                Boolean::class.javaPrimitiveType,
                                                Boolean::class.javaPrimitiveType,
                                            ),
                                            homeContext,
                                            homeGrid,
                                            true,
                                            false,
                                        )
                                    else
                                        call(
                                            requireNotNull(info),
                                            "getPosition",
                                            arrayOf(
                                                Context::class.java,
                                                Point::class.java,
                                                Boolean::class.javaPrimitiveType,
                                                Boolean::class.javaPrimitiveType,
                                                Boolean::class.javaPrimitiveType,
                                            ),
                                            homeContext,
                                            homeGrid,
                                            true,
                                            false,
                                            false,
                                        )
                                if (
                                    result is Size && result.width > 0 && result.height > 0 ||
                                        result is Point
                                )
                                    p.setResult(result)
                            }
                        },
                    ),
                )
            }
            check(ModernHook.deoptimize(geometry)) {
                "Native geometry caller cannot be deoptimized"
            }
            // 古い Home Up で中間メソッドが見つからなくても、従来の再取得経路は有効にする。
            runCatching {
                ModernHook.deoptimize(vm.compatibleDeclaredMethod("getItemSizeBasedOnWorkspace"))
            }
            hooks.addAll(staged)
            homeGeometryReadsReady = true
            HookEntry.log("DIY_GRID_HOME_GEOMETRY_READY")
        } catch (error: ReflectiveOperationException) {
            staged.forEach { it.unhook() }
            HookEntry.log("DIY_GRID_HOME_GEOMETRY_UNAVAILABLE " + error.javaClass.simpleName)
        } catch (error: IllegalStateException) {
            staged.forEach { it.unhook() }
            HookEntry.log("DIY_GRID_HOME_GEOMETRY_UNAVAILABLE " + error.javaClass.simpleName)
        }
    }

    private inner class State(owner: Any?, layout: ViewGroup) {
        private val preview = owner?.javaClass?.compatibleDeclaredField("isPreview")?.apply { isAccessible = true }
        @JvmField val vm: WeakReference<Any?>
        @JvmField val context: WeakReference<Context?>
        @JvmField var viewport: WeakReference<ViewGroup?> = WeakReference<ViewGroup?>(null)
        @JvmField
        val models: MutableMap<Int?, WeakReference<Any?>?> =
            LinkedHashMap<Int?, WeakReference<Any?>?>()
        @JvmField
        val pages: MutableMap<Int?, MutableMap<Int?, GridSnapPlan.Slot?>?> =
            HashMap<Int?, MutableMap<Int?, GridSnapPlan.Slot?>?>()
        @JvmField
        var positions: MutableMap<Int?, GridSnapPlan.Slot?> = HashMap<Int?, GridSnapPlan.Slot?>()
        @JvmField
        var sources: MutableMap<Int?, GridSnapPlan.Item?> = HashMap<Int?, GridSnapPlan.Item?>()
        @JvmField var sourcePages: MutableMap<Int?, Int?> = HashMap<Int?, Int?>()
        @JvmField var geometry: Any? = null
        @JvmField var dimensions: DiyGridGeometry? = null
        @JvmField var lastRejectedGeometry: String = ""
        private var cellWidthDelta = 0
        private var cellHeightDelta = 0
        private var lastFittedGeometry = ""
        private val pageWidgetSignatures = HashMap<Int, String>()
        private var recoverySource: Any? = null
        private var recoveredGeometry: Any? = null
        private var recoveryWidth = 0
        private var recoveryHeight = 0
        @JvmField var grid: Point? = null
        @JvmField var cell: Point? = null
        @JvmField var offset: Point? = null
        @JvmField var dirty: Boolean = true

        init {
            vm = WeakReference<Any?>(owner)
            context = WeakReference<Context?>(layout.getContext())
            noteViewport(layout)
        }

        fun noteViewport(layout: ViewGroup?) {
            val current = viewport.get()
            if (
                current == null ||
                    !current.isAttachedToWindow() ||
                    current.getWidth() <= 0 ||
                    current.getHeight() <= 0
            )
                viewport = WeakReference<ViewGroup?>(layout)
        }

        private fun activeViewport(): ViewGroup? {
            var current = viewport.get()
            if (
                current == null ||
                    !current.isAttachedToWindow() ||
                    current.getWidth() <= 0 ||
                    current.getHeight() <= 0
            ) {
                // 以前のページが切り離された場合は、同じモデルで表示中のページだけを再利用する。
                current = null
                for ((layout, state) in layouts.snapshotPairs()) {
                    if (layout == null || state !== this || !layout.isAttachedToWindow) continue
                    if (layout.width <= 0 || layout.height <= 0) continue
                    current = layout
                    viewport = WeakReference<ViewGroup?>(layout)
                    break
                }
            }
            return current
        }

        fun geometryFitsViewport(): Boolean {
            val current = activeViewport() ?: return false
            return geometry != null && dimensions?.fits(current.width, current.height) == true
        }

        fun reportGeometryMismatch() {
            val current = viewport.get()
            if (dimensions == null || current == null) return
            val signature: String =
                dimensions.toString() +
                    " viewport=" +
                    current.getWidth() +
                    "x" +
                    current.getHeight()
            if (signature == lastRejectedGeometry) return
            lastRejectedGeometry = signature
            HookEntry.log("DIY_GRID_GEOMETRY_REJECTED " + signature)
        }

        @Throws(ReflectiveOperationException::class)
        fun valid(): Boolean {
            val ctx = context.get()
            val owner = vm.get()
            if (
                ctx == null ||
                    owner == null ||
                    ctx.getDisplay() == null ||
                    ctx.getDisplay().getDisplayId() != 0 ||
                    ctx.getResources().getConfiguration().orientation !=
                        Configuration.ORIENTATION_PORTRAIT ||
                    (ctx.getResources().getConfiguration().getLayoutDirection() !=
                        View.LAYOUT_DIRECTION_LTR)
            )
                return false
            return preview?.getBoolean(owner) == false && geometryFitsViewport()
        }

        @Throws(ReflectiveOperationException::class)
        fun capture() {
            val owner = vm.get()
            if (owner == null) return
            gathering = true
            try {
                val raw = call(owner, "getItems")
                if (raw is Iterable<*>) bind(raw)
                val nextGrid = call(owner, "getWorkspaceUIGrid") as? Point
                fun readDimensions(value: Any?): DiyGridGeometry? {
                    if (value == null || nextGrid == null) return null
                    val size = call(value, "getItemSizeBasedOnDefaultGrid") as? Point ?: return null
                    val origin = call(value, "getPositionDiff") as? Point ?: return null
                    return DiyGridGeometry(
                        nextGrid.x, nextGrid.y, size.x, size.y, origin.x, origin.y,
                        call(value, "isLand") as Boolean,
                    )
                }

                val page = activeViewport()
                var nextGeometry = call(owner, "getItemPositionData")
                var nextDimensions = readDimensions(nextGeometry)
                var fitted = page?.let { nextDimensions?.fitViewport(it.width, it.height) }
                if (
                    enabled &&
                        Build.VERSION.SDK_INT >= 37 &&
                        homeGeometryReadsReady &&
                        page != null &&
                        (fitted == null || fitted.adjusted) &&
                        context.get()?.resources?.configuration?.orientation ==
                            Configuration.ORIENTATION_PORTRAIT
                ) {
                    // 標準データと表示領域が同じ場合だけ、成功した再取得結果を再利用する。
                    val recovered =
                        if (nextGeometry == recoverySource &&
                            recoveryWidth == page.width && recoveryHeight == page.height
                        ) recoveredGeometry
                        else runCatching {
                            try {
                                geometryReadOwner = owner
                                call(owner, "getItemPositionData")
                            } finally {
                                geometryReadOwner = null
                            }
                        }.getOrNull()
                    val recoveredDimensions = readDimensions(recovered)
                    val recoveredFit = recoveredDimensions?.fitViewport(page.width, page.height)
                    if (recoveredFit != null && (!recoveredFit.adjusted || fitted == null)) {
                        recoverySource = nextGeometry
                        recoveredGeometry = recovered
                        recoveryWidth = page.width
                        recoveryHeight = page.height
                        nextGeometry = recovered
                        nextDimensions = recoveredDimensions
                        fitted = recoveredFit
                        if (!recoveryReported) {
                            recoveryReported = true
                            HookEntry.log(
                                "DIY_GRID_HOME_GEOMETRY_RECOVERED viewport=${page.width}x${page.height}",
                            )
                        }
                    }
                }

                val resolved = fitted?.geometry ?: nextDimensions
                val widthDelta = fitted?.cellWidthDelta ?: 0
                val heightDelta = fitted?.cellHeightDelta ?: 0
                if (resolved != dimensions || widthDelta != cellWidthDelta || heightDelta != cellHeightDelta)
                    dirty = true
                grid = nextGrid?.let { Point(it) }
                cell = resolved?.let { Point(it.cellWidth, it.cellHeight) }
                offset = resolved?.let { Point(it.offsetX, it.offsetY) }
                geometry = if (page != null && fitted == null) null else nextGeometry
                dimensions = resolved
                cellWidthDelta = widthDelta
                cellHeightDelta = heightDelta
                if (fitted?.adjusted == true && page != null) {
                    val signature = "native=$nextDimensions fitted=$resolved viewport=${page.width}x${page.height}"
                    if (lastFittedGeometry != signature) {
                        lastFittedGeometry = signature
                        HookEntry.log("DIY_GRID_VIEWPORT_FITTED $signature")
                    }
                } else lastFittedGeometry = ""
            } finally {
                gathering = false
            }
        }

        @Throws(ReflectiveOperationException::class)
        fun bind(list: Iterable<*>) {
            val live = HashSet<Int?>()
            for (model in list) if (modelType!!.isInstance(model) && eligible(model!!)) {
                val id = number(model!!, "getId")
                live.add(id)
                val old = models.put(id, WeakReference<Any?>(model))
                if (old == null || old.get() !== model) dirty = true
            }
            if (models.keys.removeIf { id: Int? -> !live.contains(id) }) dirty = true
        }

        @Throws(ReflectiveOperationException::class)
        fun source(model: Any): GridSnapPlan.Item? {
            val spanX = number(model, "getSpanX")
            val spanY = number(model, "getSpanY")
            val data = requireNotNull(geometry)
            val inner = padding.method(data).invoke(data, Point(spanX, spanY)) as Point
            val adjustedInnerX = (inner.x - (spanX * cellWidthDelta) / 2).coerceAtLeast(0)
            val adjustedInnerY = (inner.y - (spanY * cellHeightDelta) / 2).coerceAtLeast(0)
            return GridSnapPlan.Item(
                number(model, "getId"),
                number(model, "getPortX"),
                number(model, "getPortY"),
                spanX,
                spanY,
                offset!!.x + adjustedInnerX,
                offset!!.y + adjustedInnerY,
            )
        }

        // ページ識別子を取得できない旧版では、ウィジェットを考慮する前の配置計算を使う。
        private fun layoutPageId(layout: ViewGroup): Int? =
            runCatching { number(layout, "getPageId") }.getOrNull()

        private fun attachedPage(pageId: Int): ViewGroup? =
            layouts.snapshotPairs().firstOrNull { (page, owner) ->
                owner === this && page?.isAttachedToWindow == true && layoutPageId(page) == pageId
            }?.first

        fun updateWidgetSignature(layout: ViewGroup, guard: DiyWidgetPlacementGuard): Boolean {
            val pageId = layoutPageId(layout) ?: return false
            val signature = guard.pageLayoutSignature(layout)
            if (pageWidgetSignatures[pageId] == signature) return false
            pageWidgetSignatures[pageId] = signature
            dirty = true
            return true
        }

        private fun projectionFilter(pageId: Int): ((GridSnapPlan.Item, GridSnapPlan.Slot) -> Boolean)? {
            val guard = widgetPlacementGuard?.takeIf { it.checksGridProjection() } ?: return null
            val page = attachedPage(pageId) ?: run {
                // 切り離し中に計画を作り直したページは、再表示時に必ず再検査する。
                pageWidgetSignatures.remove(pageId)
                return null
            }
            // 未配置の子も含め、同じページの候補探索中に識別子を何度も引き直さない。
            val children = HashMap<Int, View?>()
            return { item, slot ->
                if (!children.containsKey(item.id)) {
                    children[item.id] = childById.method(page).invoke(page, item.id) as? View
                }
                val child = children[item.id]
                child == null || guard.permitsGridProjection(
                    page, child, item.id, Point(item.x, item.y), Point(slot.x, slot.y),
                )
            }
        }

        @Throws(ReflectiveOperationException::class)
        fun position(model: Any, knownLayout: ViewGroup? = null, knownChild: View? = null): GridSnapPlan.Slot? {
            if (geometry == null || JavaBoolean.TRUE == call(model, "getLand")) return null
            val current = source(model)
            if (
                current != sources.get(current!!.id) ||
                    number(model, "getPageId") != sourcePages.get(current!!.id)
            )
                dirty = true
            if (dirty) {
                plan()
                queueRender()
            }
            val slot = positions[current.id] ?: return null
            val placement = widgetPlacementGuard ?: return slot
            if (!placement.checksGridProjection()) return slot
            val pageId = number(model, "getPageId")
            val page = knownLayout ?: attachedPage(pageId) ?: return slot
            val child = knownChild ?: childById.method(page).invoke(page, current.id) as? View ?: return slot
            return slot.takeIf {
                placement.permitsGridProjection(page, child, current.id, Point(current.x, current.y), Point(it.x, it.y))
            }
        }

        @Throws(ReflectiveOperationException::class)
        fun plan() {
            if (!dirty || geometry == null) return
            val groups = TreeMap<Int?, MutableList<GridSnapPlan.Item?>?>()
            val nextSources = HashMap<Int?, GridSnapPlan.Item?>()
            val nextPages = HashMap<Int?, Int?>()
            for (reference in models.values) {
                val model = reference!!.get()
                if (model == null) continue
                val source = source(model)
                groups
                    .computeIfAbsent(number(model, "getPageId")) { id: Int? ->
                        ArrayList<GridSnapPlan.Item?>()
                    }!!
                    .add(source)
                nextSources.put(source!!.id, source)
                nextPages.put(source!!.id, number(model, "getPageId"))
            }
            val next = HashMap<Int?, GridSnapPlan.Slot?>()
            for (group in groups.entries) {
                val page =
                    GridSnapPlan.build(
                        grid!!.x,
                        grid!!.y,
                        cell!!.x,
                        cell!!.y,
                        group.value,
                        pages.getOrDefault(group.key, Map.of<Int?, GridSnapPlan.Slot?>())!!,
                        projectionFilter(checkNotNull(group.key)),
                    )
                if (page == null) {
                    pages.remove(group.key)
                    HookEntry.log("DIY_GRID_PAGE_UNAVAILABLE capacity/geometry")
                    continue
                }
                pages.put(group.key, page)
                next.putAll(page)
            }
            positions = next
            sources = nextSources
            sourcePages = nextPages
            dirty = false
        }

        @Throws(ReflectiveOperationException::class)
        fun snap(
            item: Any,
            page: Int,
            requested: Point,
            permitted: ((GridSnapPlan.Item, GridSnapPlan.Slot) -> Boolean)? = null,
        ): Point? {
            if (geometry == null || JavaBoolean.TRUE == call(item, "getLand")) return null
            plan()
            val original = source(item)
            val desired =
                GridSnapPlan.Item(
                    original!!.id,
                    requested.x,
                    requested.y,
                    original!!.spanX,
                    original!!.spanY,
                    original!!.offsetX,
                    original!!.offsetY,
                )
            val slot =
                GridSnapPlan.move(
                    grid!!.x,
                    grid!!.y,
                    cell!!.x,
                    cell!!.y,
                    desired,
                    pages.getOrDefault(page, Map.of<Int?, GridSnapPlan.Slot?>())!!.values,
                    permitted,
                )
            return if (slot == null) null else Point(slot.x, slot.y)
        }
    }

    private fun disable(error: Throwable) {
        if (failed) return
        failed = true
        enabled = false
        for (hook in hooks) try {
            hook!!.unhook()
        } catch (ignored: Throwable) {}
        report("error:" + error.javaClass.getSimpleName())
        queueRender()
        HookEntry.log("DIY_GRID_DISABLED " + error)
    }

    private fun restoreNativeViews() {
        for ((layout, state) in layouts.snapshotPairs()) {
            if (layout == null || state == null) continue
            for ((id, reference) in ArrayList(state.models.entries)) {
                try {
                    val model = reference?.get() ?: continue
                    val child = childById.method(layout).invoke(layout, id)
                    if (child !is View || child.getParent() !== layout) continue
                    val point = Point(number(model, "getX"), number(model, "getY"))
                    val params = child.layoutParams
                    setup.method(params).invoke(params, point, call(model, "getScale"))
                    child.requestLayout()
                } catch (error: Throwable) {
                    HookEntry.log("DIY_GRID_RESTORE_UNAVAILABLE " + error)
                }
            }
        }
    }

    private fun report(next: String) {
        if (next == diagnostic) return
        diagnostic = next
        changed.run()
        HookEntry.log("DIY_GRID " + next)
    }

    @Throws(ReflectiveOperationException::class)
    private fun number(owner: Any, name: String): Int {
        return (call(owner, name) as Number).toInt()
    }

    @Throws(ReflectiveOperationException::class)
    private fun call(owner: Any, name: String): Any? {
        val accessor = when (name) {
            "getId" -> itemId
            "getPageId" -> pageId
            "getSpanX" -> spanX
            "getSpanY" -> spanY
            "getPortX" -> portX
            "getPortY" -> portY
            "getLand" -> landscape
            "getScale" -> scale
            else -> getters.getOrPut(name) { Accessor(name) }
        }
        return accessor.method(owner).invoke(owner)
    }

    @Throws(ReflectiveOperationException::class)
    private fun call(
        owner: Any,
        name: String?,
        signature: Array<Class<*>?>,
        vararg args: Any?,
    ): Any? {
        val key: String =
            owner.javaClass.compatibleName() + "#" + name + signature.contentToString()
        val cached = methods.get(key)
        if (cached != null) return cached.invoke(owner, *args)
        var type = owner.javaClass
        while (type != null) {
            try {
                val method = type.compatibleDeclaredMethod(name, *signature)
                method.setAccessible(true)
                methods.put(key, method)
                return method.invoke(owner, *args)
            } catch (ignored: NoSuchMethodException) {}
            type = type.getSuperclass()
        }
        throw NoSuchMethodException(key)
    }

    companion object {
        @JvmStatic
        private fun onMain(): Boolean {
            return Looper.myLooper() == Looper.getMainLooper()
        }
    }
}
