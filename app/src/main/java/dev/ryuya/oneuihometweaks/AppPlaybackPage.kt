package dev.ryuya.oneuihometweaks

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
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
    private var apps = emptyList<AppPlaybackOps.App>()
    private var visible = apps
    private var searchKeys = emptyMap<String, String>()

    private val search = EditText(activity).apply {
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        hint = strings.getString(R.string.app_playback_search)
        setText(initialQuery)
        isEnabled = false
    }

    private val status = TextView(activity).apply {
        gravity = Gravity.CENTER
        text = strings.getText(R.string.app_playback_loading)
        setPadding(dp(24), dp(24), dp(24), dp(24))
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(position: Int) = visible[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View =
            ((recycled as? AppRow) ?: AppRow()).apply { bind(getItem(position)) }
    }

    private val list = ListView(activity).apply {
        adapter = this@AppPlaybackPage.adapter
        emptyView = status
        itemsCanFocus = true
        setPadding(0, 0, 0, dp(8))
        clipToPadding = false
    }

    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        isFocusableInTouchMode = true
        addView(search, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = dp(24)
            marginEnd = dp(24)
            bottomMargin = dp(8)
        })
        addView(status, LinearLayout.LayoutParams(-1, -2))
        addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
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
        background({
            val installed = ops.list()
            val keys = installed.associate { app ->
                app.info.packageName to normalize(app.label + " " + app.info.packageName)
            }
            installed to keys
        }) { result ->
            loading = false
            result.onSuccess { (installed, keys) ->
                apps = installed
                searchKeys = keys
                search.isEnabled = true
                filter()
                if (initialPosition != 0 || initialOffset != 0) {
                    list.setSelectionFromTop(initialPosition, initialOffset)
                    initialPosition = 0
                    initialOffset = 0
                }
            }.onFailure {
                HookEntry.log("APP_PLAYBACK_LIST " + it.javaClass.simpleName)
                status.text = strings.getString(R.string.app_playback_failed)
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
        visible = apps.filter { searchKeys.getValue(it.info.packageName).contains(query) }
        status.text = strings.getText(R.string.app_playback_empty)
        adapter.notifyDataSetChanged()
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

    private inner class AppRow : LinearLayout(activity) {
        private val label = TextView(activity).apply {
            setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val detail = TextView(activity).apply {
            setTextAppearance(android.R.style.TextAppearance_Material_Body1)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val toggle = Switch(activity).apply { minHeight = dp(48) }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(66)
            setPadding(dp(24), dp(8), dp(24), dp(8))
            val textColumn = LinearLayout(activity).apply {
                orientation = VERTICAL
                addView(label)
                addView(detail)
            }
            addView(textColumn, LayoutParams(0, -2, 1f))
            addView(toggle, LayoutParams(-2, -2).apply { marginStart = dp(16) })
        }

        fun bind(app: AppPlaybackOps.App) {
            val pkg = app.info.packageName
            label.text = app.label
            detail.text = when (app.mode) {
                AppOpsManager.MODE_ALLOWED, AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> pkg
                else -> strings.getString(R.string.app_playback_row, modeLabel(app.mode), pkg)
            }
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
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + 0.5f).toInt()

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
        (view.parent as? ViewGroup)?.removeView(view)
    }
}
