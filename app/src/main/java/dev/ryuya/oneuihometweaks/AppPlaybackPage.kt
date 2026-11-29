package dev.ryuya.oneuihometweaks

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.graphics.drawable.Drawable
import android.icu.text.AlphabeticIndex
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors

/** Content of the native Settings subpage. All package work is scoped to this screen. */
internal class AppPlaybackPage(
    private val activity: Activity,
    private val strings: Context,
    private val ops: AppPlaybackOps,
    initialQuery: String,
    private var initialPosition: Int,
    private var initialOffset: Int,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val writing = mutableSetOf<String>()
    private var closed = false
    private var loading = false
    private var loaded = false
    private var apps = emptyList<AppPlaybackOps.App>()
    private val style = AppPlaybackStyle(activity)
    private val index = AlphabeticIndex<String>(activity.resources.configuration.locales[0])
        .addLabels(Locale.ENGLISH).buildImmutableIndex()
    private val icons = LruCache<String, Drawable.ConstantState>(48)
    private val defaultIcon = activity.packageManager.defaultActivityIcon.constantState
    private var visible = emptyList<Item>()
    private var duplicates = emptySet<String>()
    private var searchKeys = emptyMap<String, String>()

    private val search = EditText(activity).apply {
        isSingleLine = true
        background = null
        textSize = 16f
        setPadding(0, 0, 0, 0)
        setHintTextColor(style.secondary)
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        hint = strings.getString(R.string.app_playback_search)
        setText(initialQuery)
        isEnabled = false
    }

    private val status = TextView(activity).apply {
        gravity = Gravity.CENTER
        visibility = View.GONE
        setPadding(dp(24), dp(24), dp(24), dp(24))
    }

    private sealed interface Item {
        data class Heading(val title: String) : Item
        data class Row(val app: AppPlaybackOps.App, val first: Boolean, val last: Boolean) : Item
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(position: Int) = visible[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (getItem(position) is Item.Heading) 0 else 1
        override fun isEnabled(position: Int) = false
        override fun areAllItemsEnabled() = false
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View =
            when (val item = getItem(position)) {
                is Item.Heading -> ((recycled as? TextView) ?: sectionHeader()).apply { text = item.title }
                is Item.Row -> ((recycled as? AppRow) ?: AppRow()).apply { bind(item) }
            }

        private fun sectionHeader() = TextView(activity).apply {
            setTextAppearance(android.R.style.TextAppearance_Material_Caption)
            setTextColor(style.secondary)
            setPaddingRelative(dp(24), dp(14), dp(24), dp(6))
            isAccessibilityHeading = true
        }
    }

    private val list = ListView(activity).apply {
        adapter = this@AppPlaybackPage.adapter
        visibility = View.INVISIBLE
        itemsCanFocus = true
        divider = null
        setSelector(android.R.color.transparent)
        setPadding(0, 0, 0, dp(8))
        clipToPadding = false
    }

    private val content = FrameLayout(activity).apply {
        addView(list, FrameLayout.LayoutParams(-1, -1))
        addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
    }
    private val progress = style.loadingView(content).apply { visibility = View.INVISIBLE }

    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        isFocusableInTouchMode = true
        setBackgroundColor(style.background)
        val searchBar = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = style.pill()
            setPaddingRelative(dp(16), 0, dp(16), 0)
            style.searchGlyph()?.let { glyph ->
                val icon = ImageView(activity).apply {
                    setImageDrawable(glyph)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
            }
            addView(search, LinearLayout.LayoutParams(0, -1, 1f))
            minimumHeight = dp(48)
        }
        addView(searchBar, LinearLayout.LayoutParams(-1, dp(48)).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            topMargin = dp(8)
            bottomMargin = dp(8)
        })
        content.addView(progress, FrameLayout.LayoutParams(-1, -1))
        addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        requestFocus()
    }

    init {
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter()
                list.setSelection(0)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        refresh()
    }

    fun refresh() {
        if (loading || writing.isNotEmpty() || closed) return
        loading = true
        if (!loaded) {
            progress.visibility = View.VISIBLE
            status.visibility = View.GONE
        }
        background({
            val installed = ops.list()
            val keys = installed.associate { app ->
                app.info.packageName to normalize(app.label + " " + app.info.packageName)
            }
            val repeated = installed.groupingBy { it.label }.eachCount().filterValues { it > 1 }.keys
            Triple(installed, keys, repeated)
        }) { result ->
            loading = false
            progress.visibility = View.INVISIBLE
            result.onSuccess { (installed, keys, repeated) ->
                loaded = true
                apps = installed
                searchKeys = keys
                duplicates = repeated
                search.isEnabled = true
                filter()
                if (initialPosition != 0 || initialOffset != 0) {
                    list.setSelectionFromTop(initialPosition, initialOffset)
                    initialPosition = 0
                    initialOffset = 0
                }
            }.onFailure {
                HookEntry.log("APP_PLAYBACK_LIST " + it.javaClass.simpleName)
                if (!loaded) {
                    status.text = strings.getText(R.string.app_playback_failed)
                    status.visibility = View.VISIBLE
                }
            }
        }
    }

    fun readyForHotReload(): Boolean = writing.isEmpty()

    fun state(): Array<Any> = arrayOf(
        search.text.toString(),
        if (loading && apps.isEmpty()) initialPosition else list.firstVisiblePosition,
        if (loading && apps.isEmpty()) initialOffset else list.getChildAt(0)?.top ?: 0,
    )

    private fun filter() {
        val query = normalize(search.text.toString()).trim()
        val matches = apps.filter { searchKeys.getValue(it.info.packageName).contains(query) }
        val groups = if (query.isEmpty()) matches.groupBy { section(it.label) } else mapOf("" to matches)
        visible = buildList {
            for ((heading, group) in groups) {
                if (heading.isNotEmpty()) add(Item.Heading(heading))
                group.forEachIndexed { i, app -> add(Item.Row(app, i == 0, i == group.lastIndex)) }
            }
        }
        status.text = strings.getText(R.string.app_playback_empty)
        status.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        list.visibility = if (visible.isEmpty()) View.INVISIBLE else View.VISIBLE
        adapter.notifyDataSetChanged()
    }

    private fun section(name: String): String {
        val first = name.trim().firstOrNull() ?: return "#"
        if (first.isDigit()) return "#"
        if (!first.isLetter()) return "&"
        return index.getBucket(index.getBucketIndex(name)).label
    }

    private fun change(app: AppPlaybackOps.App, enabled: Boolean) {
        val pkg = app.info.packageName
        if (!writing.add(pkg)) return
        adapter.notifyDataSetChanged()
        val mode = if (enabled) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED
        background({ ops.set(app, mode) }) { result ->
            writing.remove(pkg)
            val actual = result.getOrNull()
            if (actual != null) apps = apps.map {
                if (it.info.packageName == pkg) it.copy(mode = actual) else it
            }
            filter()
            if (actual != mode) {
                Toast.makeText(activity, strings.getText(R.string.app_playback_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun modeLabel(mode: Int): CharSequence = strings.getText(when (mode) {
        AppOpsManager.MODE_DEFAULT -> R.string.app_playback_default
        AppOpsManager.MODE_FOREGROUND -> R.string.app_playback_foreground
        else -> R.string.app_playback_unknown
    })

    private inner class AppRow : FrameLayout(activity) {
        private val icon = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val label = TextView(activity).apply {
            setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val detail = TextView(activity).apply {
            setTextAppearance(android.R.style.TextAppearance_Material_Caption)
            setTextColor(style.secondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val toggle = Switch(activity).apply { minHeight = dp(48) }
        private val separator = View(activity).apply { setBackgroundColor(style.divider) }
        private val card = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            setPaddingRelative(dp(14), dp(4), dp(16), dp(4))
            addView(icon, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(14) })
            val textColumn = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label)
                addView(detail)
            }
            addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
            addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(14) })
        }
        private var iconPackage: String? = null
        private var nextIcon: Runnable? = null

        init {
            addView(card, LayoutParams(-1, -2).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            })
            addView(separator, LayoutParams(-1, 1, Gravity.BOTTOM).apply {
                marginStart = dp(64)
                marginEnd = dp(22)
            })
        }

        fun bind(item: Item.Row) {
            val app = item.app
            val pkg = app.info.packageName
            card.background = style.row(item.first, item.last)
            separator.visibility = if (item.last) INVISIBLE else VISIBLE
            label.text = app.label
            val showPackage = app.label in duplicates
            detail.text = when (app.mode) {
                AppOpsManager.MODE_ALLOWED, AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED ->
                    if (showPackage) pkg else ""
                else -> if (showPackage) strings.getString(R.string.app_playback_row, modeLabel(app.mode), pkg)
                    else modeLabel(app.mode)
            }
            detail.visibility = if (detail.text.isNotEmpty()) VISIBLE else GONE
            bindIcon(app)
            toggle.setOnCheckedChangeListener(null)
            toggle.contentDescription = app.label
            toggle.stateDescription = when (app.mode) {
                AppOpsManager.MODE_ALLOWED -> strings.getText(R.string.app_playback_allow)
                AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> strings.getText(R.string.app_playback_mute)
                else -> modeLabel(app.mode)
            }
            toggle.isChecked = app.mode == AppOpsManager.MODE_ALLOWED
            toggle.isEnabled = pkg !in writing
            toggle.setOnCheckedChangeListener { _, checked -> change(app, checked) }
        }

        private fun bindIcon(app: AppPlaybackOps.App) {
            val pkg = app.info.packageName
            if (iconPackage == pkg) return
            iconPackage = pkg
            nextIcon?.let(main::removeCallbacks)
            nextIcon = null
            val cached = icons.get(pkg)
            icon.setImageDrawable((cached ?: defaultIcon)?.newDrawable(activity.resources))
            if (cached != null) return
            // While flinging, each recycled row drops its pending icon before binder work starts.
            nextIcon = Runnable {
                nextIcon = null
                background({ app.info.loadIcon(activity.packageManager).constantState }) { result ->
                    val iconState = result.getOrNull() ?: return@background
                    icons.put(pkg, iconState)
                    if (iconPackage == pkg) icon.setImageDrawable(iconState.newDrawable(activity.resources))
                }
            }.also { main.postDelayed(it, 75) }
        }
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    private fun dp(value: Int) = style.dp(value)

    private fun <T> background(action: () -> T, deliver: (Result<T>) -> Unit) {
        if (closed) return
        worker.execute {
            val result = runCatching(action)
            main.post { if (!closed) deliver(result) }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        if (writing.isEmpty()) worker.shutdownNow() else worker.shutdown()
        main.removeCallbacksAndMessages(null)
        icons.evictAll()
        (view.parent as? ViewGroup)?.removeView(view)
    }
}
