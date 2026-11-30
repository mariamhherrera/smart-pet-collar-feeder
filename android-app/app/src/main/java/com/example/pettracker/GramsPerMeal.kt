package com.example.pettracker

import kotlin.math.roundToInt

/**
 * ABF-4.2: how many grams to give at each meal.
 * Plain Kotlin with no Android code, so it can be unit tested (and used by SIM-1).
 *
 *   grams per meal = daily calories / kcal per gram / meals per day
 *
 * Example: 600 kcal a day, food 3.5 kcal/g, 3 meals -> 600 / 3.5 / 3 = 57 g per meal.
 *
 * Safe range (SIM-1 counts the days outside it): every meal from 10 g to 500 g,
 * the same limits as the feeder (it refuses anything else). The grams are never
 * changed to fit: a meal outside the range is shown with a warning instead,
 * so the pet is not overfed or underfed without the owner knowing.
 */
object GramsPerMeal {

    const val MIN_GRAMS = 10     // feeder_bluetooth.ino: gramsAreValid()
    const val MAX_GRAMS = 500

    enum class Problem { NONE, TOO_SMALL, TOO_BIG }

    data class Result(val grams: Int, val mealsPerDay: Int, val problem: Problem) {
        val isSafe: Boolean get() = problem == Problem.NONE
    }

    /** Null when it can't be worked out: no daily calories, kcal per gram not set, or no meals. */
    @JvmStatic
    fun perMeal(dailyCalories: Int?, kcalPerGram: Double, mealsPerDay: Int): Result? {
        if (dailyCalories == null || dailyCalories <= 0) return null
        if (kcalPerGram <= 0.0 || mealsPerDay < 1) return null
        val grams = (dailyCalories / kcalPerGram / mealsPerDay).roundToInt()
        val problem = when {
            grams < MIN_GRAMS -> Problem.TOO_SMALL
            grams > MAX_GRAMS -> Problem.TOO_BIG
            else -> Problem.NONE
        }
        return Result(grams, mealsPerDay, problem)
    }

    /** The line shown on the Feeder page, under the daily calories. */
    @JvmStatic
    fun text(dailyCalories: Int?, kcalPerGram: Double, mealsPerDay: Int): String {
        if (dailyCalories == null) return "Fill in the pet profile to get the grams per meal"
        val result = perMeal(dailyCalories, kcalPerGram, mealsPerDay)
            ?: return "Set the food's kcal per gram in Settings to get the grams per meal"
        val meals = if (result.mealsPerDay == 1) "1 meal a day" else "${result.mealsPerDay} meals a day"
        return when (result.problem) {
            Problem.NONE -> "${result.grams} g per meal, $meals"
            Problem.TOO_BIG -> "${result.grams} g per meal is more than the feeder can give ($MAX_GRAMS g). " +
                "Add meals per day in Settings."
            Problem.TOO_SMALL -> "${result.grams} g per meal is less than the feeder can give ($MIN_GRAMS g). " +
                "Lower the meals per day in Settings."
        }
    }

    /** True when the line should be red (outside the safe range). */
    @JvmStatic
    fun isWarning(dailyCalories: Int?, kcalPerGram: Double, mealsPerDay: Int): Boolean =
        perMeal(dailyCalories, kcalPerGram, mealsPerDay)?.isSafe == false
}
