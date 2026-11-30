package com.example.pettracker

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View

/**
 * Today's goal ring on Home: a grey track and a teal-to-green arc that fills
 * from the top as the pet gets its active minutes. setProgress() animates it.
 */
class GoalRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val stroke = 12 * resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = stroke; color = context.getColor(R.color.goal_track)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
    }
    private val box = RectF()
    private var shown = 0f            // what is drawn now, 0..1
    private var animator: ValueAnimator? = null

    /** 0 = empty, 1 = closed. Animates from the current value. */
    fun setProgress(progress: Float) {
        val target = progress.coerceIn(0f, 1f)
        if (target == shown) return
        animator?.cancel()
        animator = ValueAnimator.ofFloat(shown, target).apply {
            setDuration(700)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val half = stroke / 2
        box.set(half, half, w - half, h - half)
        // Teal at the start of the ring, green at the end (rotated so it starts at the top)
        val gradient = SweepGradient(w / 2f, h / 2f,
            intArrayOf(context.getColor(R.color.primary), context.getColor(R.color.goal_end), context.getColor(R.color.primary)),
            floatArrayOf(0f, 0.75f, 1f))
        gradient.setLocalMatrix(Matrix().apply { setRotate(-90f, w / 2f, h / 2f) })
        arc.shader = gradient
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawArc(box, 0f, 360f, false, track)
        if (shown > 0f) canvas.drawArc(box, -90f, 360f * shown, false, arc)
    }
}
