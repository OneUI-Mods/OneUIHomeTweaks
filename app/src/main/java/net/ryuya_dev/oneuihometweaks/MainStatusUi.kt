package net.ryuya_dev.oneuihometweaks

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings.Global
import android.widget.LinearLayout

/** Create and refresh the diagnostics cards only while their tab is in use. */
internal class MainStatusUi(
    private val context: Context,
    container: LinearLayout,
    private val prefs: SharedPreferences,
) {
    private val cards = intArrayOf(
        R.string.scope_home, R.string.volume_theme, R.string.scope_preview, R.string.recents_hide_bar,
        R.string.mode_local, R.string.clock_date_left, R.string.diy_icon_grid, R.string.recents_live_tile,
        R.string.recents_focus_mode,
    ).map { title -> HookStatusCard(context, title).also(container::addView) }
    private val reports = context.getSharedPreferences("host_status", Context.MODE_PRIVATE)
    private val boot by lazy(LazyThreadSafetyMode.NONE) {
        Global.getInt(context.contentResolver, Global.BOOT_COUNT, -1)
    }

    fun refresh(requested: Long) {
        val now = SystemClock.elapsedRealtime()
        val enabled = prefs.getBoolean("enabled", true)
        val systemUi = "com.android.systemui"
        val dateOn = enabled && prefs.getBoolean("systemui_enabled", true) && prefs.getBoolean("clock_date_left", false)
        val dateKey = "$systemUi.clock_date"
        val dateState = if (!dateOn) "OFF" else usableState(dateKey, now, requested).ifEmpty {
            usableState(systemUi, now, requested).takeIf { it == "CRASH_GUARD" || it == "UNSUPPORTED" }.orEmpty()
        }
        cards[5].update(label(dateState, dateOn), dateState, dateOn, detail(dateKey, dateState, dateOn))
        val hosts = ConfigProvider.HOSTS.orEmpty()
        val hostSwitches = ConfigProvider.HOST_SWITCHES.orEmpty()
        val hostCards = ConfigProvider.HOST_STATUS_CARDS!!
        for (index in hosts.indices) {
            val host = checkNotNull(hosts[index])
            val on = enabled && prefs.getBoolean(hostSwitches[index], true)
            val state = usableState(host, now, requested)
            cards[hostCards[index]].update(label(state, on), state, on, detail(host, state, on))
            if (index == 0) refreshHome(state, on, reports.getString("$host.detail", "").orEmpty())
        }
    }

    private fun usableState(key: String, now: Long, requested: Long): String {
        val state = reports.getString("$key.state", "").orEmpty()
        return state.takeIf {
            StatusFreshness.usable(it, reports.getInt("$key.boot", -1), boot,
                reports.getLong("$key.elapsed", 0), now, requested)
        }.orEmpty()
    }

    private fun detail(key: String, state: String, on: Boolean): String =
        if (on && state.isNotEmpty()) reports.getString("$key.detail", "").orEmpty() else ""

    private fun refreshHome(state: String, enabled: Boolean, detail: String) {
        val gridOn = enabled && prefs.getBoolean("diy_icon_grid", false)
        val grid = when {
            !gridOn -> "OFF"
            state != "ACTIVE" -> state
            "diyGrid=error:" in detail -> "ERROR"
            "diyGrid=active" in detail -> state
            else -> ""
        }
        cards[6].update(label(grid, gridOn), grid, gridOn,
            if (gridOn && grid.isNotEmpty()) detail.from("diyGrid=") else "")

        val localOn = enabled && prefs.getInt("label", ColorPolicy.LOCAL) == ColorPolicy.LOCAL
        val local = when {
            !localOn -> "OFF"
            state != "ACTIVE" -> state
            "localLabels=error:" in detail -> "ERROR"
            "localLabels=unavailable" in detail -> "UNSUPPORTED"
            "wallpaper=static" in detail -> "OFF"
            "localLabels=geometry-skipped" in detail -> "UNSUPPORTED"
            "localLabels=active" in detail -> state
            else -> ""
        }
        cards[4].update(label(local, localOn), local, localOn,
            if (localOn && local.isNotEmpty()) detail.from("localLabels=").substringBefore(';') else "")

        val liveOn = enabled && prefs.getBoolean("recents_live_tile", false)
        val liveDetail = if ("liveRecents=" in detail) detail.from("liveRecents=").substringBefore(';') else ""
        val live = when {
            !liveOn -> "OFF"
            state != "ACTIVE" -> state
            "unavailable" in liveDetail -> "UNSUPPORTED"
            "error:" in liveDetail -> "ERROR"
            liveDetail.endsWith("=held") || liveDetail.endsWith("=ready") || liveDetail.endsWith("=gesture") -> state
            else -> ""
        }
        val liveLabel = if (liveOn && live == "ACTIVE" && !liveDetail.endsWith("=held")) R.string.status_ready
            else label(live, liveOn)
        cards[7].update(liveLabel, live, liveOn, if (liveOn) liveDetail else "")

        val barOn = enabled && prefs.getBoolean("recents_hide_bar", false)
        val bar = when {
            !barOn -> "OFF"
            state != "ACTIVE" -> state
            "recentsBar=unavailable" in detail -> "UNSUPPORTED"
            "recentsBar=error:" in detail -> "ERROR"
            "recentsBar=buttons-skipped" in detail || "recentsBar=system" in detail -> "OFF"
            "recentsBar=ready" in detail || "recentsBar=hidden" in detail -> state
            else -> ""
        }
        val barDetail = when {
            !barOn || bar.isEmpty() -> ""
            "recentsBar=buttons-skipped" in detail -> context.getString(R.string.recents_bar_buttons)
            "recentsBar=system" in detail -> context.getString(R.string.recents_bar_system)
            else -> detail.from("recentsBar=")
        }
        cards[3].update(label(bar, barOn), bar, barOn, barDetail)
    }

    fun updateFocus(on: Boolean, state: String?) {
        val label = when {
            !on -> R.string.status_off
            state == null -> R.string.status_unconfirmed
            state == "ready" -> R.string.status_ready
            state == "state-dispatched" -> R.string.focus_dispatched
            state == "disarmed" -> R.string.focus_disarmed
            state == "backend-missing" -> R.string.focus_backend_missing
            else -> R.string.status_error
        }
        val visual = if (!on) "OFF" else when (state) {
            null -> ""
            "ready", "state-dispatched" -> "ACTIVE"
            "disarmed" -> "OFF"
            "backend-missing" -> "UNSUPPORTED"
            else -> "ERROR"
        }
        cards[8].update(label, visual, on, if (on) context.getString(R.string.recents_focus_note) else "")
    }

    private fun label(state: String, on: Boolean): Int {
        if (!on) return R.string.status_off
        return when (state) {
            "ACTIVE" -> R.string.status_active
            "OFF" -> R.string.status_unused
            "CRASH_GUARD" -> R.string.status_guard
            "UNSUPPORTED" -> R.string.status_unsupported
            "ERROR" -> R.string.status_error
            else -> R.string.status_unconfirmed
        }
    }

    private fun String.from(prefix: String): String = substring(indexOf(prefix).coerceAtLeast(0))
}
