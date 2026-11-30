package com.example.pettracker

import org.junit.Assert.assertEquals
import org.junit.Test

/** UI-8.3: the meal limit saved in Firebase is the one every page uses. */
class MealLimitCloudTest {

    @Test
    fun readsTheLimitFirebaseSends() {
        assertEquals(4, MealLimit.limitFromCloud(4L))      // Firebase sends whole numbers as Long
        assertEquals(1, MealLimit.limitFromCloud(1))
        assertEquals(6, MealLimit.limitFromCloud(6.0))
        assertEquals(3, MealLimit.limitFromCloud(" 3 "))
    }

    @Test
    fun ignoresMissingOrWrongLimits() {
        assertEquals(null, MealLimit.limitFromCloud(null))  // nothing saved online yet
        assertEquals(null, MealLimit.limitFromCloud(0))
        assertEquals(null, MealLimit.limitFromCloud(7))     // the feeder never gives more than 6
        assertEquals(null, MealLimit.limitFromCloud("lots"))
    }
}
