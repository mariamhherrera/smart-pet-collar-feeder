/*
  FD-1.3: several meal times a day (up to 6).
  Isabel Al-Haddad

  Plain C++ with no Arduino code, so it can also be tested on a laptop
  (firmware/feeder/tests/meals_test.cpp).

  A list of meals is written as text, the same way in flash, over Bluetooth and in tests:
      "08:00,1;13:00,2;19:30,3"      (time, then portion: 1 small, 2 medium, 3 large)
  An empty text means no meals.
*/
#pragma once
#include <stdio.h>
#include <string.h>

const int MAX_MEALS = 6;

struct Meal {
  int hour;
  int minute;
  int portion;   // 1 = small, 2 = medium, 3 = large
};

// Minutes since midnight, to sort and compare meals
inline int mealMinute(const Meal &meal) { return meal.hour * 60 + meal.minute; }

inline bool mealIsValid(const Meal &meal) {
  return meal.hour >= 0 && meal.hour <= 23 && meal.minute >= 0 && meal.minute <= 59
         && meal.portion >= 1 && meal.portion <= 3;
}

// Puts the meals in time order (earliest first). Small list, so a simple sort is enough.
inline void sortMeals(Meal meals[], int count) {
  for (int i = 0; i < count; i++)
    for (int j = i + 1; j < count; j++)
      if (mealMinute(meals[j]) < mealMinute(meals[i])) {
        Meal t = meals[i]; meals[i] = meals[j]; meals[j] = t;
      }
}

// Reads "08:00,1;13:00,2" into meals[], sorted. Returns how many meals,
// or -1 if the text is wrong (bad time or portion, two meals at the same time, more than 6).
inline int parseMeals(const char *text, Meal meals[]) {
  int count = 0;
  const char *p = text;
  while (*p == ' ') p++;
  if (*p == '\0') return 0;                       // no meals
  while (*p) {
    if (count >= MAX_MEALS) return -1;
    Meal meal;
    int used = 0;
    if (sscanf(p, "%d:%d,%d%n", &meal.hour, &meal.minute, &meal.portion, &used) != 3) return -1;
    if (!mealIsValid(meal)) return -1;
    for (int i = 0; i < count; i++)
      if (mealMinute(meals[i]) == mealMinute(meal)) return -1;   // same time twice
    meals[count++] = meal;
    p += used;
    if (*p == ';') p++;
    else if (*p != '\0') return -1;
  }
  sortMeals(meals, count);
  return count;
}

// Writes the meals as "08:00,1;13:00,2" into out (at least 64 characters long)
inline void mealsToText(const Meal meals[], int count, char out[], int outSize) {
  out[0] = '\0';
  int used = 0;
  for (int i = 0; i < count && used < outSize; i++) {
    used += snprintf(out + used, outSize - used, "%s%02d:%02d,%d",
                     i == 0 ? "" : ";", meals[i].hour, meals[i].minute, meals[i].portion);
  }
}

inline bool sameMeals(const Meal a[], int countA, const Meal b[], int countB) {
  if (countA != countB) return false;
  for (int i = 0; i < countA; i++)
    if (mealMinute(a[i]) != mealMinute(b[i]) || a[i].portion != b[i].portion) return false;
  return true;
}

// Which meal is due now: the one whose minute it is, if it was not given yet today.
// doneMask has one bit per meal (bit 0 = meals[0]), set once that meal was given (or tried).
// Returns the meal's number, or -1 if none is due.
inline int dueMeal(const Meal meals[], int count, long secondOfDay, unsigned doneMask) {
  for (int i = 0; i < count; i++) {
    long start = mealMinute(meals[i]) * 60L;
    bool inItsMinute = secondOfDay >= start && secondOfDay < start + 60;
    if (inItsMinute && !(doneMask & (1u << i))) return i;
  }
  return -1;
}

// When the list changes, a meal keeps "done today" if the old list had a done meal
// at the same time. So editing the schedule never gives a meal twice in one day.
inline unsigned carryDone(const Meal oldMeals[], int oldCount, unsigned oldMask,
                          const Meal newMeals[], int newCount) {
  unsigned mask = 0;
  for (int n = 0; n < newCount; n++)
    for (int o = 0; o < oldCount; o++)
      if ((oldMask & (1u << o)) && mealMinute(oldMeals[o]) == mealMinute(newMeals[n]))
        mask |= 1u << n;
  return mask;
}
