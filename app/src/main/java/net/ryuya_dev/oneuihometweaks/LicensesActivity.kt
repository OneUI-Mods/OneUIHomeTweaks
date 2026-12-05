package net.ryuya_dev.oneuihometweaks

import android.os.Bundle
import android.view.View
import android.view.View.OnClickListener
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.tabs.TabLayout
import java.io.IOException

class LicensesActivity : AppCompatActivity() {
    private var selectedLicense = 0
    private lateinit var reader: ScrollView
    private var scrollPositions = IntArray(2)

    public override fun onCreate(saved: Bundle?) {
        AppUiTheme.apply(this)
        super.onCreate(saved)
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false)
        val root = LinearLayout(this)
        root.setOrientation(LinearLayout.VERTICAL)
        root.setBackgroundColor(
            MaterialColors.getColor(
                root,
                com.google.android.material.R.attr.colorSurface,
            )
        )
        val bar = MaterialToolbar(this)
        bar.setTitle(R.string.license_title)
        bar.setNavigationIcon(R.drawable.ic_back)
        bar.setNavigationContentDescription(R.string.back)
        bar.setNavigationOnClickListener(OnClickListener { v: View? -> finish() })
        root.addView(bar)
        val tabs = TabLayout(this)
        tabs.addTab(tabs.newTab().setText(R.string.own_license))
        tabs.addTab(tabs.newTab().setText(R.string.license_third_party_notices))
        root.addView(tabs)
        val scroll = ScrollView(this)
        reader = scroll
        val text = TextView(this)
        text.setTextIsSelectable(true)
        text.setLineSpacing(4 * resources.displayMetrics.density, 1f)
        val p = (20 * getResources().getDisplayMetrics().density).toInt()
        text.setPadding(p, p, p, p)
        text.setTextAppearance(
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium
        )
        scroll.addView(text)
        root.addView(scroll, LayoutParams(-1, 0, 1f))
        val frame = android.widget.FrameLayout(this)
        frame.addView(
            root,
            android.widget.FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER_HORIZONTAL),
        )
        val maximumWidth = (720 * resources.displayMetrics.density).toInt()
        frame.addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
            val available = right - left - view.paddingLeft - view.paddingRight
            val width = if (available > maximumWidth) maximumWidth else -1
            val params = root.layoutParams
            if (params.width != width) {
                params.width = width
                root.requestLayout()
            }
        }
        setContentView(frame)
        ViewCompat.setOnApplyWindowInsetsListener(
            frame,
            OnApplyWindowInsetsListener { view: View?, insets: WindowInsetsCompat? ->
                val safe = insets!!.getInsets(Type.systemBars() or Type.displayCutout())
                view!!.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                WindowInsetsCompat.CONSUMED
            },
        )
        ViewCompat.requestApplyInsets(frame)
        selectedLicense = saved?.getInt("license_page")?.coerceIn(0, 1) ?: 0
        scrollPositions = saved?.getIntArray("license_scroll")?.takeIf { it.size == 2 } ?: IntArray(2)
        val names = listOf("APP_LICENSE.txt", "THIRD_PARTY_NOTICES.txt")
        fun render(page: Int) {
            val original = try {
                assets.open(names[page]).bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                null
            }
            text.text = original ?: getString(R.string.license_unavailable)
            bar.menu.clear()
            if (original != null) {
                bar.menu.add(android.R.string.copy).setOnMenuItemClickListener {
                    getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText(
                            tabs.getTabAt(page)?.text ?: getString(R.string.license_title),
                            original,
                        ))
                    true
                }
            }
            scroll.post { if (page == selectedLicense) scroll.scrollTo(0, scrollPositions[page]) }
        }
        tabs.selectTab(tabs.getTabAt(selectedLicense))
        render(selectedLicense)
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                scrollPositions[selectedLicense] = scroll.scrollY
                selectedLicense = tab.position
                render(selectedLicense)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::reader.isInitialized) {
            scrollPositions[selectedLicense] = reader.scrollY
            outState.putInt("license_page", selectedLicense)
            outState.putIntArray("license_scroll", scrollPositions)
        }
        super.onSaveInstanceState(outState)
    }
}
