package com.example.pettracker

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * The premium feel on the 5 main pages (BottomNav.setUp calls it):
 *  - the page scrolls under the top and bottom bars, which are real frosted glass on Android 12+
 *  - the top capsule gets a little slimmer and floats higher as you scroll; Home's status pills slide away
 *  - cards and buttons sink when pressed and spring back
 *  - a tiny vibration on switches and chips
 * The top bar keeps the same look as before when the page is at the top.
 */
object Premium {

    @JvmStatic
    fun setUp(activity: Activity) {
        val top = activity.findViewById<View>(R.id.topBar) ?: return
        val bottom = activity.findViewById<View>(R.id.bottomNav) ?: return
        val page = top.parent as? LinearLayout ?: return
        if (bottom.parent !== page) return
        val middle = (0 until page.childCount).map { page.getChildAt(it) }
            .firstOrNull { it !== top && it !== bottom && ((it.layoutParams as? LinearLayout.LayoutParams)?.weight ?: 0f) > 0f }
            ?: return
        val scroller = (if (middle is SwipeRefreshLayout) middle.getChildAt(0) else middle) as? ViewGroup ?: return

        floatBars(page, top, bottom, middle, scroller)
        tightenOnScroll(activity, scroller)
        (scroller.getChildAt(0) as? ViewGroup)?.let { springAndTicks(it) }

        if (Build.VERSION.SDK_INT >= 31) {
            val r = 28f * activity.resources.displayMetrics.density
            activity.findViewById<View>(R.id.topBarCapsule)?.let { glass(it, middle, page, r) }
            activity.findViewById<View>(R.id.navPill)?.let { glass(it, middle, page, r) }
        }
    }

    /**
     * The scrolling part goes under both bars: the page and the two bars are stacked in one
     * layer (page full size, top bar on top, bottom bar at the bottom). The page's padding keeps
     * the content in the same place as before at rest.
     */
    private fun floatBars(page: LinearLayout, top: View, bottom: View, middle: View, scroller: ViewGroup) {
        val at = page.indexOfChild(top)
        page.removeView(top)
        page.removeView(middle)
        page.removeView(bottom)
        val stack = FrameLayout(page.context)
        stack.addView(middle, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        stack.addView(top, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        stack.addView(bottom, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        page.addView(stack, at.coerceIn(0, page.childCount), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        scroller.clipToPadding = false
        val padTop = scroller.paddingTop
        val padBottom = scroller.paddingBottom
        var lastTop = -1
        var lastBottom = -1
        val fit = {
            val th = top.height
            val bh = bottom.height
            if (th != lastTop || bh != lastBottom) {
                lastTop = th
                lastBottom = bh
                scroller.setPadding(scroller.paddingLeft, padTop + th, scroller.paddingRight, padBottom + bh)
                if (middle is SwipeRefreshLayout) {
                    val d = top.resources.displayMetrics.density
                    middle.setProgressViewOffset(false, th - (24 * d).toInt(), th + (40 * d).toInt())
                }
            }
        }
        top.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
        bottom.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
    }

    /** Scrolling down: capsule slightly smaller with a deeper shadow; Home's pills slide up and fade. */
    private fun tightenOnScroll(activity: Activity, scroller: View) {
        val capsule = activity.findViewById<View>(R.id.topBarCapsule) ?: return
        val pills = activity.findViewById<View>(R.id.topBarStatus)
        val d = activity.resources.displayMetrics.density
        val restElevation = capsule.elevation
        scroller.setOnScrollChangeListener { _, _, y, _, _ ->
            val k = (y / (60f * d)).coerceIn(0f, 1f)
            capsule.scaleX = 1f - 0.05f * k
            capsule.scaleY = 1f - 0.05f * k
            capsule.elevation = restElevation + 9f * d * k
            if (pills != null && pills.visibility == View.VISIBLE) {
                val p = (y / (36f * d)).coerceIn(0f, 1f)
                pills.alpha = 1f - p
                pills.translationY = -16f * d * p
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun springAndTicks(content: ViewGroup) {
        // Cards: the big blocks directly in the page
        for (i in 0 until content.childCount) {
            val card = content.getChildAt(i)
            if (card is ViewGroup && card.background != null) {
                if (!card.isClickable) card.isClickable = true
                card.stateListAnimator = spring(0.97f)
            }
        }
        // Buttons spring too; switches and chips give a tiny tick
        walk(content) { v ->
            when (v) {
                is CompoundButton -> v.setOnTouchListener { view, e ->
                    if (e.action == MotionEvent.ACTION_UP) Haptics.tap(view)
                    false
                }
                is Button -> if (v.id != R.id.buttonFeedNow) v.stateListAnimator = spring(0.95f)   // Feed now has its own bounce
            }
        }
    }

    private fun walk(v: View, each: (View) -> Unit) {
        each(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), each)
    }

    /** Pressed: sink to [scale]. Let go: spring back with a little bounce. */
    private fun spring(scale: Float): StateListAnimator {
        val down = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(null, View.SCALE_X, scale),
                ObjectAnimator.ofFloat(null, View.SCALE_Y, scale)
            )
            duration = 110
            interpolator = DecelerateInterpolator()
        }
        val up = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(null, View.SCALE_X, 1f),
                ObjectAnimator.ofFloat(null, View.SCALE_Y, 1f)
            )
            duration = 420
            interpolator = OvershootInterpolator(2.5f)
        }
        return StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), down)
            addState(intArrayOf(), up)
        }
    }

    private fun glass(bar: View, source: View, backdrop: View, radius: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        val glass = GlassBackground(bar, source, backdrop, radius, bar.background)
        bar.background = glass
        bar.viewTreeObserver.addOnPreDrawListener(glass.preDraw)
    }
}
