package net.ryuya_dev.oneuihometweaks

import android.app.Activity
import android.app.ActivityManager.RunningTaskInfo
import android.app.Application
import android.app.Application.ActivityLifecycleCallbacks
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Message
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets.Type
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredField
import net.ryuya_dev.oneuihometweaks.compat.compatibleDeclaredMethod
import net.ryuya_dev.oneuihometweaks.compat.compatibleField
import net.ryuya_dev.oneuihometweaks.compat.compatibleMethod
import java.lang.Boolean as JavaBoolean
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.ArrayList
import java.util.List
import java.util.WeakHashMap
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic
import kotlin.math.log

/* Owns Samsung's native live-tile lifetime without suppressing app lifecycle methods. */
class RecentsLiveTileHooks {
    private val focus: RecentsFocusClient = RecentsFocusClient()
    private val focusOwners: MutableMap<Any?, RecentsFocusClient.Lease?> =
        WeakHashMap<Any?, RecentsFocusClient.Lease?>()
    private var focusMode: Int = 0

    fun connectFocus(context: Context?) {
        focus.connect(context!!)
    }

    fun focusDiagnostic(): String? {
        return focus.diagnostic()
    }

    fun setFocusMode(mode: Int) {
        val next = RecentsFocusPolicy.mode(mode)
        if (focusMode != next) {
            for (owner in ArrayList<RecentsFocusClient.Lease?>(focusOwners.values)) focus.end(owner)
            focusOwners.clear()
            focusMode = next
        }
    }

    private val sessions: MutableMap<Any?, RecentsLiveTileHooks.Session?> =
        WeakHashMap<Any?, RecentsLiveTileHooks.Session?>()
    // release() でセッションが消えた後の invalidate() まで起動履歴を残す。
    private val recentsStartedManagers: MutableMap<Any, Boolean> = WeakHashMap()
    private var lastSystemController: java.lang.ref.WeakReference<Any>? = null
    private var startingInfoField: Field? = null
    private var isRecentsStartedField: Field? = null
    private var setRecentScreenStateMethod: Method? = null
    private var recentNormalInstance: Any? = null
    private val gestures: MutableMap<Any?, RecentsLiveTileHooks.Session?> =
        WeakHashMap<Any?, RecentsLiveTileHooks.Session?>()
    private val hooks: MutableList<ModernHook.Handle?> = ArrayList<ModernHook.Handle?>()
    private var callbacks: Field? = null
    private var action: Field? = null
    private var managerDisplay: Field? = null
    private var gestureDisplay: Field? = null
    private var topSource: Field? = null
    private var nativeHold: Field? = null
    private var willGo: Field? = null
    private var desktop: Method? = null
    private var gestureDesktop: Method? = null
    private var topTask: Method? = null
    private var taskConfig: Method? = null
    private var windowMode: Method? = null
    private var activityType: Method? = null
    private var setHold: Method? = null
    private var finish: Method? = null
    private var finishControllerMethod: Method? = null
    private var systemController: Method? = null
    private var recentTarget: Method? = null
    private var taskId: Method? = null
    private var taskList: Method? = null
    private var taskScene: Method? = null
    private var reenteringPerformClickView: View? = null
    private var handlerDisplay: Method? = null
    private var handlerKeyInjector: Method? = null
    private var injectKey: Method? = null
    private var mainKeyInjector: Any? = null
    private var handlerType: Class<*>? = null
    private var inputProxy: Field? = null
    private var proxyRecents: Field? = null
    private var proxyHome: Field? = null
    private var proxySize: Field? = null
    private var appPlayer: Field? = null
    private var taskViewType: Class<*>? = null
    private var surface: RecentsLiveSurface? = null
    private var gestureType: Class<*>? = null
    private var context: Context? = null
    @Volatile private var enabled: Boolean = false
    @Volatile private var failed: Boolean = false
    private var releasing: Boolean = false
    private var application: Application? = null
    private var recentsType: Class<*>? = null
    @Volatile private var foregroundRecents: Activity? = null
    @Volatile private var lastLauncherActivity: java.lang.ref.WeakReference<Activity>? = null
    @Volatile private var lastRecentsActivity: java.lang.ref.WeakReference<Activity>? = null
    @Volatile private var launcherResumed: Boolean = false
    @Volatile private var lastLauncherHadBlur: Boolean = false
    @Volatile private var lastLauncherBlurSpec: HomeFolderBridgeBlurPolicy.BlurSpec? = null
    @Volatile private var activePreserveSession: Session? = null
    private var hookClassLoader: ClassLoader? = null
    private var viewRootGetViewMethod: Method? = null
    private var blurDrawableType: Class<*>? = null
    private var blurDrawableRadiusField: Field? = null
    private var blurDrawableAlphaField: Field? = null
    private var blurDrawableColorCurveField: Field? = null
    @Volatile private var blurRegionRadiusField: Field? = null
    @Volatile private var blurRegionAlphaField: Field? = null
    @Volatile private var blurRegionColorCurveField: Field? = null
    @Volatile private var blurRegionRectField: Field? = null
    @Volatile private var blurRegionClassInspected: Boolean = false
    @Volatile private var cachedEmptyBlurRegions: Any? = null
    private val lifecycle: ActivityLifecycleCallbacks =
        object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {
                trackActivity(a)
            }

            override fun onActivityStarted(a: Activity) {
                trackActivity(a)
            }

            override fun onActivityResumed(a: Activity) {
                trackActivity(a)
                if (isLauncherActivity(a)) {
                    launcherResumed = true
                }
                if (recentsType != null && recentsType!!.isInstance(a)) foregroundRecents = a
                if (
                    recentsType != null &&
                        !recentsType!!.isInstance(a) &&
                        sessions.values.stream().anyMatch { s: RecentsLiveTileHooks.Session? ->
                            s!!.held
                        }
                )
                    release("other activity resumed")
            }

            override fun onActivityPaused(a: Activity) {
                if (isLauncherActivity(a)) {
                    launcherResumed = false
                }
                releaseActivity(a, "recents paused")
                if (foregroundRecents === a) foregroundRecents = null
            }

            override fun onActivityStopped(a: Activity) {
                if (isLauncherActivity(a)) {
                    launcherResumed = false
                }
                if (recentsType != null && recentsType!!.isInstance(a)) {
                    surface?.flushPendingReturnRestore()
                }
                releaseActivity(a, "recents stopped")
            }

            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}

            override fun onActivityDestroyed(a: Activity) {
                if (recentsType != null && recentsType!!.isInstance(a)) {
                    surface?.flushPendingReturnRestore()
                }
                releaseActivity(a, "recents destroyed")
                if (foregroundRecents === a) foregroundRecents = null
            }
        }
    private var diagnostic: String = "unavailable"
    private var error: String? = null
    private var stateChanged: Runnable = Runnable {}

    fun setStateListener(callback: Runnable) {
        stateChanged = callback
    }

    private fun setDiagnostic(value: String?) {
        val next: String? = if (error == null) value else "error:" + error
        if (next != diagnostic) {
            diagnostic = (next)!!
            stateChanged.run()
        }
    }

    private val screenOff: BroadcastReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent) {
                if (Intent.ACTION_SCREEN_OFF == i.getAction()) release("screen off")
            }
        }

    private class Session(m: Any, g: Any, original: Boolean) {
        @JvmField val manager: Any
        @JvmField val gesture: Any
        @JvmField val originalHold: Boolean
        @JvmField var held: Boolean = false
        @JvmField var heldAt: Long = 0
        @JvmField var navigation: RecentsNavigationGesture? = null
        @JvmField var navigationInjector: Any? = null
        @JvmField var taskId: Int = 0
        @JvmField var boundRoot: View? = null
        @JvmField var returning: Boolean = false
        @Volatile @JvmField var preserveLauncherBlur: Boolean = false

        init {
            manager = m
            gesture = g
            originalHold = original
        }

        fun manager(): Any {
            return manager
        }

        fun gesture(): Any {
            return gesture
        }

        fun originalHold(): Boolean {
            return originalHold
        }
    }

    @Throws(Exception::class)
    fun install(app: Context?, apk: String?, loader: ClassLoader?) {
        hookClassLoader = loader
        runCatching {
            val drawableClass =
                DexSymbols.findClass(
                    "com.android.internal.graphics.drawable.BackgroundBlurDrawable",
                    false,
                    loader,
                )
            blurDrawableType = drawableClass
            blurDrawableRadiusField =
                drawableClass.compatibleDeclaredField("mBlurRadius").apply { isAccessible = true }
            blurDrawableAlphaField =
                runCatching { drawableClass.getDeclaredField("mAlpha").apply { isAccessible = true } }.getOrNull()
            blurDrawableColorCurveField =
                runCatching { drawableClass.getDeclaredField("mColorCurve").apply { isAccessible = true } }.getOrNull()
        }
        val manager =
            RecentsLiveTileHooks.type(
                loader,
                "com.honeyspace.gesture.recentsanimation.RecentsAnimationManager",
            )
        gestureType =
            RecentsLiveTileHooks.type(loader, "com.honeyspace.gesture.session.AnimationSession")
        callbacks =
            RecentsLiveTileHooks.field(manager!!, "onStartCallbacks", MutableList::class.java)
        action =
            RecentsLiveTileHooks.field(
                gestureType!!,
                "recentsAnimationAction",
                RecentsLiveTileHooks.type(
                    loader,
                    "com.honeyspace.gesture.recentsanimation.RecentsAnimationAction",
                ),
            )
        managerDisplay =
            RecentsLiveTileHooks.field(manager!!, "displayId", Int::class.javaPrimitiveType)
        gestureDisplay =
            RecentsLiveTileHooks.field(gestureType!!, "displayId", Int::class.javaPrimitiveType)
        val top = RecentsLiveTileHooks.type(loader, "com.honeyspace.gesture.usecase.TopTaskUseCase")
        topSource = RecentsLiveTileHooks.field(manager!!, "topTaskUseCase", top)
        val recentsCalls = HookCompatibility.recentsCalls(Build.VERSION.SDK_INT)
        topTask =
            method(
                top!!,
                recentsCalls!!.topTaskMethod,
                RunningTaskInfo::class.java,
                *if (recentsCalls!!.topTaskTakesDisplay)
                    arrayOf<Class<*>?>(Int::class.javaPrimitiveType)
                else arrayOfNulls<Class<*>>(0),
            )
        val window = RecentsLiveTileHooks.type(loader, "android.app.WindowConfiguration")
        taskConfig =
            RecentsLiveTileHooks.method(
                RecentsLiveTileHooks.type(
                    loader,
                    "com.honeyspace.common.reflection.TaskInfoReflectionKt",
                )!!,
                "getWindowConfiguration",
                window,
                RecentsLiveTileHooks.type(loader, "android.app.TaskInfo"),
            )
        windowMode =
            RecentsLiveTileHooks.method(window!!, "getWindowingMode", Int::class.javaPrimitiveType)
        activityType =
            RecentsLiveTileHooks.method(window!!, "getActivityType", Int::class.javaPrimitiveType)
        desktop =
            RecentsLiveTileHooks.method(
                manager!!,
                "isInDexDisplay",
                Boolean::class.javaPrimitiveType,
            )
        gestureDesktop =
            RecentsLiveTileHooks.method(
                gestureType!!,
                "isInDexDisplay",
                Boolean::class.javaPrimitiveType,
            )
        nativeHold =
            RecentsLiveTileHooks.field(
                gestureType!!,
                "dontFinishByCommand",
                Boolean::class.javaPrimitiveType,
            )
        willGo =
            RecentsLiveTileHooks.field(
                gestureType!!,
                "willGoToRecents",
                Boolean::class.javaPrimitiveType,
            )
        setHold =
            RecentsLiveTileHooks.method(
                gestureType!!,
                "setDontFinishByCommand",
                Void.TYPE,
                Boolean::class.javaPrimitiveType,
            )
        finish = RecentsLiveTileHooks.method(manager!!, "finish", Void.TYPE)
        val controllerType =
            RecentsLiveTileHooks.type(loader, "com.honeyspace.sdk.HoneySystemController")
        systemController =
            RecentsLiveTileHooks.method(manager!!, "getSystemController", controllerType)
        recentTarget = controllerType!!.compatibleMethod("getCurrentRecentTarget")
        check(recentTarget!!.getReturnType() == View::class.java) { "Recent target changed" }
        startingInfoField = runCatching {
            manager.compatibleDeclaredField("startingInfo").apply { isAccessible = true }
        }.getOrNull()
        isRecentsStartedField = runCatching {
            startingInfoField?.type?.compatibleDeclaredField("isRecentsStarted")?.apply {
                isAccessible = true
            }
        }.getOrNull()
        val proxy =
            RecentsLiveTileHooks.type(
                loader,
                "com.honeyspace.gesture.inputconsumer.InputConsumerProxy",
            )
        inputProxy = RecentsLiveTileHooks.field(manager!!, "inputConsumerProxy", proxy)
        proxyRecents =
            RecentsLiveTileHooks.field(proxy!!, "sendRecents", Boolean::class.javaPrimitiveType)
        proxyHome =
            RecentsLiveTileHooks.field(proxy!!, "sendLauncher", Boolean::class.javaPrimitiveType)
        proxySize = RecentsLiveTileHooks.field(proxy!!, "displaySize", Point::class.java)
        handlerType =
            RecentsLiveTileHooks.type(loader, "com.honeyspace.gesture.GestureInputHandler")
        handlerDisplay =
            RecentsLiveTileHooks.method(handlerType!!, "getDisplayId", Int::class.javaPrimitiveType)
        val nativeInput =
            RecentsLiveTileHooks.method(
                handlerType!!,
                "inputHandle",
                Void.TYPE,
                Int::class.javaPrimitiveType,
                MotionEvent::class.java,
            )
        val injectorType =
            RecentsLiveTileHooks.type(loader, "com.honeyspace.gesture.keyinject.KeyInjector")
        handlerKeyInjector =
            RecentsLiveTileHooks.method(handlerType!!, "getKeyInjector", injectorType)
        injectKey =
            RecentsLiveTileHooks.method(
                injectorType!!,
                "injectKey",
                Void.TYPE,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
        val input =
            RecentsLiveTileHooks.method(
                proxy!!,
                "sendToInputProxy",
                Boolean::class.javaPrimitiveType,
                InputEvent::class.java,
            )
        appPlayer =
            RecentsLiveTileHooks.field(
                manager!!,
                "appPlayer",
                RecentsLiveTileHooks.type(loader, "com.honeyspace.transition.anim.floating.Player"),
            )
        taskViewType =
            RecentsLiveTileHooks.type(
                loader,
                "com.honeyspace.ui.honeypots.tasklist.presentation.TaskView",
            )
        taskId = taskViewType!!.compatibleMethod("getFirstTaskId")
        taskList = runCatching { taskViewType!!.compatibleMethod("getTasks") }.getOrNull()
        taskScene = taskViewType!!.compatibleMethod("getTaskSceneView")
        val dispatch =
            taskViewType!!
                .compatibleMethod("getRecentsView")
                .getReturnType()
                .compatibleDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java)
        dispatch.setAccessible(true)
        val begin =
            RecentsLiveTileHooks.method(
                manager!!,
                "start",
                Void.TYPE,
                Int::class.javaPrimitiveType,
                Point::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        val decision =
            RecentsLiveTileHooks.method(
                manager!!,
                "needRecentsActivityCall",
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        val request =
            RecentsLiveTileHooks.method(
                gestureType!!,
                "requestFinishRecentAnimation",
                Void.TYPE,
                *if (recentsCalls!!.finishTakesToHome)
                    arrayOf<Class<*>?>(Boolean::class.javaPrimitiveType)
                else arrayOfNulls<Class<*>>(0),
            )
        val finishController =
            RecentsLiveTileHooks.method(
                manager!!,
                "finishController",
                Void.TYPE,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        finishControllerMethod = finishController
        val leashUpdaterType =
            runCatching {
                RecentsLiveTileHooks.type(
                    loader,
                    "com.honeyspace.gesture.recentsanimation.LeashUpdater",
                )
            }.getOrNull()
        val remoteTargetType =
            runCatching { RecentsLiveTileHooks.type(loader, "android.view.RemoteAnimationTarget") }
                .getOrNull()
        val remoteTargetLeashField =
            remoteTargetType?.let { runCatching { it.compatibleField("leash").apply { isAccessible = true } }.getOrNull() }
        val switchToHome =
            if (leashUpdaterType != null && remoteTargetType != null) {
                runCatching {
                    RecentsLiveTileHooks.method(
                        leashUpdaterType,
                        "switchToHomeTarget",
                        Void.TYPE,
                        View::class.java,
                        remoteTargetType,
                    )
                }.getOrNull()
            } else {
                null
            }
        val performClickMethod = View::class.java.compatibleMethod("performClick")
        val gestureLaunch =
            RecentsLiveTileHooks.method(
                RecentsLiveTileHooks.type(
                    loader,
                    "com.honeyspace.gesture.utils.LaunchTaskHelper",
                )!!,
                "launchTask",
                MutableList::class.java,
                RecentsLiveTileHooks.type(
                    loader,
                    "com.honeyspace.sdk.transition.ShellTransition\$TaskInfo",
                ),
            )
        val invalidate = RecentsLiveTileHooks.method(manager!!, "invalidate", Void.TYPE)
        val shell =
            RecentsLiveTileHooks.type(loader, "com.honeyspace.transition.ShellTransitionManager")
        val launchInfo =
            RecentsLiveTileHooks.type(loader, "com.honeyspace.sdk.transition.ShellTransition\$Info")
        val launch =
            RecentsLiveTileHooks.method(
                shell!!,
                "getActivityLaunchOptions",
                RecentsLiveTileHooks.type(
                    loader,
                    "com.honeyspace.transition.utils.ActivityOptionsWrapper",
                ),
                launchInfo,
                RecentsLiveTileHooks.type(loader, "com.honeyspace.transition.ShellAnimationRunner"),
            )
        val launchView = launchInfo!!.compatibleMethod("getTargetView")
        val launchRequest =
            RecentsLiveTileHooks.method(
                shell!!,
                "getLaunchOptions",
                RecentsLiveTileHooks.type(
                    loader,
                    "com.honeyspace.transition.utils.ActivityOptionsWrapper",
                ),
                launchInfo,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                RecentsLiveTileHooks.type(loader, "kotlin.jvm.functions.Function0"),
            )
        val recents = RecentsLiveTileHooks.type(loader, "com.android.quickstep.RecentsActivity")
        val back = recents!!.compatibleMethod("onBackPressed")
        check(back.getReturnType() == Void.TYPE) { "Back contract changed" }
        recentsType = recents
        val taskMessages =
            RecentsLiveTileHooks.type(
                loader,
                "com.android.systemui.shared.system.TaskStackChangeListeners\$Impl",
            )
        val taskMessage =
            RecentsLiveTileHooks.method(
                taskMessages!!,
                "handleMessage",
                Boolean::class.javaPrimitiveType,
                Message::class.java,
            )
        val movedToFront =
            RecentsLiveTileHooks.field(
                    taskMessages!!,
                    "ON_TASK_MOVED_TO_FRONT",
                    Int::class.javaPrimitiveType,
                )!!
                .getInt(null)
        val movedDisplay = RunningTaskInfo::class.java.compatibleField("displayId")
        DexEvidence.deoptimizeRecentsLiveCalls(
            apk,
            loader,
            List.of<Method?>(
                begin,
                decision,
                request,
                invalidate,
                setHold,
                finish,
                finishController,
                gestureLaunch,
                launch,
                launchRequest,
                input,
                taskMessage,
                nativeInput,
            ).let { baseList ->
                if (switchToHome != null) ArrayList(baseList).apply { add(switchToHome) } else baseList
            },
        )
        try {
            surface = RecentsLiveSurface(loader, Runnable { fallback("unsupported live surface") })
            hook(
                nativeInput,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    if (
                        p!!.args[0] as Int? == 0 &&
                            ((p!!.args[1] as MotionEvent).getActionMasked() ==
                                MotionEvent.ACTION_DOWN) &&
                            handlerDisplay!!.invoke(p!!.thisObject) as Int? == 0
                    )
                        mainKeyInjector = handlerKeyInjector!!.invoke(p!!.thisObject)
                },
            )
            hook(
                taskMessage,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    val message: Message? = p!!.args[0] as Message?
                    val obj = message?.obj as? RunningTaskInfo
                    if (
                        message!!.what != movedToFront ||
                            (obj == null) ||
                            movedDisplay.getInt(obj) != 0
                    )
                        return@Action
                    for (s in ArrayList<RecentsLiveTileHooks.Session?>(sessions.values)) {
                        val activity: Activity? = foregroundRecents
                        if (
                            s!!.held &&
                                message!!.getWhen() >= s!!.heldAt &&
                                activity != null &&
                                obj.taskId != activity.getTaskId()
                        ) {
                            release("foreground task changed")
                            break
                        }
                    }
                },
            )
            hook(
                input,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    val key = p!!.args[0] as? KeyEvent
                    if (key == null || key.getKeyCode() != KeyEvent.KEYCODE_BACK) return@Action
                    for (s in ArrayList<RecentsLiveTileHooks.Session?>(sessions.values)) {
                        val activity: Activity? = foregroundRecents
                        if (
                            !s!!.held ||
                                inputProxy!!.get(s!!.manager()) !== p!!.thisObject ||
                                activity == null ||
                                activity.getWindow().getDecorView() !== s!!.boundRoot
                        )
                            continue
                        p!!.setResult(true)
                        if (key.getAction() == KeyEvent.ACTION_UP && !key.isCanceled()) {
                            s!!
                                .boundRoot!!
                                .post(
                                    Runnable {
                                        if (
                                            sessions.get(s!!.manager()) != s ||
                                                foregroundRecents !== activity
                                        )
                                            return@Runnable
                                        surface!!.clearAndRunOnCommitted(
                                            Runnable {
                                                if (
                                                    sessions.get(s!!.manager()) != s ||
                                                        foregroundRecents !== activity
                                                )
                                                    return@Runnable
                                                release("back key")
                                                try {
                                                    back.invoke(activity)
                                                } catch (error: Throwable) {
                                                    HookEntry.log("RECENTS_LIVE_BACK_ERROR " + error)
                                                }
                                            }
                                        )
                                    }
                                )
                        }
                        break
                    }
                },
            )
            hook(
                begin,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? -> this.begin(p!!) },
            )
            hooks.add(
                ModernHook.hookMethod(
                    begin!!,
                    object : ModernHook.Callback() {
                        override fun afterHookedMethod(p: ModernHook.Param) {
                            if (p.hasThrowable()) focus.end(focusOwners.remove(p.thisObject))
                        }
                    },
                )
            )
            hooks.add(
                ModernHook.hookMethod(
                    dispatch,
                    object : ModernHook.Callback() {
                        override fun beforeHookedMethod(p: ModernHook.Param) {
                            if (!enabled || failed || Looper.myLooper() != Looper.getMainLooper())
                                return
                            val v: View? = p.thisObject as View?
                            for (ss in
                                ArrayList<RecentsLiveTileHooks.Session?>(sessions.values)) if (
                                ss!!.held && v!!.getRootView() === ss!!.boundRoot
                            ) {
                                try {
                                    val original: MotionEvent? = p.args[0] as MotionEvent?
                                    var copy = RecentsLocalMotion.rebase(v!!, original!!)
                                    val navigation =
                                        navigation(
                                            ss!!,
                                            v!!,
                                            if (copy == null) original else copy!!,
                                        )
                                    if (navigation!!.cancelChild) {
                                        if (copy == null) copy = MotionEvent.obtain(original)
                                        copy.setAction(MotionEvent.ACTION_CANCEL)
                                    } else if (navigation.consume) {
                                        p.setResult(true)
                                    }
                                    if (navigation.command != 0) {
                                        p.setObjectExtra("liveNavigationHome", ss)
                                        p.setObjectExtra("liveNavigationKey", navigation.command)
                                    }
                                    if (copy != null) {
                                        p.setObjectExtra("liveRawEvent", copy)
                                        p.args[0] = copy
                                        if (copy.getActionMasked() == MotionEvent.ACTION_DOWN)
                                            HookEntry.log(
                                                ("RECENTS_LIVE_INPUT_REBASED local=" +
                                                    copy.getX() +
                                                    "," +
                                                    copy.getY() +
                                                    " raw=" +
                                                    copy.getRawX() +
                                                    "," +
                                                    copy.getRawY())
                                            )
                                    }
                                } catch (error: Throwable) {
                                    HookEntry.log("RECENTS_LIVE_INPUT_ERROR " + error)
                                    release("input axes changed")
                                }
                                break
                            }
                        }

                        override fun afterHookedMethod(p: ModernHook.Param) {
                            run {
                                val s =
                                    p.getObjectExtra("liveNavigationHome")
                                        as? RecentsLiveTileHooks.Session
                                if (s != null && sessions.get(s.manager()) == s && s.held) {
                                    s.boundRoot!!.post(
                                        Runnable {
                                            if (sessions.get(s.manager()) != s || !s.held)
                                                return@Runnable
                                            val injector = s.navigationInjector
                                            val key: Int =
                                                p.getObjectExtra("liveNavigationKey") as Int
                                            val activity: Activity? = foregroundRecents
                                            val reason =
                                                if (key == KeyEvent.KEYCODE_HOME)
                                                    "native navigation home"
                                                else "native navigation back"
                                            surface!!.clearAndRunOnCommitted(
                                                Runnable {
                                                    if (sessions.get(s.manager()) != s || !s.held)
                                                        return@Runnable
                                                    release(reason)
                                                    try {
                                                        if (
                                                            key == KeyEvent.KEYCODE_BACK &&
                                                                activity != null
                                                        )
                                                            back.invoke(activity)
                                                        else
                                                            injectKey!!.invoke(
                                                                injector,
                                                                key,
                                                                Process.myUid() / 100000,
                                                                0,
                                                            )
                                                    } catch (error: Throwable) {
                                                        HookEntry.log(
                                                            "RECENTS_LIVE_NAVIGATION_ERROR " + error
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    )
                                }
                            }
                            val copy = p.getObjectExtra("liveRawEvent")
                            if (copy is MotionEvent) {
                                if (
                                    BuildConfig.RECENTS_LIVE_TRACE &&
                                        copy.getActionMasked() == MotionEvent.ACTION_UP
                                ) {
                                    val view: View? = p.thisObject as View?
                                    for (ss in
                                        ArrayList<RecentsLiveTileHooks.Session?>(
                                            sessions.values
                                        )) if (ss!!.held && view!!.getRootView() === ss!!.boundRoot)
                                        view!!.postDelayed(
                                            Runnable {
                                                if (sessions.get(ss!!.manager()) == ss)
                                                    try {
                                                        inspect(ss!!)
                                                    } catch (error: Throwable) {
                                                        HookEntry.log(
                                                            "RECENTS_LIVE_INSPECT_ERROR " + error
                                                        )
                                                    }
                                            },
                                            750,
                                        )
                                }
                                copy.recycle()
                            }
                        }
                    },
                )
            )
            hook(
                decision,
                true,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    val manager = p!!.thisObject ?: return@Action
                    if (sessions.containsKey(manager) && JavaBoolean.TRUE != p.args[0])
                        p.setResult(true)
                    if (p.getResult() == JavaBoolean.TRUE) {
                        recentsStartedManagers[manager] = true
                        captureSystemController(manager)
                    }
                },
            )
            // needRecentsActivityCall を強制有効化したセッション中にホームへ戻る際、
            // 開いたフォルダ等で LauncherActivity が背景ブラーを持っていたにもかかわらず
            // 先行起動した RecentsActivity が遷移開始直後に wb=0.0 でブラーを0へ落とすことで
            // 発生する約 140ms の生壁紙ブラー抜けを防ぐ。
            // ViewRootImpl.dispatchBlurRegionsEx / dispatchBlurRegions の配列引数を RenderThread 込みで
            // 直接観測・維持することで、色カーブ込みのブラー領域を1フレームも途切れさせずに保持する。
            runCatching {
                val viewRootClass =
                    DexSymbols.findClass("android.view.ViewRootImpl", false, loader)
                val getViewMethod = viewRootClass.compatibleMethod("getView")
                viewRootGetViewMethod = getViewMethod
                val dispatchMethods =
                    viewRootClass.declaredMethods.filter { method ->
                        (method.name == "dispatchBlurRegionsEx" || method.name == "dispatchBlurRegions") &&
                            method.parameterTypes.any { it.isArray }
                    }
                if (dispatchMethods.isNotEmpty()) {
                    for (dispatchMethod in dispatchMethods) {
                        val regionsArgIndex =
                            dispatchMethod.parameterTypes.indexOfFirst { it.isArray }
                        if (regionsArgIndex < 0) continue
                        dispatchMethod.isAccessible = true
                        hooks.add(
                            ModernHook.hookMethod(
                                dispatchMethod,
                                object : ModernHook.Callback() {
                                    override fun beforeHookedMethod(p: ModernHook.Param) {
                                        if (!enabled || failed) return
                                        handleViewRootDispatchBlurRegions(p, regionsArgIndex)
                                    }
                                },
                            ),
                        )
                    }
                    HookEntry.log(
                        "RECENTS_LIVE_PRESERVE_BLUR_READY methods=" +
                            dispatchMethods.joinToString(",") { it.name },
                    )
                } else {
                    HookEntry.log("RECENTS_LIVE_PRESERVE_BLUR_WARN no dispatchBlurRegions method")
                }
            }.onFailure { error ->
                HookEntry.log("RECENTS_LIVE_PRESERVE_BLUR_WARN ${error.javaClass.simpleName}: ${error.message}")
            }

            // needRecentsActivityCall を強制有効化したセッション中にホームへ戻る際、
            // 1) 非表示の LauncherActivity View の次フレーム待ちにぶら下げると発火しないデッドロックを防ぐため即時適用し、
            // 2) SystemUI Shell が約 5〜15ms 後にマージ用 startT で leash を hidden=1/alpha=0 へ上書きするレースに対抗し、
            //    短時間後に valid な leash を再表示する同一トランザクションで壁紙直上の橋渡しブラーを除去する。
            if (switchToHome != null) {
                val mainHandler = android.os.Handler(Looper.getMainLooper())
                hook(
                    switchToHome,
                    false,
                    RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                        if (sessions.isNotEmpty()) {
                            if (p!!.args[0] != null) {
                                p.args[0] = null
                            }
                            val target = p.args.getOrNull(1)
                            val leash =
                                if (target != null && remoteTargetLeashField != null) {
                                    runCatching {
                                        remoteTargetLeashField.get(target) as? android.view.SurfaceControl
                                    }.getOrNull()
                                } else {
                                    null
                                }
                            if (leash != null && leash.isValid) {
                                fun applyHomeLeashVisibility(reason: String, detachBridge: Boolean) {
                                    if (!leash.isValid) {
                                        if (detachBridge) HomeFolderBridgeBlur.clear("home_switch_leash_invalid")
                                        return
                                    }
                                    runCatching {
                                        android.view.SurfaceControl.Transaction().use { tx ->
                                            if (sessions.isNotEmpty()) {
                                                tx.setAlpha(leash, 1.0f)
                                                    .setVisibility(leash, true)
                                            }
                                            if (detachBridge) {
                                                HomeFolderBridgeBlur.detachInTransaction(tx, reason)
                                            }
                                            tx.apply()
                                        }
                                    }.onFailure {
                                        if (detachBridge) HomeFolderBridgeBlur.clear("home_switch_err")
                                    }
                                }
                                // 次 VSync で即座に LauncherActivity リーシュを可視化し、Recents 非表示直後の
                                // 2フレーム生壁紙フラッシュを解消する。20ms / 55ms でも SystemUI startT 上書きに備え再保証する。
                                Choreographer.getInstance().postFrameCallback {
                                    applyHomeLeashVisibility("home_switch_vsync", detachBridge = true)
                                }
                                mainHandler.postDelayed(
                                    { applyHomeLeashVisibility("home_switch", detachBridge = true) },
                                    20L,
                                )
                                mainHandler.postDelayed(
                                    {
                                        if (sessions.isNotEmpty()) {
                                            applyHomeLeashVisibility("home_switch_retry", detachBridge = true)
                                        }
                                    },
                                    55L,
                                )
                            } else {
                                HomeFolderBridgeBlur.clear("home_switch_no_leash")
                            }
                            HookEntry.log("RECENTS_LIVE_HOME_SWITCH_IMMEDIATE leashValid=${leash?.isValid == true}")
                        }
                    },
                )
            }
            // ライブ表示中のカードタップ時は、同一タスクなら停止・再起動を挟まずそのまま拡大復帰し、
            // 別タスクなら穴埋めフレームのコミット完了後にリリースして1フレーム消失を防ぐ。
            hooks.add(
                ModernHook.hookMethod(
                    performClickMethod,
                    object : ModernHook.Callback() {
                        override fun beforeHookedMethod(p: ModernHook.Param) {
                            if (
                                !enabled ||
                                    failed ||
                                    releasing ||
                                    Looper.myLooper() != Looper.getMainLooper()
                            ) {
                                return
                            }
                            val view = p.thisObject as? View ?: return
                            if (reenteringPerformClickView === view) return
                            if (taskViewType == null || !taskViewType!!.isInstance(view)) return
                            if (isRecentsScrolling(view)) return
                            val root = view.getRootView() ?: return
                            val activeSession =
                                ArrayList<RecentsLiveTileHooks.Session?>(sessions.values)
                                    .firstOrNull { ss ->
                                        ss != null && ss.held && ss.boundRoot === root
                                    } ?: return
                            if (activeSession.returning) {
                                p.setResult(true)
                                return
                            }
                            val liveSurface = surface ?: return
                            val tasks = runCatching { taskList?.invoke(view) as? MutableList<*> }.getOrNull()
                            val clickedTaskId = runCatching { taskId?.invoke(view) as? Int }.getOrNull() ?: -1
                            val clickedScene = runCatching { taskScene?.invoke(view) as? View }.getOrNull()
                            val isSingleLiveTask =
                                if (tasks != null) tasks.size == 1
                                else liveSurface.matchesBoundScene(clickedScene)
                            if (
                                isSingleLiveTask &&
                                    clickedTaskId == activeSession.taskId &&
                                    liveSurface.canAnimateReturnToApp()
                            ) {
                                p.setResult(true)
                                activeSession.returning = true
                                val started =
                                    liveSurface.animateReturnToApp(
                                        Runnable { completeLiveReturn(activeSession) },
                                    )
                                if (started) {
                                    HookEntry.log("RECENTS_LIVE_RETURN_ANIM taskId=${activeSession.taskId}")
                                    return
                                }
                                activeSession.returning = false
                            }
                            // 別タスク起動または拡大復帰非適用時は、1フレーム穴埋めコミットを待ってから実行する。
                            p.setResult(true)
                            activeSession.returning = true
                            liveSurface.clearAndRunOnCommitted(
                                Runnable {
                                    activeSession.returning = false
                                    if (sessions.get(activeSession.manager()) == activeSession && activeSession.held) {
                                        release("recents task click committed")
                                    }
                                    if (view.isAttachedToWindow()) {
                                        reenteringPerformClickView = view
                                        try {
                                            view.performClick()
                                        } finally {
                                            reenteringPerformClickView = null
                                        }
                                    }
                                },
                            )
                        }
                    },
                ),
            )
            // Return/cancel decisions must restore focus policy before native finish returns focus.
            hook(
                request,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    val s = gestures.get(p!!.thisObject)
                    if (s != null && !willGo!!.getBoolean(s.gesture()))
                        focus.end(focusOwners.remove(s.manager()))
                },
            )
            hook(
                finish,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    focus.end(focusOwners.remove(p!!.thisObject))
                },
            )
            // Native onGestureEnd/onSettledOnTarget may bypass both public finish entry points.
            // This shared gate runs before finishGestureTransition can return focus to the app.
            hook(
                finishController,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    focus.end(focusOwners.remove(p!!.thisObject))
                },
            )
            // Home Up's gesture page can relaunch the task before any animation-finish callback.
            // Restore only our focus leases before its coroutine dispatches the native task launch.
            hook(
                gestureLaunch,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    for (owner in ArrayList<RecentsFocusClient.Lease?>(focusOwners.values)) focus
                        .end(owner)
                    focusOwners.clear()
                },
            )
            hook(
                request,
                true,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    val s = gestures.get(p!!.thisObject)
                    if (
                        s != null &&
                            willGo!!.getBoolean(s.gesture()) &&
                            nativeHold!!.getBoolean(s.gesture())
                    ) {
                        if (s.held) return@Action
                        setDiagnostic("held")
                        s.held = true
                        s.preserveLauncherBlur = false
                        if (activePreserveSession === s) activePreserveSession = null
                        s.heldAt = SystemClock.uptimeMillis()
                        s.boundRoot =
                            recentTarget!!.invoke(systemController!!.invoke(s.manager())) as View?
                        HookEntry.log("RECENTS_LIVE_HELD native controller retained")
                        activateSurface(s)
                        if (HomeFolderBridgeBlur.isShowing()) {
                            android.os.Handler(Looper.getMainLooper()).postDelayed(
                                {
                                    if (s.held && HomeFolderBridgeBlur.isShowing()) {
                                        HomeFolderBridgeBlur.clear("recents_held_timeout")
                                    }
                                },
                                120L,
                            )
                        }
                    }
                },
            )
            // Suggested-app icons enter getLaunchOptions before getActivityLaunchOptions. Its
            // native
            // transitionRunning gate otherwise waits for the very controller we retained, so the
            // old
            // later hook never executes and multiple taps queue launches until another exit
            // releases it.
            hook(
                launchRequest,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    releaseForLaunch(launchView, p!!.args[0], "recents app launch")
                },
            )
            // Task cards also have direct getActivityLaunchOptions callers; retain their completion
            // path.
            hook(
                launch,
                false,
                RecentsLiveTileHooks.Action { p: ModernHook.Param? ->
                    releaseForLaunch(launchView, p!!.args[0], "recents task launch")
                },
            )
            hookInvalidate(invalidate!!)
            runCatching { hookRecentsOpenRecovery(loader, controllerType) }.onFailure { error ->
                HookEntry.log("RECENTS_LIVE_OPEN_RECOVERY_WARN ${error.javaClass.simpleName}: ${error.message}")
            }
            // initialize() can run before ActivityThread publishes mInitialApplication. The
            // supplied
            // Application context is already attached; getApplicationContext() can still return
            // null.
            context = app
            check(app is Application) { "Attached Application required" }
            application = app
            application!!.registerActivityLifecycleCallbacks(lifecycle)
            context!!.registerReceiver(
                screenOff,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                Context.RECEIVER_NOT_EXPORTED,
            )
            setDiagnostic("off")
            HookEntry.log("RECENTS_LIVE_READY native orientation lifecycle 0.11")
        } catch (t: Throwable) {
            uninstall()
            if (t is Exception) throw t
            throw IllegalStateException(t)
        }
    }

    private fun captureSystemController(manager: Any) {
        runCatching {
            val controller = systemController?.invoke(manager) ?: return
            if (lastSystemController?.get() !== controller) {
                lastSystemController = java.lang.ref.WeakReference(controller)
            }
        }
    }

    private fun hookInvalidate(invalidate: Method) {
        // 前後で同じ Param を共有し、純正処理が例外を投げても元のオブジェクトを復元する。
        hooks.add(
            ModernHook.hookMethod(
                invalidate,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(param: ModernHook.Param) {
                        // キャンセル時の DecorView.mStayFocus 初期化に間に合うよう、フォーカスを先に戻す。
                        runHook(param) { focus.end(focusOwners.remove(param.thisObject)) }
                        if (failed || Looper.myLooper() != Looper.getMainLooper()) return
                        val manager = param.thisObject ?: return
                        val hadRecentsStart = recentsStartedManagers.remove(manager) == true
                        if (!enabled && !hadRecentsStart) return
                        captureSystemController(manager)
                        runCatching { restoreRecentsStartForInvalidate(param, manager, hadRecentsStart) }
                    }

                    override fun afterHookedMethod(param: ModernHook.Param) {
                        val restored = param.getObjectExtra("restoredRecentsStartInfo")
                        if (restored != null) {
                            runCatching { isRecentsStartedField?.setBoolean(restored, false) }
                        }
                        runHook(param) { end(sessions.remove(param.thisObject)) }
                    }
                },
            )
        )
    }

    private fun restoreRecentsStartForInvalidate(
        param: ModernHook.Param,
        manager: Any,
        hadRecentsStart: Boolean,
    ) {
        val started = isRecentsStartedField ?: return
        val info = startingInfoField?.get(manager) ?: return
        val shouldReset = RecentsTransitionStatePolicy.shouldForceResetOnInvalidate(
            recentsStartedInSession = hadRecentsStart,
            currentStartingInfoIsRecentsStarted = started.getBoolean(info),
        )
        if (!shouldReset) return

        // continueCatch() 中は触らず、純正のリセット処理に遷移終了を待たせる。
        started.setBoolean(info, true)
        param.setObjectExtra("restoredRecentsStartInfo", info)
        HookEntry.log("RECENTS_LIVE_RESTORE_TRANSITION_STATE reason=continue_catch")
    }

    private fun hookRecentsOpenRecovery(loader: ClassLoader?, controllerType: Class<*>) {
        val stateType = DexSymbols.findClass("com.honeyspace.sdk.HoneyState", false, loader)
        setRecentScreenStateMethod = controllerType.compatibleMethod("setRecentScreenState", stateType)
        val normal = DexSymbols.findClass("com.honeyspace.sdk.RecentScreen\$Normal", false, loader)
        recentNormalInstance = normal.compatibleField("INSTANCE").get(null)
        val delegate = DexSymbols.findClass(
            "com.honeyspace.transition.delegate.RecentsOpenAnimationDelegate", false, loader,
        )
        val managerType = DexSymbols.findClass("com.honeyspace.sdk.HoneyScreenManager", false, loader)
        val screenManager = field(delegate, "screenMgr", managerType)!!
        val onAnimationStart = delegate.declaredMethods.firstOrNull {
            it.name == "onAnimationStart" && it.parameterTypes.size == 5
        } ?: throw NoSuchMethodException("RecentsOpenAnimationDelegate.onAnimationStart")
        val screenName = DexSymbols.findClass("com.honeyspace.sdk.HoneyScreen\$Name", false, loader)
        val recents = screenName.compatibleField("RECENTS").get(null)
        val getScreen = managerType.compatibleMethod("getScreen", screenName)
        val screen = DexSymbols.findClass("com.honeyspace.sdk.HoneyScreen", false, loader)
        val getState = screen.compatibleMethod("getCurrentHoneyState")
        hooks.add(
            ModernHook.hookMethod(
                onAnimationStart,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(param: ModernHook.Param) {
                        if (failed || Looper.myLooper() != Looper.getMainLooper()) return
                        runCatching {
                            val manager = screenManager.get(param.thisObject) ?: return
                            val recentsScreen = getScreen.invoke(manager, recents) ?: return
                            val stateClassName = getState.invoke(recentsScreen)?.javaClass?.name
                            val shouldRecover =
                                RecentsTransitionStatePolicy.shouldRecoverStuckTransitionOnOpen(
                                    stateClassName,
                                    hasActiveLiveGesture = sessions.isNotEmpty(),
                                )
                            if (!shouldRecover) return
                            val controller = lastSystemController?.get() ?: return
                            val setState = setRecentScreenStateMethod ?: return
                            val normalState = recentNormalInstance ?: return
                            setState.invoke(controller, normalState)
                            HookEntry.log("RECENTS_LIVE_RECOVER_STUCK_TRANSITION source=open_delegate")
                        }.onFailure { error ->
                            HookEntry.log("RECENTS_LIVE_OPEN_RECOVERY_WARN ${error.javaClass.simpleName}: ${error.message}")
                        }
                    }
                },
            )
        )
    }

    @Throws(Exception::class)
    private fun releaseForLaunch(targetView: Method, info: Any?, reason: String?) {
        val target: View? = targetView.invoke(info) as View?
        if (target == null) return
        val root = target.getRootView()
        for (s in ArrayList<RecentsLiveTileHooks.Session?>(sessions.values)) if (
            s!!.held && s!!.boundRoot != null && root === s!!.boundRoot
        ) {
            release(reason)
            return
        }
    }

    @Throws(Exception::class)
    private fun activateSurface(s: RecentsLiveTileHooks.Session) {
        if (BuildConfig.RECENTS_LIVE_TRACE) inspect(s)
        val root: View? = recentTarget!!.invoke(systemController!!.invoke(s.manager())) as View?
        if (root != null) {
            val bottom = RecentsLiveTileHooks.navigationBottom(root)
            if (bottom <= 0 || bottom >= root.getHeight() * .1f) {
                fallback("native navigation region unavailable")
                return
            }
            val windowInsets = root.getRootWindowInsets()
            val edges = windowInsets.getInsetsIgnoringVisibility(Type.systemGestures())
            HookEntry.log("RECENTS_LIVE_NAVIGATION_REGIONS " + edges + " bottom=" + bottom)
            try {
                s.navigation =
                    RecentsNavigationGesture(
                        root.getWidth(),
                        root.getHeight(),
                        edges.left,
                        edges.right,
                        bottom,
                        ViewConfiguration.get(root.getContext()).getScaledTouchSlop(),
                    )
            } catch (unsupported: IllegalArgumentException) {
                fallback("native back region unavailable")
                return
            }
            s.navigationInjector = mainKeyInjector
            if (s.navigationInjector == null) {
                fallback("native home navigation unavailable")
                return
            }
        }
        if (!surface!!.bind(s.manager(), root, s.taskId)) fallback("unsupported live binding")
        else s.boundRoot = root
    }

    private val touchPoint = FloatArray(2)
    private val touchMatrix = Matrix()

    @Throws(Exception::class)
    private fun navigation(
        s: RecentsLiveTileHooks.Session,
        view: View,
        event: MotionEvent,
    ): RecentsNavigationGesture.Decision? {
        if (s.navigation == null) return RecentsNavigationGesture.NONE
        touchPoint[0] = event.getX()
        touchPoint[1] = event.getY()
        touchMatrix.reset()
        view.transformMatrixToGlobal(touchMatrix)
        touchMatrix.mapPoints(touchPoint)
        return s
            .navigation!!
            .event(
                event.getDownTime(),
                event.getActionMasked(),
                event.getPointerCount(),
                touchPoint[0],
                touchPoint[1],
            )
    }

    private fun releaseActivity(a: Activity, reason: String?) {
        if (a.getWindow() == null) return
        val root = a.getWindow().getDecorView()
        for (s in ArrayList<RecentsLiveTileHooks.Session?>(sessions.values)) if (
            s!!.held && s!!.boundRoot === root
        ) {
            release(reason)
            return
        }
    }

    @Throws(Exception::class)
    private fun begin(p: ModernHook.Param) {
        if (
            !NavigationPolicy.gestures(context!!) ||
                JavaBoolean.TRUE == p.args[2] ||
                JavaBoolean.TRUE == p.args[3] ||
                JavaBoolean.TRUE == p.args[4] ||
                managerDisplay!!.getInt(p.thisObject) != 0 ||
                JavaBoolean.TRUE == desktop!!.invoke(p.thisObject) ||
                sessions.containsKey(p.thisObject)
        )
            return
        val source = topSource!!.get(p.thisObject)
        val task: Any? =
            if (topTask!!.getParameterCount() == 0) topTask!!.invoke(source)
            else topTask!!.invoke(source, managerDisplay!!.getInt(p.thisObject))
        if (
            task == null ||
                task.javaClass.compatibleField("taskId").getInt(task) != p.args[0] as Int? ||
                task.javaClass.compatibleField("displayId").getInt(task) != 0 ||
                task.javaClass.compatibleField("userId").getInt(task) != Process.myUid() / 100000
        )
            return
        val config = taskConfig!!.invoke(null, task)
        if (
            config == null ||
                windowMode!!.invoke(config) as Int? != 1 ||
                activityType!!.invoke(config) as Int? != 1
        )
            return
        var owner: Any? = null
        for (cb in callbacks!!.get(p.thisObject) as MutableList<*>) for (f in
            cb!!.javaClass.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue
            f.setAccessible(true)
            val value = f.get(cb)
            if (gestureType!!.isInstance(value) && action!!.get(value) === p.thisObject) {
                check(!(owner != null && owner !== value)) { "Ambiguous live gesture owner" }
                owner = value
            }
        }
        if (
            owner == null ||
                gestureDisplay!!.getInt(owner) != 0 ||
                JavaBoolean.TRUE == gestureDesktop!!.invoke(owner)
        )
            return
        val s = RecentsLiveTileHooks.Session(p.thisObject!!, owner, nativeHold!!.getBoolean(owner))
        captureSystemController(p.thisObject)
        s.taskId = (p.args[0] as Int?)!!
        resolveLauncherPreserveBlur(s)
        if (focusMode != 0) {
            val ownerToken = focus.begin(s.taskId, focusMode)
            if (ownerToken != null) focusOwners.put(p.thisObject, ownerToken)
        }
        sessions.put(p.thisObject, s)
        gestures.put(owner, s)
        setHold!!.invoke(owner, true)
        setDiagnostic("gesture")
        HookEntry.log("RECENTS_LIVE_BEGIN native transient recents")
    }

    @Throws(Exception::class)
    private fun inspect(s: RecentsLiveTileHooks.Session) {
        val proxy = inputProxy!!.get(s.manager())
        val root: View? = recentTarget!!.invoke(systemController!!.invoke(s.manager())) as View?
        HookEntry.log(
            ("RECENTS_LIVE_STATE recentsInput=" +
                proxyRecents!!.getBoolean(proxy) +
                " homeInput=" +
                proxyHome!!.getBoolean(proxy) +
                " inputSize=" +
                proxySize!!.get(proxy) +
                " player=" +
                (appPlayer!!.get(s.manager()) != null) +
                " root=" +
                (if (root == null) "null" else root.getWidth().toString() + "x" + root.getHeight()))
        )
        if (root != null) inspectCards(root, 0)
    }

    @Throws(Exception::class)
    private fun inspectCards(v: View, depth: Int) {
        if (depth > 32) return
        if (taskViewType!!.isInstance(v)) {
            val scene: View? = taskScene!!.invoke(v) as View?
            val xy = IntArray(2)
            if (scene != null) scene.getLocationOnScreen(xy)
            var metadata: String = ""
            if (scene != null) {
                val data: MutableList<*>? =
                    scene.javaClass.compatibleMethod("getTaskSceneData").invoke(scene)
                        as MutableList<*>?
                for (datum in data!!) {
                    val bitmap = datum!!.javaClass.compatibleMethod("getThumbnail").invoke(datum)
                    metadata +=
                        (" snapshot=" +
                            (if (bitmap is Bitmap)
                                bitmap.getWidth().toString() + "x" + bitmap.getHeight()
                            else "none") +
                            " rotation=" +
                            datum!!.javaClass.compatibleMethod("getRotation").invoke(datum) +
                            " real=" +
                            datum!!.javaClass.compatibleMethod("isRealSnapshot").invoke(datum) +
                            " locked=" +
                            datum!!.javaClass.compatibleMethod("getAppLocked").invoke(datum))
                }
                metadata +=
                    (" contextRotation=" +
                        scene.getContext().getDisplay().getRotation() +
                        " rootRotation=" +
                        scene.getRootView().getDisplay().getRotation())
            }
            HookEntry.log(
                ("RECENTS_LIVE_CARD id=" +
                    taskId!!.invoke(v) +
                    " visible=" +
                    v.getVisibility() +
                    " alpha=" +
                    v.getAlpha() +
                    " scene=" +
                    (if (scene == null) "null"
                    else
                        xy[0].toString() +
                            "," +
                            xy[1] +
                            " " +
                            scene.getWidth() +
                            "x" +
                            scene.getHeight()) +
                    metadata)
            )
            return
        }
        if (v is ViewGroup)
            for (i in 0 until v.getChildCount()) inspectCards(v.getChildAt(i), depth + 1)
    }

    @Throws(Exception::class)
    private fun end(s: RecentsLiveTileHooks.Session?) {
        if (s == null) return
        if (activePreserveSession === s) activePreserveSession = null
        HomeFolderBridgeBlur.clear("session_end")
        focus.end(focusOwners.remove(s.manager()))
        if (surface != null) surface!!.clear()
        gestures.remove(s.gesture())
        setHold!!.invoke(s.gesture(), s.originalHold())
        setDiagnostic(if (enabled) "ready" else "off")
        HookEntry.log("RECENTS_LIVE_END native invalidation")
    }

    private fun unwrapActivity(context: Context?): Activity? {
        var current = context
        var guard = 0
        while (current != null && guard++ < 16) {
            if (current is Activity) return current
            current = (current as? android.content.ContextWrapper)?.baseContext
        }
        return null
    }

    private fun isLauncherActivity(a: Activity): Boolean =
        (recentsType == null || !recentsType!!.isInstance(a)) &&
            a.javaClass.simpleName.contains("Launcher", ignoreCase = true)

    private fun trackActivity(a: Activity) {
        if (recentsType != null && recentsType!!.isInstance(a)) {
            lastRecentsActivity = java.lang.ref.WeakReference(a)
        } else if (isLauncherActivity(a)) {
            lastLauncherActivity = java.lang.ref.WeakReference(a)
        }
    }

    private fun resolveLauncherPreserveBlur(s: Session) {
        val spec = lastLauncherBlurSpec
        if (lastLauncherHadBlur && spec != null && spec.isEffective) {
            s.preserveLauncherBlur = true
            activePreserveSession = s
            HomeFolderBridgeBlur.activate(spec, hookClassLoader)
            HookEntry.log(
                "RECENTS_LIVE_PRESERVE_FOLDER_BLUR active=true radius=${spec.radius} " +
                    "alpha=${spec.alpha255} hasCurve=${spec.colorCurve != null}",
            )
        } else {
            lastLauncherHadBlur = false
            activePreserveSession = null
            HomeFolderBridgeBlur.clear("launcher_no_blur")
        }
    }

    private fun handleViewRootDispatchBlurRegions(p: ModernHook.Param, regionsArgIndex: Int) {
        val getView = viewRootGetViewMethod ?: return
        val vri = p.thisObject ?: return
        val rootView = runCatching { getView.invoke(vri) as? View }.getOrNull() ?: return
        val regions = p.args.getOrNull(regionsArgIndex)
        val regionArray = regions as? Array<*>
        val regionCount = regionArray?.size ?: 0
        val ownerActivity = unwrapActivity(rootView.context)

        val launcherDecor = lastLauncherActivity?.get()?.window?.decorView
        val isLauncherRoot =
            (launcherDecor != null && rootView === launcherDecor) ||
                (ownerActivity != null && isLauncherActivity(ownerActivity))
        if (isLauncherRoot) {
            if (ownerActivity != null) {
                lastLauncherActivity = java.lang.ref.WeakReference(ownerActivity)
            }
            if (regionCount > 0 && regionArray != null) {
                val extracted = extractBlurSpecFromRegions(
                    regions = regionArray,
                    rootWidth = rootView.width,
                    rootHeight = rootView.height,
                )
                if (extracted != null) {
                    lastLauncherHadBlur = true
                    val prev = lastLauncherBlurSpec
                    val mergedCurve =
                        extracted.colorCurve
                            ?: if (prev != null && prev.radius == extracted.radius) prev.colorCurve else null
                    lastLauncherBlurSpec = extracted.copy(colorCurve = mergedCurve)
                    rootView.post { captureLauncherDrawableBlurSpec(rootView) }
                } else if (launcherResumed || (rootView.isShown && rootView.hasWindowFocus())) {
                    // ウィジェットや検索バーなど部分ブラーのみの場合は全画面フォルダブラー扱いにしない。
                    lastLauncherHadBlur = false
                    lastLauncherBlurSpec = null
                }
            } else if (launcherResumed || (rootView.isShown && rootView.hasWindowFocus())) {
                lastLauncherHadBlur = false
                lastLauncherBlurSpec = null
            }
            return
        }

        val recentsDecor =
            foregroundRecents?.window?.decorView ?: lastRecentsActivity?.get()?.window?.decorView
        val isRecentsRoot =
            (recentsDecor != null && rootView === recentsDecor) ||
                (ownerActivity != null && recentsType != null && recentsType!!.isInstance(ownerActivity))
        if (!isRecentsRoot) return

        // ライブカード表示中は OneUiRecentsWallpaperBlur が背景ブラーを単独担当するため、
        // One UI の WallpaperBlurView が再設定したネイティブブラー領域を抑止して二重ブラー・二重 ColorCurve を防ぎつつ、
        // 最新の半径・透過率・ColorCurve を独自レイヤーへ動的に同期する。
        val liveSurface = surface
        if (liveSurface != null && liveSurface.isSuppressingNativeBlur()) {
            if (regionCount > 0 && regionArray != null) {
                val liveSpec = extractBlurSpecFromRegions(
                    regions = regionArray,
                    rootWidth = rootView.width,
                    rootHeight = rootView.height,
                )
                if (liveSpec != null) {
                    liveSurface.syncLiveBlurFromRegions(
                        radius = liveSpec.radius,
                        alpha255 = liveSpec.alpha255,
                        colorCurve = liveSpec.colorCurve,
                    )
                }
                val emptyArray = emptyBlurRegionArrayFor(regions)
                if (emptyArray != null) {
                    p.args[regionsArgIndex] = emptyArray
                }
            }
            return
        }

        val session = activePreserveSession ?: return
        // 壁紙リーシュ直上の橋渡しブラーが表示中のあいだ、RecentsActivity 側の中途半端なブラーによる
        // 二重ブラーを防ぐ。ホールド確定 (session.held=true) で自動的に解除される。
        if (
            HomeFolderBridgeBlurPolicy.shouldSuppressRecentsBlur(
                preserveLauncherBlur = session.preserveLauncherBlur,
                sessionHeld = session.held,
                bridgeShowing = HomeFolderBridgeBlur.isShowing(),
                incomingRegionCount = regionCount,
            )
        ) {
            val emptyArray = emptyBlurRegionArrayFor(regions)
            if (emptyArray != null) {
                p.args[regionsArgIndex] = emptyArray
            }
        }
    }

    private fun extractBlurSpecFromRegions(
        regions: Array<*>,
        rootWidth: Int,
        rootHeight: Int,
    ): HomeFolderBridgeBlurPolicy.BlurSpec? {
        var best: HomeFolderBridgeBlurPolicy.BlurSpec? = null
        for (region in regions) {
            if (region == null) continue
            if (!blurRegionClassInspected) {
                inspectBlurRegionClass(region.javaClass)
            }
            val rect = runCatching { blurRegionRectField?.get(region) as? Rect }.getOrNull()
            if (rect != null && rootWidth > 0 && rootHeight > 0) {
                if (
                    !HomeFolderBridgeBlurPolicy.isFullScreenBlurRegion(
                        regionWidth = rect.width(),
                        regionHeight = rect.height(),
                        rootWidth = rootWidth,
                        rootHeight = rootHeight,
                    )
                ) {
                    continue
                }
            }
            val radius = runCatching { blurRegionRadiusField?.getInt(region) }.getOrNull() ?: continue
            val alphaFloat = runCatching { blurRegionAlphaField?.getFloat(region) }.getOrNull() ?: 1f
            val curve = runCatching { blurRegionColorCurveField?.get(region) }.getOrNull()
            val candidate =
                HomeFolderBridgeBlurPolicy.buildSpec(
                    radius = radius,
                    alpha255 = HomeFolderBridgeBlurPolicy.normalizeRegionAlphaTo255(alphaFloat),
                    colorCurve = curve,
                ) ?: continue
            if (best == null || candidate.radius > best.radius) {
                best = candidate
            }
        }
        return best
    }

    private fun inspectBlurRegionClass(regionClass: Class<*>) {
        blurRegionClassInspected = true
        runCatching {
            val fields = regionClass.declaredFields
            blurRegionRadiusField =
                fields.firstOrNull {
                    (it.name == "blurRadius" || it.name == "mBlurRadius") &&
                        it.type == Int::class.javaPrimitiveType
                }?.apply { isAccessible = true }
            blurRegionAlphaField =
                fields.firstOrNull {
                    (it.name == "alpha" || it.name == "mAlpha") &&
                        it.type == Float::class.javaPrimitiveType
                }?.apply { isAccessible = true }
            blurRegionColorCurveField =
                fields.firstOrNull {
                    it.name.contains("Curve", ignoreCase = true) ||
                        it.type.name.contains("ColorCurve", ignoreCase = true)
                }?.apply { isAccessible = true }
            blurRegionRectField =
                fields.firstOrNull {
                    (it.name == "rect" || it.name == "mRect") &&
                        it.type == Rect::class.java
                }?.apply { isAccessible = true }
        }
    }

    private fun captureLauncherDrawableBlurSpec(rootView: View) {
        val drawableType = blurDrawableType ?: return
        val radiusField = blurDrawableRadiusField ?: return
        if (!rootView.isAttachedToWindow || rootView.width <= 0 || rootView.height <= 0) return
        val best = findMaxLauncherBlurDrawable(rootView, rootView, drawableType, radiusField, 0)
        if (best != null && lastLauncherHadBlur) {
            val prev = lastLauncherBlurSpec
            lastLauncherBlurSpec = best
            if (prev == null || prev.radius != best.radius || (prev.colorCurve == null && best.colorCurve != null)) {
                HookEntry.log(
                    "RECENTS_LIVE_LAUNCHER_BLUR_CAPTURED radius=${best.radius} " +
                        "alpha=${best.alpha255} hasCurve=${best.colorCurve != null}",
                )
            }
        } else if (best == null) {
            // ルート全体に有効な全画面 BackgroundBlurDrawable が存在しない場合（通常ホームのウィジェットのみ等）は
            // 誤ってフォルダブラー橋渡しを発動させないよう確実にクリアする。
            lastLauncherHadBlur = false
            lastLauncherBlurSpec = null
        }
    }

    private fun findMaxLauncherBlurDrawable(
        root: View,
        view: View,
        drawableType: Class<*>,
        radiusField: Field,
        depth: Int,
    ): HomeFolderBridgeBlurPolicy.BlurSpec? {
        if (depth > 32) return null
        var best: HomeFolderBridgeBlurPolicy.BlurSpec? = null
        val drawable = view.background
        if (
            drawable != null &&
                drawableType.isInstance(drawable) &&
                view.width >= root.width * 0.9f &&
                view.height >= root.height * 0.9f
        ) {
            val radius = runCatching { radiusField.getInt(drawable) }.getOrDefault(0)
            val alpha =
                runCatching { blurDrawableAlphaField?.getInt(drawable) }
                    .getOrNull() ?: HomeFolderBridgeBlurPolicy.DEFAULT_ALPHA_255
            val curve = runCatching { blurDrawableColorCurveField?.get(drawable) }.getOrNull()
            best = HomeFolderBridgeBlurPolicy.buildSpec(radius, alpha, curve)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val childBest =
                    findMaxLauncherBlurDrawable(root, view.getChildAt(i), drawableType, radiusField, depth + 1)
                if (childBest != null && (best == null || childBest.radius > best.radius)) {
                    best = childBest
                }
            }
        }
        return best
    }

    private fun emptyBlurRegionArrayFor(regions: Any?): Any? {
        val cached = cachedEmptyBlurRegions
        if (cached != null) return cached
        val componentType = regions?.javaClass?.componentType ?: return null
        val empty = java.lang.reflect.Array.newInstance(componentType, 0)
        cachedEmptyBlurRegions = empty
        return empty
    }

    private fun isRecentsScrolling(taskView: View): Boolean {
        val parent = taskView.getParent() ?: return false
        return runCatching {
            val state = parent.javaClass.getMethod("getScrollState").invoke(parent) as? Int
            state != null && state != 0
        }.getOrDefault(false)
    }

    private fun completeLiveReturn(s: RecentsLiveTileHooks.Session) {
        if (releasing || sessions.get(s.manager()) != s) return
        releasing = true
        try {
            HomeFolderBridgeBlur.clear("live_return_done")
            focus.end(focusOwners.remove(s.manager()))
            setHold!!.invoke(s.gesture(), s.originalHold())
            surface?.clear(immediate = true)
            sessions.remove(s.manager())
            gestures.remove(s.gesture())
            finishControllerMethod!!.invoke(s.manager(), false, false)
            setDiagnostic(if (enabled) "ready" else "off")
            HookEntry.log("RECENTS_LIVE_RETURN_DONE taskId=${s.taskId}")
        } catch (t: Throwable) {
            HookEntry.log("RECENTS_LIVE_RETURN_ERROR $t")
            runCatching { finish!!.invoke(s.manager()) }
        } finally {
            releasing = false
        }
    }

    private fun release(reason: String?) {
        if (releasing) return
        if (sessions.isEmpty()) {
            setDiagnostic(if (enabled) "ready" else "off")
            return
        }
        for (owner in ArrayList<RecentsFocusClient.Lease?>(focusOwners.values)) focus.end(owner)
        focusOwners.clear()
        releasing = true
        activePreserveSession = null
        HomeFolderBridgeBlur.clear("release_${reason ?: "unknown"}")
        if (surface != null) surface!!.clear()
        try {
            for (s in ArrayList<RecentsLiveTileHooks.Session?>(sessions.values)) try {
                setHold!!.invoke(s!!.gesture(), s!!.originalHold())
                finish!!.invoke(s!!.manager())
            } catch (t: Throwable) {
                HookEntry.log("RECENTS_LIVE_RELEASE_ERROR " + t)
            }
            sessions.clear()
            gestures.clear()
            setDiagnostic(if (enabled) "ready" else "off")
            HookEntry.log("RECENTS_LIVE_RELEASE " + reason)
        } finally {
            releasing = false
        }
    }

    private fun fallback(reason: String?) {
        release(reason)
        setDiagnostic("unavailable:" + reason)
    }

    fun setEnabled(value: Boolean) {
        if (hooks.isEmpty()) {
            enabled = false
            setDiagnostic("unavailable")
            return
        }
        val next: Boolean = value && !failed
        if (next == enabled) return
        enabled = next
        if (!enabled) release("disabled") else if (sessions.isEmpty()) setDiagnostic("ready")
    }

    fun diagnostic(): String {
        return diagnostic
    }

    internal fun idleForHotReload() = sessions.isEmpty() && !releasing && foregroundRecents == null

    fun uninstall() {
        enabled = false
        release("uninstall")
        recentsStartedManagers.clear()
        lastSystemController = null
        HomeFolderBridgeBlur.clear("uninstall")
        for (h in hooks) try {
            h!!.unhook()
        } catch (ignored: Throwable) {}
        hooks.clear()
        if (surface != null) {
            surface!!.uninstall()
            surface = null
        }
        if (context != null)
            try {
                context!!.unregisterReceiver(screenOff)
            } catch (ignored: Throwable) {}
        context = null
        if (application != null) {
            application!!.unregisterActivityLifecycleCallbacks(lifecycle)
            application = null
        }
        foregroundRecents = null
        mainKeyInjector = null
    }

    private fun interface Action {
        @Throws(Exception::class) fun run(p: ModernHook.Param?)
    }

    private inline fun runHook(p: ModernHook.Param, action: () -> Unit) {
        if (
            !enabled ||
                failed ||
                p.hasThrowable() ||
                Looper.myLooper() != Looper.getMainLooper()
        )
            return
        try {
            action()
        } catch (t: Throwable) {
            failed = true
            error = t.javaClass.getSimpleName()
            uninstall()
            setDiagnostic("error:" + t.javaClass.getSimpleName())
            HookEntry.log("RECENTS_LIVE_DISABLED " + t)
        }
    }

    private fun hook(method: Method?, after: Boolean, action: RecentsLiveTileHooks.Action) {
        hooks.add(
            ModernHook.hookMethod(
                method!!,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(p: ModernHook.Param) {
                        if (!after) runHook(p) { action.run(p) }
                    }

                    override fun afterHookedMethod(p: ModernHook.Param) {
                        if (after) runHook(p) { action.run(p) }
                    }
                },
            )
        )
    }

    companion object {
        @JvmStatic
        private fun navigationBottom(root: View): Int {
            val insets = root.getRootWindowInsets()
            return if (insets == null) 0
            else
                insets
                    .getInsetsIgnoringVisibility(
                        Type.navigationBars() or Type.mandatorySystemGestures()
                    )
                    .bottom
        }

        @JvmStatic
        @Throws(Exception::class)
        private fun type(l: ClassLoader?, n: String?): Class<*>? {
            return DexSymbols.findClass(n, false, l)
        }

        @JvmStatic
        @Throws(Exception::class)
        private fun field(c: Class<*>, n: String?, t: Class<*>?): Field? {
            val f = c.compatibleDeclaredField(n)
            check(f.getType() == t) { "Live field changed: " + n }
            f.setAccessible(true)
            return f
        }

        @JvmStatic
        @Throws(Exception::class)
        private fun method(c: Class<*>, n: String?, t: Class<*>?, vararg p: Class<*>?): Method? {
            val m = c.compatibleDeclaredMethod(n, *p)
            check(m.getReturnType() == t) { "Live method changed: " + n }
            m.setAccessible(true)
            return m
        }
    }
}
