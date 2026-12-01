#!/usr/bin/env python3
"""
PetTracker demo data: fills ONE account with a year of realistic fake history for the demo.

What it adds (only on days BEFORE today, so today stays live from the real collar and feeder):
  - collarDays/<collarId>/<day>         : resting / walking / running time, sleep, naps
                                           -> Home goal ring + 7-day streak, History activity + sleep
  - owners/<uid>/feeder/feedings/demo-*  : 2-3 meals a day for a year
                                           -> History meals (week / month / year), meal history
  - owners/<uid>/collar/readings/<ms>    : a reading every 10 minutes for the last 7 days
                                           -> History day view: Movement graph
  - owners/<uid>/history/days/<day>      : day summaries (readings / active readings)

Safe:
  - Never touches today, and never replaces a day that already has real data. Only exception:
    in the 7 days before today, a real day's walking/running time is raised so the streak is full
    (its real numbers are kept in "demoOriginal" and put back by --reset).
  - Every fake row has "demo": true, so  --reset  removes exactly what this script added.
  - Uses only the demo account's own login (no admin keys).

Run it from the project folder (smart-pet-collar-feeder), on a computer that has
android-app/app/google-services.json (the same file the app is built with; it is not in git):
    python3 tools/demo_data.py            add the demo data
    python3 tools/demo_data.py --reset    remove it again
    python3 tools/demo_data.py --today    also fill today on a real collar's account

For the pretend collar, today is filled too (goal reached, meals so far); add --today to also
fill today on a real collar's account.

Before running: in the app, create the demo account and fill in the pet profile. Pairing a collar
is optional: with no collar, the script pairs a pretend one (PC-DE0001) and --reset unpairs it.
"""

import getpass
import json
import math
import os
import random
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, timedelta

DAYS = 365                 # a full year for the Year graph
READING_DAYS = 7           # days with a reading every 10 minutes (Movement graph)
STREAK_DAYS = 7            # the 7 days before today all reach the goal -> "7-day streak"
CHUNK = 400                # rows per Firebase write
DEMO_COLLAR = "PC-DE0001"  # pretend collar, paired by this script when the account has none


# ---------------------------------------------------------------- Firebase (REST, no extra installs)

def load_config():
    # The project's Firebase settings: next to where you run it, or one folder up from tools/
    here = os.path.dirname(os.path.abspath(__file__))
    candidates = [os.path.join(base, "android-app", "app", "google-services.json")
                  for base in (os.getcwd(), os.path.dirname(here), here)]
    path = next((c for c in candidates if os.path.exists(c)), None)
    if not path:
        sys.exit("Can't find android-app/app/google-services.json.\n"
                 "Run this on the computer that builds the app, from the smart-pet-collar-feeder folder.")
    with open(path) as f:
        g = json.load(f)
    api_key = g["client"][0]["api_key"][0]["current_key"]
    # Same database the app uses: the address in google-services.json, or the project's default one
    db_url = g["project_info"].get("firebase_url") or \
        "https://" + g["project_info"]["project_id"] + "-default-rtdb.firebaseio.com"
    return api_key, db_url.rstrip("/")


def request(method, url, body=None):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(url, data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            text = r.read().decode()
            return json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        detail = e.read().decode()[:300]
        sys.exit(f"Firebase said {e.code}: {detail}")
    except urllib.error.URLError as e:
        sys.exit(f"Could not reach Firebase ({e.reason}). Check the internet connection.")


def sign_in(api_key, email, password):
    url = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=" + api_key
    req = urllib.request.Request(url, method="POST", headers={"Content-Type": "application/json"},
                                 data=json.dumps({"email": email, "password": password,
                                                  "returnSecureToken": True}).encode())
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            res = json.loads(r.read().decode())
            return res["localId"], res["idToken"]
    except urllib.error.HTTPError as e:
        msg = json.loads(e.read().decode()).get("error", {}).get("message", "")
        sys.exit("Login failed: " + msg + "\n(Use the same email and password as in the app.)")


class Db:
    def __init__(self, url, token):
        self.url, self.token = url, token

    def _u(self, path, **query):
        q = {"auth": self.token}
        q.update({k: json.dumps(v) if not isinstance(v, bool) else str(v).lower() for k, v in query.items()})
        return f"{self.url}/{path}.json?" + urllib.parse.urlencode(q)

    def get(self, path, **query):
        return request("GET", self._u(path, **query))

    def keys(self, path):
        q = urllib.parse.urlencode({"auth": self.token, "shallow": "true"})
        return set((request("GET", f"{self.url}/{path}.json?{q}") or {}).keys())

    def update(self, rows):
        """rows = {"path/from/root": value}. Writes in chunks (value None = delete)."""
        items = list(rows.items())
        for i in range(0, len(items), CHUNK):
            request("PATCH", self._u(""), dict(items[i:i + CHUNK]))
            print(f"  wrote {min(i + CHUNK, len(items))} / {len(items)}", end="\r")
        if items:
            print()


# ---------------------------------------------------------------- Fake but believable data

def day_key(d):
    return d.strftime("%Y-%m-%d")


def ms(dt):
    return int(time.mktime(dt.timetuple()) * 1000)


def active_minutes_for(d, goal, in_streak, rng):
    """Walking + running minutes that day. Streak days always reach the goal."""
    if in_streak:
        return goal + rng.randint(5, 45)
    if in_streak is None:                  # the day just before the streak: a lazy day, so it's exactly 7
        return goal // 2
    weekend = d.weekday() >= 5
    summer = math.sin((d.timetuple().tm_yday - 80) / 365 * 2 * math.pi)   # more active in summer
    base = goal * (0.95 + 0.2 * summer + (0.25 if weekend else 0))
    return max(5, int(rng.gauss(base, goal * 0.3)))


def collar_day(d, goal, in_streak, rng):
    active = active_minutes_for(d, goal, in_streak, rng)
    running = int(active * rng.uniform(0.1, 0.3))
    walking = active - running
    return {
        "walkingSeconds": walking * 60,
        "runningSeconds": running * 60,
        "restingSeconds": 86400 - active * 60,
        "sleepMinutes": rng.randint(410, 560),
        "wakeUps": rng.choice([0, 0, 1, 1, 1, 2, 3]),
        "napMinutes": rng.randint(40, 190),
        "napCount": rng.randint(1, 4),
        "demo": True,
    }


def meal_times(meals):
    return {1: [(8, 0)], 2: [(7, 30), (18, 0)], 3: [(7, 30), (12, 30), (18, 0)]}.get(
        meals, [(7, 0), (11, 0), (15, 0), (19, 0)][:max(1, min(meals, 4))])


def feedings_for(d, meals, grams, rng):
    rows = {}
    for n, (h, m) in enumerate(meal_times(meals)):
        if rng.random() < 0.03:        # now and then a meal was skipped
            continue
        t = datetime(d.year, d.month, d.day, h, m) + timedelta(seconds=rng.randint(0, 40))
        given = max(10, grams + rng.randint(-3, 3))
        rows[f"demo-{day_key(d)}-{n}"] = {
            "time": ms(t), "targetGrams": grams, "grams": given,
            "status": "given", "source": "schedule", "demo": True,
        }
    if rng.random() < 0.08:            # sometimes a Feed now treat
        t = datetime(d.year, d.month, d.day, rng.randint(13, 16), rng.randint(0, 59))
        rows[f"demo-{day_key(d)}-now"] = {
            "time": ms(t), "targetGrams": 20, "grams": 20 + rng.randint(-2, 2),
            "status": "given", "source": "feed_now", "demo": True,
        }
    return rows


def readings_for(d, rng, battery_start):
    """A reading every 10 minutes: asleep at night, walks morning and evening, play in between."""
    rows, battery = {}, battery_start
    for i in range(144):
        t = datetime(d.year, d.month, d.day) + timedelta(minutes=10 * i)
        hour = t.hour + t.minute / 60
        if 7.5 <= hour < 8.2 or 18.3 <= hour < 19.0:
            activity = "running" if rng.random() < 0.25 else "walking"
        elif 8.2 <= hour < 22.5 and rng.random() < 0.12:
            activity = "walking"
        else:
            activity = "resting"
        move = {"resting": rng.uniform(0.0, 0.04), "walking": rng.uniform(0.18, 0.45),
                "running": rng.uniform(0.6, 1.2)}[activity]
        ax, ay = rng.uniform(-0.03, 0.03), rng.uniform(-0.03, 0.03)
        az = math.sqrt(max(0.0, (1 + move) ** 2 - ax * ax - ay * ay))
        battery = max(20, battery - (0.07 if activity == "resting" else 0.15))
        rows[str(ms(t))] = {
            "time": ms(t), "ax": round(ax, 4), "ay": round(ay, 4), "az": round(az, 4),
            "gx": round(rng.uniform(-5, 5), 2), "gy": round(rng.uniform(-5, 5), 2),
            "gz": round(rng.uniform(-5, 5), 2), "activity": activity,
            "batteryPercent": int(battery), "demo": True,
        }
    return rows


# ---------------------------------------------------------------- Main

def main():
    reset = "--reset" in sys.argv
    api_key, db_url = load_config()
    print("PetTracker demo data" + (" (RESET)" if reset else ""))
    email = input("Demo account email: ").strip()
    password = getpass.getpass("Password (not shown): ")
    uid, token = sign_in(api_key, email, password)
    db = Db(db_url, token)
    me = f"owners/{uid}"

    pet = db.get(f"{me}/pet") or {}
    collar_id = pet.get("collarId")
    profile = pet.get("profile") or {}
    if not collar_id and not reset:
        # No collar: pair the pretend demo collar (the app only pairs collars that have connected once)
        owner = db.get(f"collars/{DEMO_COLLAR}/owner")
        if owner and owner != uid:
            sys.exit(f"The demo collar {DEMO_COLLAR} is already paired with another account.\n"
                     "Run  python3 tools/demo_data.py --reset  with that account first, then try again.")
        db.update({f"{me}/pet/collarId": DEMO_COLLAR, f"collars/{DEMO_COLLAR}/owner": uid})
        collar_id = DEMO_COLLAR
        print(f"Paired the demo collar {DEMO_COLLAR} with this account.")
    if not collar_id:
        sys.exit("This account has no paired collar, so there is no demo data to remove.")

    today = date.today()
    days = [today - timedelta(days=n) for n in range(1, DAYS + 1)]        # yesterday ... a year ago
    first, last = days[-1], days[0]

    if reset:
        print("Finding the demo rows...")
        rows = {}
        for k, v in (db.get(f"collarDays/{collar_id}", orderBy="$key",
                            startAt=day_key(first), endAt=day_key(today)) or {}).items():
            if isinstance(v, dict) and v.get("demo"):
                rows[f"collarDays/{collar_id}/{k}"] = None
            elif isinstance(v, dict) and isinstance(v.get("demoOriginal"), dict):   # real day: put it back
                for f, val in v["demoOriginal"].items():
                    rows[f"collarDays/{collar_id}/{k}/{f}"] = val
                rows[f"collarDays/{collar_id}/{k}/demoOriginal"] = None
        for k, v in (db.get(f"{me}/history/days", orderBy="$key",
                            startAt=day_key(first), endAt=day_key(today)) or {}).items():
            if isinstance(v, dict) and v.get("demo"):
                rows[f"{me}/history/days/{k}"] = None
        for k in db.keys(f"{me}/feeder/feedings"):
            if k.startswith("demo-"):
                rows[f"{me}/feeder/feedings/{k}"] = None
        start = ms(datetime.combine(today - timedelta(days=READING_DAYS + 1), datetime.min.time()))
        for k, v in (db.get(f"{me}/collar/readings", orderBy="$key", startAt=str(start)) or {}).items():
            if isinstance(v, dict) and v.get("demo"):
                rows[f"{me}/collar/readings/{k}"] = None
        if collar_id == DEMO_COLLAR:     # unpair the pretend collar too
            rows[f"{me}/pet/collarId"] = None
            rows[f"collars/{DEMO_COLLAR}/owner"] = None
            rows[f"collars/{DEMO_COLLAR}/latest"] = None
        print(f"Removing {len(rows)} demo rows...")
        db.update(rows)
        print("Done. The account is back to its real data only.")
        return

    cat = "cat" in str(profile.get("species", "")).lower()
    goal = 30 if cat else 60
    settings = db.get(f"{me}/settings") or {}
    meals = int(settings.get("mealLimit") or 2)
    grams = 40 if cat else 90
    name = profile.get("name") or "the pet"
    print(f"Pet: {name} ({'cat' if cat else 'dog'}), collar {collar_id}, {meals} meals a day.")

    rng = random.Random(42)    # same fake data every run

    # Days that already have real data are left alone
    print("Checking which days already have real data...")
    real_rows = {k: v for k, v in (db.get(f"collarDays/{collar_id}", orderBy="$key",
                 startAt=day_key(first), endAt=day_key(last)) or {}).items()
                 if isinstance(v, dict) and not v.get("demo")}
    real_collar_days = set(real_rows)
    real_history_days = {k for k, v in (db.get(f"{me}/history/days", orderBy="$key",
                         startAt=day_key(first), endAt=day_key(last)) or {}).items()
                         if not (isinstance(v, dict) and v.get("demo"))}
    real_meal_days = {day_key(datetime.fromtimestamp(v["time"] / 1000))
                      for k, v in (db.get(f"{me}/feeder/feedings", orderBy="time",
                                          startAt=ms(datetime.combine(first, datetime.min.time()))) or {}).items()
                      if isinstance(v, dict) and isinstance(v.get("time"), (int, float))
                      and not k.startswith("demo-")}

    rows, skipped = {}, 0
    for i, d in enumerate(days):
        k = day_key(d)
        in_streak = True if i < STREAK_DAYS else (None if i == STREAK_DAYS else False)
        if k in real_collar_days and not in_streak:
            skipped += 1
        else:
            day = collar_day(d, goal, in_streak, rng)
            if k in real_collar_days:      # a real day inside the streak: raise its active time,
                real = real_rows.get(k, {})  # and keep the real numbers so --reset can put them back
                day = {"walkingSeconds": day["walkingSeconds"], "runningSeconds": day["runningSeconds"]}
                rows.update({f"collarDays/{collar_id}/{k}/{f}": v for f, v in day.items()})
                if "demoOriginal" not in real:
                    rows[f"collarDays/{collar_id}/{k}/demoOriginal"] = {
                        "walkingSeconds": real.get("walkingSeconds", 0),
                        "runningSeconds": real.get("runningSeconds", 0)}
            else:
                rows[f"collarDays/{collar_id}/{k}"] = day
            active_share = (day["walkingSeconds"] + day["runningSeconds"]) / 86400
            if k not in real_history_days:
                rows[f"{me}/history/days/{k}"] = {"readings": 144,
                                                  "activeReadings": int(144 * active_share), "demo": True}
        if k not in real_meal_days:
            rows.update({f"{me}/feeder/feedings/{fk}": fv
                         for fk, fv in feedings_for(d, meals, grams, rng).items()})

    battery = 95.0
    for d in reversed(days[:READING_DAYS]):
        start = ms(datetime.combine(d, datetime.min.time()))
        end = start + 86400000 - 1
        has_real = db.get(f"{me}/collar/readings", orderBy="$key",
                          startAt=str(start), endAt=str(end), limitToFirst=1)
        if has_real and not all(isinstance(v, dict) and v.get("demo") for v in has_real.values()):
            continue
        day_rows = readings_for(d, rng, battery)
        battery = 95.0 if d.weekday() == 6 else list(day_rows.values())[-1]["batteryPercent"]
        rows.update({f"{me}/collar/readings/{rk}": rv for rk, rv in day_rows.items()})

    # Today too, for the pretend collar (or with --today): goal reached, meals and readings up to now.
    # A real collar fills today by itself, so a real collar's today is left alone.
    fill_today = collar_id == DEMO_COLLAR or "--today" in sys.argv
    if fill_today:
        now = datetime.now()
        midnight = datetime.combine(today, datetime.min.time())
        since = int((now - midnight).total_seconds())
        k = day_key(today)
        day = collar_day(today, goal, True, rng)                 # today's goal is reached
        day["restingSeconds"] = max(0, since - day["walkingSeconds"] - day["runningSeconds"])
        rows[f"collarDays/{collar_id}/{k}"] = day
        meals_today = {fk: fv for fk, fv in feedings_for(today, meals, grams, rng).items()
                       if fv["time"] <= ms(now)}
        if not meals_today:                                    # too early for a meal: a Feed now 30 min ago
            t = now - timedelta(minutes=30)
            meals_today = {f"demo-{k}-now": {"time": ms(t), "targetGrams": grams, "grams": grams,
                                             "status": "given", "source": "feed_now", "demo": True}}
        rows.update({f"{me}/feeder/feedings/{fk}": fv for fk, fv in meals_today.items()})
        today_readings = {rk: rv for rk, rv in readings_for(today, rng, battery).items()
                          if rv["time"] <= ms(now)}
        rows.update({f"{me}/collar/readings/{rk}": rv for rk, rv in today_readings.items()})
        active = sum(1 for rv in today_readings.values() if rv["activity"] != "resting")
        rows[f"{me}/history/days/{k}"] = {"readings": len(today_readings),
                                          "activeReadings": active, "demo": True}
        # Home's goal ring reads today's totals from the collar's newest reading (collars/<id>/latest)
        if collar_id == DEMO_COLLAR:
            rows[f"collars/{collar_id}/latest"] = {
                "time": ms(now), "ax": 0.01, "ay": -0.02, "az": 1.0, "gx": 0.3, "gy": -0.2, "gz": 0.1,
                "activity": "resting", "batteryPercent": 82, "demo": True,
                "today": {"date": k, "restingSeconds": day["restingSeconds"],
                          "walkingSeconds": day["walkingSeconds"], "runningSeconds": day["runningSeconds"]}}
        print(f"Today: goal reached ({(day['walkingSeconds'] + day['runningSeconds']) // 60} min), "
              f"{len(meals_today)} meal(s) so far.")

    print(f"Writing {len(rows)} rows ({skipped} days kept as real data)...")
    db.update(rows)
    if fill_today:
        print(f"Done! Open the app: Home shows today's goal reached and a {STREAK_DAYS + 1}-day streak, "
              "and History has a full year.")
    else:
        print(f"Done! Open the app: Home should show a {STREAK_DAYS}-day streak "
              f"(more once today's goal of {goal} min is reached), and History has a full year.")
    print("To remove it later:  python3 tools/demo_data.py --reset")


if __name__ == "__main__":
    main()
