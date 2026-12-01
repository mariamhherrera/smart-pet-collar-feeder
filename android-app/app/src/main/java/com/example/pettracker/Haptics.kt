package com.example.pettracker

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Small vibrations so a button press feels confirmed (like Apple Pay or Google Pay).
 * They follow the phone's own "Touch feedback" setting, and the emulator can't vibrate:
 * test on a real phone.
 */
object Haptics {

    /** A light tick the moment the button is pressed. */
    @JvmStatic
    fun tap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** It worked: a short, crisp "done" buzz. */
    @JvmStatic
    fun success(view: View) {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
            else HapticFeedbackConstants.LONG_PRESS
        )
    }

    /** It didn't work (no amount, daily limit, not sent): a double "nope" buzz. */
    @JvmStatic
    fun error(view: View) {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT
            else HapticFeedbackConstants.LONG_PRESS
        )
    }
}
