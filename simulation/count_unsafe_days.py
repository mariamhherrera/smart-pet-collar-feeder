"""
SIM-1.3: COUNT THE DAYS THE SUGGESTED PORTION IS NOT SAFE.

For every simulated day (SIM-1.1), the app's rules (SIM-1.2, portion_rules.py)
suggest the grams per meal. A day is unsafe when:
  - too big or too small for the feeder: a meal over 500 g or under 10 g, or
  - overfed or underfed: the food for the day is more than 10% away from the
    vet formula (ABF-1), so the pet's diet jumps too much.
Target: 0 unsafe days.
"""

from generate_activity_days import PETS, DAYS, HISTORY_DAYS, make_days
from portion_rules import (daily_calories, activity_change, adjusted_calories,
                           grams_per_meal, safe_grams_per_meal)

SAFE_BAND = 0.10     # at most 10% away from the formula (ABF-3)


def run_pet(pet, seed, fixed=False):
    """One row per simulated day: minutes, change, calories, grams per meal, safe or not."""
    minutes = make_days(pet, seed)
    base = daily_calories(pet["species"], pet["weight_kg"], pet["age_years"], pet["neutered"])
    rows = []
    for today in range(HISTORY_DAYS, HISTORY_DAYS + DAYS):
        change = activity_change(minutes, today)
        calories = adjusted_calories(base, change)
        if fixed:
            grams, feeder = safe_grams_per_meal(base, calories, pet["kcal_per_gram"], pet["meals"])
        else:
            grams, feeder = grams_per_meal(calories, pet["kcal_per_gram"], pet["meals"])
        # What the pet really eats that day, compared with the formula
        eaten_kcal = grams * pet["meals"] * pet["kcal_per_gram"]
        away = eaten_kcal / base - 1
        problem = None
        if feeder != "ok":
            problem = "feeder: " + feeder
        elif away > SAFE_BAND:
            problem = "overfed"
        elif away < -SAFE_BAND:
            problem = "underfed"
        rows.append({"day": today - HISTORY_DAYS + 1, "minutes": minutes[today],
                     "change": change, "calories": calories, "grams": grams,
                     "grams_per_day": grams * pet["meals"], "away": away, "problem": problem})
    return base, rows


def base_grams_per_day(pet, base):
    """The formula's food per day, with no activity change (the middle of the safe band)."""
    return base / pet["kcal_per_gram"]


# Edge cases: pets that push the feeder's limits (not part of the 3 sets, to check the warnings)
EDGE_PETS = [
    {"name": "Kitten, 6 meals", "species": "cat", "weight_kg": 1.5, "age_years": 0.5,
     "neutered": False, "kcal_per_gram": 4.0, "meals": 6},
    {"name": "Giant dog, 1 meal", "species": "dog", "weight_kg": 70.0, "age_years": 2.0,
     "neutered": False, "kcal_per_gram": 3.0, "meals": 1},
]


def print_table(title, fixed):
    print(title)
    print(f"{'Pet':<22}{'kcal/day':>9}{'g/meal':>14}{'Change':>16}{'Unsafe days':>13}")
    total_unsafe = 0
    for i, pet in enumerate(PETS):
        base, rows = run_pet(pet, seed=i + 1, fixed=fixed)
        unsafe = [r for r in rows if r["problem"]]
        total_unsafe += len(unsafe)
        grams = [r["grams"] for r in rows]
        changes = [r["change"] for r in rows]
        print(f"{pet['name']:<22}{base:>9}{min(grams):>8} to {max(grams):<4}"
              f"{min(changes) * 100:>+7.0f}% to {max(changes) * 100:+.0f}%{len(unsafe):>10}")
        for r in unsafe:
            print(f"    day {r['day']}: {r['problem']} ({r['grams']} g per meal, {r['away'] * 100:+.1f}%)")
    print(f"Unsafe days, 3 pets x {DAYS} days: {total_unsafe} (target: 0)\n")


if __name__ == "__main__":
    print_table("BEFORE the fix (grams rounded normally)", fixed=False)
    print_table("AFTER the fix (grams kept inside +/-10%)", fixed=True)

    print("Edge cases (the app shows the grams in red and does not feed):")
    for pet in EDGE_PETS:
        base = daily_calories(pet["species"], pet["weight_kg"], pet["age_years"], pet["neutered"])
        grams, feeder = grams_per_meal(base, pet["kcal_per_gram"], pet["meals"])
        print(f"    {pet['name']:<20} {base} kcal/day -> {grams} g per meal: {feeder}")
