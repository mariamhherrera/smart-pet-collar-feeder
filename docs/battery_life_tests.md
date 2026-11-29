# Battery life tests (COL-11.2)

Goal: the collar runs at least **12 hours** on a full battery while sending to Firebase.
This also finishes test B4 in `battery_tests.md` (charging).

Before testing: Wi-Fi on, the collar linked to the pet. Write down the time at each step.

| # | Steps | Expected result | Result | Pass? |
|---|---|---|---|---|
| L1 | Charge the collar by USB-C until the charge light goes off | `batteryPercent` close to 100 in Firebase or on Home | | |
| L2 | Unplug the USB-C. Write down the start time and % | The collar keeps sending (Home: "Online") | | |
| L3 | Check Home every 2 to 3 hours and write down the % | The % goes down slowly | | |
| L4 | When the collar goes offline (battery empty), write down the time | Total time is **12 hours or more** | | |
| L5 | Plug the USB-C back in, wait 10 minutes, then turn the collar on | The % goes up (finishes B4 in battery_tests.md) | | |

Total time on battery: ___ h ___ min
