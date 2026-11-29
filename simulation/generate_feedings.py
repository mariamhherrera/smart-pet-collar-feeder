"""
SIM-2.1: MAKE FAKE FEEDING EVENTS FOR THE FEEDER.

Creates pretend meals for many days: one scheduled meal per day (the feeder
keeps one daily time) plus a few Feed Now meals. Some meals go wrong on
purpose, so SIM-2.2 can check that every missed meal gets an alert (FD-7).

Every event also says what really happened (was food given or not), so we
can compare it with what the app shows the owner.

The chances below are our guesses until we have a log from the real feeder.
"""

import random

MINUTE = 60_000          # in milliseconds, like Firebase times
HOUR = 60 * MINUTE
DAY = 24 * HOUR

SCHEDULED_HOUR = 8       # daily meal at 8:00
GRAMS = {1: 20, 2: 35, 3: 50}   # grams per portion (guess until FD-1.4 is tuned)
HOPPER_FULL_G = 1000     # grams of kibble when the owner fills the container

# Chance of each problem for one meal (guesses)
P_JAM = 0.03             # plate blocked by a kibble
P_SCALE_NOT_READY = 0.02 # HX711 did not answer (loose wire, not powered)
P_FEEDER_OFF = 0.03      # feeder unplugged or restarting at meal time
P_WIFI_DOWN = 0.05       # feeder on, but no Wi-Fi for a while after the meal
P_FORGET_REFILL = 0.3    # the owner forgets to fill the container on time


def make_events(days, seed):
    """
    Make the meals for `days` days. The same seed always gives the same events.
    Returns a list of dictionaries, oldest first.
    """
    random.seed(seed)
    events = []
    hopper_g = HOPPER_FULL_G
    next_refill_day = random.randint(5, 9)

    for day in range(days):
        # The owner fills the container every 5 to 9 days (sometimes late)
        if day == next_refill_day:
            hopper_g = HOPPER_FULL_G
            # Sometimes the owner forgets and refills 2 to 3 weeks later
            if random.random() < P_FORGET_REFILL:
                next_refill_day = day + random.randint(14, 20)
            else:
                next_refill_day = day + random.randint(5, 9)

        # 1. The meal times of the day: the scheduled one, plus 0 to 2 Feed Now
        meals = [(day * DAY + SCHEDULED_HOUR * HOUR, "scheduled")]
        for _ in range(random.randint(0, 2)):
            t = day * DAY + random.randint(10 * 60, 21 * 60) * MINUTE
            meals.append((t, "feed_now"))
        meals.sort()

        for t, source in meals:
            portion = random.choice([1, 2, 2, 3])
            event = {
                "id": f"d{day:02d}_{source}_{t // MINUTE % 1440:04d}",
                "day": day,
                "time": t,
                "source": source,
                "portion": portion,
                "first_scheduled": source == "scheduled" and day == 0,
                "feeder_off_min": 0,
                "wifi_down_min": 0,
                "jam": False,
                "scale_ready": True,
                "hopper_g": hopper_g,
            }

            # 2. Pick what goes wrong (most meals: nothing)
            if random.random() < P_FEEDER_OFF:
                event["feeder_off_min"] = random.randint(20, 240)
            else:
                event["jam"] = random.random() < P_JAM
                event["scale_ready"] = random.random() >= P_SCALE_NOT_READY
                if random.random() < P_WIFI_DOWN:
                    event["wifi_down_min"] = random.randint(5, 180)

            # 3. What really happened: did food reach the bowl?
            fed = (event["feeder_off_min"] == 0 and not event["jam"]
                   and hopper_g >= GRAMS[portion])
            event["truly_fed"] = fed
            event["dispensed_g"] = min(hopper_g, GRAMS[portion]) if fed else random.uniform(0, 3)
            if fed:
                hopper_g -= GRAMS[portion]
            events.append(event)

    return events


def cause(event):
    """Why a meal was missed, in plain words (None if it was given)."""
    if event["truly_fed"]:
        return None
    if event["feeder_off_min"]:
        return "feeder off"
    if event["jam"]:
        return "plate jammed"
    return "container empty"


if __name__ == "__main__":
    events = make_events(30, seed=1)
    missed = [e for e in events if not e["truly_fed"]]
    print(f"{len(events)} meals in 30 days, {len(missed)} missed:")
    for e in missed:
        print(f"  {e['id']:<22} {cause(e)}")
