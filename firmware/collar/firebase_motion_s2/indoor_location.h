// COL-9.5: Indoor location from nearby Wi-Fi (Unwired Labs LocationAPI)
//
// Inside buildings the GPS has no sky, so the collar scans the Wi-Fi access
// points around it (it does not join them, it only reads their IDs) and asks
// LocationAPI where those access points are. The answer is sent to Firebase
// under collars/<collar ID>/latest/indoor.
//
// Only runs when the GPS has no fresh fix, every INDOOR_INTERVAL_MS, to stay
// inside the free plan's daily limit.
//
// Needs in secrets.h:
//   #define UNWIRED_TOKEN "pk.xxxxx"
//   #define UNWIRED_URL   "https://us1.unwiredlabs.com/v2/process"

#pragma once

#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <ArduinoJson.h>

const uint32_t INDOOR_INTERVAL_MS = 60000;   // ask at most once a minute
const int INDOOR_MAX_APS = 15;               // strongest access points sent

struct IndoorReading {
  bool valid = false;
  double latitude = 0;
  double longitude = 0;
  int accuracyMeters = -1;
  int accessPoints = 0;
  uint32_t atMs = 0;
};

IndoorReading latestIndoor;
uint32_t lastIndoorTryMs = 0;
bool indoorTriedOnce = false;

// Phones and hotspots use "locally administered" (random) MAC addresses.
// They move around with people, so they are useless for finding a building.
bool isFixedAccessPoint(const uint8_t *bssid) {
  return (bssid[0] & 0x02) == 0;
}

// Scans Wi-Fi and asks LocationAPI. Returns true and fills latestIndoor on success.
bool locateIndoors() {
  int found = WiFi.scanNetworks(false, true);   // blocking, hidden networks too

  if (found <= 0) {
    Serial.println("Indoor: no Wi-Fi access points found");
    WiFi.scanDelete();
    return false;
  }

  JsonDocument request;
  request["token"] = UNWIRED_TOKEN;

  JsonArray wifi = request["wifi"].to<JsonArray>();

  // scanNetworks sorts by signal, strongest first
  int used = 0;

  for (int i = 0; i < found && used < INDOOR_MAX_APS; i++) {
    const uint8_t *bssid = WiFi.BSSID(i);

    if (bssid == nullptr || !isFixedAccessPoint(bssid)) {
      continue;
    }

    if (WiFi.SSID(i) == WIFI_SSID) {   // skip our own hotspot
      continue;
    }

    JsonObject ap = wifi.add<JsonObject>();
    ap["bssid"] = WiFi.BSSIDstr(i);
    ap["signal"] = WiFi.RSSI(i);
    ap["channel"] = WiFi.channel(i);

    used++;
  }

  WiFi.scanDelete();

  if (used < 2) {
    Serial.printf("Indoor: only %d usable access points, need 2\n", used);
    return false;
  }

  String body;
  serializeJson(request, body);

  WiFiClientSecure client;
#if ESP_ARDUINO_VERSION_MAJOR >= 4
  client.useBuiltinCACertBundle();
#else
  client.setInsecure();
#endif

  HTTPClient http;
  http.setReuse(false);
  http.setTimeout(10000);

  if (!http.begin(client, UNWIRED_URL)) {
    return false;
  }

  http.addHeader("Content-Type", "application/json");

  int code = http.POST(body);
  String answer = (code > 0) ? http.getString() : "";

  http.end();
  client.stop();

  if (code != 200) {
    Serial.printf("Indoor: LocationAPI HTTP code %d\n", code);
    return false;
  }

  JsonDocument response;

  if (deserializeJson(response, answer)) {
    Serial.println("Indoor: could not read the answer");
    return false;
  }

  if (String((const char *)(response["status"] | "")) != "ok") {
    Serial.printf(
      "Indoor: LocationAPI error: %s\n",
      (const char *)(response["message"] | "unknown")
    );
    return false;
  }

  latestIndoor.valid = true;
  latestIndoor.latitude = response["lat"] | 0.0;
  latestIndoor.longitude = response["lon"] | 0.0;
  latestIndoor.accuracyMeters = response["accuracy"] | -1;
  latestIndoor.accessPoints = used;
  latestIndoor.atMs = millis();

  Serial.printf(
    "Indoor: %.6f, %.6f (about %d m, %d access points, balance %d)\n",
    latestIndoor.latitude,
    latestIndoor.longitude,
    latestIndoor.accuracyMeters,
    used,
    (int)(response["balance"] | -1)
  );

  return true;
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
