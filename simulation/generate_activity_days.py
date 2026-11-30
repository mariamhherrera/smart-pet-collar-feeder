"""
SIM-1.1: MAKE 30 DAYS OF FAKE ACTIVITY.

Three pets: a calm one, a normal one and a very active one (SIM-1 asks for these three).
Each day has the pet's active minutes (walking + running), like the collar's daily
totals in Firebase (collarDays). Some weeks are busier or calmer than others, and
the collar is sometimes off for a day (no data), like in real life.

Two extra weeks are made before the 30 days, so day 1 already has two weeks to compare.
The numbers are guesses until we have a month of real collar data.
"""

import random

DAYS = 30
HISTORY_DAYS = 14          # before day 1, for the first week-to-week comparison
P_COLLAR_OFF = 0.08        # chance the collar sent nothing that day (charging, unplugged)

# The pets: profile (for ABF-1), food and meals (for ABF-4), and how active they are
PETS = [
    {"name": "Calm cat (Charlie)", "species": "cat", "weight_kg": 10.0, "age_years": 9.0,
     "neutered": True, "kcal_per_gram": 3.9, "meals": 2, "minutes_per_day": 30},
    {"name": "Normal dog", "species": "dog", "weight_kg": 20.0, "age_years": 5.0,
     "neutered": True, "kcal_per_gram": 3.5, "meals": 2, "minutes_per_day": 70},
    {"name": "Very active dog", "species": "dog", "weight_kg": 30.0, "age_years": 3.0,
     "neutered": False, "kcal_per_gram": 3.6, "meals": 2, "minutes_per_day": 140},
]


def make_days(pet, seed):
    """
    Active minutes for HISTORY_DAYS + DAYS days (None = collar off that day).
    The same seed always gives the same days.
    """
    random.seed(seed)
    days = []
    week_level = 1.0
    for day in range(HISTORY_DAYS + DAYS):
        if day % 7 == 0:
            # A new week: busier or calmer than usual (weather, owner's schedule...)
            week_level = random.uniform(0.6, 1.4)
        if random.random() < P_COLLAR_OFF:
            days.append(None)
            continue
        minutes = pet["minutes_per_day"] * week_level * random.uniform(0.75, 1.25)
        days.append(max(0, int(minutes)))
    return days


if __name__ == "__main__":
    for i, pet in enumerate(PETS):
        days = make_days(pet, seed=i + 1)
        shown = ["--" if m is None else str(m) for m in days[HISTORY_DAYS:]]
        print(f"{pet['name']}: {' '.join(shown)}")
