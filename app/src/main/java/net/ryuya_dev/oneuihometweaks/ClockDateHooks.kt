package net.ryuya_dev.oneuihometweaks

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.view.View
import android.widget.TextView
import dev.ryuya.xposedkit.snapshotKeys
import net.ryuya_dev.oneuihometweaks.compat.DexSymbols
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.WeakHashMap
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmStatic

/* 純正のステータスバー時計が表示すると決めた日付だけを並び替える。 */
class ClockDateHooks {
    private val main: Handler = Handler(Looper.getMainLooper())
    private val clocks: MutableMap<TextView?, Boolean?> = WeakHashMap<TextView?, Boolean?>()
    private val hooks: MutableList<ModernHook.Handle?> = ArrayList<ModernHook.Handle?>()
    private var context: Context? = null
    private val worker = BackgroundExecutors.serial("OneUiClockDateConfig")
    private var stopObserving: (() -> Unit)? = null
    private var notifyTime: Method? = null
    private var dateText: Method? = null
    private var lastSound: Field? = null
    private var timeText: Field? = null
    private var spokenTime: Field? = null
    private var enabled: Boolean = false
    @Volatile private var failed: Boolean = false
    private var lastReport: String = ""

    fun install(app: Context, loader: ClassLoader?) {
        context = app
        try {
            if (!DexSymbols.hasFeatureProof(loader, ClockDateDiscovery.PROOF))
                throw UnsupportedOperationException("Clock date DEX contract absent")
            val clock = Class.forName(ClockDateDiscovery.CLOCK, false, loader)
            val sound = Class.forName(ClockDateDiscovery.SOUND, false, loader)
            if (!TextView::class.java.isAssignableFrom(clock) || clock.classLoader !== loader ||
                sound.classLoader !== loader
            ) throw UnsupportedOperationException("Clock class loader or view type changed")
            notifyTime = clock.getDeclaredMethod("notifyTimeChanged", sound)
            dateText = clock.getDeclaredMethod("getDateText", sound)
            lastSound = clock.getDeclaredField("lastQSClockBellSound")
            timeText = sound.getDeclaredField("TimeText")
            spokenTime = sound.getDeclaredField("TimeContentDescription")
            if (
                notifyTime!!.returnType != Void.TYPE ||
                    dateText!!.returnType != String::class.java ||
                    lastSound!!.getType() != sound ||
                    timeText!!.getType() != String::class.java ||
                    spokenTime!!.getType() != String::class.java
            )
                throw UnsupportedOperationException("Clock date contract changed")
            listOf(notifyTime, dateText, lastSound, timeText, spokenTime)
                .forEach { requireNotNull(it).isAccessible = true }
            hooks.add(
                ModernHook.hookMethod(
                    notifyTime!!,
                    object : ModernHook.Callback() {
                        override fun afterHookedMethod(p: ModernHook.Param) {
                            if (
                                failed ||
                                    p.hasThrowable() ||
                                    (p.thisObject !is TextView) ||
                                    Looper.myLooper() != Looper.getMainLooper()
                            )
                                return
                            try {
                                track(p.thisObject as TextView)
                                if (enabled) reorder(p.thisObject as TextView, p.args[0])
                            } catch (error: Throwable) {
                                disable(error)
                            }
                        }
                    },
                )
            )
            hooks.add(
                ModernHook.hookMethod(
                    clock.getDeclaredMethod("onAttachedToWindow"),
                    object : ModernHook.Callback() {
                        override fun afterHookedMethod(p: ModernHook.Param) {
                            if (failed || p.hasThrowable()) return
                            val view = p.thisObject as? TextView ?: return
                            track(view)
                            main.post { refreshClock(view) }
                        }
                    },
                )
            )
            fun requestRead() {
                if (!failed) runCatching { worker.execute { readConfig() } }
            }
            val observer = object : ContentObserver(main) {
                override fun onChange(self: Boolean, uri: Uri?) = requestRead()
            }
            stopObserving = {
                runCatching { app.contentResolver.unregisterContentObserver(observer) }
            }
            ModernHook.onGenerationRetired {
                failed = true
                enabled = false
                worker.shutdown()
                stopObserving?.invoke()
                for (view in clocks.snapshotKeys()) if (view != null) refreshClock(view, restoring = true)
            }
            ModernHook.afterGenerationActivation {
                if (failed) return@afterGenerationActivation
                try {
                    for (view in SystemUiLiveObjects.snapshot("clock")) if (view is TextView) track(view)
                    app.contentResolver.registerContentObserver(ConfigProvider.URI!!, false, observer)
                    requestRead()
                } catch (error: Throwable) {
                    disable(error)
                }
            }
            HookEntry.log("CLOCK_DATE_READY native notifyTimeChanged + getDateText")
        } catch (error: Throwable) {
            disable(error)
        }
    }

    private fun readConfig() {
        if (failed) return
        try {
            context!!
                .getContentResolver()
                .query(ConfigProvider.URI!!, null, null, null, null)
                .use { c ->
                    check(!(c == null || !c.moveToFirst())) { "No configuration" }
                    val on: Boolean =
                        c.getInt(c.getColumnIndexOrThrow("enabled")) != 0 &&
                            c.getInt(c.getColumnIndexOrThrow("systemui_enabled")) != 0 &&
                            c.getInt(c.getColumnIndexOrThrow("clock_date_left")) != 0
                    main.post(
                        Runnable {
                            if (failed) return@Runnable
                            enabled = on
                            lastReport = "" // 設定通知のたびにフックの状態を報告する。
                            report(
                                if (on) "ACTIVE" else "OFF",
                                if (on) "Clock date ready" else "Native clock order",
                            )
                            for (clock in clocks.snapshotKeys()) if (clock != null) refreshClock(clock)
                        }
                    )
                }
        } catch (error: Throwable) {
            main.post(
                Runnable {
                    if (failed) return@Runnable
                    enabled = false
                    for (clock in clocks.snapshotKeys()) if (clock != null) refreshClock(clock)
                    report("ERROR", "Clock configuration unavailable; native order restored")
                }
            )
        }
    }

    private fun track(view: TextView) {
        if (clocks.put(view, true) == null) SystemUiLiveObjects.track("clock", view)
    }

    private fun refreshClock(view: TextView, restoring: Boolean = false) {
        if ((!restoring && failed) || !view.isAttachedToWindow()) return
        try {
            val sound = lastSound!!.get(view)
            if (sound != null) notifyTime!!.invoke(view, sound)
        } catch (error: Throwable) {
            disable(error)
        }
    }

    @Throws(ReflectiveOperationException::class)
    private fun reorder(view: TextView, sound: Any?) {
        if (
            !view.isAttachedToWindow() ||
                view.getDisplay() == null ||
                view.getDisplay().getDisplayId() != 0
        )
            return
        if (view.getLayoutDirection() != View.LAYOUT_DIRECTION_LTR) {
            report("UNSUPPORTED", "RTL clock keeps native order")
            return
        }
        val date: String? = dateText!!.invoke(view, sound) as String?
        val time: String? = timeText!!.get(sound) as String?
        val spoken: String? = spokenTime!!.get(sound) as String?
        val original = view.getText()
        val parts = ClockDateOrder.parts(original.toString(), time, spoken, date)
        if (parts == null) {
            // 日付が非表示の時は時刻だけを維持し、QuickStar の設定を尊重する。
            val hidden: Boolean = original.toString() == time || original.toString() == spoken
            report(
                if (hidden) "ACTIVE" else "UNSUPPORTED",
                if (hidden) "Date hidden by system settings"
                else "Unrecognized native clock format; unchanged",
            )
            return
        }
        view.setText(ClockDateHooks.move(original, parts))
        val description = view.getContentDescription()
        if (description != null) {
            val spokenParts = ClockDateOrder.parts(description.toString(), spoken, spoken, date)
            if (spokenParts != null)
                view.setContentDescription(ClockDateHooks.move(description, spokenParts))
        }
        report("ACTIVE", "Date before time; native date visibility and format retained")
    }

    private fun disable(error: Throwable) {
        if (failed) return
        failed = true
        enabled = false
        worker.shutdown()
        stopObserving?.invoke()
        for (hook in hooks) try {
            hook!!.unhook()
        } catch (ignored: Throwable) {}
        // フック解除後に標準の文字列を再生成し、時刻の取得元やシステム設定は変更しない。
        main.post(
            Runnable {
                for (view in clocks.snapshotKeys()) {
                    if (view == null) continue
                    try {
                        val sound = lastSound?.get(view) ?: continue
                        if (view.isAttachedToWindow) notifyTime?.invoke(view, sound)
                    } catch (ignored: Throwable) {}
                }
                report(
                    if (error is UnsupportedOperationException) "UNSUPPORTED" else "ERROR",
                    "Clock date disabled: " + error.javaClass.getSimpleName(),
                )
            }
        )
        HookEntry.log("CLOCK_DATE_DISABLED " + error)
    }

    private fun report(state: String?, detail: String?) {
        val next: String = state + ":" + detail
        if (next == lastReport) return
        lastReport = next
        HostStatus.reportFeature(context, "clock_date", state, detail, BuildConfig.VERSION_CODE)
        HookEntry.log("CLOCK_DATE " + next)
    }

    companion object {
        @JvmStatic
        private fun move(original: CharSequence, parts: ClockDateOrder.Parts): CharSequence? {
            return SpannableStringBuilder()
                .append(original, parts.dateStart, original.length)
                .append(original, parts.timeEnd, parts.dateStart)
                .append(original, 0, parts.timeEnd)
        }
    }
}
