package com.example.pettracker

import android.content.Context
import com.google.firebase.auth.FirebaseAuth

/**
 * UI-8.3: every page uses the same meal limit as the feeder.
 *
 * The feeder reads the limit from Firebase (settings/mealLimit). The phone keeps a copy
 * (SettingsStorage) so pages open fast and work offline, but that copy can be out of date:
 * a new phone, the app reinstalled, or the limit changed on another phone. Then Home said
 * "2 of 3 meals" while the feeder allowed 4. Each page now refreshes its copy from Firebase
 * when it opens, and redraws if the limit changed.
 */
object MealLimitSync {

    /** Reads the limit from Firebase into the phone's copy. [onChanged] runs only if it changed. */
    @JvmStatic
    fun pull(context: Context, onChanged: () -> Unit) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val settings = SettingsStorage(context)
        PetCloudRepository(uid).loadMealLimit { cloudLimit ->
            if (cloudLimit == null) {
                // Nothing online yet: put the phone's limit there, so the feeder uses the same one
                PetCloudRepository(uid).saveMealLimit(settings.mealLimit)
            } else if (cloudLimit != settings.mealLimit) {
                settings.mealLimit = cloudLimit
                onChanged()
            }
        }
    }
}
