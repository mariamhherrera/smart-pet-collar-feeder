package com.example.pettracker.feeder

import kotlin.math.roundToInt

/**
 * ABF-4.1: the food's calories, typed exactly as printed on the bag, with its unit.
 * No math for the owner: 3500 kcal/kg, 350 kcal/100 g and 3.5 kcal/g are all the same food.
 * The app keeps kcal per gram (what ABF-4.2 divides by) and remembers the unit for display.
 * Plain Kotlin with no Android code, so it can be unit tested.
 *
 * kcal per cup is not offered: a cup of kibble weighs differently for every food,
 * so it can't be turned into grams without weighing a cup.
 */
object FoodCalories {

    /** The units printed on food bags. [gramsPer] = how many grams the number is for. */
    enum class FoodUnit(val label: String, val gramsPer: Double) {
        PER_KG("kcal/kg", 1000.0),
        PER_100G("kcal/100 g", 100.0),
        PER_G("kcal/g", 1.0)
    }

    /** Same limits as FoodLabel: 0.5 to 6 kcal per gram (wet food about 1, dry food 3 to 4.5). */
    const val MIN_KCAL_PER_GRAM = 0.5
    const val MAX_KCAL_PER_GRAM = 6.0

    /** The saved unit, or kcal/kg (the most common on bags) when none was saved yet. */
    @JvmStatic
    fun unitFrom(name: String?): FoodUnit = FoodUnit.values().firstOrNull { it.name == name } ?: FoodUnit.PER_KG

    /**
     * What the owner typed, in [unit], as kcal per gram (2 decimals).
     * "3500", "3 500" and "3,5" all work. Null if it is not a number or is outside the limits.
     */
    @JvmStatic
    fun toKcalPerGram(typed: String?, unit: FoodUnit): Double? {
        val text = typed?.trim()?.replace(" ", "")?.replace(',', '.') ?: return null
        val number = text.toDoubleOrNull() ?: return null
        if (!number.isFinite()) return null
        val perGram = number / unit.gramsPer
        if (perGram < MIN_KCAL_PER_GRAM || perGram > MAX_KCAL_PER_GRAM) return null
        return (perGram * 100).roundToInt() / 100.0
    }

    /** The number to show in [unit]: 3.5 kcal/g -> "3500" (kcal/kg), "350" (kcal/100 g), "3.5" (kcal/g). */
    @JvmStatic
    fun numberText(kcalPerGram: Double, unit: FoodUnit): String {
        val value = kcalPerGram * unit.gramsPer
        val rounded = (value * 100).roundToInt() / 100.0
        return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
    }

    /** "3500 kcal/kg" for the Calorie content row. */
    @JvmStatic
    fun display(kcalPerGram: Double, unit: FoodUnit): String = numberText(kcalPerGram, unit) + " " + unit.label

    /** The error under the box, in the unit that is picked: "Enter a number from 500 to 6000 kcal/kg". */
    @JvmStatic
    fun error(unit: FoodUnit): String =
        "Enter the number on the bag, from ${numberText(MIN_KCAL_PER_GRAM, unit)} to " +
            "${numberText(MAX_KCAL_PER_GRAM, unit)} ${unit.label}"
}
