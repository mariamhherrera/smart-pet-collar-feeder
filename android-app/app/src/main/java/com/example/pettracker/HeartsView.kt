package com.example.pettracker

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Little pink hearts that float up from the happy pet in the goal ring when you tap it.
 * Call burst(); 5 hearts rise and fade for about 1.5 s. Tapping again starts a new burst.
 */
class HeartsView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    // Where each heart starts (from the middle, in dp), its size (dp), colour and delay (0..1 of the time)
    private class Heart(val dx: Float, val dy: Float, val size: Float, val color: Int, val delay: Float)

    private val hearts = listOf(
        Heart(-30f, 10f, 13f, 0xFFF472B6.toInt(), 0.00f),
        Heart(24f, 4f, 11f, 0xFFFB7185.toInt(), 0.08f),
        Heart(-8f, -6f, 15f, 0xFFF43F5E.toInt(), 0.16f),
        Heart(32f, 22f, 9f, 0xFFF9A8D4.toInt(), 0.05f),
        Heart(-36f, 30f, 10f, 0xFFFDA4AF.toInt(), 0.20f)
    )
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()           // one heart, 24 x 24, drawn scaled
    private var time = 1f                // 0..1 through the animation, 1 = nothing to draw
    private var animator: ValueAnimator? = null

    init {
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        shape.moveTo(12f, 21f)
        shape.cubicTo(12f, 21f, 4.5f, 16.4f, 2.4f, 11.9f)
        shape.cubicTo(0.9f, 8.6f, 3f, 5f, 6.4f, 5f)
        shape.cubicTo(8.5f, 5f, 10f, 6.2f, 12f, 7.6f)
        shape.cubicTo(14f, 6.2f, 15.5f, 5f, 17.6f, 5f)
        shape.cubicTo(21f, 5f, 23.1f, 8.6f, 21.6f, 11.9f)
        shape.cubicTo(19.5f, 16.4f, 12f, 21f, 12f, 21f)
        shape.close()
    }

    fun burst() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            setDuration(1500)
            interpolator = DecelerateInterpolator()
            addUpdateListener { time = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (time >= 1f) return
        val cx = width / 2f
        val cy = height / 2f
        for (h in hearts) {
            val t = ((time - h.delay) / (1f - h.delay)).coerceIn(0f, 1f)
            if (t <= 0f) continue
            // Pops in during the first 20 %, then floats up and fades out
            val grow = if (t < 0.2f) 0.4f + 3f * t else 1f
            val alpha = if (t < 0.2f) t / 0.2f else 1f - (t - 0.2f) / 0.8f
            paint.color = h.color
            paint.alpha = (255 * alpha).toInt()
            val size = h.size * dp * grow
            canvas.save()
            canvas.translate(cx + h.dx * dp - size / 2, cy + (h.dy - 20f) * dp - 52 * dp * t - size / 2)
            canvas.scale(size / 24f, size / 24f)
            canvas.drawPath(shape, paint)
            canvas.restore()
        }
    }
}
