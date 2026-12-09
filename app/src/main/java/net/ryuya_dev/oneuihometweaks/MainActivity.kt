package net.ryuya_dev.oneuihometweaks

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.doOnLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.jvm.JvmStatic

class MainActivity : AppCompatActivity() {
    private enum class Tab(val item: Int, val stub: Int) {
        HOME(R.id.nav_home, R.id.page_stub_0),
        APPEARANCE(R.id.nav_appearance, R.id.page_stub_1),
        STATUS(R.id.nav_status, R.id.page_stub_2),
        SETTINGS(R.id.nav_settings, R.id.page_stub_3),
    }

    private data class FocusSettings(val focus: Boolean, val keepHome: Boolean, val keepRecents: Boolean) {
        val retainsLauncher: Boolean get() = keepHome || keepRecents
    }
    private data class FocusStatus(val settings: FocusSettings, val reply: Bundle?)

    private val commands = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: View
    private lateinit var prefs: SharedPreferences
    private lateinit var gridSave: GridSaveUi
    private val pages = arrayOfNulls<View>(Tab.entries.size)
    private var scrollPositions = IntArray(Tab.entries.size)
    private var currentTab: Tab? = null
    private var resumed = false

    private var homeStatus: TextView? = null
    private var activateFocus: View? = null
    private var statusUi: MainStatusUi? = null
    private var statusRequest = 0L
    private var statusQueued = false
    private var configQueued = false
    private var configAffectsFocus = false
    private var focusApplyRunning = false
    private var focusApplyPending = false
    private var focusStatusRunning = false
    private var nextFocusStatus: FocusSettings? = null
    private var focusStatus: FocusStatus? = null
    private val retentionSupported by lazy(LazyThreadSafetyMode.NONE) {
        StockLauncherActivityRetention.supportsDevice()
    }
    private val reports = object : ContentObserver(main) {
        override fun onChange(self: Boolean, uri: Uri?) {
            gridSave.result()
            requestVisibleStatus()
        }
    }
    private val refreshStatus = Runnable {
        statusQueued = false
        if (resumed) refreshVisibleStatus()
    }
    private val dispatchConfig = Runnable {
        configQueued = false
        contentResolver.notifyChange(ConfigProvider.URI!!, null)
        if (configAffectsFocus) {
            configAffectsFocus = false
            applyFocus()
        }
        requestVisibleStatus()
    }

    override fun onCreate(state: Bundle?) {
        AppUiTheme.apply(this)
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        root = requireViewById(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        prefs = getSharedPreferences(ConfigProvider.PREFS, Context.MODE_PRIVATE)
        if (prefs.contains("recents_portrait")) prefs.edit().remove("recents_portrait").apply()
        scrollPositions = state?.getIntArray(SCROLL_POSITIONS)?.takeIf { it.size == pages.size } ?: scrollPositions
        gridSave = GridSaveUi(this, root)
        val olderHome = HomeUnlockMotion.usesLauncherOnly()
        bindSwitch(root, R.id.master, "enabled", updateFocus = !olderHome)

        val navigation = requireViewById<BottomNavigationView>(R.id.navigation)
        navigation.setOnItemSelectedListener { item ->
            val tab = Tab.entries.firstOrNull { it.item == item.itemId } ?: return@setOnItemSelectedListener false
            showPage(tab)
            true
        }
        val saved = Tab.entries[prefs.getInt("selected_tab", 0).coerceIn(Tab.entries.indices)]
        val selected = saved
        navigation.selectedItemId = selected.item
        if (currentTab == null) showPage(selected)
        contentResolver.registerContentObserver(ConfigProvider.STATUS_URI!!, false, reports)
    }

    private fun showPage(tab: Tab) {
        if (currentTab == tab) return
        currentTab?.let { pages[it.ordinal]?.visibility = View.GONE }
        currentTab = tab
        val view = pages[tab.ordinal] ?: requireViewById<ViewStub>(tab.stub).inflate().also { page ->
            pages[tab.ordinal] = page
            when (tab) {
                Tab.HOME -> bindHome(page)
                Tab.APPEARANCE -> bindAppearance(page)
                Tab.STATUS -> bindStatus(page)
                Tab.SETTINGS -> bindSettings(page)
            }
            val scroll = scrollPositions[tab.ordinal]
            if (scroll != 0) page.doOnLayout { page.scrollTo(0, scroll) }
        }
        view.visibility = View.VISIBLE
        if (prefs.getInt("selected_tab", 0) != tab.ordinal) prefs.edit().putInt("selected_tab", tab.ordinal).apply()
        nextFocusStatus = null
        if (resumed && tab == Tab.STATUS) refreshHostReports()
        requestVisibleStatus()
    }

    private fun bindHome(page: View) {
        if (HomeUnlockMotion.usesLauncherOnly()) {
            val card = page.requireViewById<View>(R.id.home_unlock_motion_card)
            (card.parent as ViewGroup).children.forEach { child ->
                child.visibility = if (child === card || child.id == R.id.home_heading ||
                    child.id == R.id.wallpaper_pages_card || child.id == R.id.home_scope_card)
                    View.VISIBLE else View.GONE
            }
            val control = page.requireViewById<MaterialSwitch>(R.id.home_unlock_motion)
            control.isEnabled = HomeUnlockMotion.supportsDevice()
            bindSwitch(page, R.id.home_unlock_motion, HomeUnlockMotion.KEY, HomeUnlockMotion.DEFAULT_ENABLED)
            page.requireViewById<TextView>(R.id.home_unlock_motion_note).setText(R.string.home_unlock_motion_older_note)
            bindSwitch(page, R.id.home_enabled, "home_enabled")
            bindSwitch(page, R.id.pages, "pages")
            return
        }
        val preview = page.requireViewById<HomeAppearancePreview>(R.id.appearance_preview)
        preview.labelMode = bindMode(page, R.id.label_mode, "label", ColorPolicy.LOCAL,
            R.string.mode_auto, R.string.mode_black, R.string.mode_white, R.string.mode_off, R.string.mode_local,
        ) { preview.labelMode = it }
        bindMode(page, R.id.drawer_mode, "drawer", 0,
            R.string.mode_native_auto, R.string.mode_black, R.string.mode_white, R.string.mode_off)
        bindSwitch(page, R.id.home_enabled, "home_enabled", updateFocus = true)
        bindSwitch(page, R.id.folder_return, "folder_return")
        bindSwitch(
            page,
            R.id.home_skip_icon_blur,
            LauncherTransitionIconBlur.KEY,
            default = LauncherTransitionIconBlur.DEFAULT_ENABLED,
        )
        bindSwitch(page, R.id.home_graphics_trim, LauncherGraphicsTrim.KEY, default = false)
        bindSwitch(
            page,
            R.id.recents_thumbnail_cache_diet,
            RecentsThumbnailCachePolicy.KEY,
            default = RecentsThumbnailCachePolicy.DEFAULT_ENABLED,
        )
        bindSwitch(page, R.id.home_unlock_motion, HomeUnlockMotion.KEY, HomeUnlockMotion.DEFAULT_ENABLED)
        bindSwitch(page, R.id.icon_overlap_fix, "icon_overlap_fix")
        bindSwitch(page, R.id.diy_icon_grid, "diy_icon_grid", default = false)
        bindSwitch(page, R.id.diy_avoid_widgets, "diy_avoid_widgets", default = false)
        bindSwitch(page, R.id.recents_live_tile, "recents_live_tile", default = false, updateFocus = true)
        bindSwitch(page, R.id.hide_circle_search, "hide_circle_search")
        bindSwitch(page, R.id.recents_hide_bar, "recents_hide_bar", default = false)
        bindSwitch(page, R.id.pages, "pages")
        page.requireViewById<View>(R.id.home_unlock_motion_card).visibility =
            if (HomeUnlockMotion.supportsDevice()) View.VISIBLE else View.GONE
        if (retentionSupported) {
            page.requireViewById<View>(R.id.home_retention_card).visibility = View.VISIBLE
            bindSwitch(page, R.id.home_retention, StockLauncherActivityRetention.HOME_KEY, false, true)
            bindSwitch(page, R.id.recents_retention, StockLauncherActivityRetention.RECENTS_KEY, false, true)
            val keepLabel = page.requireViewById<TextView>(R.id.snapshot_keep_label)
            page.requireViewById<Slider>(R.id.snapshot_keep).apply {
                value = prefs.getInt(StockSnapshotCacheTrim.KEY, StockSnapshotCacheTrim.AOSP)
                    .coerceIn(StockSnapshotCacheTrim.MIN, StockSnapshotCacheTrim.MAX).toFloat()
                keepLabel.text = getString(R.string.snapshot_keep, value.toInt())
                addOnChangeListener { _, newValue, fromUser ->
                    val keep = newValue.toInt()
                    keepLabel.text = getString(R.string.snapshot_keep, keep)
                    if (fromUser) {
                        prefs.edit().putInt(StockSnapshotCacheTrim.KEY, keep).apply()
                        notifyConfig(updateFocus = true)
                    }
                }
            }
            homeStatus = page.requireViewById(R.id.home_retention_status)
        }
        bindFocusSelector(page)
        activateFocus = page.requireViewById<View>(R.id.focus_activate).apply { setOnClickListener { applyFocus() } }
        page.requireViewById<View>(R.id.layout_diagnostics).setOnClickListener {
            startActivity(Intent(this, HomeLayoutActivity::class.java))
        }
        bindInfo(page, R.id.local_note_button, R.string.home_labels, R.string.local_labels_note)
        bindInfo(page, R.id.diy_note_button, R.string.diy_icon_grid, R.string.diy_icon_grid_note)
        bindInfo(page, R.id.recents_bar_info, R.string.recents_hide_bar, R.string.recents_hide_bar_note)
        bindInfo(page, R.id.recents_live_info, R.string.recents_live_tile, R.string.recents_live_tile_note)
        gridSave.bind(page.requireViewById(R.id.save_grid_positions))
        renderFocus(focusSettings())
    }

    private fun bindAppearance(page: View) {
        if (HomeUnlockMotion.usesLauncherOnly()) {
            for (id in intArrayOf(R.id.appearance_links, R.id.appearance_volume, R.id.appearance_preview_card,
                R.id.interaction_refresh, R.id.interaction_refresh_hint,
                R.id.systemui_graphics_trim, R.id.systemui_graphics_trim_hint)) {
                page.requireViewById<View>(id).visibility = View.GONE
            }
            bindSwitch(page, R.id.systemui_enabled, "systemui_enabled")
            bindSwitch(page, R.id.clock_date_left, "clock_date_left", default = false)
            bindInfo(page, R.id.clock_date_info, R.string.clock_date_left, R.string.clock_date_left_note)
            return
        }
        page.requireViewById<View>(R.id.quick_panel_settings).setOnClickListener {
            startActivity(Intent(this, QuickPanelActivity::class.java))
        }
        page.requireViewById<View>(R.id.glass_settings).setOnClickListener {
            val target = packageManager.getLaunchIntentForPackage("net.ryuya_dev.galaxyglass")
            if (target != null) startActivity(target)
            else android.widget.Toast.makeText(this, R.string.glass_moved, android.widget.Toast.LENGTH_LONG).show()
        }
        bindMode(page, R.id.volume_mode, "volume", 0, R.string.volume_system, R.string.volume_light, R.string.volume_dark)
        bindSwitch(page, R.id.systemui_enabled, "systemui_enabled")
        bindSwitch(
            page,
            R.id.systemui_graphics_trim,
            SystemUiIdleGraphicsTrim.KEY,
            default = SystemUiIdleGraphicsTrim.DEFAULT_ENABLED,
        )
        bindSwitch(page, R.id.interaction_refresh, InteractionRefresh.KEY, default = false)
        val interactionVisibility = if (InteractionRefresh.supported()) View.VISIBLE else View.GONE
        page.requireViewById<View>(R.id.interaction_refresh).visibility = interactionVisibility
        page.requireViewById<View>(R.id.interaction_refresh_hint).visibility = interactionVisibility
        bindSwitch(page, R.id.clock_date_left, "clock_date_left", default = false)
        bindSwitch(page, R.id.preview_enabled, "preview_enabled")
        bindSwitch(page, R.id.preview, "preview", default = false)
        bindInfo(page, R.id.clock_date_info, R.string.clock_date_left, R.string.clock_date_left_note)
        bindInfo(page, R.id.preview_info, R.string.live_preview, R.string.preview_note)
    }

    private fun bindStatus(page: View) {
        statusUi = MainStatusUi(this, page.requireViewById<LinearLayout>(R.id.status_cards), prefs)
        val rootStatus = page.requireViewById<TextView>(R.id.root_status)
        if (!rootRequested) {
            rootRequested = true
            requestRoot(rootStatus)
        } else {
            rootStatus.setText(R.string.restart_note)
        }
    }

    private fun bindSettings(page: View) {
        page.requireViewById<MaterialButton>(R.id.restart_home).apply {
            setOnClickListener { restartHome(this) }
        }
        page.requireViewById<View>(R.id.reload_targets).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reload_title)
                .setItems(arrayOf(getString(R.string.reload_volume), getString(R.string.reload_preview))) { _, index ->
                    if (index == 0) reloadSystemUiHooks()
                    else MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.reload_preview)
                        .setMessage(R.string.reload_warning)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ -> restartPreview() }
                        .show()
                }.show()
        }
        page.requireViewById<View>(R.id.clear_guard).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.clear_guard)
                .setMessage(R.string.clear_guard_note)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ -> resetProtection() }
                .show()
        }
        bindInfo(page, R.id.help, R.string.help, R.string.help_text)
        page.requireViewById<View>(R.id.language).setOnClickListener { language() }
        page.requireViewById<View>(R.id.licenses).setOnClickListener {
            startActivity(Intent(this, LicensesActivity::class.java))
        }
        val uiPrefs = getSharedPreferences("app_ui", Context.MODE_PRIVATE)
        page.requireViewById<View>(R.id.app_theme).setOnClickListener {
            val modes = intArrayOf(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.MODE_NIGHT_NO,
                AppCompatDelegate.MODE_NIGHT_YES)
            val selected = modes.indexOf(uiPrefs.getInt("night", modes[0])).coerceAtLeast(0)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.app_theme)
                .setSingleChoiceItems(
                    arrayOf(getString(R.string.volume_system), getString(R.string.volume_light), getString(R.string.volume_dark)),
                    selected,
                ) { dialog, picked ->
                    uiPrefs.edit().putInt("night", modes[picked]).apply()
                    dialog.dismiss()
                    AppCompatDelegate.setDefaultNightMode(modes[picked])
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        page.requireViewById<MaterialSwitch>(R.id.dynamic_ui).apply {
            isChecked = uiPrefs.getBoolean("dynamic", false)
            setOnCheckedChangeListener { _, on ->
                uiPrefs.edit().putBoolean("dynamic", on).apply()
                recreate()
            }
        }
    }

    private fun bindSwitch(view: View, id: Int, key: String, default: Boolean = true, updateFocus: Boolean = false) {
        view.requireViewById<MaterialSwitch>(id).apply {
            isChecked = prefs.getBoolean(key, default)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                if (key == "enabled" || key == "home_enabled" || key == "diy_icon_grid") gridSave.availability()
                notifyConfig(updateFocus)
            }
        }
    }

    private fun bindMode(view: View, id: Int, key: String, fallback: Int, vararg labels: Int,
                         changed: (Int) -> Unit = {}): Int {
        val values = labels.map(::getString)
        val mode = prefs.getInt(key, fallback).takeIf { it in values.indices } ?: 0
        view.requireViewById<MaterialAutoCompleteTextView>(id).apply {
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, values))
            setText(values[mode], false)
            setOnItemClickListener { parent, _, position, _ ->
                val selected = values.indexOf(parent.getItemAtPosition(position))
                if (selected >= 0 && prefs.getInt(key, fallback) != selected) {
                    prefs.edit().putInt(key, selected).apply()
                    changed(selected)
                    notifyConfig()
                }
            }
        }
        return mode
    }

    private fun bindFocusSelector(page: View) {
        val choices = listOf(getString(R.string.focus_native), getString(R.string.focus_notify), getString(R.string.focus_preserve))
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, choices)
        page.requireViewById<MaterialAutoCompleteTextView>(R.id.recents_focus_mode).apply {
            setAdapter(adapter)
            setText(choices[RecentsFocusPolicy.mode(prefs.getInt("recents_focus_mode", 0))], false)
            setOnItemClickListener { parent, _, position, _ ->
                val selected = choices.indexOf(parent.getItemAtPosition(position))
                if (selected >= 0) {
                    prefs.edit().putInt("recents_focus_mode", selected).apply()
                    notifyConfig(updateFocus = true)
                }
            }
            setOnClickListener { adapter.filter.filter(null) { showDropDown() } }
        }
    }

    private fun bindInfo(view: View, id: Int, title: Int, message: Int) {
        view.requireViewById<View>(id).setOnClickListener {
            MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
                .setPositiveButton(R.string.close, null).show()
            .findViewById<android.widget.TextView>(android.R.id.message)
            ?.setLineSpacing(4 * resources.displayMetrics.density, 1f)
        }
    }

    private fun notifyConfig(updateFocus: Boolean = false) {
        configAffectsFocus = configAffectsFocus || updateFocus
        if (!configQueued) {
            configQueued = true
            root.postOnAnimation(dispatchConfig)
        }
    }

    private fun applyFocus() {
        focusApplyPending = true
        if (focusApplyRunning || isDestroyed) return
        focusApplyPending = false
        focusApplyRunning = true
        commands.execute {
            sendFocusSettings()
            main.post {
                focusApplyRunning = false
                focusStatus = null
                requestVisibleStatus()
                if (focusApplyPending) applyFocus()
            }
        }
    }

    private fun sendFocusSettings() {
        try {
            val reply = contentResolver.call(ConfigProvider.URI!!, "focus_apply", null, null)
            Log.i("OneUIHomeTweaks", "RECENTS_FOCUS_UI_RESULT " + (reply?.getString("state") ?: "missing"))
        } catch (error: RuntimeException) {
            Log.w("OneUIHomeTweaks", "Focus backend unavailable", error)
        }
    }

    private fun refreshHostReports() {
        statusRequest = SystemClock.elapsedRealtime()
        contentResolver.notifyChange(ConfigProvider.URI!!, null)
    }

    private fun requestVisibleStatus() {
        if (!resumed || statusQueued || (currentTab != Tab.HOME && currentTab != Tab.STATUS)) return
        statusQueued = true
        root.postOnAnimation(refreshStatus)
    }

    private fun focusSettings(): FocusSettings {
        val home = prefs.getBoolean("enabled", true) && prefs.getBoolean("home_enabled", true)
        val activeFocus = home && prefs.getBoolean("recents_live_tile", false) &&
            RecentsFocusPolicy.mode(prefs.getInt("recents_focus_mode", 0)) != 0
        val canRetain = home && retentionSupported
        return FocusSettings(activeFocus, canRetain && prefs.getBoolean(StockLauncherActivityRetention.HOME_KEY, false),
            canRetain && prefs.getBoolean(StockLauncherActivityRetention.RECENTS_KEY, false))
    }

    private fun refreshVisibleStatus() {
        if (currentTab == Tab.STATUS) statusUi?.refresh(statusRequest)
        val settings = focusSettings()
        renderFocus(settings)
        nextFocusStatus = settings.takeIf {
            (currentTab == Tab.HOME && (it.focus || it.retainsLauncher)) ||
                (currentTab == Tab.STATUS && it.focus)
        }
        readNextFocusStatus()
    }

    private fun readNextFocusStatus() {
        if (!resumed || focusStatusRunning) return
        val requested = nextFocusStatus ?: return
        nextFocusStatus = null
        focusStatusRunning = true
        commands.execute {
            val reply = try {
                contentResolver.call(ConfigProvider.URI!!, "focus_status", null, null)
            } catch (_: RuntimeException) {
                null
            }
            main.post {
                focusStatusRunning = false
                if (!resumed) return@post
                focusStatus = FocusStatus(requested, reply)
                renderFocus(focusSettings())
                readNextFocusStatus()
            }
        }
    }

    private fun renderFocus(settings: FocusSettings) {
        val result = focusStatus?.takeIf { it.settings == settings }
        val reply = result?.reply
        when (currentTab) {
            Tab.HOME -> {
                activateFocus?.apply {
                    val needsRetry = settings.focus && reply?.getString("state") == "disarmed"
                    visibility = if (needsRetry) View.VISIBLE else View.GONE
                    isEnabled = needsRetry
                }
                homeStatus?.let { status ->
                    val shown = settings.retainsLauncher
                    val visibility = if (shown) View.VISIBLE else View.GONE
                    if (status.visibility != visibility) status.visibility = visibility
                    if (shown) {
                        val homeKey = StockLauncherActivityRetention.HOME_KEY
                        val recentsKey = StockLauncherActivityRetention.RECENTS_KEY
                        val label = when {
                            result == null -> R.string.status_unconfirmed
                            reply == null || !reply.containsKey(homeKey) || !reply.containsKey(recentsKey) ->
                                R.string.home_retention_backend_missing
                            reply.getBoolean(homeKey) == settings.keepHome &&
                                reply.getBoolean(recentsKey) == settings.keepRecents -> R.string.status_ready
                            else -> R.string.status_unconfirmed
                        }
                        val text = getText(label)
                        if (status.text != text) status.text = text
                    }
                }
            }
            Tab.STATUS -> statusUi?.updateFocus(settings.focus, result?.let {
                it.reply?.getString("state", "error") ?: "backend-missing"
            })
            else -> Unit
        }
    }

    private fun language() {
        val tags = arrayOf<String?>("", "en", "ja", "zh-CN", "zh-TW", "ko")
        val names =
            arrayOf<String?>(
                getString(R.string.follow_system),
                "English",
                "日本語",
                "简体中文",
                "繁體中文",
                "한국어",
            )
        val current = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        var selected: Int = 0
        for (i in 1 until tags.size) if (tags[i] == current) selected = i
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(
                names,
                selected,
                android.content.DialogInterface.OnClickListener { d: android.content.DialogInterface?, index: Int ->
                    prefs.edit().putString("language", tags[index]).apply()
                    d!!.dismiss()
                    AppCompatDelegate.setApplicationLocales(
                        LocaleListCompat.forLanguageTags(tags[index]),
                    )
                },
            )
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun snack(message: Int) {
        if (!isDestroyed()) Snackbar.make(root, message, Snackbar.LENGTH_LONG).show()
    }

    private fun requestRoot(status: TextView) {
        commands.execute {
            val granted = command("id", 30, true)
            main.post {
                if (!isDestroyed) status.setText(if (granted) R.string.root_granted else R.string.root_missing)
            }
        }
    }

    private fun restartHome(button: MaterialButton) {
        button.setEnabled(false)
        button.setText(R.string.restart_busy)
        commands.execute(
            Runnable {
                val success =
                    MainActivity.command(
                        "am force-stop --user 0 com.sec.android.app.launcher && am start --user 0 -a" +
                            " android.intent.action.MAIN -c android.intent.category.HOME",
                        20,
                        false,
                    )
                runOnUiThread(
                    Runnable {
                        if (isDestroyed()) return@Runnable
                        button.setEnabled(true)
                        button.setText(R.string.restart_home)
                        snack(if (success) R.string.restart_done else R.string.restart_failed)
                    },
                )
            },
        )
    }

    private fun reloadSystemUiHooks() {
        FrameworkServiceConnection.reloadSystemUi { result ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val message = when (result) {
                    FrameworkServiceConnection.ReloadRequest.ALREADY_CURRENT -> R.string.hot_current
                    FrameworkServiceConnection.ReloadRequest.INITIAL_LOAD -> R.string.hot_initial
                    FrameworkServiceConnection.ReloadRequest.UNAVAILABLE -> R.string.hot_unavailable
                    FrameworkServiceConnection.ReloadRequest.BUSY -> R.string.hot_busy
                    FrameworkServiceConnection.ReloadRequest.ACCEPTED -> R.string.hot_accepted
                    FrameworkServiceConnection.ReloadRequest.REJECTED -> R.string.hot_rejected
                }
                snack(message)
            }
        }
    }

    private fun restartPreview() {
        val cmd = "am force-stop --user 0 com.samsung.android.app.dressroom"
        commands.execute(
            Runnable {
                val success = MainActivity.command(cmd, 20, false)
                runOnUiThread(
                    Runnable {
                        snack(if (success) R.string.reload_done else R.string.reload_failed)
                    },
                )
            },
        )
    }

    private fun resetProtection() {
        // 非 root 環境でも次回起動時に確実に保護が解除されるよう、まず resetEpoch を同期保存する。
        val resetEpoch = ConfigProvider.resetCrashGuard(this)
        val cmd = StringBuilder("rm -f")
        for (root in listOf("/data/user/0/", "/data/user_de/0/")) {
            for (host in ConfigProvider.HOSTS.orEmpty()) {
                val files = if (host == "com.android.systemui") {
                    CrashGuard.systemUiFiles()
                } else listOf(CrashGuard.FILE)
                for (file in files) {
                    for (suffix in listOf("", ".bak", ".new")) {
                        cmd.append(' ').append(root).append(host).append("/files/").append(file).append(suffix)
                    }
                }
            }
        }
        for (suffix in listOf("", ".tmp")) {
            cmd.append(' ').append(SystemServerCrashGuard.DEFAULT_PATH).append(suffix)
        }
        commands.execute(
            Runnable {
                val rootCleaned = MainActivity.command(cmd.toString(), 20, false)
                val success = resetEpoch > 0L || rootCleaned
                runOnUiThread(
                    Runnable {
                        if (success) {
                            requestVisibleStatus()
                        }
                        snack(
                            if (success) R.string.guard_reset_done else R.string.guard_reset_failed,
                        )
                    },
                )
            },
        )
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (currentTab == Tab.STATUS) refreshHostReports()
        requestVisibleStatus()
    }

    override fun onPause() {
        resumed = false
        nextFocusStatus = null
        root.removeCallbacks(refreshStatus)
        statusQueued = false
        flushConfig()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pages.forEachIndexed { index, page ->
            if (page != null) scrollPositions[index] = page.scrollY
        }
        outState.putIntArray(SCROLL_POSITIONS, scrollPositions)
        super.onSaveInstanceState(outState)
    }

    private fun flushConfig() {
        if (!configQueued) return
        root.removeCallbacks(dispatchConfig)
        dispatchConfig.run()
    }

    override fun onDestroy() {
        resumed = false
        flushConfig()
        root.removeCallbacks(refreshStatus)
        gridSave.destroy()
        contentResolver.unregisterContentObserver(reports)
        if (focusApplyPending) {
            focusApplyPending = false
            commands.execute(::sendFocusSettings)
        }
        commands.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val SCROLL_POSITIONS = "tab_scroll_positions"
        private var rootRequested: Boolean = false

        @JvmStatic
        private fun command(cmd: String?, seconds: Int, verifyRoot: Boolean): Boolean {
            var process: Process? = null
            try {
                process = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
                if (
                    !process.waitFor(seconds.toLong(), TimeUnit.SECONDS) || process.exitValue() != 0
                )
                    return false
                if (!verifyRoot) return true
                val out = ByteArrayOutputStream()
                val b = ByteArray(1024)
                var n: Int
                while (
                    (process.getInputStream().read(b).also { n = it }) != -1 && out.size() < 16384
                ) out.write(b, 0, n)
                return String(out.toByteArray(), StandardCharsets.UTF_8).contains("uid=0(")
            } catch (e: Exception) {
                Log.w("OneUIHomeTweaksUI", "Root operation failed", e)
                return false
            } finally {
                if (process != null) process.destroy()
            }
        }
    }
}
