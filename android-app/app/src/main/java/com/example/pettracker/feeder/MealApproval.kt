package com.example.pettracker.feeder

import com.example.pettracker.ActivityAdjustment
import kotlin.math.abs

/**
 * ABF-2: the owner approves a suggested amount of food before it is used.
 * Kept apart from Android so it can be unit tested.
 *
 * The suggestion is grams per day (ABF-4.2: daily calories / food label, adjusted with
 * activity by ABF-3). The meals keep their times; Approve shares the new amount equally
 * between them. Nothing changes until the owner taps Approve.
 */
object MealApproval {

    /** Smaller differences are not worth asking about (the feeder stops within 5 g anyway). */
    const val MIN_DIFFERENCE_G = 5

    /** What the suggestion card shows. */
    data class Card(
        val suggestedPerDay: Int,
        val currentPerDay: Int,
        val suggestedPerMeal: Int,
        val mealCount: Int
    ) {
        /** "Suggested: 130 g a day (65 g × 2 meals)" */
        val suggestedText: String
            get() = "Suggested: $suggestedPerDay g a day ($suggestedPerMeal g × ${meals(mealCount)})"

        /** "Now: 120 g a day" */
        val currentText: String get() = "Now: $currentPerDay g a day"
    }

    /**
     * The card to show, or null when there is nothing to ask:
     * no suggestion yet, no meals, almost the same as now, the owner already kept the
     * current amount for this exact suggestion, or a meal would be under 10 g or over 500 g.
     */
    @JvmStatic
    fun card(meals: List<MealPlan.Meal>, suggestedPerDay: Int?, keptSuggestion: Int?): Card? {
        if (suggestedPerDay == null || meals.isEmpty()) return null
        if (suggestedPerDay == keptSuggestion) return null
        val current = MealPlan.gramsPerDay(meals)
        if (abs(suggestedPerDay - current) < MIN_DIFFERENCE_G) return null
        val shared = MealPlan.shareDaily(meals, suggestedPerDay) ?: return null
        return Card(suggestedPerDay, current, shared.first().grams, meals.size)
    }

    /** Approve: the same meal times with the suggested amount (null if it can't be shared). */
    @JvmStatic
    fun approve(meals: List<MealPlan.Meal>, suggestedPerDay: Int): List<MealPlan.Meal>? =
        MealPlan.shareDaily(meals, suggestedPerDay)

    /**
     * Feed now gives one meal, automatically (no box to type in):
     * the same grams as the Per meal tile (ABF-4.2: daily calories / kcal per gram / meals),
     * or the scheduled meal size while the food label is missing. Null when neither is known.
     * The meals per day are the meals on the schedule, or the meal limit while there are none.
     */
    @JvmStatic
    fun feedNowGrams(baseCalories: Int?, activityChange: Double, kcalPerGram: Double,
                     meals: List<MealPlan.Meal>, mealLimit: Int, vetGramsPerDay: Int?): Int? {
        val mealsPerDay = if (meals.isEmpty()) mealLimit else meals.size
        // The vet's amount always comes first
        if (vetGramsPerDay != null) {
            perMealFromDaily(vetGramsPerDay, mealsPerDay)?.let { return it }
        }
        estimatedPerMeal(baseCalories, activityChange, kcalPerGram, mealsPerDay)
            ?.takeIf { MealPlan.gramsAreValid(it) }?.let { return it }
        return MealPlan.sorted(meals).firstOrNull()?.grams
    }

    /**
     * The app's estimate per meal: ABF-1 calories with this week's activity (ABF-3),
     * turned into grams (ABF-4.2) and kept inside ±10% of the formula (SIM-1.3 fix).
     * Null without a profile or a food label. Can be outside 10 to 500 g: check before feeding.
     */
    @JvmStatic
    fun estimatedPerMeal(baseCalories: Int?, activityChange: Double, kcalPerGram: Double, mealsPerDay: Int): Int? {
        if (baseCalories == null || baseCalories <= 0 || kcalPerGram <= 0.0 || mealsPerDay < 1) return null
        val calories = ActivityAdjustment.adjustedCalories(baseCalories, activityChange) ?: return null
        return ActivityAdjustment.safeGramsPerMeal(baseCalories, calories, kcalPerGram, mealsPerDay)
    }

    // ---------- Amount from the vet ----------

    /** Up to 6 meals of 500 g. */
    const val MAX_VET_GRAMS_PER_DAY = MealPlan.MAX_MEAL_G * MealPlan.MAX_MEALS

    /** What the owner typed as the vet's grams per day, or null if it is not 10 to 3000. */
    @JvmStatic
    fun vetGramsFromInput(text: String?): Int? =
        text?.trim()?.toIntOrNull()?.takeIf { it in MealPlan.MIN_MEAL_G..MAX_VET_GRAMS_PER_DAY }

    /** Grams per day shared between [mealsPerDay] meals, or null if a meal would be under 10 g or over 500 g. */
    @JvmStatic
    fun perMealFromDaily(gramsPerDay: Int, mealsPerDay: Int): Int? {
        if (mealsPerDay < 1) return null
        val each = Math.round(gramsPerDay.toDouble() / mealsPerDay).toInt()
        return each.takeIf { MealPlan.gramsAreValid(it) }
    }

    /**
     * When a meal time is added or removed: the same food for the day, shared again between
     * the new list, so the pet doesn't get double (1 meal of 130 g + a new one = 2 x 65 g).
     * The day's amount comes from the vet's amount, else the app's estimate (with this week's
     * activity, inside ±10%), else what the meals added up to before ([previousPerDay]).
     * Not a change of the day's amount, so it doesn't need Approve (ABF-2).
     * If nothing can be shared (first meal, no estimate), the meals stay as typed.
     */
    @JvmStatic
    fun reshare(newMeals: List<MealPlan.Meal>, previousPerDay: Int, baseCalories: Int?, activityChange: Double,
                kcalPerGram: Double, vetGramsPerDay: Int?): List<MealPlan.Meal> {
        if (newMeals.isEmpty()) return newMeals
        val count = newMeals.size
        val perMeal = (if (vetGramsPerDay != null) perMealFromDaily(vetGramsPerDay, count)
                       else estimatedPerMeal(baseCalories, activityChange, kcalPerGram, count)
                           ?.takeIf { MealPlan.gramsAreValid(it) })
            ?: (if (previousPerDay > 0) perMealFromDaily(previousPerDay, count) else null)
            ?: return newMeals
        return MealPlan.sorted(newMeals).map { it.copy(grams = perMeal) }
    }

    /** "Gives one meal: 62 g" under the Feed now button, or how to get an amount. */
    @JvmStatic
    fun feedNowText(grams: Int?): String =
        if (grams == null) "Set the amount on the Feeder page to feed now" else "Gives one meal: $grams g"

    /** The ⓘ pop-up: this is an estimate (asked for in ABF-4 review). */
    const val ESTIMATE_TITLE = "About this suggestion"
    const val ESTIMATE_TEXT =
        "This amount is an estimate from your pet's weight, age, neutered status, activity and " +
            "the calories on the food label. Every pet is different: indoor or less active pets " +
            "may need less. Check with your vet, especially if your pet has a health condition " +
            "or is gaining or losing weight."

    private fun meals(count: Int) = if (count == 1) "1 meal" else "$count meals"
}
