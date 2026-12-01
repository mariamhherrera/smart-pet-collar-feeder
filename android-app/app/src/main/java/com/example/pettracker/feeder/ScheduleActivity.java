package com.example.pettracker.feeder;

import android.content.Context;
import android.os.Bundle;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;
import android.app.Activity;
import android.app.AlertDialog;
import android.widget.EditText;

import com.example.pettracker.FeederLink;
import com.example.pettracker.DailyCalories;
import com.example.pettracker.GramsPerMeal;
import com.example.pettracker.ActivityAdjustment;
import com.example.pettracker.CollarLink;
import com.example.pettracker.HistoryRange;
import com.example.pettracker.FoodLabel;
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

/**FD-1.1: Screen where the owner picks the feeding times and amounts.
 * FD-1.3: up to 6 meals a day. Pick a time and the grams, tap Add meal for each one, then Save schedule.
 * ABF-4: every meal is in grams (the feeder weighs the bowl as it pours).
 * ABF-2: a suggested amount is only used after the owner taps Approve.
 */
public class ScheduleActivity extends Activity {

    // Dark mode: use Light / Dark from Settings > Appearance (or follow the phone)
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        Appearance.apply(this, newBase);
    }

    private TimePicker timePicker;
    private EditText mealGramsInput;        // ABF-4: grams for the meal being added
    private TextView currentScheduleText;
    private ScheduleStorage storage;
    private LinearLayout mealList;                         // FD-1.3: the meal chips
    private List<MealPlan.Meal> meals = new ArrayList<>(); // the meals on screen (saved or not yet)
    private TextView feedNowAmountText;     // "Gives one meal: 62 g" (same as the Per meal tile)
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
        mealGramsInput = findViewById(R.id.mealGramsInput);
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
        feedNowAmountText = findViewById(R.id.textFeedNowAmount);
        // ABF-2: the suggested amount card
        findViewById(R.id.buttonApproveSuggestion).setOnClickListener(v -> onApproveSuggestion());
        findViewById(R.id.buttonKeepCurrent).setOnClickListener(v -> onKeepCurrent());
        findViewById(R.id.buttonSuggestionInfo).setOnClickListener(v -> showEstimateInfo());
        findViewById(R.id.buttonDailyFoodInfo).setOnClickListener(v -> showEstimateInfo());
        findViewById(R.id.rowFoodLabel).setOnClickListener(v -> showFoodLabelDialog());
        prefillGrams();   // ABF-4: both grams boxes exist now
        Button feedNowButton = findViewById(R.id.feedNowButton);
        feedNowButton.setOnClickListener(v -> {
            com.example.pettracker.Haptics.tap(v);
            onFeedNowClicked();
        });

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
                com.example.pettracker.PetMessage.show(ScheduleActivity.this, FeederMessage.screenText(reply), false);
            }

            @Override
            public void onSendFailed() {
                com.example.pettracker.PetMessage.show(ScheduleActivity.this, "Could not reach the feeder", false);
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
        com.example.pettracker.MealLimitSync.pull(this, () -> { followSettings(); showMeals(); return Unit.INSTANCE; });
        followSettings();         // meals per day or the vet amount may have changed in Settings
        ticker.post(tick);
        // COM-3.3: once on Wi-Fi, the feeder writes its food level to Firebase every 30 s
        String uid = FirebaseAuth.getInstance().getUid();
        showDailyCalories(uid);   // ABF-1.3: updated every time the page opens (after a profile edit too)
        showSuggestion();         // ABF-2: the profile or the food label may have changed
        loadActivity(uid);        // ABF-3: this week's activity from the collar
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
            com.example.pettracker.PetMessage.show(this, "On Wi-Fi the feeder sends its food level by itself every 30 seconds. This button is for the Bluetooth backup.", true);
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
            com.example.pettracker.PetMessage.show(this, FoodLevel.alertText(percent), true);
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
        Integer kcal = dailyCalories(profile);
        value.setText(kcal == null ? "-- kcal" : kcal + " kcal");
        // ABF-3: "Calories a day · +5%" when this week's activity changed it
        String change = ActivityAdjustment.changeText(storage.getActivityChange());
        ((TextView) findViewById(R.id.textCaloriesLabel)).setText(
                change.isEmpty() || kcal == null ? "Calories a day" : "Calories a day · " + change);
        if (feedNowAmountText != null) feedNowAmountText.setText(MealApproval.feedNowText(feedNowGrams()));

        // ABF-4.2: grams per meal = daily calories / kcal per gram (Settings) / meals per day (Settings)
        SettingsStorage settings = new SettingsStorage(this);
        int mealsPerDay = shareBy();
        double kcalPerGram = settings.getKcalPerGram();
        Integer vetPerDay = settings.getVetGramsPerDay();
        // ABF-4.1: the food's calories, under the tiles
        showCalorieContent(kcalPerGram, settings);
        TextView grams = findViewById(R.id.textGramsPerMeal);
        TextView label = findViewById(R.id.textGramsLabel);
        View tile = findViewById(R.id.tileGramsPerMeal);
        tile.setOnClickListener(v -> showVetAmountDialog());   // tap: set the amount from the vet

        // The vet's amount comes first
        if (vetPerDay != null) {
            Integer perMeal = MealApproval.perMealFromDaily(vetPerDay, mealsPerDay);
            label.setText("Per meal · vet");
            grams.setTextSize(22);
            grams.setText(perMeal == null ? "-- g" : perMeal + " g");
            grams.setTextColor(getColor(perMeal == null ? R.color.heart : R.color.text_primary));
            return;
        }

        // No calorie content yet: nothing to calculate (no guessing), so ask for it
        if (kcal != null && kcalPerGram == FoodLabel.NOT_SET) {
            label.setText("Per meal");
            grams.setText("Set amount ›");
            grams.setTextSize(15);
            grams.setTextColor(getColor(R.color.accent_dark));
            return;
        }
        grams.setTextSize(22);
        label.setText("Per meal");
        // ABF-4.2 with this week's activity, kept inside ±10% of the formula (SIM-1.3 fix)
        Integer perMeal = MealApproval.estimatedPerMeal(DailyCalories.forProfile(profile),
                storage.getActivityChange(), kcalPerGram, mealsPerDay);
        if (perMeal == null) {
            grams.setText("-- g");
            grams.setTextColor(getColor(R.color.text_primary));
            return;
        }
        grams.setText(perMeal + " g");
        // Red when the feeder can't give it (under 10 g or over 500 g a meal)
        grams.setTextColor(getColor(MealPlan.gramsAreValid(perMeal) ? R.color.text_primary : R.color.heart));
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
                            ? "Feeder found nearby. Tap Pair to add it to your account."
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
            com.example.pettracker.PetMessage.show(this, error, true);
        } else {
            if (currentDialog != null) currentDialog.dismiss();
            com.example.pettracker.PetMessage.show(this, pairedFeederId == null ? "Feeder paired!" : "Feeder unpaired", false);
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
                ? "Feeder found nearby. Tap Pair to add it to your account."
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

    /** ABF-4: start the grams boxes with the current meal size, so the owner rarely has to type. */
    private void prefillGrams() {
        int grams = meals.isEmpty() ? 0 : meals.get(0).getGrams();
        if (grams == 0) {
            MealApproval.Card card = MealApproval.card(meals, suggestedGramsPerDay(), null);
            if (card != null) grams = card.getSuggestedPerMeal();
        }
        if (grams > 0 && mealGramsInput.getText().length() == 0) mealGramsInput.setText(String.valueOf(grams));
    }

    /** FD-1.3: + Add meal adds the picked time and grams to the list (not saved yet). */
    private void onAddMealClicked() {
        // The grams come from the calorie content: ask for it first
        if (needsCalorieContent()) {
            Toast.makeText(this, "Add the calorie content first", Toast.LENGTH_SHORT).show();
            showFoodLabelDialog();
            return;
        }
        // The box starts with the automatic grams (vet amount, else estimate), and the owner can change them
        Integer auto = autoPerMeal();
        Integer grams = MealPlan.gramsFromInput(mealGramsInput.getText().toString());
        if (grams == null && mealGramsInput.getText().toString().trim().isEmpty()) grams = auto;
        if (grams == null) {
            mealGramsInput.setError("Enter the grams for this meal (10 to 500)");
            mealGramsInput.requestFocus();
            return;
        }
        MealPlan.Meal meal = new MealPlan.Meal(timePicker.getHour(), timePicker.getMinute(), grams);
        MealPlan.AddResult result = MealPlan.add(meals, meal, chosenMealLimit());
        if (result.getError() != null) {
            com.example.pettracker.PetMessage.show(this, result.getError(), true);
            return;
        }
        // Automatic amount: every meal shares the day again. Typed amount: that meal keeps it.
        boolean typed = auto == null || !grams.equals(auto);
        meals = typed ? new ArrayList<>(MealPlan.sorted(result.getMeals()))
                : reshare(result.getMeals(), MealPlan.gramsPerDay(meals));
        showMeals();
    }

    /**
     * After adding or removing a meal time: the same food for the day, shared between all the
     * meals (vet amount, else the app's estimate, else the total from before). Not saved yet.
     */
    /** The grams every meal gets automatically (vet amount, else estimate), or null: then the owner types them. */
    private Integer autoPerMeal() {
        String uid = FirebaseAuth.getInstance().getUid();
        PetProfile profile = uid == null ? null : new DatabaseHelper(this).getPetProfile(uid);
        SettingsStorage settings = new SettingsStorage(this);
        return MealApproval.autoPerMeal(DailyCalories.forProfile(profile), storage.getActivityChange(),
                settings.getKcalPerGram(), shareBy(), settings.getVetGramsPerDay());
    }

    /** The meals per day the owner picked in Settings (the lower one waiting for tomorrow, if any). */
    private int chosenMealLimit() {
        SettingsStorage settings = new SettingsStorage(this);
        return settings.getNextMealLimit() > 0 ? settings.getNextMealLimit() : settings.getMealLimit();
    }

    /** What the day's food is shared by: the meals per day, never fewer than the meal times on the list. */
    private int shareBy() {
        return Math.max(chosenMealLimit(), meals.size());
    }

    /**
     * The Calorie content card. Not set yet: "Step 1 · Required first", because the grams per meal
     * are calculated from it. Set: a slim row with the value, tap to change it (new food).
     */
    private void showCalorieContent(double kcalPerGram, SettingsStorage settings) {
        boolean set = kcalPerGram != FoodLabel.NOT_SET;
        float dp = getResources().getDisplayMetrics().density;
        View row = findViewById(R.id.rowFoodLabel);
        TextView badge = findViewById(R.id.textCalorieBadge);
        TextView title = findViewById(R.id.textCalorieTitle);
        TextView hint = findViewById(R.id.textCalorieHint);
        TextView value = findViewById(R.id.textFoodLabelValue);
        View edit = findViewById(R.id.imageCalorieEdit);

        row.setBackgroundResource(set ? R.drawable.bg_card : R.drawable.bg_card_required);
        int padH = Math.round(14 * dp), padV = Math.round((set ? 10 : 14) * dp);
        row.setPadding(padH, padV, padH, padV);
        badge.setVisibility(set ? View.GONE : View.VISIBLE);
        edit.setVisibility(set ? View.VISIBLE : View.GONE);

        // Title: small grey label once set, bigger and darker while it is the first step
        title.setAllCaps(set);
        title.setTextSize(set ? 11 : 17);
        title.setTextColor(getColor(set ? R.color.text_secondary : R.color.text_primary));
        hint.setText(set ? "Changed food? Tap to update"
                : "From the food bag. The grams per meal are calculated from it.");

        if (set) {
            value.setText(FoodCalories.display(kcalPerGram, FoodCalories.unitFrom(settings.getFoodUnit())));
            value.setTextColor(getColor(R.color.text_primary));
            value.setBackground(null);
            value.setPadding(0, 0, 0, 0);
        } else {
            value.setText("Add ›");
            value.setTextColor(getColor(R.color.accent_dark));
            value.setBackgroundResource(R.drawable.bg_add_soft);
            value.setPadding(Math.round(12 * dp), Math.round(8 * dp), Math.round(12 * dp), Math.round(8 * dp));
        }
    }

    /** True while the grams can't be calculated yet: no calorie content and no vet amount. */
    private boolean needsCalorieContent() {
        SettingsStorage settings = new SettingsStorage(this);
        return settings.getKcalPerGram() == FoodLabel.NOT_SET && settings.getVetGramsPerDay() == null;
    }

    /**
     * The grams box starts with the automatic amount (the owner can still type another one).
     * Before the calorie content is added, the box is locked and says to add it first:
     * the grams per meal are calculated from it, so the owner shouldn't guess them.
     */
    private void showGramsBox() {
        boolean locked = needsCalorieContent();
        findViewById(R.id.textGramsNeedCalories).setVisibility(locked ? View.VISIBLE : View.GONE);
        mealGramsInput.setFocusable(!locked);
        mealGramsInput.setFocusableInTouchMode(!locked);
        mealGramsInput.setCursorVisible(!locked);
        mealGramsInput.setAlpha(locked ? 0.5f : 1f);
        mealGramsInput.setOnClickListener(locked ? v -> showFoodLabelDialog() : null);
        if (locked) {
            mealGramsInput.setText("");
            mealGramsInput.setHint("--");
            mealGramsInput.setError(null);
            return;
        }
        mealGramsInput.setHint("g");
        Integer auto = autoPerMeal();
        if (auto != null) {
            mealGramsInput.setText(String.valueOf(auto));
            mealGramsInput.setError(null);
        }
    }

    /**
     * Settings changed (meals per day, or the vet amount): the saved meals follow it, are saved,
     * and the feeder gets them. Runs when the page opens and when the limit comes from Firebase.
     */
    private void followSettings() {
        SettingsStorage settings = new SettingsStorage(this);
        int mealsPerDay = chosenMealLimit();
        List<MealPlan.Meal> updated = MealApproval.followSettings(meals, storage.getMealsPerDayUsed(),
                mealsPerDay, settings.getVetGramsPerDay());
        if (updated != null) {
            meals = new ArrayList<>(updated);
            saveMeals(meals);
            com.example.pettracker.PetMessage.show(this, "Meals updated: " + updated.get(0).getGrams() + " g each ("
                    + mealsPerDay + (mealsPerDay == 1 ? " meal" : " meals") + " a day)", true);
        } else {
            storage.setMealsPerDayUsed(mealsPerDay);
        }
        showGramsBox();
    }

    private ArrayList<MealPlan.Meal> reshare(List<MealPlan.Meal> newMeals, int previousPerDay) {
        String uid = FirebaseAuth.getInstance().getUid();
        PetProfile profile = uid == null ? null : new DatabaseHelper(this).getPetProfile(uid);
        SettingsStorage settings = new SettingsStorage(this);
        List<MealPlan.Meal> shared = MealApproval.reshare(newMeals, previousPerDay,
                DailyCalories.forProfile(profile), storage.getActivityChange(),
                settings.getKcalPerGram(), settings.getVetGramsPerDay(),
                Math.max(chosenMealLimit(), newMeals.size()));
        if (!shared.isEmpty()) mealGramsInput.setText(String.valueOf(shared.get(0).getGrams()));
        return new ArrayList<>(shared);
    }

    /** FD-1.3: the meals as chips, 3 per row ("08:00 120g ×"). The next meal is light teal. */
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
            ((TextView) chip.findViewById(R.id.mealGrams)).setText(meal.getGrams() + "g");
            if (next != null && next.getMeal().equals(meal)) chip.setBackgroundResource(R.drawable.bg_meal_chip_next);
            chip.setContentDescription(meal.getTimeText() + ", " + MealPlan.gramsText(meal.getGrams()));
            View remove = chip.findViewById(R.id.mealRemove);
            remove.setContentDescription("Remove the " + meal.getTimeText() + " meal");
            final int index = i;
            remove.setOnClickListener(v -> {
                meals = reshare(MealPlan.remove(meals, index), MealPlan.gramsPerDay(meals));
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
            String count = MealPlan.countText(meals.size(), chosenMealLimit());
            String perDay = MealPlan.gramsPerDay(meals) + " g a day";   // ABF-4
            currentScheduleText.setText(saved ? count + " · " + perDay : count + " · " + perDay + " · not saved yet");
            currentScheduleText.setGravity(android.view.Gravity.START);
            currentScheduleText.setTextColor(getColor(R.color.text_secondary));
        }
        showSuggestion();
        showDailyCalories(FirebaseAuth.getInstance().getUid());   // ABF-4.2 divides by the meals on screen
    }

    // ---------- ABF-2: suggested amount, Approve or Keep current ----------

    /**
     * ABF-2: grams of food per day suggested by ABF-4.2: the daily calories (ABF-1)
     * divided by the kcal per gram from the food label (Settings, ABF-4.1).
     * Null while the profile or the food label is missing.
     */
    private Integer suggestedGramsPerDay() {
        // The vet's amount was set: no suggestion to approve
        if (new SettingsStorage(this).getVetGramsPerDay() != null) return null;
        String uid = FirebaseAuth.getInstance().getUid();
        PetProfile profile = uid == null ? null : new DatabaseHelper(this).getPetProfile(uid);
        // The same grams per meal as the Per meal tile (activity + SIM-1.3 fix), for every meal
        SettingsStorage settings = new SettingsStorage(this);
        Integer perMeal = MealApproval.estimatedPerMeal(DailyCalories.forProfile(profile),
                storage.getActivityChange(), settings.getKcalPerGram(), shareBy());
        // Per meal from the meals per day in Settings, times the meals on the list (compared with what they give now)
        return perMeal == null ? null : perMeal * (meals.isEmpty() ? shareBy() : meals.size());
    }

    /** ABF-2.1: shows the suggested amount next to the current one (hidden when nothing to ask). */
    private void showSuggestion() {
        View card = findViewById(R.id.cardMealSuggestion);
        MealApproval.Card suggestion = MealApproval.card(meals, suggestedGramsPerDay(), storage.getKeptSuggestion());
        if (suggestion == null) {
            card.setVisibility(View.GONE);
            return;
        }
        ((TextView) findViewById(R.id.textSuggestedAmount)).setText(suggestion.getSuggestedText());
        ((TextView) findViewById(R.id.textCurrentAmount)).setText(suggestion.getCurrentText());
        // ABF-3.2: why the amount changed, like "More active this week: +5%"
        TextView reason = findViewById(R.id.textActivityReason);
        String why = ActivityAdjustment.reasonText(storage.getActivityChange());
        reason.setText(why == null ? "" : why);
        reason.setVisibility(why == null ? View.GONE : View.VISIBLE);
        card.setVisibility(View.VISIBLE);
    }

    /** ABF-2.2: Approve shares the suggested amount between the meals and saves them for the feeder. */
    private void onApproveSuggestion() {
        Integer suggested = suggestedGramsPerDay();
        List<MealPlan.Meal> approved = suggested == null ? null : MealApproval.approve(meals, suggested);
        if (approved == null) {
            com.example.pettracker.PetMessage.show(this, "This amount can't be shared between the meals", true);
            return;
        }
        meals = new ArrayList<>(approved);
        mealGramsInput.setText(String.valueOf(approved.get(0).getGrams()));
        saveMeals(meals);
        com.example.pettracker.PetMessage.show(this, "Approved: " + suggested + " g a day", false);
    }

    /** ABF-2.1: Keep current hides this suggestion. A new, different one will be asked again. */
    private void onKeepCurrent() {
        Integer suggested = suggestedGramsPerDay();
        if (suggested != null) storage.setKeptSuggestion(suggested);
        showSuggestion();
    }

    /**
     * Amount from the vet: grams per day, used instead of the app's estimate everywhere
     * (Per meal tile, Feed now, the meals). "Use app's estimate" removes it.
     */
    private void showVetAmountDialog() {
        SettingsStorage settings = new SettingsStorage(this);
        Integer current = settings.getVetGramsPerDay();
        View view = getLayoutInflater().inflate(R.layout.dialog_pair_feeder, null);
        ((TextView) view.findViewById(R.id.dialogTitle)).setText("Amount from your vet");
        String message = "Grams of food per day. The app uses it instead of its estimate, "
                + "shared between your meals.";
        if (settings.getKcalPerGram() == FoodLabel.NOT_SET && current == null) {
            message += " Or add the calorie content to get the app's estimate.";
        }
        ((TextView) view.findViewById(R.id.dialogMessage)).setText(message);
        EditText input = view.findViewById(R.id.dialogInput);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("grams per day");
        if (current != null) input.setText(String.valueOf(current));
        TextView error = view.findViewById(R.id.dialogError);
        Button other = view.findViewById(R.id.dialogCancel);
        Button save = view.findViewById(R.id.dialogConfirm);
        save.setText("Save");
        other.setText(current != null ? "Use app's estimate" : "Cancel");

        AlertDialog dialog = new AlertDialog.Builder(this).setView(view).create();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(R.drawable.bg_dialog);
        other.setOnClickListener(v -> {
            if (current != null) {                       // back to the app's estimate
                settings.setVetGramsPerDay(null);
                saveSettingsOnline(settings);
                showMeals();
                com.example.pettracker.PetMessage.show(this, "Using the app's estimate", false);
            }
            dialog.dismiss();
        });
        save.setOnClickListener(v -> {
            Integer perDay = MealApproval.vetGramsFromInput(input.getText().toString());
            if (perDay == null) {
                error.setText("Enter the grams per day (" + MealPlan.MIN_MEAL_G + " to "
                        + MealApproval.MAX_VET_GRAMS_PER_DAY + ")");
                error.setVisibility(View.VISIBLE);
                return;
            }
            // Shared by the meals per day from Settings, like the Per meal tile
            int mealsPerDay = shareBy();
            if (MealApproval.perMealFromDaily(perDay, mealsPerDay) == null) {
                error.setText("That doesn't fit " + mealsPerDay + " meals a day (" + MealPlan.MIN_MEAL_G
                        + " to " + MealPlan.MAX_MEAL_G + " g each). Change the meals per day in Settings first.");
                error.setVisibility(View.VISIBLE);
                return;
            }
            List<MealPlan.Meal> shared = meals.isEmpty() ? null
                    : MealApproval.followSettings(meals, 0, mealsPerDay, perDay);
            settings.setVetGramsPerDay(perDay);
            saveSettingsOnline(settings);
            if (shared != null) {
                meals = new ArrayList<>(shared);
                mealGramsInput.setText(String.valueOf(shared.get(0).getGrams()));
                saveMeals(meals);                         // the feeder uses it from the next meal
            } else {
                showMeals();
            }
            showGramsBox();                               // the grams box now shows the vet's share
            com.example.pettracker.PetMessage.show(this, "Vet amount saved: " + perDay + " g a day", false);
            dialog.dismiss();
        });
        dialog.show();
    }

    /**
     * ABF-4.1: Calorie content. The owner types the number printed on the bag and picks its unit
     * (kcal/kg, kcal/100 g or kcal/g). No math: the app turns it into kcal per gram.
     */
    private void showFoodLabelDialog() {
        SettingsStorage settings = new SettingsStorage(this);
        FoodCalories.FoodUnit unit = FoodCalories.unitFrom(settings.getFoodUnit());
        View view = getLayoutInflater().inflate(R.layout.dialog_food_calories, null);
        ((TextView) view.findViewById(R.id.foodDialogMessage)).setText(
                "Type the calories printed on the food bag, then pick the unit it uses.");
        EditText input = view.findViewById(R.id.foodDialogInput);
        android.widget.RadioGroup units = view.findViewById(R.id.foodUnitGroup);
        TextView error = view.findViewById(R.id.foodDialogError);
        Button cancel = view.findViewById(R.id.foodDialogCancel);
        Button save = view.findViewById(R.id.foodDialogSave);

        // Start with what was saved, shown in its own unit
        units.check(unitButton(unit));
        if (settings.getKcalPerGram() != FoodLabel.NOT_SET) {
            input.setText(FoodCalories.numberText(settings.getKcalPerGram(), unit));
        }

        AlertDialog dialog = new AlertDialog.Builder(this).setView(view).create();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(R.drawable.bg_dialog);
        cancel.setOnClickListener(v -> dialog.dismiss());
        save.setOnClickListener(v -> {
            FoodCalories.FoodUnit picked = unitOf(units.getCheckedRadioButtonId());
            Double kcalPerGram = FoodCalories.toKcalPerGram(input.getText().toString(), picked);
            if (kcalPerGram == null) {
                error.setText(FoodCalories.error(picked));
                error.setVisibility(View.VISIBLE);
                return;
            }
            settings.setKcalPerGram(kcalPerGram);
            settings.setFoodUnit(picked.name());
            saveSettingsOnline(settings);
            showMeals();          // tiles, suggestion and Feed now use the new value
            showGramsBox();       // the grams box fills in with the calculated grams per meal
            dialog.dismiss();
        });
        dialog.show();
    }

    private int unitButton(FoodCalories.FoodUnit unit) {
        switch (unit) {
            case PER_100G: return R.id.foodUnit100g;
            case PER_G: return R.id.foodUnitG;
            default: return R.id.foodUnitKg;
        }
    }

    private FoodCalories.FoodUnit unitOf(int buttonId) {
        if (buttonId == R.id.foodUnit100g) return FoodCalories.FoodUnit.PER_100G;
        if (buttonId == R.id.foodUnitG) return FoodCalories.FoodUnit.PER_G;
        return FoodCalories.FoodUnit.PER_KG;
    }

    /** Copies the settings to Firebase (settings/), like the Settings page does. */
    private void saveSettingsOnline(SettingsStorage settings) {
        String uid = FirebaseAuth.getInstance().getUid();
        if (uid == null) return;
        new PetCloudRepository(uid).saveSettings(settings.toMap(), error -> Unit.INSTANCE);
    }

    /** ⓘ: the suggestion is an estimate, check with your vet. */
    private void showEstimateInfo() {
        View view = getLayoutInflater().inflate(R.layout.dialog_pair_feeder, null);
        ((TextView) view.findViewById(R.id.dialogTitle)).setText(MealApproval.ESTIMATE_TITLE);
        ((TextView) view.findViewById(R.id.dialogMessage)).setText(MealApproval.ESTIMATE_TEXT);
        view.findViewById(R.id.dialogInput).setVisibility(View.GONE);
        view.findViewById(R.id.dialogCancel).setVisibility(View.GONE);
        Button ok = view.findViewById(R.id.dialogConfirm);
        ok.setText("Got it");
        AlertDialog dialog = new AlertDialog.Builder(this).setView(view).create();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(R.drawable.bg_dialog);
        ok.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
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
        saveMeals(new ArrayList<>(meals));
    }

    /** Saves the meals on the phone and in Firebase, or sends them by Bluetooth as a backup. */
    private void saveMeals(List<MealPlan.Meal> toSave) {
        storage.saveMeals(toSave);
        storage.setMealsPerDayUsed(chosenMealLimit());   // to follow a change in Settings
        showMeals();

        String uid = FirebaseAuth.getInstance().getUid();
        if (uid == null) {
            bluetoothScheduleBackupRequired = true;
            if (feeder.isConnected()) {
                sendTimeAndSchedule();
                com.example.pettracker.PetMessage.show(this, "Firebase sign-in unavailable; schedule sent by Bluetooth backup", true);
            } else {
                com.example.pettracker.PetMessage.show(this, "Schedule saved locally, but Firebase is not signed in", true);
            }
            return;
        }

        new PetCloudRepository(uid).saveSchedule(toSave, (id, error) -> {
            runOnUiThread(() -> {
                if (error == null) {
                    bluetoothScheduleBackupRequired = false;
                    com.example.pettracker.PetMessage.show(this, "Schedule saved to Firebase", false);
                } else {
                    bluetoothScheduleBackupRequired = true;
                    if (feeder.isConnected()) {
                        sendTimeAndSchedule();
                        com.example.pettracker.PetMessage.show(this, "Firebase unavailable; schedule sent by Bluetooth backup", true);
                    } else {
                        com.example.pettracker.PetMessage.show(this, "Schedule saved locally; Firebase error: " + error, true);
                    }
                }
            });
            return Unit.INSTANCE;
        });
    }

    // FD-2.1: ask first, so the pet doesn't get an extra meal by accident
    /**
     * UI-8.3: check the daily meal limit from Settings before Feed now.
     * Counts today's meals from Firebase. Without Firebase, uses what the feeder said over Bluetooth.
     */
    /** ABF-1 calories with ABF-3's change for this week's activity (at most 10%). */
    private Integer dailyCalories(PetProfile profile) {
        return ActivityAdjustment.adjustedCalories(DailyCalories.forProfile(profile), storage.getActivityChange());
    }

    /**
     * ABF-3.2: loads the last 15 days of the collar's totals and works out this week's change.
     * Saved so Home uses the same amount. No collar paired: no change.
     */
    private void loadActivity(String uid) {
        if (uid == null) return;
        String collarId = new CollarLink(this, uid).getCollarId();
        if (collarId == null) {
            storage.setActivityChange(0);
            return;
        }
        long now = System.currentTimeMillis();
        new PetCloudRepository(uid, collarId).loadCollarDays(
                ActivityAdjustment.firstDayToLoad(now), HistoryRange.INSTANCE.dayKey(now),
                days -> {
                    double change = ActivityAdjustment.changeFromDays(days, now);
                    runOnUiThread(() -> {
                        if (Math.abs(change - storage.getActivityChange()) > 0.001) {   // saved as a float
                            storage.setActivityChange(change);
                            showMeals();          // tiles, suggestion and Feed now use the new amount
                        }
                    });
                    return Unit.INSTANCE;
                },
                error -> Unit.INSTANCE);   // offline: keep last week's change
    }

    /** Feed now: one meal, the same grams as the Per meal tile (or the scheduled meal size). */
    private Integer feedNowGrams() {
        String uid = FirebaseAuth.getInstance().getUid();
        PetProfile profile = uid == null ? null : new DatabaseHelper(this).getPetProfile(uid);
        SettingsStorage settings = new SettingsStorage(this);
        return MealApproval.feedNowGrams(DailyCalories.forProfile(profile), storage.getActivityChange(),
                settings.getKcalPerGram(),
                meals, shareBy(), settings.getVetGramsPerDay());
    }

    private void onFeedNowClicked() {
        // ABF-4: there must be an amount first
        if (feedNowGrams() == null) {
            com.example.pettracker.PetMessage.show(this, "Tap Per meal to set the amount first", true);
            buzzError();
            return;
        }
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
            com.example.pettracker.PetMessage.show(this, "Daily limit reached (" + mealsToday + " of " + limit
                    + " meals). You can change it in Settings.", true);
            buzzError();
            return;
        }
        Integer gramsOrNull = feedNowGrams();
        if (gramsOrNull == null) return;
        int grams = gramsOrNull;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle("Feed now?")
                .setMessage("This gives your pet " + grams + " g right away.")
                .setPositiveButton("Feed", (dialog, which) -> {
                    String uid = FirebaseAuth.getInstance().getUid();
                    if (uid != null) {
                        new PetCloudRepository(uid).createFeedNow(grams, (commandId, error) -> {
                            runOnUiThread(() -> {
                                if (error != null) {
                                    if (feeder.isConnected()) {
                                        feeder.send(FeederMessage.feedCommand(grams));
                                        com.example.pettracker.PetMessage.show(this, "Firebase unavailable; Feed Now sent by Bluetooth backup", true);
                                        buzzSuccess();
                                    } else {
                                        com.example.pettracker.PetMessage.show(this, "Firebase feeding record failed: " + error, true);
                                        buzzError();
                                    }
                                } else {
                                    com.example.pettracker.PetMessage.show(this, "Feed Now command saved to Firebase", false);
                                    buzzSuccess();
                                }
                            });
                            return Unit.INSTANCE;
                        });
                    } else {
                        if (feeder.isConnected()) {
                            feeder.send(FeederMessage.feedCommand(grams));
                            buzzSuccess();
                        } else {
                            com.example.pettracker.PetMessage.show(this, "Firebase is not signed in and feeder is not connected", false);
                            buzzError();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Feed now vibrations (Haptics.kt): "done" when it was sent, "nope" when it wasn't. */
    private void buzzSuccess() {
        View button = findViewById(R.id.feedNowButton);
        if (button != null) com.example.pettracker.Haptics.success(button);
    }

    private void buzzError() {
        View button = findViewById(R.id.feedNowButton);
        if (button != null) com.example.pettracker.Haptics.error(button);
    }

}
