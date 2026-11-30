package com.example.pettracker

/** Battery icon colour: green above 40%, orange from 21 to 40%, red at 20% or lower (same as the low battery alert). */
object BatteryLevel {
    enum class Level { GOOD, MEDIUM, LOW }

    fun of(percent: Int): Level = when {
        percent > 40 -> Level.GOOD
        percent > CollarAlerts.LOW_BATTERY_PERCENT -> Level.MEDIUM
        else -> Level.LOW
    }
}
