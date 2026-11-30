package com.example.pettracker

/**
 * History page, Movement card: turns the day's collar readings into something the owner understands.
 * Instead of "Average 0.01 g", it shows how much of the day the pet was moving:
 *   "Mostly resting · 4% active"
 *
 * A reading counts as "moving" when the collar says walking or running (COL-2).
 * Old readings without that: moving if the collar shook more than 0.10 g
 * (the same bounce the collar uses to count a step, PEAK_HEIGHT_G).
 */
object MovementLevel {

    const val MOVING_FROM_G = 0.10

    /** True when the pet was walking or running at the time of this reading. */
    fun isMoving(activity: String?, movementG: Double): Boolean = when (activity) {
        "walking", "running" -> true
        "resting" -> false
        else -> movementG >= MOVING_FROM_G
    }

    /** 100 when moving, 0 when resting. Averaged on the graph, this gives the % of time moving. */
    fun points(moving: List<Boolean>): FloatArray =
        FloatArray(moving.size) { if (moving[it]) 100f else 0f }

    /** % of the readings where the pet was moving, from 0 to 100. */
    fun percentActive(moving: List<Boolean>): Int =
        if (moving.isEmpty()) 0 else Math.round(moving.count { it } * 100f / moving.size)

    /** A word for the day. */
    fun levelName(percent: Int): String = when {
        percent < 10 -> "Mostly resting"
        percent < 30 -> "Lightly active"
        percent < 60 -> "Active"
        else -> "Very active"
    }

    /** "Mostly resting · 4% active" */
    fun summary(moving: List<Boolean>): String {
        val percent = percentActive(moving)
        return levelName(percent) + " · " + percent + "% active"
    }
}
