package com.example.pettracker

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * ABF-1.1: how many calories the pet needs per day, from the pet profile.
 * Plain Kotlin with no Android code, so it can be unit tested.
 *
 *   Resting energy (RER) = 70 x weight(kg)^0.75
 *   Daily calories (MER) = RER x factor
 *
 * Factors from the Merck Veterinary Manual, "Daily Maintenance Energy Requirements
 * for Dogs and Cats":
 *   Dog:  neutered adult 1.6, intact adult 1.8, puppy under 4 months 3.0, puppy 4 to 12 months 2.0
 *   Cat:  neutered adult 1.2, intact adult 1.4, kitten (under 1 year) 2.5
 *
 * This is a starting point only. ABF-3 raises or lowers it with the pet's activity.
 */
object DailyCalories {

    /** Age in years under which a puppy is "under 4 months". */
    const val YOUNG_PUPPY_YEARS = 4.0 / 12.0

    /** Age in years under which a dog or cat is not an adult yet. */
    const val ADULT_YEARS = 1.0

    /** Resting energy in kcal per day. */
    @JvmStatic
    fun resting(weightKg: Double): Double = 70.0 * weightKg.pow(0.75)

    /** The factor for this pet, or null if the species is not Dog or Cat. */
    @JvmStatic
    fun factor(species: String, ageYears: Double, neutered: Boolean): Double? =
        when (species.trim().lowercase()) {
            "dog" -> when {
                ageYears < YOUNG_PUPPY_YEARS -> 3.0
                ageYears < ADULT_YEARS -> 2.0
                neutered -> 1.6
                else -> 1.8
            }
            "cat" -> when {
                ageYears < ADULT_YEARS -> 2.5
                neutered -> 1.2
                else -> 1.4
            }
            else -> null
        }

    /**
     * Daily calories in kcal, rounded, or null if the profile can't give one
     * (species not Dog or Cat, weight not above 0, age below 0).
     */
    @JvmStatic
    fun perDay(species: String, weightKg: Double, ageYears: Double, neutered: Boolean): Int? {
        if (!weightKg.isFinite() || weightKg <= 0.0) return null
        if (!ageYears.isFinite() || ageYears < 0.0) return null
        val f = factor(species, ageYears, neutered) ?: return null
        return (resting(weightKg) * f).roundToInt()
    }

    // ---------- ABF-1.3: shown on the Feeder page ----------

    /** Daily calories for a saved profile, or null if there is no usable profile. */
    @JvmStatic
    fun forProfile(profile: PetProfile?): Int? =
        profile?.let { perDay(it.species, it.weight, it.age, it.neutered) }

    /** The line under the number, for example "Neutered cat, 10 kg, 9 years". */
    @JvmStatic
    fun describe(profile: PetProfile): String {
        val species = profile.species.trim().lowercase()
        val status = if (profile.neutered) "Neutered" else "Not neutered"
        return "$status $species, ${shortNumber(profile.weight)} kg, ${shortNumber(profile.age)} " +
                (if (profile.age == 1.0) "year" else "years")
    }

    /** 10.0 -> "10", 4.25 -> "4.3" */
    private fun shortNumber(value: Double): String {
        val rounded = (value * 10).roundToInt() / 10.0
        return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
    }
}