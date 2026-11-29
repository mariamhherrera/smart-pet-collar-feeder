"""
SIM-2.2: COUNT THE MISSED MEALS THAT GET NO ALERT.

For every fake meal from SIM-2.1:
  1. Run the feeder's FD-3 meal check (tryToFeed in feeder_bluetooth.ino).
  2. Build the row the feeder writes in Firebase (firebase_link.ino).
  3. Run the app's FD-7 alert rule (MealAlerts.kt) when the row reaches the app.
Then count the meals where no food was given but the owner got no alert (target: 0).

The rules below are copied from the real code, so the results match the app.
"""

from generate_feedings import MINUTE, GRAMS, make_events, cause

# ---------- Feeder: FD-3 (feeder_bluetooth.ino) ----------
MIN_DISPENSED_G = 5                 # less than this after a feed = ERR NO FOOD
COMMAND_TOO_OLD_MS = 10 * MINUTE    # Feed Now older than this is not given (firebase_link.ino)


def try_to_feed(event, fixed):
    """Same steps as tryToFeed(): returns the feeder's result text."""
    if not event["scale_ready"]:
        if fixed:
            return "ERR NO SCALE"    # fix 1: no scale = the feeder does not feed at all
        return "OK FED"              # before: no scale, the feeder cannot tell, so it says OK
    if event["dispensed_g"] < MIN_DISPENSED_G:
        return "ERR NO FOOD"
    return "OK FED"


def feeder_writes(event, fixed):
    """
    The Firebase row for this meal, and when it reaches the app.
    Returns (row, arrival_time). row is None when nothing is ever written.
    """
    t = event["time"]

    # Feeder off at meal time
    if event["feeder_off_min"]:
        back = t + event["feeder_off_min"] * MINUTE
        if event["source"] == "feed_now":
            # The app made the row; when the feeder is back, the command is too old -> ERR OFFLINE
            if back - t > COMMAND_TOO_OLD_MS:
                return {"status": "failed", "result": "ERR OFFLINE", "updatedAt": back,
                        "time": t, "portion": event["portion"], "source": "feed_now"}, back
        if event["first_scheduled"]:
            # The planned row made by the app stays "scheduled": the feeder missed the minute
            return {"status": "scheduled", "time": t, "portion": event["portion"],
                    "source": "scheduled"}, t
        return None, None            # the next days: the feeder writes nothing at all

    result = try_to_feed(event, fixed)
    status = "fed" if result.startswith("OK") else "failed"
    arrival = t + event["wifi_down_min"] * MINUTE    # sendOrKeep() waits for Wi-Fi

    row = {"status": status, "result": result, "time": t,
           "portion": event["portion"], "source": event["source"]}
    if event["source"] == "feed_now" or event["first_scheduled"]:
        row["updatedAt"] = arrival   # PATCH with mealResultJson(): server time when it arrives
    # The next days' scheduled meal is a POST with no updatedAt (reportScheduledMeal)
    return row, arrival


# ---------- App: FD-7 (MealAlerts.kt) ----------
RECENT_MS = 30 * MINUTE
FAILED_STATUSES = {"failed", "error"}
RULE_SKIPS = {"ERR DAILY LIMIT", "ERR COOLDOWN"}


def alert_reason(result):
    r = (result or "").strip().upper()
    if r in RULE_SKIPS:
        return None
    return "alert"


def gets_alert(row, now):
    """Same checks as MealAlerts.newAlerts() for one row."""
    if row is None:
        return False
    if row.get("status", "").lower() not in FAILED_STATUSES:
        return False
    if alert_reason(row.get("result")) is None:
        return False
    when_failed = row.get("updatedAt") or row.get("time") or 0
    return when_failed > 0 and now - when_failed <= RECENT_MS


# ---------- App: fix 2 (MealAlerts.missedScheduleAlert) ----------
NO_REPLY_MS = 15 * MINUTE


def gets_no_reply_alert(event, row, arrival):
    """
    Fix 2: 15 minutes after a scheduled meal, the app checks if the feeder answered
    (a scheduled row marked fed or failed). If not, it alerts. The app checks every minute,
    so an answer that arrives later than that (Wi-Fi down) is too late to stop the alert.
    """
    if event["source"] != "scheduled":
        return False
    answered = (row is not None and row.get("status") != "scheduled"
                and arrival <= event["time"] + NO_REPLY_MS)
    return not answered


# ---------- Count ----------
def run(days, seed, fixed=False):
    events = make_events(days, seed)
    missed = 0
    no_alert = []        # missed meals with no alert
    false_alerts = 0
    for e in events:
        row, arrival = feeder_writes(e, fixed)
        alerted = gets_alert(row, arrival) if row else False
        if fixed and gets_no_reply_alert(e, row, arrival):
            alerted = True
        truly_fed = e["truly_fed"]
        if fixed and not e["scale_ready"]:
            truly_fed = False        # fix 1: the feeder did not feed
        if not truly_fed:
            missed += 1
            if not alerted:
                no_alert.append(e)
        elif alerted:
            false_alerts += 1
    return events, missed, no_alert, false_alerts


def why_lost(e):
    """Which part of the code lost the alert."""
    if e["feeder_off_min"]:
        return "feeder off at scheduled time: no failed row is written"
    if not e["scale_ready"]:
        return "scale not ready: tryToFeed says OK FED"
    if e["wifi_down_min"] * MINUTE > RECENT_MS:
        return "Wi-Fi down > 30 min: row arrives too old (no updatedAt)"
    return "other"


def print_table(title, fixed):
    print(title)
    print(f"{'Seed':<6}{'Meals':>7}{'Missed':>8}{'No alert':>10}{'False alerts':>14}")
    totals = [0, 0, 0, 0]
    reasons = {}
    for seed in SEEDS:
        events, missed, no_alert, false_alerts = run(30, seed, fixed)
        print(f"{seed:<6}{len(events):>7}{missed:>8}{len(no_alert):>10}{false_alerts:>14}")
        for i, v in enumerate([len(events), missed, len(no_alert), false_alerts]):
            totals[i] += v
        for e in no_alert:
            reasons[why_lost(e)] = reasons.get(why_lost(e), 0) + 1
    print(f"{'Total':<6}{totals[0]:>7}{totals[1]:>8}{totals[2]:>10}{totals[3]:>14}")
    if reasons:
        print("Why the alert was lost:")
        for r, n in sorted(reasons.items(), key=lambda x: -x[1]):
            print(f"  {n:>3}  {r}")
    print()


SEEDS = [1, 2, 3, 4, 5]

if __name__ == "__main__":
    print_table("BEFORE the fixes", fixed=False)
    print_table("AFTER the fixes (ERR NO SCALE + no-answer alert)", fixed=True)
