package com.example.pettracker

import android.app.Activity
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat

/**
 * Our own pop-up message: a rounded dark bar (same look as the bottom bar) that slides up
 * above the bottom bar, then slides away. Replaces Android's gray Toast on our pages.
 * Tap it to close it early.
 *
 *   PetMessage.show(this, "Schedule saved")          // short (2.5 s)
 *   PetMessage.show(this, "Daily limit reached", true) // long (4 s)
 *
 * Keep using Toast right before a page closes (finish, log out): this bar lives on the page.
 */
object PetMessage {

    private const val TAG = "petMessage"

    @JvmStatic
    @JvmOverloads
    fun show(activity: Activity, text: CharSequence, long: Boolean = false) {
        if (activity.isFinishing) return
        val root = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }   // one message at a time

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val bar = TextView(activity).apply {
            tag = TAG
            this.text = text
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            typeface = ResourcesCompat.getFont(activity, R.font.plus_jakarta_sans_semibold)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_message)
            setPadding(dp(20), dp(13), dp(20), dp(13))
            elevation = dp(8).toFloat()
            maxWidth = dp(360)
            alpha = 0f
            translationY = dp(24).toFloat()
            setOnClickListener { hide(root, this) }
        }

        // Sit just above the bottom bar on the main pages, or above the phone's own bar elsewhere
        val bottomBar = activity.findViewById<View>(R.id.bottomNav)
        val systemBottom = if (Build.VERSION.SDK_INT >= 30) {
            root.rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars())?.bottom ?: 0
        } else {
            @Suppress("DEPRECATION") root.rootWindowInsets?.systemWindowInsetBottom ?: 0
        }
        val above = systemBottom +
            if (bottomBar != null && bottomBar.isShown) bottomBar.height + dp(4) else dp(24)

        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { setMargins(dp(24), 0, dp(24), above) }
        root.addView(bar, params)
        bar.announceForAccessibility(text)

        bar.animate().alpha(1f).translationY(0f).setDuration(220).start()
        bar.postDelayed({ hide(root, bar) }, if (long) 4000L else 2500L)
    }

    private fun hide(root: FrameLayout, bar: View) {
        if (bar.parent == null) return
        bar.animate().alpha(0f).translationY(bar.height / 3f).setDuration(200)
            .withEndAction { root.removeView(bar) }.start()
    }
}
