// FD-1.3: tests for meals.h (several meal times a day), run on a laptop:
//   g++ -std=c++17 -I ../feeder_bluetooth meals_test.cpp -o meals_test && ./meals_test
#include "meals.h"
#include <cstdio>
#include <cstring>

int failures = 0, checks = 0;
void check(bool ok, const char *what) {
  checks++;
  if (!ok) { failures++; printf("FAIL: %s\n", what); }
}

int main() {
  Meal m[MAX_MEALS];

  check(parseMeals("", m) == 0, "empty text = no meals");
  check(parseMeals("08:00,120", m) == 1 && m[0].hour == 8 && m[0].grams == 120, "one meal");

  int n = parseMeals("19:30,90;08:00,120;13:05,60", m);
  check(n == 3 && m[0].hour == 8 && m[1].hour == 13 && m[2].hour == 19, "meals are sorted by time");

  char text[80];
  mealsToText(m, n, text, sizeof(text));
  check(strcmp(text, "08:00,120;13:05,60;19:30,90") == 0, "written back as text");

  check(parseMeals("24:00,120", m) == -1, "hour 24 is wrong");
  check(parseMeals("08:60,120", m) == -1, "minute 60 is wrong");
  check(parseMeals("08:00,9", m) == -1, "9 g is too small (ABF-4)");
  check(parseMeals("08:00,501", m) == -1, "501 g is too much (ABF-4)");
  check(parseMeals("08:00,10;09:00,500", m) == 2, "10 g and 500 g are fine (ABF-4)");
  check(parseMeals("08:00,2", m) == -1, "an old portion (1 to 3) is refused (ABF-4)");
  check(parseMeals("08:00,120;08:00,90", m) == -1, "two meals at the same time");
  check(parseMeals("1:00,50;2:00,50;3:00,50;4:00,50;5:00,50;6:00,50;7:00,50", m) == -1, "7 meals is too many");
  check(parseMeals("1:00,50;2:00,50;3:00,50;4:00,50;5:00,50;6:00,50", m) == 6, "6 meals is fine");
  check(parseMeals("08:00,120x", m) == -1, "junk after a meal");

  n = parseMeals("08:00,120;19:30,90", m);
  long at0800 = 8 * 3600, at1930 = 19 * 3600 + 30 * 60;
  check(dueMeal(m, n, at0800 - 1, 0) == -1, "07:59:59: nothing due");
  check(dueMeal(m, n, at0800, 0) == 0, "08:00:00: breakfast due");
  check(dueMeal(m, n, at0800 + 59, 0) == 0, "08:00:59: still due");
  check(dueMeal(m, n, at0800 + 60, 0) == -1, "08:01: too late, not given hours later");
  check(dueMeal(m, n, at0800 + 10, 1u) == -1, "breakfast already given: not twice");
  check(dueMeal(m, n, at1930 + 5, 1u) == 1, "dinner still due after breakfast");

  // Editing the schedule keeps today's given meals
  Meal before[MAX_MEALS], after[MAX_MEALS];
  int nb = parseMeals("08:00,120;19:30,90", before);
  int na = parseMeals("06:00,40;08:00,150;19:30,90", after);
  unsigned mask = carryDone(before, nb, 1u, after, na);       // breakfast was given
  check(mask == 2u, "08:00 stays given after adding a 06:00 meal");
  check(carryDone(before, nb, 1u, after, 0) == 0, "no meals left: nothing given");

  check(sameMeals(before, nb, before, nb), "same list");
  Meal other[MAX_MEALS];
  int no = parseMeals("08:00,130;19:30,90", other);
  check(!sameMeals(before, nb, other, no), "different grams = changed");

  // UI-8.3: a lower limit for tomorrow
  long long midnight = 1764478800000LL;
  check(limitToUse(6, 3, midnight, midnight - 1) == 6, "before midnight: today's limit");
  check(limitToUse(6, 3, midnight, midnight) == 3, "from midnight: the new limit");
  check(limitToUse(6, 0, 0, midnight) == 6, "nothing waiting");
  check(limitToUse(6, 3, midnight, 0) == 6, "date unknown: keep today's limit");

  printf("%d checks, %d failed\n", checks, failures);
  return failures == 0 ? 0 : 1;
}