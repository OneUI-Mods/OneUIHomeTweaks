package dev.ryuya.oneuihometweaks

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Process
import android.os.UserHandle
import java.text.Collator

/** Package-level playback only. Use the existing Settings process permissions. */
internal class AppPlaybackOps(context: Context) {
    private val manager = requireNotNull(context.getSystemService(AppOpsManager::class.java))
    private val packages = context.packageManager
    private val setMode = AppOpsManager::class.java.getMethod(
        "setMode", String::class.java, Int::class.javaPrimitiveType,
        String::class.java, Int::class.javaPrimitiveType,
    )
    private val user = Process.myUserHandle()

    data class App(val info: ApplicationInfo, val label: String, val mode: Int)

    fun list(): List<App> {
        val homeApps = packages.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
        ).mapTo(HashSet()) { it.activityInfo.packageName }
        val collator = Collator.getInstance()
        return packages.getInstalledApplications(0).asSequence()
            .filter { UserHandle.getUserHandleForUid(it.uid) == user }
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || it.packageName in homeApps }
            .map { info -> App(info, info.loadLabel(packages).toString(), read(info)) }
            .sortedWith { first, second ->
                val byLabel = collator.compare(first.label, second.label)
                if (byLabel == 0) first.info.packageName.compareTo(second.info.packageName) else byLabel
            }.toList()
    }

    fun read(info: ApplicationInfo): Int =
        manager.checkOpRawNoThrow(OP, info.uid, info.packageName, null)

    fun set(app: App, mode: Int): Int {
        require(mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_IGNORED)
        val current = packages.getApplicationInfo(app.info.packageName, 0)
        check(current.uid == app.info.uid && UserHandle.getUserHandleForUid(current.uid) == user)
        if (read(current) != mode) setMode.invoke(manager, OP, current.uid, current.packageName, mode)
        return read(current)
    }

    private companion object {
        const val OP = "android:play_audio"
    }
}
