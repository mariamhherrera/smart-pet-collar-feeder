package com.example.pettracker.feeder;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;

/**
 * FD-1.2: Saves the daily meals on the phone, so they are still there after the app is closed.
 * FD-1.3: up to 6 meals a day, saved as text like "08:00,120;19:30,90" (see MealPlan).
 * ABF-4: each meal is in grams. Meals saved before (small/medium/large) are dropped.
 */
public class ScheduleStorage {

    private static final String FILE_NAME = "feeding_schedule";
    private static final String KEY_MEALS = "meals";
    // ABF-2: the suggestion the owner answered "Keep current" to, so it is not asked again
    private static final String KEY_KEPT_SUGGESTION = "keptSuggestion";
    // ABF-3: this week's activity change, worked out on the Feeder page, so Home uses the same amount
    private static final String KEY_ACTIVITY_CHANGE = "activityChange";

    // The meals per day (Settings) the meal grams were shared by, to follow a change in Settings
    private static final String KEY_MEALS_PER_DAY_USED = "mealsPerDayUsed";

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
        return MealPlan.fromText(prefs.getString(KEY_MEALS, ""));
    }

    /** ABF-2: the suggested grams per day the owner chose to ignore, or null. */
    public Integer getKeptSuggestion() {
        return prefs.contains(KEY_KEPT_SUGGESTION) ? prefs.getInt(KEY_KEPT_SUGGESTION, 0) : null;
    }

    public void setKeptSuggestion(int gramsPerDay) {
        prefs.edit().putInt(KEY_KEPT_SUGGESTION, gramsPerDay).apply();
    }

    /** ABF-3: this week's activity change (0.05 = +5%), 0 until the Feeder page worked it out. */
    public double getActivityChange() {
        return prefs.getFloat(KEY_ACTIVITY_CHANGE, 0f);
    }

    public void setActivityChange(double change) {
        prefs.edit().putFloat(KEY_ACTIVITY_CHANGE, (float) change).apply();
    }

    /** The meals per day (Settings) the saved grams were shared by. 0 = not known yet. */
    public int getMealsPerDayUsed() {
        return prefs.getInt(KEY_MEALS_PER_DAY_USED, 0);
    }

    public void setMealsPerDayUsed(int mealsPerDay) {
        prefs.edit().putInt(KEY_MEALS_PER_DAY_USED, mealsPerDay).apply();
    }

    /** True if at least one meal is saved. */
    public boolean hasSchedule() {
        return !getMeals().isEmpty();
    }

    // For screens that show one meal (the Home page's Next meal box):
    // the next meal from now, or tomorrow's first one after the last meal of the day.
    public int getHour()    { MealPlan.Meal next = nextMeal(); return next != null ? next.getHour() : 7; }
    public int getMinute()  { MealPlan.Meal next = nextMeal(); return next != null ? next.getMinute() : 0; }
    /** ABF-4: grams of the next meal, or 0 when there are no meals. */
    public int getGrams()   { MealPlan.Meal next = nextMeal(); return next != null ? next.getGrams() : 0; }

    private MealPlan.Meal nextMeal() {
        java.util.Calendar now = java.util.Calendar.getInstance();
        MealPlan.Upcoming next = MealPlan.next(getMeals(),
                now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE));
        return next != null ? next.getMeal() : null;
    }
}
