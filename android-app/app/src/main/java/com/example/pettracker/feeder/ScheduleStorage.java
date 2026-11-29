package com.example.pettracker.feeder;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;

/**
 * FD-1.2: Saves the daily meals on the phone, so they are still there after the app is closed.
 * FD-1.3: up to 6 meals a day, saved as text like "08:00,1;19:30,2" (see MealPlan).
 */
public class ScheduleStorage {

    private static final String FILE_NAME = "feeding_schedule";
    private static final String KEY_MEALS = "meals";
    // The one meal saved by the older version of the app
    private static final String KEY_HOUR = "hour";
    private static final String KEY_MINUTE = "minute";
    private static final String KEY_PORTION = "portion";

    private final SharedPreferences prefs;

    public ScheduleStorage(Context context) {
        prefs = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE);
    }

    /** Saves the meals (an empty list removes them all). */
    public void saveMeals(List<MealPlan.Meal> meals) {
        prefs.edit().putString(KEY_MEALS, MealPlan.toText(meals)).apply();
    }

    /** The saved meals, earliest first. Empty if none were saved. */
    public List<MealPlan.Meal> getMeals() {
        if (!prefs.contains(KEY_MEALS) && prefs.contains(KEY_HOUR)) {
            // Saved by the older version: keep that one meal
            return MealPlan.fromText(String.format(java.util.Locale.US, "%02d:%02d,%d",
                    prefs.getInt(KEY_HOUR, 7), prefs.getInt(KEY_MINUTE, 0), prefs.getInt(KEY_PORTION, 2)));
        }
        return MealPlan.fromText(prefs.getString(KEY_MEALS, ""));
    }

    /** True if at least one meal is saved. */
    public boolean hasSchedule() {
        return !getMeals().isEmpty();
    }
}
