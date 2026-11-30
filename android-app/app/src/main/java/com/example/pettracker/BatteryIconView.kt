package com.example.pettracker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * A small battery drawing: an outline, a little tip on the right, and a fill as wide as the %.
 * Green above 40%, orange from 21 to 40%, red at 20% or lower (BatteryLevel).
 * Used on Home (collar tile) and on the Collar page. Set [percent] from the collar's batteryPercent.
 */
class BatteryIconView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var percent: Int = 100
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
        }

    /** The colour for the current %, also used for the % text next to the icon. */
    val color: Int
        get() = context.getColor(when (BatteryLevel.of(percent)) {
            BatteryLevel.Level.GOOD -> R.color.good
            BatteryLevel.Level.MEDIUM -> R.color.battery_medium
            BatteryLevel.Level.LOW -> R.color.bad
        })

    private val density = resources.displayMetrics.density
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    override fun onDraw(canvas: Canvas) {
        val c = color
        outline.color = c
        fill.color = c

        val tip = 2.5f * density                    // the little bump on the right
        val half = outline.strokeWidth / 2
        box.set(half, half, width - tip - half, height - half)
        canvas.drawRoundRect(box, 3f * density, 3f * density, outline)

        // Tip, centred on the right side
        val tipTop = height * 0.3f
        canvas.drawRect(width - tip, tipTop, width.toFloat(), height - tipTop, fill)

        // Fill inside the outline, as wide as the %
        val gap = outline.strokeWidth + 1.5f * density
        val inside = box.width() - 2 * (gap - half)
        box.set(gap, gap, gap + inside * percent / 100f, height - gap)
        canvas.drawRoundRect(box, 1.5f * density, 1.5f * density, fill)
    }
}
