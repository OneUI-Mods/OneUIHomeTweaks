package net.ryuya_dev.oneuihometweaks

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import kotlin.jvm.Synchronized

/*
 * ホームが見つけた接続先を管理する。一般アプリからの登録や利用は許可しない。
 */
class RecentsFocusRegistry(context: Context) {
    private val context: Context
    private val anchor: IBinder = Binder()
    private var backend: IBinder? = null
    private var viaTaskManager = false

    init {
        this.context = context
    }

    @Synchronized
    @Throws(Exception::class)
    fun register(data: Bundle?): Bundle {
        val candidate: IBinder? = if (data == null) null else data.getBinder("backend")
        require(!(candidate == null || !candidate.isBinderAlive())) { "Live backend required" }
        val transport = data?.getBoolean(RecentsFocusWire.TASK_MANAGER) == true
        val previous = backend
        val status = checkNotNull(RecentsFocusWire.call(candidate, RecentsFocusWire.STATUS, null, transport))
        val current = syncLauncherRetention(candidate, transport, syncFocusMode(candidate, transport, status))
        backend = candidate
        viaTaskManager = transport
        val result = Bundle()
        result.putBinder("anchor", anchor)
        result.putBoolean("changed", previous != candidate || current !== status)
        return result
    }

    @Synchronized
    fun status(): Bundle? {
        try {
            if (backend != null)
                return RecentsFocusWire.call(backend!!, RecentsFocusWire.STATUS, null, viaTaskManager)
        } catch (ignored: Exception) {
            backend = null
        }
        val result = Bundle()
        result.putString("state", "backend-missing")
        return result
    }

    @Synchronized
    fun apply(): Bundle? {
        val endpoint = backend ?: return status()
        val transport = viaTaskManager
        try {
            val status = RecentsFocusWire.call(endpoint, RecentsFocusWire.STATUS, null, transport)
            return syncLauncherRetention(endpoint, transport, syncFocusMode(endpoint, transport, status))
        } catch (_: Exception) {
            backend = null
            return status()
        }
    }

    private fun syncFocusMode(endpoint: IBinder, transport: Boolean, status: Bundle?): Bundle? {
        if (status == null || status.getString("state") !in setOf("disarmed", "ready", "state-dispatched")) {
            return status
        }
        val p = context.getSharedPreferences(ConfigProvider.PREFS, Context.MODE_PRIVATE)
        val mode =
            if (
                p.getBoolean("enabled", true) &&
                    p.getBoolean("home_enabled", true) &&
                    p.getBoolean("recents_live_tile", false)
            )
                RecentsFocusPolicy.mode(p.getInt("recents_focus_mode", 0))
            else 0
        if (!status.containsKey("mode") || status.getInt("mode") == mode) return status
        return RecentsFocusWire.call(
            endpoint,
            if (mode == 0) RecentsFocusWire.STOP else RecentsFocusWire.ARM,
            Bundle().apply { putInt("mode", mode) },
            transport,
        )
    }

    private fun syncLauncherRetention(endpoint: IBinder, transport: Boolean, status: Bundle?): Bundle? {
        val homeKey = StockLauncherActivityRetention.HOME_KEY
        val recentsKey = StockLauncherActivityRetention.RECENTS_KEY
        if (status == null) return null
        val retention = status.containsKey(homeKey) && status.containsKey(recentsKey)
        val snapshots = status.containsKey(StockSnapshotCacheTrim.KEY)
        if (!retention && !snapshots) return status
        val p = context.getSharedPreferences(ConfigProvider.PREFS, Context.MODE_PRIVATE)
        val homeEnabled = p.getBoolean("enabled", true) && p.getBoolean("home_enabled", true)
        val home = homeEnabled && p.getBoolean(homeKey, false)
        val recents = homeEnabled && p.getBoolean(recentsKey, false)
        val keep = p.getInt(StockSnapshotCacheTrim.KEY, StockSnapshotCacheTrim.AOSP)
            .coerceIn(StockSnapshotCacheTrim.MIN, StockSnapshotCacheTrim.MAX)
        val trim = BuildConfig.STOCK_SNAPSHOT_CACHE_TRIM && homeEnabled
        val retentionChanged = retention && (status.getBoolean(homeKey) != home || status.getBoolean(recentsKey) != recents)
        val snapshotChanged = snapshots && (status.getInt(StockSnapshotCacheTrim.KEY) != keep ||
            (status.containsKey(StockSnapshotCacheTrim.ENABLED_KEY) &&
                status.getBoolean(StockSnapshotCacheTrim.ENABLED_KEY) != trim))
        if (!retentionChanged && !snapshotChanged) return status
        val data = Bundle().apply {
            if (retention) {
                putBoolean(homeKey, home)
                putBoolean(recentsKey, recents)
            }
            if (snapshots) {
                putInt(StockSnapshotCacheTrim.KEY, keep)
                putBoolean(StockSnapshotCacheTrim.ENABLED_KEY, trim)
            }
        }
        return RecentsFocusWire.call(endpoint, RecentsFocusWire.KEEP_LAUNCHER_SCREENS, data, transport)
    }
}
