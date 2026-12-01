package com.example.pettracker

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import kotlin.math.ceil

/**
 * Real frosted glass (Android 12+), like Apple's bars: the page that scrolls under the bar
 * is drawn small, blurred, and shown through the bar, then the bar's see-through tint goes on top.
 *
 * [target] is the bar, [source] the scrolling part of the page, [backdrop] the page itself
 * (its cream background with paws). [tint] is the bar's normal background, drawn on top.
 * Premium.kt sets it up.
 */
@RequiresApi(31)
class GlassBackground(
    private val target: View,
    private val source: View,
    private val backdrop: View,
    private val radiusPx: Float,
    private val tint: Drawable?
) : Drawable() {

    private val density = target.resources.displayMetrics.density
    private val scale = 6f                       // draw the page 6 times smaller: fast, and blurrier
    private val blurPx = 18f * density
    private val node = RenderNode("glass")
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val clip = Path()
    private val clipRect = RectF()
    private val here = IntArray(2)
    private val sourceAt = IntArray(2)
    private val backdropAt = IntArray(2)
    private var bitmap: Bitmap? = null
    private var lastScrollKey = Long.MIN_VALUE
    private var lastUpdate = 0L
    private var ourFrame = false
    private var laterPosted = false
    private var broken = false

    private val later = Runnable { laterPosted = false; lastScrollKey = Long.MIN_VALUE; target.invalidate() }

    /** Before each frame: new blur when the page scrolled, or at most 4 times a second otherwise. */
    val preDraw = ViewTreeObserver.OnPreDrawListener {
        if (ourFrame) { ourFrame = false; return@OnPreDrawListener true }
        val key = scrollKey()
        val now = SystemClock.uptimeMillis()
        if (key != lastScrollKey || now - lastUpdate > 250) {
            lastScrollKey = key
            lastUpdate = now
            if (update()) { ourFrame = true; target.invalidate() }
        } else if (!laterPosted) {
            laterPosted = true
            target.postDelayed(later, 300)
        }
        true
    }

    private fun scrollKey(): Long {
        source.getLocationInWindow(sourceAt)
        target.getLocationInWindow(here)
        var s = source.scrollY.toLong()
        if (source is android.view.ViewGroup && source.childCount > 0) s += source.getChildAt(0).scrollY
        return s * 31 + (sourceAt[1] - here[1])
    }

    private fun update(): Boolean {
        if (broken) return false
        val w = target.width
        val h = target.height
        if (w == 0 || h == 0) return false
        val bw = ceil(w / scale).toInt().coerceAtLeast(1)
        val bh = ceil(h / scale).toInt().coerceAtLeast(1)
        val bmp = bitmap?.takeIf { it.width == bw && it.height == bh }
            ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { bitmap = it }
        bmp.eraseColor(0)
        try {
            val c = Canvas(bmp)
            target.getLocationInWindow(here)
            backdrop.getLocationInWindow(backdropAt)
            source.getLocationInWindow(sourceAt)
            c.scale(1f / scale, 1f / scale)
            c.translate((backdropAt[0] - here[0]).toFloat(), (backdropAt[1] - here[1]).toFloat())
            (backdrop.background ?: backdrop.rootView.background)?.draw(c)   // the cream with paws
            c.translate((sourceAt[0] - backdropAt[0]).toFloat(), (sourceAt[1] - backdropAt[1]).toFloat())
            c.translate(-source.scrollX.toFloat(), -source.scrollY.toFloat())
            source.draw(c)                                   // the cards under the bar
        } catch (e: RuntimeException) {
            broken = true                                    // e.g. a picture the phone can't draw here: plain tint
            return false
        }
        node.setPosition(0, 0, w, h)
        node.setRenderEffect(RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
        val rc = node.beginRecording(w, h)
        rc.scale(scale, scale)
        rc.drawBitmap(bmp, 0f, 0f, paint)
        node.endRecording()
        return true
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (canvas.isHardwareAccelerated && node.hasDisplayList()) {
            canvas.save()
            clipRect.set(b)
            clip.reset()
            clip.addRoundRect(clipRect, radiusPx, radiusPx, Path.Direction.CW)
            canvas.clipPath(clip)
            canvas.drawRenderNode(node)
            canvas.restore()
        }
        tint?.let { it.bounds = b; it.draw(canvas) }
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radiusPx)
        outline.alpha = 1f
    }

    override fun setAlpha(alpha: Int) { tint?.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { tint?.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
