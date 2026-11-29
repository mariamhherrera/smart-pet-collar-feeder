package com.example.pettracker

import android.app.Activity
import android.content.Context
import android.content.res.Configuration

/**
 * Dark mode: Settings > Appearance > Light, Dark or Same as phone.
 *
 * "Same as phone" does nothing here: Android picks the dark colours (values-night) by itself
 * when the phone is in dark mode. "Light" and "Dark" force one look, whatever the phone says.
 *
 * Every page calls apply() from attachBaseContext(), before its layout is loaded.
 */
object Appearance {

    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    @JvmStatic
    fun apply(activity: Activity, base: Context) {
        val choice = SettingsStorage(base).appearance
        if (choice == SYSTEM) return

        val night = if (choice == DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val config = Configuration(base.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        activity.applyOverrideConfiguration(config)
    }
}
