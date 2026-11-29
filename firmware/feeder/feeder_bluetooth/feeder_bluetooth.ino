 /*PetTracker feeder: everything on one ESP32
  FD-2.2 - Send manual feed command (feeder side)      Isabel Al-Haddad
  FD-1.3 - Send feeding command to the feeder (schedule)
  FD-1.4 - Servo plate that gives the portions         Maria (portion_test.ino)
  FD-3   - Weighs each meal with the bowl scale (HX711 + 5 kg load cell)    
  FD-4   - Food level with the GP2Y0E03 IR sensor      Isabel Al-Haddad
  COM-3.3 - Reads Feed Now and the schedule from Firebase over Wi-Fi (firebase_link.ino)
  FD-1.7 - Gets the time from the internet               Isabel Al-Haddad

    Wiring:
    Servo (MG996R): signal -> GPIO 13, red -> 5 V adapter +, brown -> GND
    IR sensor (GP2Y0E03): pins 1, 4, 5 -> 3V3 | pin 3 -> GND | pin 7 (SDA) -> GPIO 21 | pin 6 (SCL) -> GPIO 22
    HX711 + load cell: HX711 VCC -> 3V3, GND -> GND, DT -> GPIO 16, SCK -> GPIO 4    ← ADD THIS
      Load cell: red -> E+, black -> E-, white -> A-, green -> A+
    All grounds (adapter -, servo, IR, HX711, ESP32) connected together.
   Libraries: ESP32Servo (by Kevin Harrington), ArduinoJson (by Benoit Blanchon) and HX711 (by Bogdan Necula).
  Wire, BluetoothSerial, Preferences, WiFi and HTTPClient come with the ESP32 core.
  Tools > Partition Scheme > "Huge APP (3MB No OTA/1MB SPIFFS)": Bluetooth + Wi-Fi do not fit in the default.

  Wi-Fi and Firebase (COM-3.3): copy secrets.example.h to secrets.h (same folder) and fill it in.
  Without secrets.h the feeder works by Bluetooth only, like before.
  With secrets.h the feeder uses Wi-Fi. Bluetooth is the backup: it turns on only if Wi-Fi does not
  work (not online after 45 s, or Wi-Fi lost for 2 minutes). Restart the feeder to try Wi-Fi again.

  Commands (one per line, from the phone or the Serial Monitor):
    FEED                 feed one medium portion
    FEED,<portion>       feed one portion: 1 = small, 2 = medium, 3 = large
    MEALS,HH:MM,<p>;HH:MM,<p>...   save the daily meals (up to 6), for example MEALS,08:00,1;19:30,2
    MEALS,NONE           remove all the meals
    SCHEDULE,HH:MM,<p>   save one daily meal (older app versions)
    TIME,HH:MM:SS        tell the feeder what time it is
    LIMIT,<n>            most meals per day, 1 to 6 (UI-8.3, from the app's Settings)
    LEVEL                food left in the container, in % (reply: OK LEVEL <n>)
    STATUS               show the saved meals, the time, today's feeds and the food level

  At each meal time, the feeder feeds by itself (once per meal per day) and sends
    SCHEDULED OK FED <n>   or   SCHEDULED ERR DAILY LIMIT

  Overfeeding protection:
  - A second feed within 3 seconds is ignored (double taps).
  - At most <limit> feeds per day (set with LIMIT, never more than 6).
    The scheduled meal counts too, and is skipped once the limit is reached.
*/

// Wi-Fi is on only if secrets.h exists (it is never pushed to GitHub)
#if __has_include("secrets.h")
#include "secrets.h"
#define USE_WIFI 1
#else
#define USE_WIFI 0
#endif
#include "HX711.h"
#include <BluetoothSerial.h>
#include <Preferences.h>
#include "meals.h"          // FD-1.3: the list of daily meals (same folder)
#include <ESP32Servo.h>
#include <Wire.h>
#if USE_WIFI
#include <WiFi.h>              // COM-3.3 (firebase_link.ino). Here so the Arduino IDE knows the types
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <ArduinoJson.h>
#include <time.h>
#endif

BluetoothSerial SerialBT;
bool bluetoothOn = false;    // COM-3.3: with Wi-Fi, Bluetooth only starts if Wi-Fi does not work
Preferences storage;         // saves the schedule in flash, so it survives a restart
String btMessage = "";
String usbMessage = "";

// Overfeeding protection settings
const unsigned long COOLDOWN_MS = 3000;            // 3 seconds between feeds
const int MAX_FEEDS_PER_DAY = 6;                   // the limit can be lowered, never raised above this
int dailyLimit = MAX_FEEDS_PER_DAY;                // UI-8.3: set by the app with LIMIT,<n>
const unsigned long ONE_DAY_MS = 24UL * 60 * 60 * 1000;

unsigned long lastFeedTime = 0;   // when the last feed happened (in ms)
bool hasFedBefore = false;        // false until the first feed
int feedsToday = 0;               // feeds since the start of the current day
unsigned long dayStartTime = 0;   // when the current day started (in ms)

// Saved schedule (FD-1.3): up to 6 meals a day, earliest first (see meals.h)
Meal meals[MAX_MEALS];
int mealCount = 0;

// Clock (FD-1.3): the phone tells the feeder the time with TIME,HH:MM:SS
bool clockSet = false;
long secondsAtSync = 0;           // time of day (in seconds) when TIME was received
unsigned long millisAtSync = 0;   // millis() when TIME was received
long lastSecondsOfDay = 0;        // the time at the last check, to notice midnight
unsigned mealsDoneToday = 0;      // one bit per meal, set once that meal was given (or tried) today
bool doneTodayLoaded = false;     // the bits saved before a restart are read once the date is known
unsigned long lastClockCheck = 0; // millis() of the last check, to check once per second

// ---------- Servo plate (FD-1.4, from Maria's portion_test.ino) ----------
const int SERVO_PIN = 13;
const int CLOSED_ANGLE = 107;     // hole covered
const int OPEN_ANGLE = 52;       // hole open
const int STEP_DELAY_MS = 4;      // swing speed (bigger = slower)

// How long the hole stays open for each portion. Tune these with the portion test.
const int SMALL_OPEN_MS = 500;
const int MEDIUM_OPEN_MS = 1000;
const int LARGE_OPEN_MS = 1500;

Servo plate;
int plateAngle = CLOSED_ANGLE;

// ---------- Food level (FD-4, GP2Y0E03 IR sensor) ----------
const uint8_t IR_ADDRESS = 0x40;  // the sensor's I2C address (0x80 in the datasheet = 0x40 in Arduino)
const float EMPTY_CM = 9.6;       // distance to the bottom when the container is empty
const float FULL_CM = 3.7;        // distance to the food at the max fill line
const unsigned long LEVEL_EVERY_MS = 5000;   // measure the food every 5 seconds
int foodLevel = -1;               // last food level in %, -1 = no reading yet
unsigned long lastLevelCheck = 0;

// ---------- FD-3: bowl scale (HX711 amplifier + 5 kg bar load cell) ----------
// Weighs the bowl before and after each meal, so the app knows:
//   - how many grams were actually given
//   - that a meal failed (nothing fell, hopper empty or plate jammed)

const int HX711_DT_PIN  = 16;  // HX711 data line
const int HX711_SCK_PIN = 4;    // HX711 clock line
const float SCALE_CAL_FACTOR = -438.86;       // counts per gram, found with firmware/feeder/scale_calibration (233 g test weight)
const int   MIN_DISPENSED_G  = 2;             // less than this after a feed = ERR NO FOOD (a small portion can be under 5 g)
const int   SETTLE_MS        = 800;         // wait after the plate closes, so kibble stops moving

HX711 bowlScale;
float lastDispensedGrams = 0;      // grams given in the most recent meal (for Firebase)
float currentBowlGrams = 0;        // current bowl weight (sent in the status)


// Sends a reply to both the phone and the Serial Monitor
void reply(String text) {
  Serial.println(text);
  if (bluetoothOn && SerialBT.hasClient()) {
    SerialBT.println(text);
  }
}

// Writes a time as 07:30 instead of 7:30
String twoDigits(int number) {
  if (number < 10) return "0" + String(number);
  return String(number);
}

// The current time of day in seconds (0 to 86399). Only correct once clockSet is true.
long secondsOfDayNow() {
  long passed = (millis() - millisAtSync) / 1000;
  return (secondsAtSync + passed) % 86400;
}

// Turns the plate slowly to an angle, 2 degrees at a time (Maria's code)
void movePlate(int target) {
  int step = (target > plateAngle) ? 2 : -2;
  while (abs(target - plateAngle) > 2) {
    plateAngle += step;
    plate.write(plateAngle);
    delay(STEP_DELAY_MS);
  }
  plateAngle = target;
  plate.write(plateAngle);
}

// Gives one portion of food (1 = small, 2 = medium, 3 = large):
// opens the hole, waits, closes it. Bigger portion = open longer.
void feedOnce(int portion) {
  int openMs = MEDIUM_OPEN_MS;
  if (portion == 1) openMs = SMALL_OPEN_MS;
  if (portion == 3) openMs = LARGE_OPEN_MS;
  movePlate(OPEN_ANGLE);
  delay(openMs);
  movePlate(CLOSED_ANGLE);
}

// ---------- Food level helpers ----------

// Reads one byte from a register of the IR sensor. Returns -1 if it does not answer.
int readIrRegister(uint8_t reg) {
  Wire.beginTransmission(IR_ADDRESS);
  Wire.write(reg);
  if (Wire.endTransmission(false) != 0) return -1;
  Wire.requestFrom(IR_ADDRESS, (uint8_t)1);
  return Wire.available() ? Wire.read() : -1;
}

// One distance reading in cm, or -1 if the sensor does not answer.
float readDistanceCm() {
  int shift = readIrRegister(0x35);     // the sensor's range setting
  int high = readIrRegister(0x5E);      // distance, top 8 bits
  int low = readIrRegister(0x5F);       // distance, bottom 4 bits
  if (shift < 0 || high < 0 || low < 0) return -1;
  int raw = (high << 4) | (low & 0x0F); // 12-bit value
  return raw / 16.0 / (1 << shift);     // formula from the datasheet
}

// 7 readings, ignores "no reading" (60 cm or more), returns the middle one. -1 if none.
float readDistanceStable() {
  float good[7];
  int count = 0;
  for (int i = 0; i < 7; i++) {
    float cm = readDistanceCm();
    if (cm > 0 && cm < 60) good[count++] = cm;   // 64 cm means "nothing seen"
    delay(20);
  }
  if (count == 0) return -1;
  for (int i = 0; i < count; i++)                 // sort, then pick the middle one
    for (int j = i + 1; j < count; j++)
      if (good[j] < good[i]) { float t = good[i]; good[i] = good[j]; good[j] = t; }
  return good[count / 2];
}

// Food left in %, from 0 (empty) to 100 (full). -1 if there was no reading.
int foodLevelPercent(float cm) {
  if (cm < 0) return -1;
  float percent = (EMPTY_CM - cm) / (EMPTY_CM - FULL_CM) * 100.0;
  if (percent < 0) percent = 0;         // a bit below empty: still 0%
  if (percent > 100) percent = 100;     // a bit above the fill line: still 100%
  return (int)(percent + 0.5);
}

// Measures the food and keeps the result in foodLevel.
void measureFoodLevel() {
  int level = foodLevelPercent(readDistanceStable());
  if (level >= 0) foodLevel = level;    // keep the last good value if this reading failed
}

// Starts a new day once 24 hours have passed.
// Only used until the feeder knows the real time. After that, the day starts at midnight
// (see checkClock).
void startNewDayIfNeeded() {
  if (clockSet) return;
  if (millis() - dayStartTime >= ONE_DAY_MS) {
    dayStartTime = millis();
    feedsToday = 0;
  }
}

// Checks the protection rules, then feeds if it is allowed.
// Returns the result: "OK FED <n>", "ERR COOLDOWN" or "ERR DAILY LIMIT".
// useCooldown is false for the scheduled meal: it must not be skipped
// just because someone tapped Feed Now a second before.
String tryToFeed(int portion, bool useCooldown) {
  startNewDayIfNeeded();
  lastDispensedGrams = 0;   // a skipped meal (cooldown, limit) gave 0 g, not the last meal's grams

  if (useCooldown && hasFedBefore && millis() - lastFeedTime < COOLDOWN_MS) {
    return "ERR COOLDOWN";
  }
  if (feedsToday >= dailyLimit) {
    return "ERR DAILY LIMIT";
  }

  // FD-3: weigh the bowl before opening the plate, so we can measure what falls
  float beforeG = 0;
  bool haveScale = bowlScale.is_ready();
  if (haveScale) beforeG = bowlScale.get_units(5);

  feedOnce(portion);    

   // FD-3: wait for the kibble to stop bouncing, then weigh again.
  // Difference = grams dispensed. If it's tiny, the meal failed (jam or empty hopper).
  if (haveScale) {
    delay(SETTLE_MS);
    float afterG = bowlScale.get_units(10);
    lastDispensedGrams = afterG - beforeG;
    currentBowlGrams = afterG;
    Serial.printf("FD-3: before=%.1f g, after=%.1f g, dispensed=%.1f g\n",
                  beforeG, afterG, lastDispensedGrams);

    if (lastDispensedGrams < MIN_DISPENSED_G) {
      return "ERR NO FOOD";   // the hopper may be empty or the plate is jammed
    }
  } else {
    lastDispensedGrams = 0;
  }

  lastFeedTime = millis();
  hasFedBefore = true;
  feedsToday++;
  return "OK FED " + String(feedsToday);
}
// Saves the meals in flash and in the variables.
// The app sends the meals every time it connects, so most of the time nothing changed:
// then nothing is written, and no meal is given a second time.
void saveMeals(const Meal newMeals[], int newCount) {
  if (sameMeals(meals, mealCount, newMeals, newCount)) return;   // nothing changed
  // A meal already given today stays given, even if other meals were added or removed
  mealsDoneToday = carryDone(meals, mealCount, mealsDoneToday, newMeals, newCount);
  for (int i = 0; i < newCount; i++) meals[i] = newMeals[i];
  mealCount = newCount;

  char text[80];
  mealsToText(meals, mealCount, text, sizeof(text));
  storage.putString("meals", text);
  saveDoneToday();
}

// Today's given meals, in flash: a restart during a meal's minute does not feed it again
void saveDoneToday() {
  storage.putUInt("doneMask", mealsDoneToday);
  storage.putInt("doneDay", todayNumber());
}

// "08:00 small, 19:30 medium" for STATUS
String mealsText() {
  if (mealCount == 0) return "none";
  const char *names[] = {"", "small", "medium", "large"};
  String text = "";
  for (int i = 0; i < mealCount; i++) {
    if (i > 0) text += ", ";
    text += twoDigits(meals[i].hour) + ":" + twoDigits(meals[i].minute) + " " + names[meals[i].portion];
  }
  return text;
}

// Loads the meals saved before the last restart (if any)
void loadSchedule() {
  mealCount = parseMeals(storage.getString("meals", "").c_str(), meals);
  if (mealCount < 0) mealCount = 0;
  // Saved by the older one-meal version: keep that meal
  if (mealCount == 0 && storage.getBool("has", false)) {
    meals[0] = {storage.getInt("hour", 0), storage.getInt("minute", 0), storage.getInt("portion", 2)};
    if (mealIsValid(meals[0])) mealCount = 1;
  }
  dailyLimit = storage.getInt("limit", MAX_FEEDS_PER_DAY);
}

// FEED or FEED,<portion>
void handleFeed(String msg) {
  int portion = 2;                         // plain FEED = medium
  if (msg != "FEED") {
    if (sscanf(msg.c_str(), "FEED,%d", &portion) != 1 || portion < 1 || portion > 3) {
      reply("ERR BAD FEED");
      return;
    }
  }
  reply(tryToFeed(portion, true));
}

// MEALS,08:00,1;19:30,2   or   MEALS,NONE
void handleMeals(String msg) {
  String list = msg.substring(6);                 // after "MEALS,"
  if (list == "NONE") list = "";
  Meal newMeals[MAX_MEALS];
  int count = parseMeals(list.c_str(), newMeals);
  if (count < 0) {
    reply("ERR BAD MEALS");
    return;
  }
  saveMeals(newMeals, count);
  reply("OK MEALS " + String(mealCount));
}

// SCHEDULE,HH:MM,<portion>   for example SCHEDULE,07:30,2 (one meal, from older app versions)
void handleSchedule(String msg) {
  Meal meal;
  if (sscanf(msg.c_str(), "SCHEDULE,%d:%d,%d", &meal.hour, &meal.minute, &meal.portion) != 3
      || !mealIsValid(meal)) {
    reply("ERR BAD SCHEDULE");
    return;
  }
  saveMeals(&meal, 1);
  reply("OK SCHEDULE " + twoDigits(meal.hour) + ":" + twoDigits(meal.minute) + " " + String(meal.portion));
}

// TIME,HH:MM:SS   for example TIME,21:45:00
void handleTime(String msg) {
  int hour, minute, second;
  if (sscanf(msg.c_str(), "TIME,%d:%d:%d", &hour, &minute, &second) != 3
      || hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59) {
    reply("ERR BAD TIME");
    return;
  }
  secondsAtSync = hour * 3600L + minute * 60L + second;
  millisAtSync = millis();
  lastSecondsOfDay = secondsAtSync;
  clockSet = true;
  reply("OK TIME");
}

// Saves the most meals per day (1 to 6). Only writes to flash when it changed.
void saveLimit(int limit) {
  if (limit != dailyLimit) {
    dailyLimit = limit;
    storage.putInt("limit", limit);
  }
}

// LIMIT,<n>   for example LIMIT,3 (UI-8.3: meals per day from the app's Settings)
void handleLimit(String msg) {
  int limit;
  if (sscanf(msg.c_str(), "LIMIT,%d", &limit) != 1 || limit < 1 || limit > MAX_FEEDS_PER_DAY) {
    reply("ERR BAD LIMIT");
    return;
  }
  saveLimit(limit);               // the app sends it on every connection
  reply("OK LIMIT " + String(limit));
}

// STATUS: shows what the feeder knows, to check that the other commands worked
void handleStatus() {
  String text = "STATUS";
  text += " meals=" + mealsText();
  if (clockSet) {
    long now = secondsOfDayNow();
    text += " time=" + twoDigits(now / 3600) + ":" + twoDigits((now / 60) % 60);
  } else {
    text += " time=unknown";
  }
  text += " feedsToday=" + String(feedsToday) + " limit=" + String(dailyLimit);
  text += " food=" + (foodLevel >= 0 ? String(foodLevel) + "%" : String("unknown"));
  reply(text);
}

// LEVEL: food left right now, in %
void handleLevel() {
  measureFoodLevel();
  if (foodLevel < 0) reply("ERR NO LEVEL");
  else reply("OK LEVEL " + String(foodLevel));
}

// Called once per second. Starts a new day at midnight, and gives each
// meal when the clock reaches its time (once per day).
void checkClock() {
  if (!clockSet) return;
  long now = secondsOfDayNow();

  // After a restart: the meals already given today, if the saved day is today
  if (!doneTodayLoaded) {
    doneTodayLoaded = true;
    int day = todayNumber();
    if (day >= 0 && day == storage.getInt("doneDay", -1)) mealsDoneToday = storage.getUInt("doneMask", 0);
  }

  // Midnight: the time jumped back from about 23:59 to about 00:00
  if (now + 43200 < lastSecondsOfDay) {
    feedsToday = 0;
    mealsDoneToday = 0;
  }
  lastSecondsOfDay = now;

  // A meal's minute has come, and that meal was not given yet today
  int i = dueMeal(meals, mealCount, now, mealsDoneToday);
  if (i >= 0) {
    mealsDoneToday |= 1u << i;      // only once, even if it fails
    saveDoneToday();
    String result = tryToFeed(meals[i].portion, false);
    reply("SCHEDULED " + result);
    reportScheduledMeal(result, meals[i].portion);  // COM-3.3: saves the meal in Firebase (firebase_link.ino)
  }
}

// Decides what to do with one full message (from Bluetooth or the Serial Monitor).
// Commands from Firebase are handled in firebase_link.ino, with the same feeding rules.
void handleCommand(String msg) {
  msg.toUpperCase();

  if (msg.startsWith("FEED")) {
    handleFeed(msg);
  } else if (msg.startsWith("MEALS,")) {
    handleMeals(msg);
  } else if (msg.startsWith("SCHEDULE,")) {
    handleSchedule(msg);
  } else if (msg.startsWith("TIME,")) {
    handleTime(msg);
  } else if (msg.startsWith("LIMIT,")) {
    handleLimit(msg);
  } else if (msg == "LEVEL") {
    handleLevel();
  } else if (msg == "STATUS") {
    handleStatus();
  } else {
    reply("ERR UNKNOWN " + msg);
  }
}

// Starts Bluetooth (the backup when there is no Wi-Fi)
void startBluetooth() {
  if (bluetoothOn) return;
  bluetoothOn = SerialBT.begin("PetFeeder_ESP32");
  Serial.println(bluetoothOn ? "Bluetooth started! Waiting for messages..." : "Bluetooth failed to start!");
}

// Reads letters from one source (Bluetooth or USB).
// When a full line has arrived, it calls handleCommand().
void checkForMessage(Stream &source, String &message) {
  while (source.available()) {
    char letter = source.read();

    if (letter == '\n') {
      message.trim();
      if (message.length() > 0) {
        handleCommand(message);
      }
      message = "";                  // empty it for the next message
    } else {
      message += letter;             // add the letter to the message
    }
  }
}

void setup() {
  Serial.begin(115200);

  storage.begin("feeder", false);    // "feeder" is the name of our storage space
  loadSchedule();

  // Servo plate: start closed (Maria's settings)
  plate.setPeriodHertz(50);
  plate.attach(SERVO_PIN, 500, 2500);   // MG996R pulse range
  plate.write(CLOSED_ANGLE);

  // IR food level sensor
 Wire.begin(21, 22);                   // SDA, SCL

 
// FD-3: bowl scale starts up and zeroes with the empty bowl on it
bowlScale.begin(HX711_DT_PIN, HX711_SCK_PIN);
bowlScale.set_scale(SCALE_CAL_FACTOR);
delay(500);
if (bowlScale.is_ready()) {
  bowlScale.tare(20); // average of 20 readings = 0 g with whatever is on now
  Serial.println("Bowl scale ready, tared");
} else {
  Serial.println("WARNING: bowl scale not responding");
}

  measureFoodLevel();

#if USE_WIFI
  // COM-3.3: Wi-Fi first. Bluetooth and a secure Wi-Fi connection do not fit in memory
  // together, so Bluetooth only starts if Wi-Fi does not work (see firebase_link.ino).
  firebaseSetup();
#else
  startBluetooth();
#endif
}

void loop() {
  if (bluetoothOn) checkForMessage(SerialBT, btMessage);   // messages from the phone
  checkForMessage(Serial, usbMessage);    // messages typed in the Serial Monitor

  if (millis() - lastClockCheck >= 1000) { // once per second
    lastClockCheck = millis();
    checkClock();
  }

  if (millis() - lastLevelCheck >= LEVEL_EVERY_MS) { // food level every 5 seconds
    lastLevelCheck = millis();
    measureFoodLevel();
  }

  firebaseLoop();    // COM-3.3: new commands, settings and status (does nothing without Wi-Fi)
}
