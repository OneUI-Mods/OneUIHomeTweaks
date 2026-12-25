package net.ryuya_dev.oneuihometweaks

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.widget.ArrayAdapter
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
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
import com.google.android.material.R as MaterialR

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
    private var memoryExpanded = false
    private val launcherOnly = HomeUnlockMotion.usesLauncherOnly()
    private val summary by lazy(LazyThreadSafetyMode.NONE) {
        HomeTweaksUiSummary(
            resources.configuration.locales[0], getString(R.string.motion_stock), getString(R.string.motion_count),
            getString(R.string.cache_count), getString(R.string.cache_snapshots),
        )
    }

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
    private val snapshotSupported by lazy(LazyThreadSafetyMode.NONE) {
        BuildConfig.STOCK_SNAPSHOT_CACHE_TRIM && !launcherOnly &&
            HookCompatibility.supportsRecentsFocusBackend(Build.VERSION.SDK_INT, Build.FINGERPRINT)
    }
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
        if (prefs.contains("recents_portrait")) prefs.edit { remove("recents_portrait") }
        scrollPositions = state?.getIntArray(SCROLL_POSITIONS)?.takeIf { it.size == pages.size } ?: scrollPositions
        gridSave = GridSaveUi(this, root)
        memoryExpanded = state?.getBoolean(MEMORY_EXPANDED) ?: false
        bindToggle(root, R.id.master, "enabled", updateFocus = !launcherOnly) {
            renderMaster(prefs.getBoolean("enabled", true))
            refreshControls()
        }
        if (launcherOnly) {
            requireViewById<ViewStub>(Tab.HOME.stub).layoutResource = R.layout.main_page_home_legacy
        }

        val navigation = requireViewById<BottomNavigationView>(R.id.navigation)
        navigation.setOnItemSelectedListener { item ->
            val tab = Tab.entries.firstOrNull { it.item == item.itemId } ?: return@setOnItemSelectedListener false
            showPage(tab)
            true
        }
        val selected = Tab.entries[prefs.getInt("selected_tab", 0).coerceIn(Tab.entries.indices)]
        navigation.selectedItemId = selected.item
        if (currentTab == null) showPage(selected)
        renderMaster(prefs.getBoolean("enabled", true))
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
        if (tab == Tab.HOME || tab == Tab.APPEARANCE) refreshControls()
        if (prefs.getInt("selected_tab", 0) != tab.ordinal) prefs.edit { putInt("selected_tab", tab.ordinal) }
        nextFocusStatus = null
        if (resumed && tab == Tab.STATUS) refreshHostReports()
        requestVisibleStatus()
    }

    private fun renderMaster(enabled: Boolean) {
        val card = requireViewById<MaterialCardView>(R.id.master_card)
        fun color(on: Int, off: Int) = MaterialColors.getColor(card, if (enabled) on else off)
        card.setCardBackgroundColor(color(MaterialR.attr.colorPrimaryContainer, MaterialR.attr.colorSurfaceContainerHigh))
        card.strokeColor = color(androidx.appcompat.R.attr.colorPrimary, MaterialR.attr.colorOutlineVariant)
        val foreground = color(MaterialR.attr.colorOnPrimaryContainer, MaterialR.attr.colorOnSurface)
        requireViewById<MaterialSwitch>(R.id.master).setTextColor(foreground)
        requireViewById<TextView>(R.id.master_status_note).apply {
            setTextColor(foreground)
            setText(if (enabled) R.string.master_active else R.string.master_note)
        }
    }

    private fun refreshControls() {
        pages[Tab.HOME.ordinal]?.let { setInteractive(it, true) }
        pages[Tab.APPEARANCE.ordinal]?.let { setInteractive(it, true) }
        // 親の切り替えで保存待ちやフォーカス再試行の条件を上書きしない。
        gridSave.availability()
        renderFocus(focusSettings())
    }

    private fun setInteractive(container: View, active: Boolean) {
        val localSwitch = when (container.id) {
            R.id.page_0, R.id.page_1 -> prefs.getBoolean("enabled", true)
            R.id.home_settings_container -> prefs.getBoolean("home_enabled", true)
            R.id.recents_focus_container -> prefs.getBoolean("recents_live_tile", false)
            R.id.systemui_settings_container -> prefs.getBoolean("systemui_enabled", true)
            R.id.preview_options_container -> prefs.getBoolean("preview_enabled", true)
            else -> null
        }
        // 無効になった最上位だけを薄くし、子には操作可否を伝える。
        if (localSwitch != null) container.alpha = if (active && !localSwitch) 0.5f else 1f
        val enabled = active && localSwitch != false
        if (container.isEnabled != enabled) container.isEnabled = enabled
        if (container is ViewGroup) container.children.forEach { setInteractive(it, enabled) }
    }

    private fun bindHome(page: View) {
        bindToggle(page, R.id.home_enabled, "home_enabled", updateFocus = !launcherOnly) { refreshControls() }
        bindToggle(page, R.id.pages, "pages")
        bindToggle(page, R.id.home_unlock_motion, HomeUnlockMotion.KEY, HomeUnlockMotion.DEFAULT_ENABLED)
        if (launcherOnly) return

        val preview = page.requireViewById<HomeAppearancePreview>(R.id.appearance_preview)
        preview.labelMode = bindMode(page, R.id.label_mode, "label", ColorPolicy.LOCAL,
            R.string.mode_auto, R.string.mode_black, R.string.mode_white, R.string.mode_off, R.string.mode_local,
        ) { preview.labelMode = it }
        bindMode(page, R.id.drawer_mode, "drawer", 0,
            R.string.mode_native_auto, R.string.mode_black, R.string.mode_white, R.string.mode_off)
        bindToggle(page, R.id.folder_return, "folder_return")
        bindToggle(page, R.id.home_skip_icon_blur, LauncherTransitionIconBlur.KEY, LauncherTransitionIconBlur.DEFAULT_ENABLED)
        bindToggle(page, R.id.icon_overlap_fix, "icon_overlap_fix")
        bindMotion(page)
        bindToggle(page, R.id.diy_icon_grid, "diy_icon_grid", false) { gridSave.availability() }
        bindToggle(page, R.id.diy_avoid_widgets, "diy_avoid_widgets", false)
        bindToggle(page, R.id.recents_live_tile, "recents_live_tile", false, updateFocus = true) { refreshControls() }
        bindToggle(page, R.id.hide_circle_search, "hide_circle_search")
        bindToggle(page, R.id.recents_hide_bar, "recents_hide_bar", false)
        bindSegments(page, R.id.recents_focus_group, RecentsFocusPolicy.mode(prefs.getInt("recents_focus_mode", 0))) {
            prefs.edit { putInt("recents_focus_mode", it) }
            renderFocus(focusSettings())
            notifyConfig(updateFocus = true)
        }
        bindMemory(page)
        activateFocus = page.requireViewById<View>(R.id.focus_activate).apply { setOnClickListener { applyFocus() } }
        page.requireViewById<View>(R.id.layout_diagnostics).setOnClickListener {
            startActivity(Intent(this, HomeLayoutActivity::class.java))
        }
        bindInfo(page, R.id.local_note_button, R.string.home_labels, R.string.local_labels_note)
        bindInfo(page, R.id.diy_note_button, R.string.diy_icon_grid, R.string.diy_icon_grid_note)
        bindInfo(page, R.id.recents_bar_info, R.string.recents_hide_bar, R.string.recents_hide_bar_note)
        bindDetails(page, R.id.recents_live_info, R.string.recent_apps,
            R.string.recents_live_tile to R.string.recents_live_tile_note,
            R.string.recents_focus_mode to R.string.recents_focus_details,
        )
        gridSave.bind(page.requireViewById(R.id.save_grid_positions))
    }

    private fun bindMotion(page: View) {
        val group = page.requireViewById<ChipGroup>(R.id.home_motion_chips)
        if (!HomeUnlockMotion.supportsDevice()) page.requireViewById<View>(R.id.home_unlock_motion).visibility = View.GONE
        val options = group.children.filterIsInstance<Chip>().filter { it.isVisible }.toList()
        val readout = page.requireViewById<TextView>(R.id.home_motion_summary)
        fun update() {
            readout.text = summary.motion(options.map { it.isChecked })
        }
        group.setOnCheckedStateChangeListener { _, _ -> update() }
        update()
        bindDetails(page, R.id.home_motion_info, R.string.motion_behavior,
            R.string.folder_return to R.string.folder_return_note,
            R.string.home_skip_icon_blur to R.string.home_skip_icon_blur_note,
            R.string.icon_overlap_fix to R.string.icon_overlap_fix_note,
            R.string.home_unlock_motion to R.string.home_unlock_motion_note,
        )
    }

    private fun bindMemory(page: View) {
        val toggle = page.requireViewById<View>(R.id.home_memory_toggle)
        val stub = page.requireViewById<ViewStub>(R.id.home_memory_stub)
        val arrow = page.requireViewById<TextView>(R.id.home_memory_arrow)
        val readout = page.requireViewById<TextView>(R.id.home_memory_summary)
        fun updateSummary() {
            readout.text = summary.memory(
                prefs.getBoolean(LauncherGraphicsTrim.KEY, false),
                prefs.getBoolean(RecentsThumbnailCachePolicy.KEY, RecentsThumbnailCachePolicy.DEFAULT_ENABLED),
                if (snapshotSupported) snapshotLimit() else null,
            )
        }
        // 初回展開時だけ生成し、閉じている間もヘッダーは保存値から復元する。
        stub.setOnInflateListener { _, content -> bindMemoryContent(content, ::updateSummary) }
        fun expand(expanded: Boolean) {
            memoryExpanded = expanded
            stub.visibility = if (expanded) View.VISIBLE else View.GONE
            arrow.text = if (expanded) "▴" else "▾"
            toggle.stateDescription = getString(if (expanded) R.string.memory_expanded else R.string.memory_collapsed)
        }
        toggle.setOnClickListener { expand(!memoryExpanded) }
        expand(memoryExpanded)
        updateSummary()
    }

    private fun snapshotLimit(): Int = prefs.getInt(StockSnapshotCacheTrim.KEY, StockSnapshotCacheTrim.AOSP)
        .coerceIn(StockSnapshotCacheTrim.MIN, StockSnapshotCacheTrim.MAX)

    private fun bindMemoryContent(page: View, updateSummary: () -> Unit) {
        bindToggle(page, R.id.home_graphics_trim, LauncherGraphicsTrim.KEY, false, changed = updateSummary)
        bindToggle(page, R.id.recents_thumbnail_cache_diet, RecentsThumbnailCachePolicy.KEY,
            RecentsThumbnailCachePolicy.DEFAULT_ENABLED, changed = updateSummary)
        bindDetails(page, R.id.home_cache_info, R.string.drawing_thumbnails,
            R.string.home_graphics_trim to R.string.home_graphics_trim_note,
            R.string.recents_thumbnail_cache_diet to R.string.recents_thumbnail_cache_diet_note,
        )
        if (retentionSupported) {
            page.requireViewById<View>(R.id.home_retention_section).visibility = View.VISIBLE
            bindToggle(page, R.id.home_retention, StockLauncherActivityRetention.HOME_KEY, false, updateFocus = true)
            bindToggle(page, R.id.recents_retention, StockLauncherActivityRetention.RECENTS_KEY, false, updateFocus = true)
            homeStatus = page.requireViewById(R.id.home_retention_status)
            renderFocus(focusSettings())
        }
        if (!snapshotSupported) return
        page.requireViewById<View>(R.id.snapshot_keep_section).visibility = View.VISIBLE
        val keepLabel = page.requireViewById<TextView>(R.id.snapshot_keep_label)
        page.requireViewById<Slider>(R.id.snapshot_keep).apply {
            value = snapshotLimit().toFloat()
            keepLabel.text = getString(R.string.snapshot_keep, value.toInt())
            addOnChangeListener { _, newValue, fromUser ->
                val keep = newValue.toInt()
                keepLabel.text = getString(R.string.snapshot_keep, keep)
                if (fromUser) {
                    prefs.edit { putInt(StockSnapshotCacheTrim.KEY, keep) }
                    updateSummary()
                    notifyConfig(updateFocus = true)
                }
            }
        }
    }

    private fun bindAppearance(page: View) {
        bindToggle(page, R.id.systemui_enabled, "systemui_enabled") { refreshControls() }
        bindToggle(page, R.id.clock_date_left, "clock_date_left", false)
        if (launcherOnly) {
            bindInfo(page, R.id.clock_date_info, R.string.clock_date_left, R.string.clock_date_left_note)
            for (id in intArrayOf(R.id.appearance_links, R.id.appearance_volume, R.id.appearance_preview_card,
                R.id.interaction_refresh, R.id.interaction_refresh_hint,
                R.id.systemui_graphics_trim, R.id.systemui_graphics_trim_hint, R.id.status_interaction_heading,
                R.id.appearance_footnote)) {
                page.requireViewById<View>(id).visibility = View.GONE
            }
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
        bindSegments(page, R.id.volume_mode_group, prefs.getInt("volume", 0)) {
            prefs.edit { putInt("volume", it) }
            notifyConfig()
        }
        bindToggle(
            page,
            R.id.systemui_graphics_trim,
            SystemUiIdleGraphicsTrim.KEY,
            default = SystemUiIdleGraphicsTrim.DEFAULT_ENABLED,
        )
        bindToggle(page, R.id.interaction_refresh, InteractionRefresh.KEY, default = false)
        val refreshSupported = InteractionRefresh.supported()
        page.requireViewById<View>(R.id.interaction_refresh).isVisible = refreshSupported
        page.requireViewById<View>(R.id.interaction_refresh_hint).isVisible = refreshSupported
        val details = buildList {
            add(R.string.clock_date_left to R.string.clock_date_left_note)
            if (refreshSupported) add(R.string.interaction_refresh to R.string.interaction_refresh_hint)
            add(R.string.systemui_graphics_trim to R.string.systemui_graphics_trim_details)
        }
        bindDetails(page, R.id.clock_date_info, R.string.status_interaction, *details.toTypedArray())
        bindToggle(page, R.id.preview_enabled, "preview_enabled") { refreshControls() }
        bindToggle(page, R.id.preview, "preview", default = false)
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
        val modes = intArrayOf(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES)
        bindSegments(page, R.id.app_theme_group, modes.indexOf(uiPrefs.getInt("night", modes[0]))) {
            uiPrefs.edit { putInt("night", modes[it]) }
            AppCompatDelegate.setDefaultNightMode(modes[it])
        }
        bindMaterialYou(page)
    }

    private fun bindToggle(
        view: View, id: Int, key: String, default: Boolean = true, updateFocus: Boolean = false,
        changed: () -> Unit = {},
    ) {
        view.requireViewById<CompoundButton>(id).apply {
            isChecked = prefs.getBoolean(key, default)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit { putBoolean(key, checked) }
                changed()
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
                    prefs.edit { putInt(key, selected) }
                    changed(selected)
                    notifyConfig()
                }
            }
        }
        return mode
    }

    private fun bindSegments(page: View, id: Int, selected: Int, changed: (Int) -> Unit) {
        val group = page.requireViewById<MaterialButtonToggleGroup>(id)
        // グループへの追加時にライブラリが上限を1行に戻すため、追加後に設定する。
        val ids = group.children.map { button ->
            (button as MaterialButton).maxLines = 2
            button.id
        }.toList()
        group.check(ids.getOrElse(selected) { ids.first() })
        group.addOnButtonCheckedListener { _, checkedId, checked ->
            if (checked) changed(ids.indexOf(checkedId))
        }
    }

    private fun bindDetails(page: View, id: Int, title: Int, vararg sections: Pair<Int, Int>) {
        page.requireViewById<View>(id).setOnClickListener {
            val message = buildSpannedString {
                sections.forEachIndexed { index, (heading, note) ->
                    if (index > 0) append("\n\n")
                    bold { append(getText(heading)) }
                    append('\n')
                    append(getText(note))
                }
            }
            showInfo(title, message)
        }
    }

    private fun bindInfo(view: View, id: Int, title: Int, message: Int) {
        view.requireViewById<View>(id).setOnClickListener { showInfo(title, getText(message)) }
    }

    private fun showInfo(title: Int, message: CharSequence) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setPositiveButton(R.string.close, null).show()
            .findViewById<TextView>(android.R.id.message)
            ?.setLineSpacing(4 * resources.displayMetrics.density, 1f)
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
                    prefs.edit { putString("language", tags[index]) }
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
                val app = applicationContext
                val local = runCatching { ConfigProvider.resetCrashGuard(app) > 0L }.getOrDefault(false)
                val remote = local && FrameworkServiceConnection.syncGuardReset(app)
                val rootCleaned = MainActivity.command(cmd.toString(), 20, false)
                val reset = GuardResetResult(local, remote, rootCleaned)
                val success = reset.complete(launcherOnly) &&
                    runCatching { ConfigProvider.clearHostStatus(app) }.getOrDefault(false)
                runOnUiThread(
                    Runnable {
                        if (success) {
                            requestVisibleStatus()
                        }
                        snack(when {
                            success -> R.string.guard_reset_done
                            reset.pending(launcherOnly) -> R.string.guard_reset_pending
                            else -> R.string.guard_reset_failed
                        })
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
        outState.putBoolean(MEMORY_EXPANDED, memoryExpanded)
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
        private const val MEMORY_EXPANDED = "memory_expanded"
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

/** root で全対象を解除できない場合、system_server が対象の端末ではリモート保存も必要。 */
internal data class GuardResetResult(val local: Boolean, val remote: Boolean, val root: Boolean) {
    fun complete(launcherOnly: Boolean): Boolean = root || (local && (launcherOnly || remote))
    fun pending(launcherOnly: Boolean): Boolean = local && !complete(launcherOnly)
}
