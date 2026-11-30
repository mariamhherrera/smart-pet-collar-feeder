package com.example.pettracker.feeder

import java.util.Locale
import kotlin.math.roundToInt

/**
 * FD-1.3: several meal times a day (up to 6), for the Feeder page and the Home card.
 * Kept apart from Android so it can be unit tested.
 *
 * A list of meals is saved as text, the same way on the phone and over Bluetooth:
 *     "08:00,120;13:00,60;19:30,90"   (time, then grams for that meal, 10 to 500) (ABF-4)
 * The feeder reads the same text (firmware/feeder/feeder_bluetooth/meals.h).
 */
object MealPlan {

    /** The feeder can hold 6 meals, the same as the highest meal limit in Settings. */
    const val MAX_MEALS = 6

    /** ABF-4: the feeder pours each meal by weight, between these (same as meals.h). */
    const val MIN_MEAL_G = 10
    const val MAX_MEAL_G = 500

    data class Meal(val hour: Int, val minute: Int, val grams: Int) {
        /** Minutes since midnight, to sort and compare meals. */
        val minuteOfDay: Int get() = hour * 60 + minute

        /** "08:00" */
        val timeText: String get() = String.format(Locale.US, "%02d:%02d", hour, minute)

        /** "08:00 120 g" for the meal chips. */
        val chipText: String get() = timeText + " " + gramsText(grams)
    }

    /** What Add meal did: the new list, or why the meal was not added. */
    data class AddResult(val meals: List<Meal>, val error: String?)

    /**
     * Adds a meal, keeping the list in time order.
     * Not added when there is already a meal at that time, or the list is full
     * (6 meals, or the meals per day from Settings).
     */
    @JvmStatic
    fun add(meals: List<Meal>, meal: Meal, mealLimit: Int): AddResult {
        val most = minOf(mealLimit, MAX_MEALS)
        if (meals.any { it.minuteOfDay == meal.minuteOfDay }) {
            return AddResult(meals, "There's already a meal at ${meal.timeText}.")
        }
        if (meals.size >= most) {
            return AddResult(meals, "Your limit is $most meals a day. You can change it in Settings.")
        }
        return AddResult(sorted(meals + meal), null)
    }

    @JvmStatic
    fun remove(meals: List<Meal>, index: Int): List<Meal> =
        meals.filterIndexed { i, _ -> i != index }

    @JvmStatic
    fun sorted(meals: List<Meal>): List<Meal> = meals.sortedBy { it.minuteOfDay }

    /** The next meal from now (a time in minutes since midnight), and whether it is tomorrow. */
    data class Upcoming(val meal: Meal, val tomorrow: Boolean, val then: Meal?)

    /**
     * The next meal after [nowMinute]. After the last meal of the day, it is tomorrow's first meal.
     * [Upcoming.then] is the meal after that one, for "Then 19:30" (null after today's last meal).
     * Null when there are no meals.
     */
    @JvmStatic
    fun next(meals: List<Meal>, nowMinute: Int): Upcoming? {
        val list = sorted(meals)
        if (list.isEmpty()) return null
        val index = list.indexOfFirst { it.minuteOfDay > nowMinute }
        if (index < 0) return Upcoming(list[0], true, null)
        return Upcoming(list[index], false, list.getOrNull(index + 1))
    }

    /** "3 of 4 meals a day" under the chips. */
    @JvmStatic
    fun countText(count: Int, mealLimit: Int): String = "$count of ${minOf(mealLimit, MAX_MEALS)} meals a day"

    /** Writes the meals as "08:00,120;13:00,60" ("" = no meals). */
    @JvmStatic
    fun toText(meals: List<Meal>): String =
        sorted(meals).joinToString(";") { it.timeText + "," + it.grams }

    /**
     * Reads "08:00,120;13:00,60". Wrong parts are skipped, so a bad save never breaks the page.
     * ABF-4: meals saved before grams ("08:00,1") are skipped too.
     */
    @JvmStatic
    fun fromText(text: String?): List<Meal> {
        if (text.isNullOrBlank()) return emptyList()
        val meals = text.split(";").mapNotNull { part ->
            val match = Regex("""\s*(\d{1,2}):(\d{2}),(\d{1,4})\s*""").matchEntire(part) ?: return@mapNotNull null
            val (h, m, g) = match.destructured
            val meal = Meal(h.toInt(), m.toInt(), g.toInt())
            if (meal.hour > 23 || meal.minute > 59 || !gramsAreValid(meal.grams)) null else meal
        }
        return sorted(meals.distinctBy { it.minuteOfDay }).take(MAX_MEALS)
    }

    /** The list as Firebase saves it in feeder/schedule/meals (the feeder reads targetGrams). */
    @JvmStatic
    fun toFirebase(meals: List<Meal>): List<Map<String, Int>> =
        sorted(meals).map { mapOf("hour" to it.hour, "minute" to it.minute, "targetGrams" to it.grams) }

    // ---------- ABF-4: grams ----------

    @JvmStatic
    fun gramsAreValid(grams: Int): Boolean = grams in MIN_MEAL_G..MAX_MEAL_G

    /** "120 g" */
    @JvmStatic
    fun gramsText(grams: Int): String = "$grams g"

    /** What the owner typed, as grams, or null if it is not a number from 10 to 500. */
    @JvmStatic
    fun gramsFromInput(text: String?): Int? =
        text?.trim()?.toIntOrNull()?.takeIf { gramsAreValid(it) }

    /** Food per day: all the meals added up. */
    @JvmStatic
    fun gramsPerDay(meals: List<Meal>): Int = meals.sumOf { it.grams }

    /**
     * ABF-2: the same meal times with [gramsPerDay] shared equally between them.
     * Null if there are no meals, or a meal would be under 10 g or over 500 g.
     */
    @JvmStatic
    fun shareDaily(meals: List<Meal>, gramsPerDay: Int): List<Meal>? {
        if (meals.isEmpty()) return null
        val each = (gramsPerDay.toDouble() / meals.size).roundToInt()
        if (!gramsAreValid(each)) return null
        return sorted(meals).map { it.copy(grams = each) }
    }
}
