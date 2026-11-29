# Low battery and offline alerts tests (COM-6.3)

COM-6.2 sends a phone notification:
- **Low battery:** when `batteryPercent` is 20% or lower. Only once, then again only after the battery went back above 30%.
- **Offline:** when the collar has sent nothing for more than 1 minute. Only once, then again only after it came back online.

These tests change `batteryPercent` in the Firebase console, so there is no need to wait for a real battery to drain.

Before testing: the app is open (it can be in the background), the account is logged in, notifications are allowed
for PetTracker, and the collar is linked to the pet. Firebase path: `collars/(collar ID)/latest/batteryPercent`.

| # | Steps | Expected result | Result | Pass? |
|---|---|---|---|---|
| A1 | Set `batteryPercent` to 15 | One notification: "(pet)'s collar battery is low · 15% left" | | |
| A2 | Set it to 12, then 18 | No new notification (still low) | | |
| A3 | Set it to 25, then 15 | No new notification (25% is not above 30%) | | |
| A4 | Set it to 50, then 15 | A new low battery notification (it was charged above 30% first) | | |
| A5 | Set it back to 50. Turn the collar off and wait about 1 min 15 s | One notification: "(pet)'s collar is offline · No data since (time)" | | |
| A6 | Keep the collar off 3 more minutes | No second offline notification | | |
| A7 | Turn the collar on (wait for it to send), then off again for 1 min 15 s | A new offline notification | | |
| A8 | Close and reopen the app while the collar is still off | No repeat of the same offline notification | | |
