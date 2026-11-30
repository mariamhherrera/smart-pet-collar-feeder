package com.example.pettracker.feeder;

import android.content.Context;
import android.os.Bundle;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;
import android.app.Activity;
import android.app.AlertDialog;
import android.widget.EditText;

import com.example.pettracker.FeederLink;
import com.example.pettracker.DailyCalories;
import com.example.pettracker.GramsPerMeal;
import com.example.pettracker.DatabaseHelper;
import com.example.pettracker.PetProfile;
import com.example.pettracker.BottomNav;
import com.example.pettracker.FeederStatus;
import com.example.pettracker.FoodLevel;
import com.example.pettracker.TimeText;
import com.example.pettracker.FoodLevelStorage;
import com.example.pettracker.MealLimit;
import com.example.pettracker.SettingsStorage;
import com.example.pettracker.Appearance;
import com.example.pettracker.R;
import com.example.pettracker.PetCloudRepository;
import com.google.firebase.auth.FirebaseAuth;
import com.example.pettracker.bluetooth.FeederConnection;
import com.example.pettracker.bluetooth.FeederMessage;
import com.example.pettracker.bluetooth.FeederReply;
import org.jetbrains.annotations.NotNull;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import kotlin.Unit;
import android.view.View;
import android.widget.LinearLayout;

/**FD-1.1: Screen where the owner picks the feeding times and portions.
 * FD-1.3: up to 6 meals a day. Pick a time and a portion, tap Add meal for each one, then Save schedule.
 */
public class ScheduleActivity extends Activity {

    // Dark mode: use Light / Dark from Settings > Appearance (or follow the phone)
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        Appearance.apply(this, newBase);
    }

    private TimePicker timePicker;
    private RadioGroup portionGroup;
    private TextView currentScheduleText;
    private ScheduleStorage storage;
    private LinearLayout mealList;                         // FD-1.3: the meal chips
    private List<MealPlan.Meal> meals = new ArrayList<>(); // the meals on screen (saved or not yet)
    private RadioGroup feedNowPortionGroup;
    private FeederConnection feeder;   // FD-1.3: Bluetooth connection to the feeder
    private TextView feederStatusText;
    // UI-8.3: meals the feeder says it gave today ("OK FED 2" = 2), -1 = not known yet
    private int feederMealsToday = -1;
    private boolean bluetoothScheduleBackupRequired = false;
    private PetCloudRepository statusCloud;                                   // COM-3.3
    private com.google.firebase.database.ValueEventListener statusListener;  // COM-3.3
    private FeederLink feederLink;   // COM-7
    private String pairedFeederId;   // COM-7: null = not paired
    // The newest feeder/status from Firebase, and whether it has loaded yet
    private java.util.Map<String, ?> lastStatus;
    private boolean statusLoaded = false;
    // The feeder cannot write "offline" once unplugged, so the card is re-checked every 15 s
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            showFoodLevel();
            ticker.postDelayed(this, 15_000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_feeder_schedule);

        // Connect the code to the views in the layout
        timePicker = findViewById(R.id.timePicker);
        portionGroup = findViewById(R.id.portionGroup);
        currentScheduleText = findViewById(R.id.currentScheduleText);
        Button saveButton = findViewById(R.id.saveButton);
        // Bottom bar: this is the Feeder tab
        BottomNav.setUp(this, BottomNav.FEEDER);
        feederStatusText = findViewById(R.id.textFeederStatus);
        timePicker.setIs24HourView(true);
        storage = new ScheduleStorage(this);

        mealList = findViewById(R.id.mealList);

        loadSavedSchedule();
        findViewById(R.id.addMealButton).setOnClickListener(v -> onAddMealClicked());
        saveButton.setOnClickListener(v -> onSaveClicked());
        // FD-2.1: Feed now
        feedNowPortionGroup = findViewById(R.id.feedNowPortionGroup);
        Button feedNowButton = findViewById(R.id.feedNowButton);
        feedNowButton.setOnClickListener(v -> onFeedNowClicked());

        // FD-4.3: food level card, shows the last level until the feeder sends a new one
        showFoodLevel();
        findViewById(R.id.buttonCheckFood).setOnClickListener(v -> onCheckFoodClicked());

        // FD-6.2: every meal, newest first
        findViewById(R.id.buttonFeedingHistory).setOnClickListener(v ->
                startActivity(new android.content.Intent(this, com.example.pettracker.FeedingHistoryActivity.class)));

        // FD-1.3: connection to the feeder, used by Save and Feed now
        feeder = new FeederConnection(this, new FeederConnection.Listener() {
            @Override
            public void onConnectionChanged(boolean connected) {
                showFeederStatus(connected);
                showFoodLevel();
                if (connected) {
                    // UI-8.3: the feeder also needs the meal limit for scheduled meals
                    feeder.send(FeederMessage.limitCommand(new SettingsStorage(ScheduleActivity.this).getMealLimit()));
                    if (bluetoothScheduleBackupRequired) sendTimeAndSchedule();
                    feeder.send(FeederMessage.LEVEL); // FD-4.3: fresh food level every time it connects
                }
            }

            @Override
            public void onReply(@NotNull FeederReply reply) {
                if (reply instanceof FeederReply.TimeSet) return; // nothing to tell the owner
                if (reply instanceof FeederReply.LimitSet) return;
                if (reply instanceof FeederReply.FoodLevel) {
                    onFoodLevel(((FeederReply.FoodLevel) reply).getPercent());
                    return; // the card shows it, no toast needed
                }
                if (reply instanceof FeederReply.NoFoodLevel) {
                    ((TextView) findViewById(R.id.textFoodLevelNote)).setText(
                            "The feeder can't measure the food. Check the IR sensor wires.");
                    return;
                }
                if (reply instanceof FeederReply.Fed) feederMealsToday = ((FeederReply.Fed) reply).getFeedsToday();
                if (reply instanceof FeederReply.ScheduledFed) feederMealsToday = ((FeederReply.ScheduledFed) reply).getFeedsToday();
                Toast.makeText(ScheduleActivity.this, FeederMessage.screenText(reply),
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onSendFailed() {
                Toast.makeText(ScheduleActivity.this, "Could not reach the feeder",
                        Toast.LENGTH_SHORT).show();
            }
        });

        // COM-7: Pair feeder / Unpair button
        String myUid = FirebaseAuth.getInstance().getUid();
        if (myUid != null) feederLink = new FeederLink(myUid);
        findViewById(R.id.buttonPairFeeder).setOnClickListener(v -> onPairButtonClicked());
    }

    @Override
    protected void onResume() {
        super.onResume();
        feeder.start();
        showPairing();   // COM-7
        showMeals();     // FD-1.3: the next meal may have changed since the page was opened
        // UI-8.3: same meal limit as the feeder and the other pages (from Firebase)
        com.example.pettracker.MealLimitSync.pull(this, () -> { showMeals(); return Unit.INSTANCE; });
        ticker.post(tick);
        // COM-3.3: once on Wi-Fi, the feeder writes its food level to Firebase every 30 s
        String uid = FirebaseAuth.getInstance().getUid();
        showDailyCalories(uid);   // ABF-1.3: updated every time the page opens (after a profile edit too)
        if (uid != null) {
            statusCloud = new PetCloudRepository(uid);
            statusListener = statusCloud.listenToFeederStatus(status -> {
                // Only trust the numbers while the feeder is online: an unplugged feeder
                // leaves its last status in Firebase (for example 100%).
                boolean online = FeederStatus.isOnline(status, System.currentTimeMillis());
                Integer percent = online ? FoodLevel.fromStatus(status) : null;

                // FD-3: show the current bowl weight (hidden while the feeder is off)
                Number grams = online && status != null ? (Number) status.get("bowlGrams") : null;
                runOnUiThread(() -> {
                    lastStatus = status;
                    statusLoaded = true;
                    if (percent != null) onFoodLevel(percent); else showFoodLevel();
                    showBowlWeight(grams != null ? grams.intValue() : null);
                });

                return Unit.INSTANCE;
            }, message -> Unit.INSTANCE);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        feeder.stop();
        ticker.removeCallbacks(tick);
        if (statusCloud != null && statusListener != null) statusCloud.removeFeederStatusListener(statusListener);
        statusCloud = null;
        statusListener = null;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        feeder.close();
    }

    /**FD-1.3: Gives the feeder the current time and the saved meals.
     * Called every time the feeder connects, so they are right even after it restarted.
     */
    private void sendTimeAndSchedule() {
        feeder.send(FeederMessage.timeCommandNow());
        // UI-8.3: the meal limit from Settings, so the feeder also skips scheduled meals past it
        feeder.send(FeederMessage.limitCommand(new SettingsStorage(this).getMealLimit()));
        feeder.send(FeederMessage.mealsCommand(storage.getMeals()));
    }

    /** FD-4.3: "Check food level" asks the feeder over Bluetooth. */
    private void onCheckFoodClicked() {
        if (!feeder.isConnected()) {
            Toast.makeText(this, "On Wi-Fi the feeder sends its food level by itself every 30 seconds. This button is for the Bluetooth backup.", Toast.LENGTH_LONG).show();
            return;
        }
        ((TextView) findViewById(R.id.textFoodLevelNote)).setText("Checking…");
        feeder.send(FeederMessage.LEVEL);
    }

    /** FD-4.3: a new level from the feeder. Saves it, shows it, and warns once when it goes low. */
    private void onFoodLevel(int percent) {
        int lowPercent = new SettingsStorage(this).getLowFoodPercent();
        boolean alert = new FoodLevelStorage(this).save(percent, lowPercent, System.currentTimeMillis());
        if (alert) {
            String uid = FirebaseAuth.getInstance().getUid();
            if (uid != null) new PetCloudRepository(uid).addAlert("low_food", FoodLevel.alertText(percent));
            Toast.makeText(this, FoodLevel.alertText(percent), Toast.LENGTH_LONG).show();
        }
        showFoodLevel();
    }

    /** FD-4.3: Food left card: "63%", the bar, and when it was checked (red when low). */
    private void showFoodLevel() {
        FoodLevelStorage saved = new FoodLevelStorage(this);
        TextView text = findViewById(R.id.textFoodLevel);
        ProgressBar bar = findViewById(R.id.progressFoodLevel);
        TextView note = findViewById(R.id.textFoodLevelNote);
        Integer percent = saved.getPercent();
        // Feeder unplugged or not connected: say so instead of showing the old % as live
        if (!feederOnline()) {
            text.setText(statusLoaded ? "Off" : "--%");
            text.setTextColor(getColor(R.color.text_secondary));
            bar.setProgress(0);
            String last = saved.getCheckedAt() > 0
                    ? TimeText.format(new Date(saved.getCheckedAt())) : null;
            note.setText(statusLoaded ? FoodLevel.offlineNote(percent, last) : "Checking the feeder…");
            note.setTextColor(getColor(R.color.text_secondary));
            return;
        }
        if (percent == null) {
            text.setText("--%");
            bar.setProgress(0);
            note.setText("Not checked yet. Connect by Bluetooth and tap Check food level.");
            return;
        }
        int lowPercent = new SettingsStorage(this).getLowFoodPercent();
        boolean low = FoodLevel.isLow(percent, lowPercent);
        text.setText(percent + "%");
        text.setTextColor(low ? getColor(R.color.bad) : getColor(R.color.text_primary));
        bar.setProgress(percent);
        String time = TimeText.format(new Date(saved.getCheckedAt()));
        note.setText(low ? "Low, refill the feeder · checked " + time : "Checked " + time);
        note.setTextColor(low ? getColor(R.color.bad) : getColor(R.color.text_secondary));
    }
    /** Online over Wi-Fi (status written in the last 90 s) or connected by Bluetooth. */
    private boolean feederOnline() {
        boolean bluetooth = feeder != null && feeder.isConnected();
        return bluetooth || FeederStatus.isOnline(lastStatus, System.currentTimeMillis());
    }

    /** COM-7: shows "Paired with PF-..." or "Not paired", and the right button text. */
    private void showPairing() {
        if (feederLink == null) return;
        feederLink.load(id -> {
            pairedFeederId = id;
            TextView text = findViewById(R.id.textFeederPairing);
            Button button = findViewById(R.id.buttonPairFeeder);
            if (id != null) {
                text.setText("Paired with " + id);
                button.setText("Unpair");
            } else {
                text.setText("Not paired");
                button.setText("Pair feeder");
            }
            return Unit.INSTANCE;
        });
    }
    /** FD-3: shows the bowl weight in the Smart feeder card, or hides it if none yet. */
    /** ABF-1.3: the pet's daily calories from its profile (ABF-1.1 formula). */
    /** ABF-1.3: the pet's daily calories from its profile (ABF-1.1 formula). */
    private void showDailyCalories(String uid) {
        TextView value = findViewById(R.id.textDailyCalories);
        PetProfile profile = uid == null ? null : new DatabaseHelper(this).getPetProfile(uid);
        Integer kcal = DailyCalories.forProfile(profile);
        value.setText(kcal == null ? "-- kcal" : kcal + " kcal");

        // ABF-4.2: grams per meal = daily calories / kcal per gram (Settings) / meals per day (Settings)
        SettingsStorage settings = new SettingsStorage(this);
        TextView grams = findViewById(R.id.textGramsPerMeal);
        grams.setText(GramsPerMeal.text(kcal, settings.getKcalPerGram(), settings.getMealLimit()));
        boolean warning = GramsPerMeal.isWarning(kcal, settings.getKcalPerGram(), settings.getMealLimit());
        grams.setTextColor(getColor(warning ? R.color.heart : R.color.text_secondary));
    }

    private void showBowlWeight(Integer grams) {
        TextView view = findViewById(R.id.textBowlWeight);
        if (grams == null) {
            view.setVisibility(View.GONE);
        } else {
            view.setText("Bowl: " + grams + " g");
            view.setVisibility(View.VISIBLE);
        }
    }


    /** COM-7: Pair if not paired, Unpair if paired. */
    private void onPairButtonClicked() {
        if (feederLink == null) return;

        if (pairedFeederId != null) {
            showStyledDialog("Unpair feeder?",
                    "Feeder " + pairedFeederId + " will stop following your schedule and Feed now.",
                    null, "Unpair", input -> {
                        feederLink.unpair(pairedFeederId, error -> afterPairing(error));
                        return null;
                    });
            return;
        }

        showStyledDialog("Pair feeder", "Looking for your feeder...", "", "Pair", null);

        feederLink.findFeederThatIsOn(found -> {
            showStyledDialog("Pair feeder",
                    found != null
                            ? "Feeder found nearby. Tap Pair to link it to your account."
                            : "No feeder found. Make sure it's on and connected to Wi-Fi, or type its ID.",
                    found != null ? found : "",
                    "Pair",
                    input -> {
                        String id = feederLink.cleanId(input);
                        if (id == null) return "That's not a feeder ID. It looks like PF-C9EDE0.";
                        feederLink.pair(id, error -> afterPairing(error));
                        return null;
                    });
            return Unit.INSTANCE;
        });
    }

    private AlertDialog currentDialog;

    private void showStyledDialog(String titleText, String messageText, String inputPrefill,
                                  String confirmText, java.util.function.Function<String, String> onConfirm) {
        if (currentDialog != null && currentDialog.isShowing()) currentDialog.dismiss();

        View view = getLayoutInflater().inflate(R.layout.dialog_pair_feeder, null);
        TextView title = view.findViewById(R.id.dialogTitle);
        TextView message = view.findViewById(R.id.dialogMessage);
        EditText input = view.findViewById(R.id.dialogInput);
        TextView error = view.findViewById(R.id.dialogError);
        Button cancel = view.findViewById(R.id.dialogCancel);
        Button confirm = view.findViewById(R.id.dialogConfirm);

        title.setText(titleText);
        message.setText(messageText);
        confirm.setText(confirmText);

        if (inputPrefill == null) {
            input.setVisibility(View.GONE);
        } else {
            input.setText(inputPrefill);
        }

        if (onConfirm == null) {
            confirm.setEnabled(false);
            confirm.setAlpha(0.5f);
        }

        AlertDialog dialog = new AlertDialog.Builder(this).setView(view).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(R.drawable.bg_dialog);
        }
        cancel.setOnClickListener(v -> dialog.dismiss());
        if (onConfirm != null) {
            confirm.setOnClickListener(v -> {
                String errMsg = onConfirm.apply(input.getText().toString());
                if (errMsg != null) {
                    error.setText(errMsg);
                    error.setVisibility(View.VISIBLE);
                } else {
                    dialog.dismiss();
                }
            });
        }
        currentDialog = dialog;
        dialog.show();
    }

    private Unit afterPairing(String error) {
        if (error != null) {
            if (currentDialog != null && currentDialog.isShowing()) {
                TextView err = currentDialog.findViewById(R.id.dialogError);
                if (err != null) {
                    err.setText(error);
                    err.setVisibility(View.VISIBLE);
                    return Unit.INSTANCE;
                }
            }
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        } else {
            if (currentDialog != null) currentDialog.dismiss();
            Toast.makeText(this, pairedFeederId == null ? "Feeder paired!" : "Feeder unpaired", Toast.LENGTH_SHORT).show();
        }
        showPairing();
        return Unit.INSTANCE;
    }
    private void showPairDialog(String foundId) {
        View view = getLayoutInflater().inflate(R.layout.dialog_pair_feeder, null);
        TextView title = view.findViewById(R.id.dialogTitle);
        TextView message = view.findViewById(R.id.dialogMessage);
        EditText input = view.findViewById(R.id.dialogInput);
        Button cancel = view.findViewById(R.id.dialogCancel);
        Button confirm = view.findViewById(R.id.dialogConfirm);

        title.setText("Pair feeder");
        message.setText(foundId != null
                ? "Feeder found nearby. Tap Pair to link it to your account."
                : "Type your feeder's ID from the Serial Monitor.");
        if (foundId != null) input.setText(foundId);
        confirm.setText("Pair");

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(R.drawable.bg_dialog);
        }
        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> {
            String id = feederLink.cleanId(input.getText().toString());
            if (id == null) {
                Toast.makeText(this, "Not a feeder ID. Looks like PF-C9EDE0.", Toast.LENGTH_LONG).show();
                return;
            }
            dialog.dismiss();
            feederLink.pair(id, error -> afterPairing(error));
        });
        dialog.show();
    }

    private void showUnpairDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_pair_feeder, null);
        view.findViewById(R.id.dialogInput).setVisibility(View.GONE);
        TextView title = view.findViewById(R.id.dialogTitle);
        TextView message = view.findViewById(R.id.dialogMessage);
        Button cancel = view.findViewById(R.id.dialogCancel);
        Button confirm = view.findViewById(R.id.dialogConfirm);

        title.setText("Unpair feeder?");
        message.setText("Feeder " + pairedFeederId + " will stop following your schedule and Feed now.");
        confirm.setText("Unpair");

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(R.drawable.bg_dialog);
        }
        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> {
            dialog.dismiss();
            feederLink.unpair(pairedFeederId, error -> afterPairing(error));
        });
        dialog.show();
    }


    /** Green "Feeder connected" or red "Feeder not connected" at the top of the screen. */
    private void showFeederStatus(boolean connected) {
        // Commands go through Firebase; Bluetooth is only the backup
        feederStatusText.setText(connected ? "Bluetooth backup connected" : "Using Firebase (Bluetooth backup off)");
        feederStatusText.setTextColor(connected ? getColor(R.color.good) : getColor(R.color.text_secondary));
    }

    /**FD-1.2: If meals were saved before, show them on the screen.
     */
    private void loadSavedSchedule() {
        meals = new ArrayList<>(storage.getMeals());
        showMeals();
    }

    /** FD-1.3: + Add meal adds the picked time and portion to the list (not saved yet). */
    private void onAddMealClicked() {
        MealPlan.Meal meal = new MealPlan.Meal(timePicker.getHour(), timePicker.getMinute(), getSelectedPortion());
        MealPlan.AddResult result = MealPlan.add(meals, meal, new SettingsStorage(this).getMealLimit());
        if (result.getError() != null) {
            Toast.makeText(this, result.getError(), Toast.LENGTH_LONG).show();
            return;
        }
        meals = new ArrayList<>(result.getMeals());
        showMeals();
    }

    /** FD-1.3: the meals as chips, 3 per row ("08:00 S ×"). The next meal is light teal. */
    private void showMeals() {
        mealList.removeAllViews();
        Calendar now = Calendar.getInstance();
        MealPlan.Upcoming next = MealPlan.next(meals, now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE));

        LinearLayout row = null;
        for (int i = 0; i < meals.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                params.topMargin = (int) (10 * getResources().getDisplayMetrics().density);
                row.setLayoutParams(params);
                row.setWeightSum(3);   // a row with 1 or 2 meals keeps the same chip size
                mealList.addView(row);
            }
            MealPlan.Meal meal = meals.get(i);
            View chip = getLayoutInflater().inflate(R.layout.item_meal_chip, row, false);
            ((TextView) chip.findViewById(R.id.mealTime)).setText(meal.getTimeText());
            ((TextView) chip.findViewById(R.id.mealPortion)).setText(MealPlan.portionLetter(meal.getPortion()));
            if (next != null && next.getMeal().equals(meal)) chip.setBackgroundResource(R.drawable.bg_meal_chip_next);
            chip.setContentDescription(meal.getTimeText() + ", " + MealPlan.portionName(meal.getPortion()) + " portion");
            View remove = chip.findViewById(R.id.mealRemove);
            remove.setContentDescription("Remove the " + meal.getTimeText() + " meal");
            final int index = i;
            remove.setOnClickListener(v -> {
                meals = new ArrayList<>(MealPlan.remove(meals, index));
                showMeals();
            });
            row.addView(chip);
        }

        // "No meals yet" in the middle, or "3 of 4 meals a day" under the chips
        boolean saved = MealPlan.toText(meals).equals(MealPlan.toText(storage.getMeals()));
        if (meals.isEmpty()) {
            currentScheduleText.setText(saved ? "No meals yet" : "No meals · tap Save schedule to remove them all");
            currentScheduleText.setGravity(android.view.Gravity.CENTER);
            currentScheduleText.setTextColor(getColor(R.color.text_muted));
        } else {
            String count = MealPlan.countText(meals.size(), new SettingsStorage(this).getMealLimit());
            currentScheduleText.setText(saved ? count : count + " · not saved yet");
            currentScheduleText.setGravity(android.view.Gravity.START);
            currentScheduleText.setTextColor(getColor(R.color.text_secondary));
        }
    }

    /**
     Saves the meals on the phone and in Firebase (the feeder follows Firebase).
     */
    private void onSaveClicked() {
        // First time: a time was picked but Add meal was not tapped. Save that one meal.
        if (meals.isEmpty() && !storage.hasSchedule()) {
            onAddMealClicked();
            if (meals.isEmpty()) return;
        }
        List<MealPlan.Meal> toSave = new ArrayList<>(meals);
        storage.saveMeals(toSave);
        showMeals();

        String uid = FirebaseAuth.getInstance().getUid();
        if (uid == null) {
            bluetoothScheduleBackupRequired = true;
            if (feeder.isConnected()) {
                sendTimeAndSchedule();
                Toast.makeText(this, "Firebase sign-in unavailable; schedule sent by Bluetooth backup", Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "Schedule saved locally, but Firebase is not signed in", Toast.LENGTH_LONG).show();
            }
            return;
        }

        new PetCloudRepository(uid).saveSchedule(toSave, (id, error) -> {
            runOnUiThread(() -> {
                if (error == null) {
                    bluetoothScheduleBackupRequired = false;
                    Toast.makeText(this, "Schedule saved to Firebase", Toast.LENGTH_SHORT).show();
                } else {
                    bluetoothScheduleBackupRequired = true;
                    if (feeder.isConnected()) {
                        sendTimeAndSchedule();
                        Toast.makeText(this, "Firebase unavailable; schedule sent by Bluetooth backup", Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "Schedule saved locally; Firebase error: " + error, Toast.LENGTH_LONG).show();
                    }
                }
            });
            return Unit.INSTANCE;
        });
    }

    /**Turns the selected button into 1 (small), 2 (medium) or 3 (large).
     */
    private int getSelectedPortion() {
        int checkedId = portionGroup.getCheckedRadioButtonId();
        if (checkedId == R.id.portionSmall) return 1;
        if (checkedId == R.id.portionLarge) return 3;
        return 2;
    }

    private String portionName(int portion) {
        if (portion == 1) return "small";
        if (portion == 3) return "large";
        return "medium";
    }

    // FD-2.1: ask first, so the pet doesn't get an extra meal by accident
    /**
     * UI-8.3: check the daily meal limit from Settings before Feed now.
     * Counts today's meals from Firebase. Without Firebase, uses what the feeder said over Bluetooth.
     */
    private void onFeedNowClicked() {
        int limit = new SettingsStorage(this).getMealLimit();
        String uid = FirebaseAuth.getInstance().getUid();
        if (uid == null) {
            checkLimitThenConfirm(Math.max(feederMealsToday, 0), limit);
            return;
        }
        long now = System.currentTimeMillis();
        new PetCloudRepository(uid).loadFeedingsBetween(MealLimit.startOfDay(now), now,
                rows -> {
                    int meals = MealLimit.mealsToday(rows, now);
                    runOnUiThread(() -> checkLimitThenConfirm(meals, limit));
                    return Unit.INSTANCE;
                },
                error -> {
                    // Could not count today's meals: fall back to what the feeder told us
                    runOnUiThread(() -> checkLimitThenConfirm(Math.max(feederMealsToday, 0), limit));
                    return Unit.INSTANCE;
                });
    }

    private void checkLimitThenConfirm(int mealsToday, int limit) {
        if (!MealLimit.canFeed(mealsToday, limit)) {
            Toast.makeText(this, "Daily limit reached (" + mealsToday + " of " + limit
                    + " meals). You can change it in Settings.", Toast.LENGTH_LONG).show();
            return;
        }
        int portion = getFeedNowPortion();
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle("Feed now?")
                .setMessage("This gives your pet one " + portionName(portion).toLowerCase(Locale.getDefault()) + " portion right away.")
                .setPositiveButton("Feed", (dialog, which) -> {
                    String uid = FirebaseAuth.getInstance().getUid();
                    if (uid != null) {
                        new PetCloudRepository(uid).createFeedNow(portion, (commandId, error) -> {
                            runOnUiThread(() -> {
                                if (error != null) {
                                    if (feeder.isConnected()) {
                                        feeder.send(FeederMessage.feedCommand(portion));
                                        Toast.makeText(this, "Firebase unavailable; Feed Now sent by Bluetooth backup", Toast.LENGTH_LONG).show();
                                    } else {
                                        Toast.makeText(this, "Firebase feeding record failed: " + error, Toast.LENGTH_LONG).show();
                                    }
                                } else {
                                    Toast.makeText(this, "Feed Now command saved to Firebase", Toast.LENGTH_SHORT).show();
                                }
                            });
                            return Unit.INSTANCE;
                        });
                    } else {
                        if (feeder.isConnected()) {
                            feeder.send(FeederMessage.feedCommand(portion));
                        } else {
                            Toast.makeText(this, "Firebase is not signed in and feeder is not connected", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // 1 = Small, 2 = Medium, 3 = Large (same numbers as the schedule)
    private int getFeedNowPortion() {
        int id = feedNowPortionGroup.getCheckedRadioButtonId();
        if (id == R.id.feedNowSmall) return 1;
        if (id == R.id.feedNowLarge) return 3;
        return 2;
    }
}