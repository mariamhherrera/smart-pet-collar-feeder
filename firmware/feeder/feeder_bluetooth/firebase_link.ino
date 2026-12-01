/*
  COM-3.3: the feeder reads its commands from Firebase over Wi-Fi.
  FD-1.7:  the feeder gets the time from the internet.
  Isabel Al-Haddad

  This file is a second tab of feeder_bluetooth (the Arduino IDE joins the tabs).
  It only runs when secrets.h exists (see secrets.example.h).

  Wi-Fi first, Bluetooth as the backup: the ESP32 does not have enough memory for Bluetooth
  and a secure (https) connection at the same time. So Bluetooth only starts when Wi-Fi does
  not work: not online 45 s after starting, or Wi-Fi lost for 2 minutes. Then Wi-Fi is turned
  off and the app uses Bluetooth, with the same feeding rules (tryToFeed). Restart the feeder
  to try Wi-Fi again.

  What it does once signed in to Firebase (as the pet owner, like the app):
    every 3 s   reads owners/<you>/feeder/commands. For each new command:
                  FEED_NOW      -> gives targetGrams (ABF-4), then marks the command "done" or "failed"
                                   and its meal in feeder/feedings "fed" or "failed"
                  SET_SCHEDULE  -> saves the new list of daily meals (up to 6)
    every 60 s  reads the meal limit (settings/mealLimit) and the meals (feeder/schedule)
    every 30 s  writes feeder/status: connected, lastSeen, foodPercent, feedsToday, mealLimit
    scheduled meal: adds it to feeder/feedings as "fed" or "failed"

  feeder/schedule looks like this (written by the Feeder page of the app):
    { "enabled": true, "meals": [ {"hour": 8, "minute": 0, "targetGrams": 120},
                                  {"hour": 19, "minute": 30, "targetGrams": 90} ] }
  One meal can also be written as { "enabled": true, "hour": 8, "minute": 0, "targetGrams": 120 }.
  ABF-4: meals are in grams. A meal with an old "portion" (1, 2 or 3) and no targetGrams is refused.

  A command is only done once: the newest command already handled is kept in flash, so a
  restart never gives the same meal twice. Commands older than 10 minutes are not fed
  (for example the feeder was unplugged all day): they are marked "expired".
*/

#if USE_WIFI
// The Wi-Fi libraries are included at the top of feeder_bluetooth.ino

const char *FEEDER_TIME_ZONE = "EST5EDT,M3.2.0,M11.1.0";   // Montreal / Toronto, with daylight saving

const unsigned long COMMANDS_EVERY_MS = 3000;
const unsigned long SETTINGS_EVERY_MS = 60000;
const unsigned long STATUS_EVERY_MS = 30000;
const unsigned long WIFI_RETRY_MS = 30000;
const unsigned long LOGIN_RETRY_MS = 30000;
const unsigned long LOGIN_EVERY_MS = 50UL * 60 * 1000;     // a sign-in lasts 1 hour
const unsigned long TIME_RETRY_MS = 10000;
const unsigned long TIME_EVERY_MS = 60UL * 60 * 1000;      // check the internet time every hour
const long long COMMAND_TOO_OLD_MS = 10LL * 60 * 1000;     // 10 minutes
const unsigned long FIRST_ONLINE_MS = 45000;               // Bluetooth if not online 45 s after starting
const unsigned long WIFI_LOST_MS = 2UL * 60 * 1000;        // Bluetooth if Wi-Fi is lost for 2 minutes

String fbToken = "";
String fbUid = "";        // COM-7: the paired owner's account ID, "" = not paired
String deviceUid = "";    // COM-7: the feeder's own account ID (from the sign-in)
String feederId = "";     // COM-7: PF-XXXXXX, made from the chip


String lastCommandKey = "";           // newest command already handled (also in flash)
bool timeFromInternet = false;
bool everOnline = false;              // signed in to Firebase at least once
bool backupMode = false;              // Wi-Fi gave up, Bluetooth is on
unsigned long wifiLostSince = 0;

unsigned long lastWifiTry = 0, lastLoginMs = 0, lastLoginTry = 0;
unsigned long lastTimeTry = 0, lastTimeSync = 0;
unsigned long lastCommandsMs = 0, lastSettingsMs = 0, lastStatusMs = 0;
unsigned long lastPairCheckMs = 0, lastSeenMs = 0;            // COM-7
const unsigned long PAIR_CHECK_UNPAIRED_MS = 5000;            // waiting to be paired: check often
const unsigned long PAIR_CHECK_PAIRED_MS = 60000;             // paired: check if it was unpaired
const unsigned long SEEN_EVERY_MS = 30000;                    // feeders/<ID>/seenAt

// Meal results waiting to be sent (when Wi-Fi was down at that moment)
const int WAITING_MAX = 6;
String waitingMethod[WAITING_MAX];
String waitingPath[WAITING_MAX];
String waitingBody[WAITING_MAX];
int waitingCount = 0;

String ownerPath(const String &rest) {
  return "owners/" + fbUid + "/" + rest;
}

// Sends one request to the Realtime Database. Returns the HTTP code (200 = OK).
int firebaseRequest(const char *method, const String &path, const String &query,
                    const String &body, String &response) {
  WiFiClientSecure client;
  client.setInsecure();               // same as the collar
  HTTPClient http;
  http.setReuse(false);
  http.setTimeout(10000);

  String url = String(FIREBASE_DATABASE_URL);
  if (url.endsWith("/")) url.remove(url.length() - 1);
  url += "/" + path + ".json?auth=" + fbToken + query;   // never print this URL: it has the token

  if (!http.begin(client, url)) return -1;
  int code;
  if (strcmp(method, "GET") == 0) {
    code = http.GET();
  } else {
    http.addHeader("Content-Type", "application/json");
    code = http.sendRequest(method, body);
  }
  response = code > 0 ? http.getString() : "";
  http.end();
  client.stop();

  if (code != 200) Serial.printf("Firebase %s %s failed. HTTP code: %d\n", method, path.c_str(), code);
  if (code == 401) fbToken = "";      // sign in again next time
  return code;
}

int firebaseWrite(const char *method, const String &path, const String &body) {
  String ignored;
  return firebaseRequest(method, path, "", body, ignored);
}

// COM-7: the feeder's ID from its chip, like PF-3C71F2 (same idea as the collar's PC-XXXXXX)
String makeFeederId() {
  uint64_t mac = ESP.getEfuseMac();
  char id[12];
  snprintf(id, sizeof(id), "PF-%02X%02X%02X", (unsigned)((mac >> 24) & 0xFF),
           (unsigned)((mac >> 32) & 0xFF), (unsigned)((mac >> 40) & 0xFF));
  return String(id);
}

// Signs in with the owner's email and password (the same account as the app)
bool firebaseLogin() {
  lastLoginTry = millis();
  WiFiClientSecure client;
  client.setInsecure();
  HTTPClient http;
  http.setReuse(false);
  http.setTimeout(15000);

  String url = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=";
  url += FIREBASE_API_KEY;
  if (!http.begin(client, url)) return false;
  http.addHeader("Content-Type", "application/json");

  JsonDocument login;
  login["email"] = FIREBASE_EMAIL;
  login["password"] = FIREBASE_PASSWORD;
  login["returnSecureToken"] = true;
  String body;
  serializeJson(login, body);

  int code = http.POST(body);
  String response = http.getString();
  http.end();
  client.stop();

  JsonDocument result;
  if (code != 200 || deserializeJson(result, response)) {
    Serial.printf("Firebase sign-in failed. HTTP code: %d\n", code);
    if (code < 0)
      Serial.printf("  Could not open a secure connection. Free memory: %u bytes (biggest block %u)\n",
                    ESP.getFreeHeap(), ESP.getMaxAllocHeap());
    else if (code == 400)
      Serial.println("  Check FIREBASE_EMAIL, FIREBASE_PASSWORD and FIREBASE_API_KEY in secrets.h");
    else if (code == 403)
      Serial.println("  The API key is not allowed here: use the Web API key from the Firebase console");
    if (code > 0) Serial.println("  " + response.substring(0, 200));
    fbToken = "";
    return false;
  }
  fbToken = result["idToken"].as<String>();
  deviceUid = result["localId"].as<String>();
   lastLoginMs = millis();
  everOnline = true;
  Serial.println("Signed in to Firebase!");
  return fbToken.length() > 0 && deviceUid.length() > 0;
  
}

// FD-1.7: sets the feeder's clock from the internet time
void syncTimeFromInternet() {
  lastTimeTry = millis();
  struct tm now;
  if (!getLocalTime(&now, 2000)) return;
  secondsAtSync = now.tm_hour * 3600L + now.tm_min * 60L + now.tm_sec;
  millisAtSync = millis();
  if (!clockSet) lastSecondsOfDay = secondsAtSync;
  clockSet = true;
  timeFromInternet = true;
  lastTimeSync = millis();
  Serial.println("Time from the internet: " + twoDigits(now.tm_hour) + ":" + twoDigits(now.tm_min));
}

// Now in ms since 1970 (what the app uses), or 0 if the feeder does not know the date
long long epochMsNow() {
  if (!timeFromInternet) return 0;
  return (long long)time(nullptr) * 1000LL;
}

// Sends a meal result now, or keeps it until Wi-Fi is back
void sendOrKeep(const char *method, const String &path, const String &body) {
  if (WiFi.status() == WL_CONNECTED && fbToken.length() > 0
      && firebaseWrite(method, path, body) == 200) return;
  if (waitingCount < WAITING_MAX) {
    waitingMethod[waitingCount] = method;
    waitingPath[waitingCount] = path;
    waitingBody[waitingCount] = body;
    waitingCount++;
  }
}

void sendWaiting() {
  while (waitingCount > 0) {
    if (firebaseWrite(waitingMethod[0].c_str(), waitingPath[0], waitingBody[0]) != 200) return;
    for (int i = 1; i < waitingCount; i++) {
      waitingMethod[i - 1] = waitingMethod[i];
      waitingPath[i - 1] = waitingPath[i];
      waitingBody[i - 1] = waitingBody[i];
    }
    waitingCount--;
  }
}

// {"status":"fed","result":"OK FED 2","updatedAt":<server time>}
String mealResultJson(const String &result) {
  JsonDocument meal;
  meal["status"] = result.startsWith("OK") ? "fed" : "failed";
  meal["result"] = result;
  meal["grams"] = (int)(lastDispensedGrams + 0.5);   // FD-6.1
  meal["updatedAt"][".sv"] = "timestamp";
  String json;
  serializeJson(meal, json);
  return json;
}
void markCommand(const String &key, const char *status, const String &result) {
  JsonDocument done;
  done["status"] = status;
  done["result"] = result;
  done["doneAt"][".sv"] = "timestamp";
  String json;
  serializeJson(done, json);
  firebaseWrite("PATCH", ownerPath("feeder/commands/" + key), json);
}

// Reads the meals from feeder/schedule or a SET_SCHEDULE command, sorted by time.
// Returns how many (0 = no meals or schedule turned off), or -1 if something is wrong.
int mealsFromJson(JsonObject schedule, Meal out[]) {
  if (!(schedule["enabled"] | true)) return 0;
  JsonVariant list = schedule["meals"];
  if (list.isNull()) {
    // Older app: one meal, or nothing at all
    if (schedule["hour"].isNull()) return 0;
    out[0] = {schedule["hour"] | -1, schedule["minute"] | -1, schedule["targetGrams"] | 0};
    return mealIsValid(out[0]) ? 1 : -1;
  }
  // Firebase sends a list as an array, or as an object {"0": {...}, "1": {...}}: read both
  char text[160] = "";
  int count = 0;
  auto addMeal = [&](JsonVariant meal) {
    int used = strlen(text);
    snprintf(text + used, sizeof(text) - used, "%s%d:%d,%d", count == 0 ? "" : ";",
             meal["hour"] | -1, meal["minute"] | -1, meal["targetGrams"] | 0);
    count++;
  };
  if (list.is<JsonArray>()) {
    for (JsonVariant meal : list.as<JsonArray>()) if (!meal.isNull()) addMeal(meal);
  } else if (list.is<JsonObject>()) {
    for (JsonPair pair : list.as<JsonObject>()) addMeal(pair.value());
  }
  if (count > MAX_MEALS) return -1;
  return parseMeals(text, out);     // checks each meal and sorts them
}

// Handles one new command from the app
void runCommand(const String &key, JsonObject command) {
  String type = command["type"] | "";
  String feedingId = command["feedingId"] | "";
  long long createdAt = command["createdAt"] | 0LL;
  long long now = epochMsNow();

  // Too old: the feeder was off when it was sent. Do not feed hours later.
  if (now > 0 && createdAt > 0 && now - createdAt > COMMAND_TOO_OLD_MS) {
    markCommand(key, "expired", "Too old: the feeder was offline");
    if (type == "FEED_NOW" && feedingId.length() > 0)
      firebaseWrite("PATCH", ownerPath("feeder/feedings/" + feedingId),
                    mealResultJson("ERR OFFLINE"));
    return;
  }

  if (type == "FEED_NOW") {
    int grams = command["targetGrams"] | 0;       // ABF-4
    if (!gramsAreValid(grams)) {
      markCommand(key, "failed", "ERR BAD FEED");
      if (feedingId.length() > 0)
        sendOrKeep("PATCH", ownerPath("feeder/feedings/" + feedingId), mealResultJson("ERR BAD FEED"));
      return;
    }
    String result = tryToFeed(grams, true);       // same rules as Bluetooth
    reply("FIREBASE " + result);
    markCommand(key, result.startsWith("OK") ? "done" : "failed", result);
    if (feedingId.length() > 0)
      sendOrKeep("PATCH", ownerPath("feeder/feedings/" + feedingId), mealResultJson(result));
    lastStatusMs = 0;                               // send the new status right away
  } else if (type == "SET_SCHEDULE") {
    Meal newMeals[MAX_MEALS];
    int count = mealsFromJson(command, newMeals);
    if (count < 0) {
      markCommand(key, "failed", "ERR BAD SCHEDULE");
      return;
    }
    saveMeals(newMeals, count);
    String result = "OK MEALS " + String(mealCount);
    reply("FIREBASE " + result);
    markCommand(key, "done", result);
  } else {
    markCommand(key, "failed", "ERR UNKNOWN " + type);
  }
}

// Reads the 10 newest commands and runs the new ones, oldest first
void checkCommands() {
  lastCommandsMs = millis();
  String response;
  if (firebaseRequest("GET", ownerPath("feeder/commands"), "&orderBy=%22%24key%22&limitToLast=10",
                      "", response) != 200) return;
  JsonDocument doc;
  if (deserializeJson(doc, response) || !doc.is<JsonObject>()) return;   // "null" = no commands
  JsonObject all = doc.as<JsonObject>();

  // Firebase does not send them in order: sort the keys (they are in time order)
  String keys[10];
  int count = 0;
  for (JsonPair pair : all) {
    if (count < 10) keys[count++] = pair.key().c_str();
  }
  for (int i = 0; i < count; i++)
    for (int j = i + 1; j < count; j++)
      if (keys[j] < keys[i]) { String t = keys[i]; keys[i] = keys[j]; keys[j] = t; }

  for (int i = 0; i < count; i++) {
    if (keys[i] <= lastCommandKey) continue;             // already handled
    JsonObject command = all[keys[i]];
    String status = command["status"] | "";
    // Saved BEFORE running it: even if the feeder restarts now, it never feeds twice
    lastCommandKey = keys[i];
    storage.putString("lastCmd", lastCommandKey);
    if (status == "pending") runCommand(keys[i], command);
  }
}

// The meal limit from the app's Settings, and the schedule (in case a command was missed)
void checkSettings() {
  if (fbUid.length() == 0) return;   // COM-7: not paired yet, no owner to read from
  lastSettingsMs = millis();
  String response;
  if (firebaseRequest("GET", ownerPath("settings/mealLimit"), "", "", response) == 200) {
    int limit = response.toInt();
    // UI-8.3: a lower limit chosen after today's meals passed it starts at midnight (feeder/nextLimit)
    int nextLimit = 0;
    long long nextFrom = 0;
    String nextResponse;
    if (firebaseRequest("GET", ownerPath("feeder/nextLimit"), "", "", nextResponse) == 200) {
      JsonDocument next;
      if (!deserializeJson(next, nextResponse) && next.is<JsonObject>()) {
        nextLimit = next["limit"] | 0;
        nextFrom = next["from"] | 0LL;
      }
    }
    limit = limitToUse(limit, nextLimit, nextFrom, epochMsNow());
    if (limit >= 1 && limit <= MAX_FEEDS_PER_DAY) saveLimit(limit);
  }
  if (firebaseRequest("GET", ownerPath("feeder/schedule"), "", "", response) == 200) {
    JsonDocument schedule;
    if (!deserializeJson(schedule, response) && schedule.is<JsonObject>()) {
      Meal newMeals[MAX_MEALS];
      int count = mealsFromJson(schedule.as<JsonObject>(), newMeals);
      if (count >= 0) saveMeals(newMeals, count);
    }
  }
}

// COM-7: tells the app this feeder is on (feeders/<ID>/device and seenAt)
void sendSeen() {
  lastSeenMs = millis();
  JsonDocument seen;
  seen["device"] = deviceUid;
  seen["seenAt"][".sv"] = "timestamp";
  String json;
  serializeJson(seen, json);
  firebaseWrite("PATCH", "feeders/" + feederId, json);
}

// COM-7: reads who the feeder is paired with (feeders/<ID>/owner)
void checkPairing() {
  lastPairCheckMs = millis();
  String response;
  if (firebaseRequest("GET", "feeders/" + feederId + "/owner", "", "", response) != 200) return;
  JsonDocument doc;
  String owner = "";
  if (!deserializeJson(doc, response) && doc.is<const char *>()) owner = doc.as<String>();
  if (owner == fbUid) return;                        // nothing changed
  fbUid = owner;
  if (fbUid.length() > 0) {
    Serial.println("Paired with the app! Using this owner's schedule and Feed Now.");
    startFreshForNewOwner();
    lastSettingsMs = 0;                              // read the schedule and meal limit now
    lastStatusMs = 0;
  } else {
    Serial.println("Unpaired in the app. Pair it again on the Feeder page (ID " + feederId + ").");
  }
}
// A different account paired the feeder: today's meal count belonged to the old account,
// so the new owner starts at 0 (or the feeder said "limit reached" on a brand new account).
// The last owner is kept in flash, so a restart with the same owner keeps the count.
void startFreshForNewOwner() {
  if (storage.getString("owner", "") == fbUid) return;   // same owner as before
  storage.putString("owner", fbUid);
  feedsToday = 0;
  mealsDoneToday = 0;
  doneTodayLoaded = true;      // don't load the old owner's count from flash afterwards
  saveFeedsToday();
  saveDoneToday();
  Serial.println("New owner: today's meal count starts at 0.");
}

void sendStatus() {
  lastStatusMs = millis();
  JsonDocument status;
  status["connected"] = true;
  status["lastSeen"][".sv"] = "timestamp";
  status["feedsToday"] = feedsToday;
  status["mealLimit"] = dailyLimit;
  if (foodLevel >= 0) status["foodPercent"] = foodLevel;
  status["bowlGrams"] = (int)(currentBowlGrams + 0.5);  // FD-3
  if (mealCount > 0) status["schedule"] = mealsText();
  status["mealCount"] = mealCount;
  status["timeFromInternet"] = timeFromInternet;
  String json;
  serializeJson(status, json);
  firebaseWrite("PATCH", ownerPath("feeder/status"), json);
}


// feeder/status: what the app shows (online, food left, meals today)

#endif

// ---------- Called from feeder_bluetooth.ino ----------

void firebaseSetup() {
#if USE_WIFI
  feederId = makeFeederId();
  Serial.println("Feeder ID: " + feederId + "  (pair it on the Feeder page of the app)");
  lastCommandKey = storage.getString("lastCmd", "");
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  configTzTime(FEEDER_TIME_ZONE, "pool.ntp.org", "time.google.com");
  Serial.println("Connecting to Wi-Fi...");
  lastWifiTry = millis();
#endif
}

// Wi-Fi does not work: turn it off and start Bluetooth (needs the memory Wi-Fi was using)
void switchToBluetooth(const char *why) {
#if USE_WIFI
  backupMode = true;
  WiFi.disconnect(true);
  WiFi.mode(WIFI_OFF);
  Serial.println(String("Wi-Fi off (") + why + "). Using Bluetooth. Restart the feeder to try Wi-Fi again.");
#endif
  startBluetooth();
}

void firebaseLoop() {
#if USE_WIFI
  if (backupMode) return;                            // Bluetooth is on, Wi-Fi is off

  // Not online yet 45 s after starting, or Wi-Fi lost for 2 minutes: Bluetooth backup
  bool connected = WiFi.status() == WL_CONNECTED;
  if (!everOnline && millis() >= FIRST_ONLINE_MS) {
    switchToBluetooth("could not get online in 45 s");
    return;
  }
  if (everOnline) {
    if (connected) wifiLostSince = 0;
    else if (wifiLostSince == 0) wifiLostSince = millis();
    else if (millis() - wifiLostSince >= WIFI_LOST_MS) {
      switchToBluetooth("Wi-Fi lost");
      return;
    }
  }

  if (!connected) {
    if (millis() - lastWifiTry >= WIFI_RETRY_MS) {   // try again every 30 s
      lastWifiTry = millis();
      WiFi.disconnect();
      WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
    }
    return;
  }

  // FD-1.7: the time, every 10 s until it works, then every hour
  if ((!timeFromInternet && millis() - lastTimeTry >= TIME_RETRY_MS)
      || (timeFromInternet && millis() - lastTimeSync >= TIME_EVERY_MS)) {
    syncTimeFromInternet();
  }

  if (fbToken.length() == 0 || millis() - lastLoginMs >= LOGIN_EVERY_MS) {
    if (lastLoginTry != 0 && millis() - lastLoginTry < LOGIN_RETRY_MS) return;
    if (!firebaseLogin()) return;
     sendSeen();  
    checkPairing();                              // right after signing in
  }
// COM-7: let the app find the feeder, and follow pairing / unpairing
  if (millis() - lastSeenMs >= SEEN_EVERY_MS) sendSeen();
  if (millis() - lastPairCheckMs >= (fbUid.length() > 0 ? PAIR_CHECK_PAIRED_MS : PAIR_CHECK_UNPAIRED_MS))
    checkPairing();
  if (fbUid.length() == 0) {                         // not paired: nothing to read or write yet
    static unsigned long lastReminder = 0;
    if (millis() - lastReminder >= 30000) {
      lastReminder = millis();
      Serial.println("Not paired yet. In the app: Feeder page > Pair feeder > " + feederId);
    }
    return;
  }
  sendWaiting();
  // Commands only once the date is known: without it, old commands could not be told apart
  // from new ones, and a Feed Now from yesterday could be given now.
  if (timeFromInternet && millis() - lastCommandsMs >= COMMANDS_EVERY_MS) checkCommands();
  if (millis() - lastSettingsMs >= SETTINGS_EVERY_MS) checkSettings();
  if (millis() - lastStatusMs >= STATUS_EVERY_MS) sendStatus();
#endif
}

// The scheduled meal was given (or not): save it in feeder/feedings
void reportScheduledMeal(String result, int targetGrams) {
#if USE_WIFI
  if (fbUid.length() == 0) return;                  // not paired: no owner to save it for
  JsonDocument meal;
  long long now = epochMsNow();
  if (now > 0) meal["time"] = now;
  else meal["time"][".sv"] = "timestamp";
  meal["targetGrams"] = targetGrams;             // ABF-4
  meal["source"] = "scheduled";
  meal["status"] = result.startsWith("OK") ? "fed" : "failed";
  meal["result"] = result;
  meal["grams"] = (int)(lastDispensedGrams + 0.5);
  meal["updatedAt"][".sv"] = "timestamp";        // SIM-2: a late upload still gets its alert
  String json;
  serializeJson(meal, json);
  sendOrKeep("POST", ownerPath("feeder/feedings"), json);
  lastStatusMs = 0;
#endif
}

// Today's date as a number (changes every day), or -1 while the date is not known.
// Only Wi-Fi gives the date: Bluetooth (TIME,HH:MM:SS) only gives the time of day.
int todayNumber() {
#if USE_WIFI
  if (timeFromInternet) {
    struct tm now;
    if (getLocalTime(&now, 0)) return (now.tm_year + 1900) * 1000 + now.tm_yday;
  }
#endif
  return -1;
}