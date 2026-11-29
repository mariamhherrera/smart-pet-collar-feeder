/*
  COL-12.3 Find my pet: light and beep

  When the owner taps "Find my pet" in the app, the collar:
    - 0 to 3 s:   flashes the LED only (so the sound does not scare the pet)
    - 3 to 30 s:  keeps flashing and beeps softly once every second
    - 30 s:       stops by itself (or earlier when the owner taps Stop)

  Plain C++ (no Arduino code), so it can also be tested on a computer.
*/

#pragma once

#include <stdint.h>

const uint32_t FIND_LENGTH_MS = 30000;     // stops by itself after 30 s
const uint32_t FIND_LED_ONLY_MS = 3000;    // light only for the first 3 s
const uint32_t FIND_BLINK_MS = 250;        // LED on 250 ms, off 250 ms
const uint32_t FIND_BEEP_EVERY_MS = 1000;  // one beep every second
const uint32_t FIND_BEEP_MS = 150;         // short beep = soft
const int FIND_BEEP_HZ = 2500;             // beep pitch
const uint32_t FIND_MAX_AGE_S = 60;        // ignore a command older than 1 min

// Is the LED on, this many ms after Find my pet started?
bool findLedOn(uint32_t elapsedMs) {
  if (elapsedMs >= FIND_LENGTH_MS) return false;
  return (elapsedMs / FIND_BLINK_MS) % 2 == 0;
}

// Is the buzzer beeping, this many ms after Find my pet started?
bool findBeepOn(uint32_t elapsedMs) {
  if (elapsedMs < FIND_LED_ONLY_MS || elapsedMs >= FIND_LENGTH_MS) return false;
  return (elapsedMs - FIND_LED_ONLY_MS) % FIND_BEEP_EVERY_MS < FIND_BEEP_MS;
}

// Should the collar start for this command?
//   on:        what the app wrote (true = Find my pet, false = Stop)
//   at:        when the app wrote it (seconds since 1970)
//   handledAt: the last command the collar already started for
//   now:       collar clock (seconds since 1970)
bool findShouldStart(bool on, uint32_t at, uint32_t handledAt, uint32_t now) {
  if (!on || at == 0 || at == handledAt) return false;   // Stop, empty, or already done
  if (now > at && now - at > FIND_MAX_AGE_S) return false; // old command (collar was off)
  return true;
}
