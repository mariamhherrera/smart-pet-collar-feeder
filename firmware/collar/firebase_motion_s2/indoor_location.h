// COL-9.5: Indoor location from nearby Wi-Fi
//
// Inside buildings the GPS has no sky, so the collar scans the Wi-Fi access
// points around it (it does not join them, it only reads their IDs) and asks
// a location service where those access points are. The answer is sent to
// Firebase under collars/<collar ID>/latest/indoor.
//
// The collar asks, in this order, and stops at the first answer:
// 1. Google Geolocation API (only if GOOGLE_GEO_KEY is in secrets.h)
// 2. BeaconDB (free, no account)
//
// Only runs when the GPS has no fresh fix, every INDOOR_INTERVAL_MS, to stay
// inside the free limits. If Google refuses for good (bad key, billing off),
// the collar stops asking it until it restarts.

#pragma once

#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <ArduinoJson.h>

// Ask every 3 minutes to stay well inside Google's free monthly requests.
const uint32_t INDOOR_INTERVAL_MS = 180000;
const int INDOOR_MAX_APS = 15;               // strongest access points sent

const char *BEACONDB_URL = "https://api.beacondb.net/v1/geolocate";
const char *GOOGLE_GEO_URL = "https://www.googleapis.com/geolocation/v1/geolocate?key=";

struct IndoorReading {
  bool valid = false;
  double latitude = 0;
  double longitude = 0;
  int accuracyMeters = -1;
  int accessPoints = 0;
  uint32_t atMs = 0;
};

struct AccessPoint {
  String bssid;
  int signal;
  int channel;
};

IndoorReading latestIndoor;
uint32_t lastIndoorTryMs = 0;
bool googleOff = false;    // Google refused for good (key, billing, API not enabled): stop asking until restart
bool indoorTriedOnce = false;

// Phones and hotspots use "locally administered" (random) MAC addresses.
// They move around with people, so they are useless for finding a building.
bool isFixedAccessPoint(const uint8_t *bssid) {
  return (bssid[0] & 0x02) == 0;
}

// ---------- HTTPS POST helper ----------

int postJson(const char *url, const String &body, String &answer) {
  WiFiClientSecure client;
#if ESP_ARDUINO_VERSION_MAJOR >= 4
  client.useBuiltinCACertBundle();
#else
  client.setInsecure();
#endif

  HTTPClient http;
  http.setReuse(false);
  http.setTimeout(10000);

  if (!http.begin(client, url)) {
    return -1;
  }

  http.addHeader("Content-Type", "application/json");
  http.setUserAgent("smart-pet-collar/1.0 (Concordia COEN 390 student project)");

  int code = http.POST(body);
  answer = (code > 0) ? http.getString() : "";

  http.end();
  client.stop();

  return code;
}

void saveIndoor(double lat, double lon, int accuracy, int used, const char *service) {
  latestIndoor.valid = true;
  latestIndoor.latitude = lat;
  latestIndoor.longitude = lon;
  latestIndoor.accuracyMeters = accuracy;
  latestIndoor.accessPoints = used;
  latestIndoor.atMs = millis();

  Serial.printf(
    "Indoor (%s): %.6f, %.6f (about %d m, %d access points)\n",
    service, lat, lon, accuracy, used
  );
}

// ---------- Google (and BeaconDB) request body ----------
// Both use the same format: wifiAccessPoints with macAddress and signalStrength.

String wifiAccessPointsBody(const AccessPoint *aps, int used) {
  JsonDocument request;
  request["considerIp"] = false;

  JsonArray wifi = request["wifiAccessPoints"].to<JsonArray>();

  for (int i = 0; i < used; i++) {
    JsonObject ap = wifi.add<JsonObject>();
    ap["macAddress"] = aps[i].bssid;
    ap["signalStrength"] = aps[i].signal;
    ap["channel"] = aps[i].channel;
  }

  String body;
  serializeJson(request, body);
  return body;
}

// Reads {"location": {"lat", "lng"}, "accuracy"}. Returns false if it is not there.
bool readLocationAnswer(const String &answer, int used, const char *service) {
  JsonDocument response;

  if (deserializeJson(response, answer) || response["location"].isNull()) {
    Serial.printf("Indoor: could not read the %s answer\n", service);
    return false;
  }

  saveIndoor(
    response["location"]["lat"] | 0.0,
    response["location"]["lng"] | 0.0,
    (int)(response["accuracy"] | -1.0),
    used,
    service
  );

  return true;
}

// ---------- 1. Google Geolocation API ----------

#ifdef GOOGLE_GEO_KEY
bool askGoogle(const AccessPoint *aps, int used) {
  String url = String(GOOGLE_GEO_URL) + GOOGLE_GEO_KEY;
  String answer;

  int code = postJson(url.c_str(), wifiAccessPointsBody(aps, used), answer);

  if (code == 200) {
    return readLocationAnswer(answer, used, "Google");
  }

  if (code == 404) {
    Serial.println("Indoor: Google does not know these access points");
    return false;
  }

  Serial.printf("Indoor: Google HTTP code %d\n", code);

  if (code > 0) {
    Serial.println(answer);
  }

  // 400 bad key, 403 billing off / API not enabled / over quota: will not fix itself
  if (code == 400 || code == 403) {
    googleOff = true;
    Serial.println("Indoor: not asking Google again until restart");
  }

  return false;
}
#endif

// ---------- 2. BeaconDB (backup) ----------

bool askBeaconDb(const AccessPoint *aps, int used) {
  String answer;

  int code = postJson(BEACONDB_URL, wifiAccessPointsBody(aps, used), answer);

  if (code == 200) {
    return readLocationAnswer(answer, used, "BeaconDB");
  }

  if (code == 404) {
    Serial.println("Indoor: BeaconDB does not know these access points");
  } else {
    Serial.printf("Indoor: BeaconDB HTTP code %d\n", code);
  }

  return false;
}

// ---------- Scan and ask ----------

bool locateIndoors() {
  int found = WiFi.scanNetworks(false, true);   // blocking, hidden networks too

  if (found <= 0) {
    Serial.println("Indoor: no Wi-Fi access points found");
    WiFi.scanDelete();
    return false;
  }

  AccessPoint aps[INDOOR_MAX_APS];
  int used = 0;

  // scanNetworks sorts by signal, strongest first
  for (int i = 0; i < found && used < INDOOR_MAX_APS; i++) {
    const uint8_t *bssid = WiFi.BSSID(i);

    if (bssid == nullptr || !isFixedAccessPoint(bssid)) {
      continue;
    }

    if (WiFi.SSID(i) == WIFI_SSID) {   // skip our own hotspot
      continue;
    }

    aps[used].bssid = WiFi.BSSIDstr(i);
    aps[used].signal = WiFi.RSSI(i);
    aps[used].channel = WiFi.channel(i);
    used++;
  }

  WiFi.scanDelete();

  if (used < 2) {
    Serial.printf("Indoor: only %d usable access points, need 2\n", used);
    return false;
  }

#ifdef GOOGLE_GEO_KEY
  if (!googleOff && askGoogle(aps, used)) {
    return true;
  }
#endif


  return askBeaconDb(aps, used);
}

// Called from loop() when Wi-Fi and Firebase are ready.
void checkIndoorLocation(bool gpsFixFresh) {
  if (gpsFixFresh) {
    return;   // outside with GPS, no need to spend a request
  }

  uint32_t now = millis();

  if (indoorTriedOnce && now - lastIndoorTryMs < INDOOR_INTERVAL_MS) {
    return;
  }

  indoorTriedOnce = true;
  lastIndoorTryMs = now;

  locateIndoors();
}