package com.example.pettracker

import android.content.Context
import com.google.firebase.auth.FirebaseAuth

/**
 * UI-8.3: every page uses the same meal limit as the feeder.
 *
 * The feeder reads the limit from Firebase (settings/mealLimit, and feeder/nextLimit for a lower
 * limit that starts tomorrow). The phone keeps a copy (SettingsStorage) so pages open fast and
 * work offline, but that copy can be out of date: a new phone, the app reinstalled, or the limit
 * changed on another phone. Each page refreshes it from Firebase when it opens.
 */
object MealLimitSync {

    /** Reads the limits from Firebase into the phone's copy. [onChanged] runs only if today's limit changed. */
    @JvmStatic
    fun pull(context: Context, onChanged: () -> Unit) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val settings = SettingsStorage(context)
        val cloud = PetCloudRepository(uid)
        cloud.loadMealLimits { current, next, nextFrom ->
            if (current == null) {
                // Nothing online yet: put the phone's limit there, so the feeder uses the same one
                cloud.saveMealLimit(settings.mealLimit)
                return@loadMealLimits
            }
            val now = System.currentTimeMillis()
            val today = MealLimit.effectiveLimit(current, next, nextFrom, now)
            val stillWaiting = next != null && nextFrom != null && now < nextFrom
            // Tomorrow has come: the lower limit is now the normal one
            if (next != null && !stillWaiting) cloud.saveMealLimits(today, null, null)

            settings.nextMealLimit = if (stillWaiting) next!! else 0
            settings.nextMealLimitFrom = if (stillWaiting) nextFrom!! else 0L
            if (today != settings.mealLimit) {
                settings.mealLimit = today
                onChanged()
            }
        }
    }

    /**
     * Settings > Save with a new limit. Raising works right away. Lowering under the meals already
     * given today waits until tomorrow. [onDone] gets the plan, so the page can say which happened.
     */
    @JvmStatic
    fun change(context: Context, chosen: Int, onDone: (MealLimit.LimitChange) -> Unit) {
        val settings = SettingsStorage(context)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        val current = settings.mealLimit
        fun applyPlan(plan: MealLimit.LimitChange) {
            settings.mealLimit = plan.today
            settings.nextMealLimit = plan.tomorrow ?: 0
            val from = if (plan.tomorrow != null) MealLimit.startOfTomorrow(System.currentTimeMillis()) else 0L
            settings.nextMealLimitFrom = from
            if (uid != null) PetCloudRepository(uid).saveMealLimits(plan.today, plan.tomorrow, if (from > 0) from else null)
            onDone(plan)
        }
        if (chosen >= current || uid == null) {
            applyPlan(MealLimit.planChange(chosen, current, 0))
            return
        }
        // Lowering: count today's meals first
        val now = System.currentTimeMillis()
        PetCloudRepository(uid).loadFeedingsBetween(MealLimit.startOfDay(now), now,
            { rows -> applyPlan(MealLimit.planChange(chosen, current, MealLimit.mealsToday(rows, now))) },
            { applyPlan(MealLimit.planChange(chosen, current, 0)) })
    }
}
