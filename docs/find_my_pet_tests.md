# Find my pet tests (COL-12.4)

The collar's LED is on pin 9 and the buzzer on pin 10 (COL-12.1).
Tap **Find my pet** on the Collar page: the collar flashes for 3 s, then flashes and beeps softly
once a second. It stops after 30 s, or when **Stop** is tapped. The collar checks Firebase every 5 s,
so it can take up to about 5 s to react.

Before testing: the Firebase rule for `collars/$collarId/find` is published, the collar is on Wi-Fi
and linked to the pet, and the Serial Monitor is open (115200).

| # | Steps | Expected result | Result | Pass? |
|---|---|---|---|---|
| F1 | Tap Find my pet | Within ~5 s the LED flashes, beeps start about 3 s later. Serial: "Find my pet: light and beep for 30 s" | | |
| F2 | Wait without tapping | It stops by itself after 30 s. Serial: "Find my pet: done (30 s)". The button says Find my pet again | | |
| F3 | Tap Find my pet, then Stop after ~10 s | Light and beeps stop within ~5 s. Serial: "Find my pet: stopped from the app" | | |
| F4 | Repeat F1 + F3 ten times | The collar reacts every time (write how many out of 10) | | |
| F5 | Turn the collar off, tap Find my pet, wait 2 minutes, turn the collar on | Nothing happens (the command is too old) | | |
| F6 | Unlink the collar in the pet profile, open the Collar page | The Find my pet button is greyed out | | |
