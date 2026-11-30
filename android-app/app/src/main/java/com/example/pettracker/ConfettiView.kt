package com.example.pettracker

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.random.Random

/**
 * A short burst of confetti over the goal card when today's goal is reached.
 * Call burst(); the pieces fall for about 1.8 s, then the view is empty again.
 */
class ConfettiView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private class Piece(val x: Float, val delay: Float, val speed: Float, val drift: Float,
                        val spin: Float, val w: Float, val h: Float, val color: Int)

    private val colors = intArrayOf(0xFFF472B6.toInt(), 0xFFFDE047.toInt(), 0xFF2DD4BF.toInt(),
        0xFFFB923C.toInt(), 0xFF60A5FA.toInt(), 0xFFA78BFA.toInt())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp = resources.displayMetrics.density
    private var pieces = emptyList<Piece>()
    private var time = 0f   // 0..1 through the animation

    init {
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun burst() {
        if (width == 0) return
        pieces = List(28) {
            Piece(
                x = Random.nextFloat() * width,
                delay = Random.nextFloat() * 0.25f,
                speed = (0.8f + Random.nextFloat() * 0.5f) * (height + 40 * dp),
                drift = (Random.nextFloat() - 0.5f) * 40 * dp,
                spin = (Random.nextFloat() - 0.5f) * 720f,
                w = (5 + Random.nextInt(4)) * dp,
                h = (if (Random.nextBoolean()) 3 else 9) * dp,
                color = colors[it % colors.size]
            )
        }
        ValueAnimator.ofFloat(0f, 1f).apply {
            setDuration(1800)
            interpolator = LinearInterpolator()
            addUpdateListener { time = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (time >= 1f) return
        for (p in pieces) {
            val t = ((time - p.delay) / (1f - p.delay)).coerceIn(0f, 1f)
            if (t <= 0f) continue
            paint.color = p.color
            paint.alpha = (255 * (1f - t * t)).toInt()   // fades out near the end
            val y = -12 * dp + p.speed * t
            canvas.save()
            canvas.translate(p.x + p.drift * t, y)
            canvas.rotate(p.spin * t)
            canvas.drawRect(-p.w / 2, -p.h / 2, p.w / 2, p.h / 2, paint)
            canvas.restore()
        }
    }
}
