package net.ryuya_dev.oneuihometweaks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Paint.Align
import android.graphics.Path
import android.graphics.Path.Direction
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/* A synthetic label sample, with no wallpaper access or real app information. */
class HomeAppearancePreview(context: Context?, attrs: AttributeSet?) : View(context, attrs) {
    private val paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val bounds = RectF()
    private val density = resources.displayMetrics.density
    private val labelFont = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val iconTint = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
    private val iconForeground = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary)

    var labelMode = ColorPolicy.LOCAL
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        bounds.set(0f, 0f, w.toFloat(), h.toFloat())
        clip.reset()
        clip.addRoundRect(bounds, 24 * density, 24 * density, Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = density
        val w = bounds.width()
        val h = bounds.height()
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawColor(Color.rgb(235, 238, 245))
        paint.setColor(Color.rgb(25, 28, 36))
        canvas.drawRect(w / 2, 0f, w, h, paint)
        for (i in 0..3) {
            val x: Float = w * (i + .5f) / 4
            paint.setColor(iconTint)
            canvas.drawRoundRect(
                x - 19 * d,
                h / 2 - 30 * d,
                x + 19 * d,
                h / 2 + 8 * d,
                12 * d,
                12 * d,
                paint,
            )
            paint.setColor(iconForeground)
            canvas.drawCircle(x, h / 2 - 11 * d, 7 * d, paint)
            paint.setColor(
                if (labelMode == ColorPolicy.BLACK) Color.BLACK
                else if (labelMode == ColorPolicy.WHITE) Color.WHITE
                else if (i < 2) Color.BLACK else Color.WHITE
            )
            paint.setTextAlign(Align.CENTER)
            paint.setTypeface(labelFont)
            paint.setTextSize(16 * d)
            canvas.drawText("Aa", x, h / 2 + 31 * d, paint)
        }
        canvas.restore()
    }
}
