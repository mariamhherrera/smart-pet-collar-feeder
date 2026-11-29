# Safe zone tests (COL-13.2)

COL-13.1 sends one notification when the pet leaves the safe zone, and none again until the pet is back home.
Home shows "Out exploring" (nature scene) outside the zone and "Home, safe" (house scene) inside.

Before testing: go outside with the collar (it needs GPS), open **Settings**, tap **Set home**, turn
**Safe zone alerts** on and tap **Save settings**. Keep the app open (it can be in the background).
Measure the distance with the app's Location card or Google Maps.

| # | Safe zone size | Steps | Expected result | Result | Pass? |
|---|---|---|---|---|---|
| S1 | 50 m | Walk about 70 m away from home | One notification "(pet) left the safe zone". Home: "Out exploring" | | |
| S2 | 50 m | Keep walking around outside the zone | No second notification | | |
| S3 | 50 m | Walk back home | No notification. Home: "Home, safe" | | |
| S4 | 100 m | Change the size in Settings, Save. Walk about 120 m away | One notification at about 100 m | | |
| S5 | 100 m | Walk back, then out again | A new notification (one per trip out) | | |
| S6 | 200 m | Change the size, Save. Walk about 220 m away | One notification at about 200 m | | |
| S7 | 200 m | Walk only 150 m away | No notification (still inside the zone) | | |
