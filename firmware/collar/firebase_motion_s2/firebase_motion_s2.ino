
/*
  Smart Pet Collar - Adafruit Feather ESP32-S2 + MPU-6500 motion sensor

  What it does:
    1. Reads the motion sensor 50 times per second (in its own task, so it
       never stops, even while Wi-Fi is slow or down).
    2. Every 4 seconds: counts the steps and decides resting / walking /
       running (COL-2, see activity.h).
    3. Adds those 4 seconds to today's total for that activity (COL-2.3).
       Totals are kept in flash memory, so a restart does not lose them.
    4. Every 5 seconds (when on Wi-Fi): sends the newest reading, the activity
       and today's minutes to Firebase:  collars/<collar ID>/latest
    5. Every minute: sends today's totals to  collarDays/<collar ID>/<date>
       for the History graphs.
    6. Find my pet (COL-12): every 5 s reads  collars/<collar ID>/find.
       When the owner taps Find my pet, the LED flashes and the buzzer beeps
       for 30 s, or until Stop (see find_my_pet.h).
    7. At night (10 PM to 7 AM): counts the minutes asleep and the wake-ups
       (COL-10, COL-14, see sleep.h). In the morning they are added to that
       day's entry: collarDays/<collar ID>/<date> sleepMinutes, wakeUps

  Pairing (COM-4):
    Every collar has its own ID, like PC-3C71F2 (printed on Serial at start).
    The collar only writes under its ID. The app links the ID to the pet,
    so the collar does not need to know who owns it.

  Offline:
    Without Wi-Fi the collar keeps counting. It retries Wi-Fi every 15 s.
    Days that ended while offline are kept (up to 7) and sent when it is back.

  Indoor location (COL-9.5, see indoor_location.h):
    With no GPS fix, the collar scans nearby Wi-Fi once a minute and asks
    LocationAPI (Unwired Labs) where it is: collars/<collar ID>/latest/indoor

  Needs secrets.h in this folder (copy secrets.example.h).
*/

#include <Wire.h>
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <ArduinoJson.h>
#include <TinyGPSPlus.h>
#include <Preferences.h>
#include <time.h>
#include "secrets.h"
#include "activity.h"
#include "sleep.h"
#include "find_my_pet.h"
#include "indoor_location.h"

// ---------- Settings ----------

const uint8_t MPU_ADDR = 0x68;
const uint8_t BATTERY_GAUGE_ADDR = 0x36;

// NEO-7M GPS configuration
// Find my pet (COL-12): LED through the 100 ohm resistor, buzzer through the transistor
const int LED_PIN = 9;
const int BUZZER_PIN = 10;

const int GPS_RX_PIN = 38;
const int GPS_TX_PIN = 39;
const uint32_t GPS_BAUD = 9600;
const uint32_t GPS_FRESH_MS = 5000;

const uint32_t SAMPLE_INTERVAL_MS = 1000 / SAMPLE_RATE_HZ;
const uint32_t LATEST_INTERVAL_MS = 5000;
const uint32_t DAY_INTERVAL_MS = 60000;
const uint32_t WIFI_RETRY_MS = 15000;
const uint32_t LOGIN_RETRY_MS = 30000;
const uint32_t AUTH_INTERVAL_MS = 3000000;

const char *TIME_ZONE = "EST5EDT,M3.2.0,M11.1.0";

const int MAX_PENDING_DAYS = 7;

// ---------- Shared sensor data ----------

struct MotionReading {
  float ax, ay, az;
  float gx, gy, gz;
};

struct DayTotals {
  char date[11];
  uint32_t seconds[3];
};

// COL-10.2: sleep waiting to be sent, saved under one date.
// The night before that date and/or the naps of that day.
struct SleepTotals {
  char date[11];
  bool hasNight;          // true = send sleepMinutes and wakeUps
  bool hasNaps;           // true = send napMinutes and napCount
  uint16_t nightMinutes;
  uint16_t nightWakeUps;
  uint16_t napMinutes;
  uint16_t napCount;      // separate naps (periods of sleep of 10 min or more)
};

MotionReading latestMotion;

bool haveReading = false;
bool haveActivity = false;

Activity currentActivity = RESTING;
float currentPace = 0;

uint32_t todaySeconds[3] = {0, 0, 0};

// COL-10.1: the 4 s windows of the current minute (filled by the sensor task)
uint16_t minuteWindows = 0;
uint16_t minuteRestingWindows = 0;

int batteryPercent = -1;
float batteryVoltage = 0;

// ---------- GPS data ----------

TinyGPSPlus gpsParser;
HardwareSerial gpsUart(1);

struct GpsReading {
  bool everFixed = false;
  double latitude = 0;
  double longitude = 0;
  uint32_t lastFixMs = 0;
  int satellites = -1;
  float hdop = -1;
  uint32_t nmeaSentences = 0;
};

GpsReading latestGps;

// ---------- Shared data lock ----------

portMUX_TYPE dataLock = portMUX_INITIALIZER_UNLOCKED;

void lockData() {
  portENTER_CRITICAL(&dataLock);
}

void unlockData() {
  portEXIT_CRITICAL(&dataLock);
}

// ---------- Main variables ----------

String collarId;
String currentDate;

DayTotals pendingDays[MAX_PENDING_DAYS];
int pendingCount = 0;

// COL-10 / COL-14: the night in progress and the nights not sent yet
SleepCounter sleepNight; // 10 PM → 7 AM
SleepCounter sleepDay;   // 7 AM → 10 PM (naps)
String nightDate;        // morning the night belongs to
String dayDate;          // calendar day of the naps (today)
uint32_t napEndedAt = 0; // when the last nap of today ended (seconds since 1970), 0 = none yet

SleepTotals pendingSleep[MAX_PENDING_DAYS];
int pendingSleepCount = 0;

String firebaseToken;

Preferences memory;
StepCounter steps;

uint32_t lastLatestMs = 0;
uint32_t lastDayMs = 0;
uint32_t lastWifiTryMs = 0;
uint32_t lastLoginTryMs = 0;
uint32_t lastAuthMs = 0;

// COL-12: Find my pet. Set by loop(), used by the light-and-beep task
volatile bool findOn = false;
volatile uint32_t findStartMs = 0;
uint32_t findHandledAt = 0;   // the last command we already started for

bool timeStarted = false;
bool daysDue = false;

// ---------- Collar ID ----------

String makeCollarId() {
  uint64_t mac = ESP.getEfuseMac();

  char id[12];

  snprintf(
    id,
    sizeof(id),
    "PC-%02X%02X%02X",
    (unsigned)((mac >> 24) & 0xFF),
    (unsigned)((mac >> 32) & 0xFF),
    (unsigned)((mac >> 40) & 0xFF)
  );

  return String(id);
}

// ---------- Motion sensor ----------

bool writeRegister(uint8_t reg, uint8_t value) {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(reg);
  Wire.write(value);

  return Wire.endTransmission() == 0;
}

int readSensorID() {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(0x75);

  if (Wire.endTransmission(false) != 0) {
    return -1;
  }

  if (Wire.requestFrom(MPU_ADDR, (uint8_t)1) != 1) {
    return -1;
  }

  return Wire.read();
}

bool readWord(uint8_t address, uint8_t reg, uint16_t &value) {
  Wire.beginTransmission(address);
  Wire.write(reg);

  if (Wire.endTransmission(false) != 0) {
    return false;
  }

  if (Wire.requestFrom(address, (uint8_t)2) != 2) {
    return false;
  }

  value = (Wire.read() << 8) | Wire.read();

  return true;
}

// ---------- Battery ----------

void readBattery(int &percent, float &voltage) {
  uint16_t rawVoltage;
  uint16_t rawPercent;

  if (!readWord(BATTERY_GAUGE_ADDR, 0x02, rawVoltage) ||
      !readWord(BATTERY_GAUGE_ADDR, 0x04, rawPercent)) {

    percent = -1;
    return;
  }

  voltage = rawVoltage * 78.125e-6f;
  percent = constrain(rawPercent >> 8, 0, 100);
}

// ---------- Initialize motion sensor ----------

bool initializeSensor() {
  pinMode(PIN_I2C_POWER, OUTPUT);
  digitalWrite(PIN_I2C_POWER, HIGH);

  delay(50);

  Wire.begin(SDA, SCL);
  Wire.setClock(100000);

  int sensorID = readSensorID();

  Serial.print("Sensor WHO_AM_I: 0x");
  Serial.println(sensorID, HEX);

  if (sensorID != 0x70) {
    Serial.println("Motion sensor not recognized!");
    return false;
  }

  if (!writeRegister(0x6B, 0x00)) {
    return false;
  }

  delay(100);

  if (!writeRegister(0x1C, 0x00)) {
    return false;
  }

  if (!writeRegister(0x1B, 0x00)) {
    return false;
  }

  Serial.println("Motion sensor ready!");

  return true;
}

// ---------- Read motion ----------

bool readMotion(MotionReading &r) {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(0x3B);

  if (Wire.endTransmission(false) != 0) {
    return false;
  }

  if (Wire.requestFrom(MPU_ADDR, (uint8_t)14) != 14) {
    return false;
  }

  int16_t rawAX = (Wire.read() << 8) | Wire.read();
  int16_t rawAY = (Wire.read() << 8) | Wire.read();
  int16_t rawAZ = (Wire.read() << 8) | Wire.read();

  Wire.read();
  Wire.read();

  int16_t rawGX = (Wire.read() << 8) | Wire.read();
  int16_t rawGY = (Wire.read() << 8) | Wire.read();
  int16_t rawGZ = (Wire.read() << 8) | Wire.read();

  r.ax = rawAX / 16384.0f;
  r.ay = rawAY / 16384.0f;
  r.az = rawAZ / 16384.0f;

  r.gx = rawGX / 131.0f;
  r.gy = rawGY / 131.0f;
  r.gz = rawGZ / 131.0f;

  return true;
}

// ---------- Motion sensor task ----------

void sensorTask(void *unused) {
  TickType_t nextWake = xTaskGetTickCount();

  int readingsSinceBattery = 10000;

  while (true) {
    vTaskDelayUntil(
      &nextWake,
      pdMS_TO_TICKS(SAMPLE_INTERVAL_MS)
    );

    if (++readingsSinceBattery >= 10 * SAMPLE_RATE_HZ) {
      readingsSinceBattery = 0;

      int percent;
      float voltage;

      readBattery(percent, voltage);

      lockData();

      batteryPercent = percent;
      batteryVoltage = voltage;

      unlockData();
    }

    MotionReading r;

    if (!readMotion(r)) {
      continue;
    }

    float totalG = sqrtf(
      r.ax * r.ax +
      r.ay * r.ay +
      r.az * r.az
    );

    bool windowDone = steps.add(totalG);

    lockData();

    latestMotion = r;
    haveReading = true;

    if (windowDone) {
      currentActivity = steps.activity();
      currentPace = steps.pace();

      todaySeconds[currentActivity] += WINDOW_SECONDS;

      // COL-10.1: count this minute's windows for the sleep check
      minuteWindows++;
      if (currentActivity == RESTING) minuteRestingWindows++;

      haveActivity = true;
    }

    unlockData();
  }
}

// ---------- GPS receiver task ----------

void gpsTask(void *unused) {
  uint32_t lastInfoMs = 0;

  for (;;) {
    while (gpsUart.available()) {
      gpsParser.encode(gpsUart.read());
    }

    if (gpsParser.location.isUpdated() &&
        gpsParser.location.isValid()) {

      double lat = gpsParser.location.lat();
      double lng = gpsParser.location.lng();

      lockData();

      latestGps.latitude = lat;
      latestGps.longitude = lng;
      latestGps.lastFixMs = millis();
      latestGps.everFixed = true;

      unlockData();
    }

    lockData();

    latestGps.satellites =
      gpsParser.satellites.isValid()
      ? (int)gpsParser.satellites.value()
      : -1;

    latestGps.hdop =
      gpsParser.hdop.isValid()
      ? gpsParser.hdop.hdop()
      : -1;

    latestGps.nmeaSentences = gpsParser.passedChecksum();

    unlockData();

    if (millis() - lastInfoMs >= 10000) {
      lastInfoMs = millis();

      GpsReading info;

      lockData();
      info = latestGps;
      unlockData();

      bool fresh =
        info.everFixed &&
        (uint32_t)(millis() - info.lastFixMs) < GPS_FRESH_MS;

      Serial.printf(
        "GPS: %s, satellites %d, NMEA %lu\n",
        fresh ? "VALID" : "NO FIX",
        info.satellites,
        (unsigned long)info.nmeaSentences
      );

      if (fresh) {
        Serial.printf(
          "GPS coordinates: %.6f, %.6f\n",
          info.latitude,
          info.longitude
        );
      }
    }

    vTaskDelay(pdMS_TO_TICKS(10));
  }
}

// ---------- Clock and days ----------

String dateOf(time_t moment) {
  struct tm local;

  localtime_r(&moment, &local);

  char text[11];

  strftime(text, sizeof(text), "%Y-%m-%d", &local);

  return String(text);
}

String todayDate() {
  time_t now = time(nullptr);

  if (now < 1700000000) {
    return "";
  }

  struct tm local;

  localtime_r(&now, &local);

  char text[11];

  strftime(text, sizeof(text), "%Y-%m-%d", &local);

  return String(text);
}

// ---------- Save activity totals ----------

void saveToMemory() {
  uint32_t copy[3];

  lockData();
  memcpy(copy, todaySeconds, sizeof(copy));
  unlockData();

  memory.putString("date", currentDate);
  memory.putBytes("today", copy, sizeof(copy));
  memory.putInt("pendingCount", pendingCount);
  memory.putBytes("pending", pendingDays, sizeof(pendingDays));

  // COL-10: so a restart in the middle of the night does not lose it
  memory.putString("nightDate", nightDate);
  memory.putBytes("sleep", &sleepNight, sizeof(sleepNight));
  memory.putString("dayDate", dayDate);
  memory.putBytes("naps", &sleepDay, sizeof(sleepDay));
  memory.putUInt("napEnded", napEndedAt);
  memory.putInt("sleepCount", pendingSleepCount);
  memory.putBytes("sleepPending", pendingSleep, sizeof(pendingSleep));
}

void loadFromMemory() {
  currentDate = memory.getString("date", "");

  uint32_t copy[3] = {0, 0, 0};

  memory.getBytes("today", copy, sizeof(copy));

  memcpy(todaySeconds, copy, sizeof(copy));

  pendingCount = memory.getInt("pendingCount", 0);

  if (pendingCount < 0 || pendingCount > MAX_PENDING_DAYS) {
    pendingCount = 0;
  }

  memory.getBytes("pending", pendingDays, sizeof(pendingDays));

  nightDate = memory.getString("nightDate", "");
  memory.getBytes("sleep", &sleepNight, sizeof(sleepNight));
  dayDate = memory.getString("dayDate", "");
  memory.getBytes("naps", &sleepDay, sizeof(sleepDay));
  napEndedAt = memory.getUInt("napEnded", 0);

  pendingSleepCount = memory.getInt("sleepCount", 0);

  if (pendingSleepCount < 0 || pendingSleepCount > MAX_PENDING_DAYS) {
    pendingSleepCount = 0;
  }

  memory.getBytes("sleepPending", pendingSleep, sizeof(pendingSleep));

  Serial.printf(
    "Restored %s: resting %lu s, walking %lu s, running %lu s, %d unsent days\n",
    currentDate.isEmpty() ? "(no date)" : currentDate.c_str(),
    (unsigned long)copy[0],
    (unsigned long)copy[1],
    (unsigned long)copy[2],
    pendingCount
  );
}

// ---------- Pending days ----------

void addPendingDay(const DayTotals &day) {
  if (pendingCount == MAX_PENDING_DAYS) {
    for (int i = 1; i < MAX_PENDING_DAYS; i++) {
      pendingDays[i - 1] = pendingDays[i];
    }

    pendingCount--;
  }

  pendingDays[pendingCount++] = day;
}

void removeOldestPendingDay() {
  for (int i = 1; i < pendingCount; i++) {
    pendingDays[i - 1] = pendingDays[i];
  }

  pendingCount--;
}

// ---------- New day detection ----------

void checkNewDay() {
  String today = todayDate();

  if (today.isEmpty()) {
    return;
  }

  if (currentDate.isEmpty()) {
    currentDate = today;
    return;
  }

  if (today == currentDate) {
    return;
  }

  if (today < currentDate) {
    currentDate = today;
    saveToMemory();
    return;
  }

  DayTotals finished;

  strncpy(
    finished.date,
    currentDate.c_str(),
    sizeof(finished.date)
  );

  finished.date[10] = '\0';

  lockData();

  memcpy(
    finished.seconds,
    todaySeconds,
    sizeof(finished.seconds)
  );

  todaySeconds[0] = 0;
  todaySeconds[1] = 0;
  todaySeconds[2] = 0;

  unlockData();

  addPendingDay(finished);

  Serial.printf(
    "New day %s. %s will be sent to Firebase.\n",
    today.c_str(),
    finished.date
  );

  currentDate = today;

  saveToMemory();
}

// ---------- Sleep (COL-10, COL-14) ----------

void removeOldestPendingSleep() {
  for (int i = 1; i < pendingSleepCount; i++) {
    pendingSleep[i - 1] = pendingSleep[i];
  }

  pendingSleepCount--;
}

// Finds the waiting entry for this date, or makes a new empty one
int findOrCreatePendingSleep(const String &date) {
  for (int i = 0; i < pendingSleepCount; i++) {
    if (date == pendingSleep[i].date) return i;
  }

  if (pendingSleepCount == MAX_PENDING_DAYS) {   // full: drop the oldest
    removeOldestPendingSleep();
  }

  SleepTotals &s = pendingSleep[pendingSleepCount];
  memset(&s, 0, sizeof(s));
  strncpy(s.date, date.c_str(), 10);
  s.date[10] = '\0';

  return pendingSleepCount++;
}

// 7 AM: the night is over, keep it to send to Firebase
void finishNight() {
  int i = findOrCreatePendingSleep(nightDate);

  pendingSleep[i].hasNight = true;
  pendingSleep[i].nightMinutes = sleepNight.sleepMinutes;
  pendingSleep[i].nightWakeUps = sleepNight.wakeUps;

  Serial.printf(
    "Night before %s done: %d h %02d min asleep, %d wake-ups\n",
    nightDate.c_str(),
    sleepNight.sleepMinutes / 60,
    sleepNight.sleepMinutes % 60,
    sleepNight.wakeUps
  );

  sleepNight.reset();
  nightDate = "";

  saveToMemory();
}

// Separate naps today: each nap that ended, plus the one going on now
uint16_t napCountOf(const SleepCounter &day) {
  return day.wakeUps + (day.asleep ? 1 : 0);
}

// 10 PM: the day is over, keep its naps to send to Firebase
void finishDay() {
  int i = findOrCreatePendingSleep(dayDate);

  pendingSleep[i].hasNaps = true;
  pendingSleep[i].napMinutes = sleepDay.sleepMinutes;
  pendingSleep[i].napCount = napCountOf(sleepDay);

  Serial.printf(
    "Naps on %s: %d h %02d min, %d naps\n",
    dayDate.c_str(),
    sleepDay.sleepMinutes / 60,
    sleepDay.sleepMinutes % 60,
    pendingSleep[i].napCount
  );

  sleepDay.reset();
  dayDate = "";

  saveToMemory();
}

// Date of the morning a night ends on (10 PM to midnight = tomorrow)
String morningDate(const struct tm &local) {
  if (local.tm_hour < NIGHT_START_HOUR) {
    return dateOf(time(nullptr));          // after midnight: today
  }

  struct tm tomorrow = local;
  tomorrow.tm_mday += 1;                   // mktime fixes the month and year
  tomorrow.tm_hour = 12;
  tomorrow.tm_isdst = -1;

  return dateOf(mktime(&tomorrow));
}

// Called all the time from loop(): does the work once every full minute
void checkSleepMinute() {
  lockData();

  uint16_t windows = minuteWindows;
  uint16_t restingWindows = minuteRestingWindows;

  if (windows >= WINDOWS_PER_MINUTE) {
    minuteWindows = 0;
    minuteRestingWindows = 0;
  }

  unlockData();

  if (windows < WINDOWS_PER_MINUTE) return;   // the minute is not done yet

  time_t now = time(nullptr);
  if (now < 1700000000) return;               // clock not set yet

  struct tm local;
  localtime_r(&now, &local);

  bool resting = isRestingMinute(restingWindows, windows);

  if (isNightHour(local.tm_hour)) {
    // ----- Night (10 PM to 7 AM) -----
    if (!dayDate.isEmpty()) finishDay();      // the day just ended

    String thisNight = morningDate(local);

    if (nightDate != thisNight) {
      if (!nightDate.isEmpty()) finishNight();   // an old night was never closed
      nightDate = thisNight;
      sleepNight.reset();
      Serial.printf("Night started (saved as %s)\n", nightDate.c_str());
    }

    if (sleepNight.addMinute(resting)) {
      Serial.printf("Wake-up #%d at %02d:%02d\n",
        sleepNight.wakeUps, local.tm_hour, local.tm_min);
    }
  } else {
    // ----- Day (7 AM to 10 PM): naps -----
    if (!nightDate.isEmpty()) finishNight();  // the night just ended

    String today = dateOf(now);

    if (dayDate != today) {
      if (!dayDate.isEmpty()) finishDay();    // an old day was never closed
      dayDate = today;
      sleepDay.reset();
      napEndedAt = 0;
      Serial.printf("Day started (naps counted for %s)\n", dayDate.c_str());
    }

    bool wasAsleep = sleepDay.asleep;
    sleepDay.addMinute(resting);

    if (wasAsleep && !sleepDay.asleep) {
      // The nap ended when the moving started: 3 minutes ago (WAKE_UP_MINUTES)
      napEndedAt = (uint32_t)now - WAKE_UP_MINUTES * 60;

      time_t ended = napEndedAt;
      struct tm end;
      localtime_r(&ended, &end);

      Serial.printf("Nap ended at %02d:%02d (%d min of naps today)\n",
        end.tm_hour, end.tm_min, sleepDay.sleepMinutes);
    }
  }
}

// ---------- Wi-Fi ----------

void keepWiFiConnected() {
  if (WiFi.status() == WL_CONNECTED) {
    return;
  }

  if (millis() - lastWifiTryMs < WIFI_RETRY_MS) {
    return;
  }

  lastWifiTryMs = millis();

  Serial.println("No Wi-Fi. Trying to connect...");

  WiFi.disconnect();
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
}

// ---------- Firebase HTTPS ----------

void secureClient(WiFiClientSecure &client) {
#if ESP_ARDUINO_VERSION_MAJOR >= 4
  client.useBuiltinCACertBundle();
#else
  client.setInsecure();
#endif
}

// ---------- Firebase database URL ----------

String databaseUrl(const String &path) {
  String url = String(FIREBASE_DATABASE_URL);

  if (url.endsWith("/")) {
    url.remove(url.length() - 1);
  }

  return url + "/" + path + ".json?auth=" + firebaseToken;
}

// ---------- Firebase authentication ----------

bool firebaseLogin() {
  Serial.println("Signing in to Firebase...");

  WiFiClientSecure client;
  secureClient(client);

  HTTPClient http;

  http.setReuse(false);
  http.setTimeout(15000);

  String url =
    "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=";

  url += FIREBASE_API_KEY;

  if (!http.begin(client, url)) {
    Serial.println("Firebase sign-in setup failed!");
    return false;
  }

  http.addHeader("Content-Type", "application/json");

  JsonDocument login;

  login["email"] = FIREBASE_TEST_EMAIL;
  login["password"] = FIREBASE_TEST_PASSWORD;
  login["returnSecureToken"] = true;

  String body;

  serializeJson(login, body);

  int code = http.POST(body);

  String response = http.getString();

  http.end();
  client.stop();

  if (code == 200) {
    JsonDocument result;

    if (!deserializeJson(result, response)) {
      firebaseToken = result["idToken"].as<String>();
    }
  }

  if (code != 200 || firebaseToken.isEmpty()) {
    Serial.printf(
      "Firebase sign-in failed. HTTP code: %d\n",
      code
    );

    firebaseToken = "";

    return false;
  }

  lastAuthMs = millis();

  Serial.println("Signed in to Firebase!");

  return true;
}

// ---------- Firebase request ----------

int sendToFirebase(
  const char *method,
  const String &path,
  const String &json
) {
  WiFiClientSecure client;
  secureClient(client);

  HTTPClient http;

  http.setReuse(false);
  http.setTimeout(15000);

  if (!http.begin(client, databaseUrl(path))) {
    return -1;
  }

  http.addHeader("Content-Type", "application/json");

  int code = http.sendRequest(method, json);

  if (code != 200) {
    Serial.printf(
      "Firebase %s %s failed. HTTP code: %d\n",
      method,
      path.c_str(),
      code
    );

    if (code > 0) {
      Serial.println(http.getString());
    }
  }

  http.end();
  client.stop();

  if (code == 401) {
    firebaseToken = "";
  }

  return code;
}

// ---------- Read from Firebase ----------

// Like sendToFirebase, but reads: puts the answer in body. Returns the HTTP code.
int readFromFirebase(const String &path, String &body) {
  WiFiClientSecure client;
  secureClient(client);

  HTTPClient http;

  http.setReuse(false);
  http.setTimeout(15000);

  if (!http.begin(client, databaseUrl(path))) {
    return -1;
  }

  int code = http.GET();

  if (code == 200) {
    body = http.getString();
  } else {
    Serial.printf("Firebase GET %s failed. HTTP code: %d\n", path.c_str(), code);
  }

  http.end();
  client.stop();

  if (code == 401) {
    firebaseToken = "";
  }

  return code;
}

// ---------- Find my pet (COL-12) ----------

// Reads  collars/<collar ID>/find = { on: true/false, at: time in ms }
void checkFindCommand() {
  String body;

  if (readFromFirebase("collars/" + collarId + "/find", body) != 200) {
    return;
  }

  JsonDocument command;

  if (deserializeJson(command, body)) {
    return;                               // empty ("null") or not JSON
  }

  bool on = command["on"] | false;
  uint32_t at = (uint32_t)((command["at"] | 0.0) / 1000);   // ms -> s
  uint32_t now = (uint32_t)time(nullptr);

  if (findShouldStart(on, at, findHandledAt, now)) {
    findHandledAt = at;
    findStartMs = millis();
    findOn = true;
    Serial.println("Find my pet: light and beep for 30 s");
  } else if (!on && findOn) {
    findOn = false;
    Serial.println("Find my pet: stopped from the app");
  }
}

// Runs on its own, so the light and beeps keep their rhythm
// even while loop() waits for Firebase
void findTask(void *unused) {
  bool beeping = false;

  while (true) {
    bool led = false;
    bool beep = false;

    if (findOn) {
      uint32_t elapsed = millis() - findStartMs;

      if (elapsed >= FIND_LENGTH_MS) {
        findOn = false;                   // 30 s are over
        Serial.println("Find my pet: done (30 s)");
      } else {
        led = findLedOn(elapsed);
        beep = findBeepOn(elapsed);
      }
    }

    digitalWrite(LED_PIN, led ? HIGH : LOW);

    if (beep && !beeping) tone(BUZZER_PIN, FIND_BEEP_HZ);
    if (!beep && beeping) noTone(BUZZER_PIN);
    beeping = beep;

    vTaskDelay(pdMS_TO_TICKS(20));
  }
}

// ---------- Upload latest collar data ----------

void uploadLatest() {
  MotionReading r;

  bool reading;
  bool activityKnown;

  Activity activity;

  float pace;
  float voltage;

  int percent;

  uint32_t seconds[3];

  GpsReading gpsReading;

  lockData();

  r = latestMotion;
  reading = haveReading;
  activityKnown = haveActivity;
  activity = currentActivity;
  pace = currentPace;
  percent = batteryPercent;
  voltage = batteryVoltage;

  memcpy(seconds, todaySeconds, sizeof(seconds));

  gpsReading = latestGps;

  unlockData();

  if (!reading) {
    return;
  }

  JsonDocument data;

  JsonObject latest = data["latest"].to<JsonObject>();

  latest["collarId"] = collarId;
  latest["deviceTimeSeconds"] = millis() / 1000.0f;

  JsonObject accel =
    latest["accelerationG"].to<JsonObject>();

  accel["x"] = r.ax;
  accel["y"] = r.ay;
  accel["z"] = r.az;

  JsonObject gyro =
    latest["gyroscopeDegreesPerSecond"].to<JsonObject>();

  gyro["x"] = r.gx;
  gyro["y"] = r.gy;
  gyro["z"] = r.gz;

  if (percent >= 0) {
    latest["batteryVoltage"] = voltage;
    latest["batteryPercent"] = percent;
  }

  latest["wifiSignal"] = WiFi.RSSI();

  if (activityKnown) {
    latest["activity"] = activityName(activity);
    latest["stepsPerSecond"] = pace;
  }

  JsonObject today =
    latest["today"].to<JsonObject>();

  today["date"] = currentDate;
  today["restingSeconds"] = seconds[RESTING];
  today["walkingSeconds"] = seconds[WALKING];
  today["runningSeconds"] = seconds[RUNNING];

  // ---------- GPS Firebase fields ----------

  JsonObject gpsJson =
    latest["gps"].to<JsonObject>();

  uint32_t fixAgeMs =
    gpsReading.everFixed
    ? (uint32_t)(millis() - gpsReading.lastFixMs)
    : UINT32_MAX;

  bool gpsFixFresh =
    gpsReading.everFixed &&
    fixAgeMs < GPS_FRESH_MS;

  gpsJson["fixValid"] = gpsFixFresh;

  if (gpsReading.satellites >= 0) {
    gpsJson["satellites"] = gpsReading.satellites;
  }

  if (gpsReading.hdop >= 0) {
    gpsJson["hdop"] = gpsReading.hdop;
  }

  if (gpsReading.everFixed) {
    gpsJson["lastKnownLatitude"] = gpsReading.latitude;
    gpsJson["lastKnownLongitude"] = gpsReading.longitude;
    gpsJson["lastKnownAgeMs"] = fixAgeMs;

    if (gpsFixFresh) {
      gpsJson["latitude"] = gpsReading.latitude;
      gpsJson["longitude"] = gpsReading.longitude;
    }
  }

  // ---------- Indoor location (COL-9.5, Wi-Fi) ----------

  if (latestIndoor.valid) {
    JsonObject indoor = latest["indoor"].to<JsonObject>();

    indoor["latitude"] = latestIndoor.latitude;
    indoor["longitude"] = latestIndoor.longitude;
    indoor["accuracyMeters"] = latestIndoor.accuracyMeters;
    indoor["accessPoints"] = latestIndoor.accessPoints;
    indoor["ageMs"] = (uint32_t)(millis() - latestIndoor.atMs);
  }

  latest["receivedAt"][".sv"] = "timestamp";
  data["seenAt"][".sv"] = "timestamp";

  String json;

  serializeJson(data, json);

  if (
    sendToFirebase(
      "PATCH",
      "collars/" + collarId,
      json
    ) == 200
  ) {
    Serial.printf(
      "[%s] sent: %s, %.2f steps/s, today R %lu / W %lu / Run %lu min\n",
      collarId.c_str(),
      activityKnown ? activityName(activity) : "(first 4 s)",
      pace,
      (unsigned long)(seconds[RESTING] / 60),
      (unsigned long)(seconds[WALKING] / 60),
      (unsigned long)(seconds[RUNNING] / 60)
    );
  }
}

// ---------- Daily activity JSON ----------

String dayJson(const uint32_t seconds[3], const SleepCounter *naps) {
  JsonDocument row;

  row["restingSeconds"] = seconds[RESTING];
  row["walkingSeconds"] = seconds[WALKING];
  row["runningSeconds"] = seconds[RUNNING];

  if (naps != nullptr) {          // COL-10: today's naps so far
    row["napMinutes"] = naps->sleepMinutes;
    row["napCount"] = napCountOf(*naps);
    row["napping"] = naps->asleep;           // napping right now?
    row["napEndedAt"] = napEndedAt;          // end of the last nap (seconds), 0 = none yet
  }

  row["updatedAt"][".sv"] = "timestamp";

  String json;

  serializeJson(row, json);

  return json;
}

// ---------- Upload sleep (COL-10.2) ----------

// Only the parts that are filled, so sending the naps never erases the night
String sleepJson(const SleepTotals &s) {
  JsonDocument row;

  if (s.hasNight) {
    row["sleepMinutes"] = s.nightMinutes;
    row["wakeUps"] = s.nightWakeUps;
  }

  if (s.hasNaps) {
    row["napMinutes"] = s.napMinutes;
    row["napCount"] = s.napCount;
  }

  String json;
  serializeJson(row, json);
  return json;
}

void uploadSleep() {
  while (pendingSleepCount > 0 && !firebaseToken.isEmpty()) {
    SleepTotals &sleep = pendingSleep[0];

    // PATCH adds the sleep to that day's entry without removing its activity totals
    if (
      sendToFirebase(
        "PATCH",
        "collarDays/" + collarId + "/" + String(sleep.date),
        sleepJson(sleep)
      ) != 200
    ) {
      return;
    }

    Serial.printf("Sent the sleep of %s\n", sleep.date);

    removeOldestPendingSleep();
    saveToMemory();
  }
}

// ---------- Upload daily totals ----------

void uploadDays() {
  while (pendingCount > 0 && !firebaseToken.isEmpty()) {
    DayTotals &day = pendingDays[0];

    String path =
      "collarDays/" + collarId + "/" + String(day.date);

    if (
      sendToFirebase(
        "PATCH",   // PATCH, not PUT: keeps the night's sleep in the same entry
        path,
        dayJson(day.seconds, nullptr)   // naps of old days are sent with their sleep
      ) != 200
    ) {
      return;
    }

    Serial.printf(
      "Sent the totals of %s\n",
      day.date
    );

    removeOldestPendingDay();
  }

  if (currentDate.isEmpty() || firebaseToken.isEmpty()) {
    return;
  }

  uint32_t seconds[3];

  lockData();
  memcpy(seconds, todaySeconds, sizeof(seconds));
  unlockData();

  // COL-10: today's naps so far go up too, so the app shows them during the day
  const SleepCounter *naps = (dayDate == currentDate) ? &sleepDay : nullptr;

  sendToFirebase(
    "PATCH",
    "collarDays/" + collarId + "/" + currentDate,
    dayJson(seconds, naps)
  );
}

// ---------- Setup ----------

void setup() {
  Serial.begin(115200);
  delay(1500);

  setenv("TZ", TIME_ZONE, 1);
  tzset();

  collarId = makeCollarId();

  Serial.println();
  Serial.println("==============================");

  Serial.print("  Smart collar ID: ");
  Serial.println(collarId);

  Serial.println("  (write it on the sticker)");
  Serial.println("==============================");

  memory.begin("collar", false);

  loadFromMemory();

  while (!initializeSensor()) {
    Serial.println(
      "Check the sensor wiring. Trying again in 2 s..."
    );

    delay(2000);
  }

  // ---------- Start GPS ----------

  gpsUart.setRxBufferSize(2048);

  gpsUart.begin(
    GPS_BAUD,
    SERIAL_8N1,
    GPS_RX_PIN,
    GPS_TX_PIN
  );

  xTaskCreate(
    gpsTask,
    "gps",
    4096,
    nullptr,
    1,
    nullptr
  );

  Serial.println(
    "GPS UART initialized at 9600 baud (RX 38, TX 39)"
  );

  // ---------- Start motion sensor ----------

  // COL-12: Find my pet light and buzzer, off at start
  pinMode(LED_PIN, OUTPUT);
  digitalWrite(LED_PIN, LOW);
  pinMode(BUZZER_PIN, OUTPUT);
  digitalWrite(BUZZER_PIN, LOW);

  xTaskCreate(
    findTask,
    "find",
    2048,
    nullptr,
    1,
    nullptr
  );

  xTaskCreate(
    sensorTask,
    "sensor",
    4096,
    nullptr,
    2,
    nullptr
  );

  // ---------- Start Wi-Fi ----------

  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);

  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);

  lastWifiTryMs = millis();

  Serial.println(
    "Connecting to Wi-Fi (the collar keeps counting meanwhile)..."
  );
}

// ---------- Main loop ----------

void loop() {
  uint32_t now = millis();

  checkNewDay();
  checkSleepMinute();   // COL-10.1 / COL-14.1, works without Wi-Fi once the clock is set

  if (now - lastDayMs >= DAY_INTERVAL_MS) {
    lastDayMs = now;

    saveToMemory();

    daysDue = true;
  }

  keepWiFiConnected();

  if (WiFi.status() != WL_CONNECTED) {
    delay(10);
    return;
  }

  if (!timeStarted) {
    configTzTime(
      TIME_ZONE,
      "pool.ntp.org",
      "time.google.com"
    );

    timeStarted = true;
  }

  bool tokenOld =
    !firebaseToken.isEmpty() &&
    now - lastAuthMs >= AUTH_INTERVAL_MS;

  if (
    (firebaseToken.isEmpty() || tokenOld) &&
    now - lastLoginTryMs >= LOGIN_RETRY_MS
  ) {
    lastLoginTryMs = now;

    firebaseLogin();
  }

  if (firebaseToken.isEmpty()) {
    delay(10);
    return;
  }

  if (now - lastLatestMs >= LATEST_INTERVAL_MS) {
    lastLatestMs = now;

    uploadLatest();
    checkFindCommand();   // COL-12: did the owner tap Find my pet or Stop?
  }

  // COL-9.5: no GPS fix (inside a building)? Ask where we are from nearby Wi-Fi
  lockData();
  bool gpsFixFresh =
    latestGps.everFixed &&
    (uint32_t)(millis() - latestGps.lastFixMs) < GPS_FRESH_MS;
  unlockData();

  checkIndoorLocation(gpsFixFresh);

  if (daysDue) {
    daysDue = false;

    uploadSleep();
    uploadDays();
  }

  delay(10);
}

