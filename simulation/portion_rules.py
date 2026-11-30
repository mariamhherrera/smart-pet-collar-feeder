"""
SIM-1.2: THE PORTION RULES, THE SAME AS THE APP.

Each function copies one rule from the Android app, so the simulation tests
exactly what the app does:
  - daily_calories      ABF-1.1  DailyCalories.kt       (Merck factors)
  - activity_change     ABF-3.2  ActivityAdjustment.kt  (half the change, at most 10%)
  - adjusted_calories   ABF-3.2  ActivityAdjustment.kt
  - grams_per_meal      ABF-4.2  GramsPerMeal.kt        (feeder limits 10 to 500 g)

Kotlin's roundToInt() rounds 0.5 up, so round_half_up() is used instead of Python's round().
"""

import math

# ABF-3 (ActivityAdjustment.kt)
MAX_CHANGE = 0.10
SHARE_OF_CHANGE = 0.5
MIN_DAYS_WITH_DATA = 5
MIN_OLDER_WEEK_MINUTES = 30

# ABF-4.2 (GramsPerMeal.kt, the same as the feeder's gramsAreValid())
MIN_GRAMS = 10
MAX_GRAMS = 500


def round_half_up(x):
    """Like Kotlin's roundToInt(): 2.5 -> 3."""
    return int(math.floor(x + 0.5))


def daily_calories(species, weight_kg, age_years, neutered):
    """ABF-1.1: 70 x weight^0.75 x factor (Merck Veterinary Manual)."""
    if weight_kg <= 0 or age_years < 0:
        return None
    if species == "dog":
        if age_years < 4 / 12:
            factor = 3.0
        elif age_years < 1:
            factor = 2.0
        else:
            factor = 1.6 if neutered else 1.8
    elif species == "cat":
        if age_years < 1:
            factor = 2.5
        else:
            factor = 1.2 if neutered else 1.4
    else:
        return None
    return round_half_up(70 * weight_kg ** 0.75 * factor)


def week(minutes_by_day, day_indexes):
    """ABF-3.1: active minutes and number of days with collar data (None = no data that day)."""
    minutes = 0
    with_data = 0
    for d in day_indexes:
        if 0 <= d < len(minutes_by_day) and minutes_by_day[d] is not None:
            minutes += minutes_by_day[d]
            with_data += 1
    return minutes, with_data


def activity_change(minutes_by_day, today):
    """
    ABF-3.2: compares the last 7 complete days (today - 7 to today - 1)
    with the 7 days before. Returns the change as a fraction (0.05 = +5%).
    """
    recent_min, recent_days = week(minutes_by_day, range(today - 7, today))
    older_min, older_days = week(minutes_by_day, range(today - 14, today - 7))
    if recent_days < MIN_DAYS_WITH_DATA or older_days < MIN_DAYS_WITH_DATA \
            or older_min < MIN_OLDER_WEEK_MINUTES:
        return 0.0
    recent_per_day = recent_min / recent_days
    older_per_day = older_min / older_days
    activity = (recent_per_day - older_per_day) / older_per_day
    return max(-MAX_CHANGE, min(MAX_CHANGE, activity * SHARE_OF_CHANGE))


def adjusted_calories(base_calories, change):
    """ABF-3.2: the ABF-1 calories with this week's change (never more than 10% away)."""
    change = max(-MAX_CHANGE, min(MAX_CHANGE, change))
    return round_half_up(base_calories * (1 + change))


def safe_grams_per_meal(base_calories, calories, kcal_per_gram, meals_per_day):
    """
    SIM-1.3 fix: the same grams as grams_per_meal(), but kept inside the +/-10% band.
    Rounding 66.6 g up to 67 g can push a meal just past +10% (10.7%), so near the
    edges the grams are rounded towards the middle instead.
    """
    grams, feeder = grams_per_meal(calories, kcal_per_gram, meals_per_day)
    lowest = math.ceil(base_calories * (1 - MAX_CHANGE) / kcal_per_gram / meals_per_day)
    highest = math.floor(base_calories * (1 + MAX_CHANGE) / kcal_per_gram / meals_per_day)
    grams = max(lowest, min(highest, grams))
    feeder = "too small" if grams < MIN_GRAMS else "too big" if grams > MAX_GRAMS else "ok"
    return grams, feeder


def grams_per_meal(calories, kcal_per_gram, meals_per_day):
    """ABF-4.2: grams per meal, and 'ok', 'too small' or 'too big' for the feeder."""
    grams = round_half_up(calories / kcal_per_gram / meals_per_day)
    if grams < MIN_GRAMS:
        return grams, "too small"
    if grams > MAX_GRAMS:
        return grams, "too big"
    return grams, "ok"
