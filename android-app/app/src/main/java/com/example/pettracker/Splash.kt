package com.example.pettracker

import android.app.Activity
import android.os.Build

/**
 * Android 12+: when the splash screen (teal with the paw icon) goes away, the icon grows a
 * little and everything fades out, instead of just disappearing. Older phones have no splash.
 */
object Splash {

    @JvmStatic
    fun fadeOut(activity: Activity) {
        if (Build.VERSION.SDK_INT < 31) return
        activity.splashScreen.setOnExitAnimationListener { splash ->
            splash.iconView?.animate()?.scaleX(1.25f)?.scaleY(1.25f)?.setDuration(350)?.start()
            splash.animate().alpha(0f).setDuration(350)
                .withEndAction { splash.remove() }
                .start()
        }
    }
}
