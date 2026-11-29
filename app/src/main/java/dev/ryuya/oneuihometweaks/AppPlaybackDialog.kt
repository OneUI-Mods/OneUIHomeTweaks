package dev.ryuya.oneuihometweaks

import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors

/** An app picker owned by the visible Sound and vibration screen. */
internal class AppPlaybackDialog(
    private val activity: Activity,
    private val strings: Context,
    private val ops: AppPlaybackOps,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var choices: AlertDialog? = null
    private var finished = false
    private var busy = false
    private var apps = emptyList<AppPlaybackOps.App>()
    private var visible = apps
    private var searchKeys = emptyMap<String, String>()
    private lateinit var search: EditText
    private lateinit var items: ListView
    private lateinit var status: TextView
    private val adapter = object : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(position: Int) = visible[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, view: View?, parent: ViewGroup): View {
            val row = view ?: activity.layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
            val app = getItem(position)
            row.findViewById<TextView>(android.R.id.text1).text = app.label
            row.findViewById<TextView>(android.R.id.text2).text =
                strings.getString(R.string.app_playback_row, modeLabel(app.mode), app.info.packageName)
            return row
        }
    }

    fun show() {
        val padding = (activity.resources.displayMetrics.density * 20).toInt()
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, 0, padding, 0)
            isFocusableInTouchMode = true
        }
        search = EditText(activity).apply {
            isSingleLine = true
            hint = strings.getString(R.string.app_playback_search)
            isEnabled = false
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter()
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        status = TextView(activity).apply {
            text = strings.getString(R.string.app_playback_loading)
            setPadding(0, padding, 0, padding)
        }
        val height = (activity.resources.displayMetrics.heightPixels * 0.47f).toInt()
        items = ListView(activity).apply {
            adapter = this@AppPlaybackDialog.adapter
            emptyView = status
            setOnItemClickListener { _, _, index, _ ->
                if (!busy) openChoices(visible[index])
            }
        }
        body.addView(search)
        body.addView(status)
        body.addView(items, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        body.requestFocus()
        dialog = AlertDialog.Builder(activity)
            .setTitle(strings.getString(R.string.app_playback_title))
            .setView(body)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .also {
                it.setOnDismissListener { close() }
                it.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
                it.show()
            }
        background({ ops.list() }) { result ->
            result.onSuccess {
                apps = it
                searchKeys = it.associate { app ->
                    app.info.packageName to normalize(app.label + " " + app.info.packageName)
                }
                search.isEnabled = true
                filter()
            }.onFailure {
                HookEntry.log("APP_PLAYBACK_LIST " + it.javaClass.simpleName)
                status.text = strings.getString(R.string.app_playback_failed)
            }
        }
    }

    private fun filter() {
        val query = normalize(search.text.toString()).trim()
        visible = apps.filter { searchKeys.getValue(it.info.packageName).contains(query) }
        status.text = strings.getString(R.string.app_playback_empty)
        adapter.notifyDataSetChanged()
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    private fun openChoices(app: AppPlaybackOps.App) {
        val selected = when (app.mode) {
            AppOpsManager.MODE_ALLOWED -> 0
            AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> 1
            else -> -1
        }
        val labels = arrayOf<CharSequence>(
            strings.getText(R.string.app_playback_allow), strings.getText(R.string.app_playback_mute),
        )
        choices = AlertDialog.Builder(activity)
            .setTitle(app.label)
            .setSingleChoiceItems(labels, selected) { picker, index ->
                picker.dismiss()
                val mode = if (index == 0) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED
                busy = true
                background({ ops.set(app, mode) }) { result ->
                    busy = false
                    val actual = result.getOrNull()
                    if (actual != null) {
                        apps = apps.map { if (it.info.packageName == app.info.packageName) it.copy(mode = actual) else it }
                        filter()
                    }
                    if (actual != mode) {
                        Toast.makeText(activity, strings.getText(R.string.app_playback_failed), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create().also {
                it.setOnDismissListener { choices = null }
                it.show()
            }
    }

    private fun modeLabel(mode: Int): CharSequence = strings.getText(when (mode) {
        AppOpsManager.MODE_ALLOWED -> R.string.app_playback_allow
        AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> R.string.app_playback_mute
        AppOpsManager.MODE_DEFAULT -> R.string.app_playback_default
        AppOpsManager.MODE_FOREGROUND -> R.string.app_playback_foreground
        else -> R.string.app_playback_unknown
    })

    private fun <T> background(action: () -> T, deliver: (Result<T>) -> Unit) {
        if (finished) return
        worker.execute {
            val result = runCatching(action)
            main.post { if (!finished) deliver(result) }
        }
    }

    fun close() {
        if (finished) return
        finished = true
        choices?.dismiss()
        dialog?.dismiss()
        choices = null
        dialog = null
        // A submitted change can complete; its result can no longer reach this screen.
        if (busy) worker.shutdown() else worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }
}
