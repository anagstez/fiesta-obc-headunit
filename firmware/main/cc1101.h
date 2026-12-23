#pragma once

/* CC1101 433.92 MHz TPMS receiver: aftermarket tyre pressure/temperature sensors only.
 * Receive only, never transmits. Other 433 MHz devices (keys, fobs, remotes) are out of scope and not analysed.
 * Software SPI (both SPI hosts are taken by the LCD and the MCP2515). 3.3 V module only. */
#define CC_PIN_SCK   39
#define CC_PIN_MOSI  40      /* module SI */
#define CC_PIN_MISO  41      /* module SO / GDO1 */
#define CC_PIN_CS    42      /* module CSN */
#define CC_PIN_GDO0  21      /* raw demodulated data */

#include <stdbool.h>
#include <stdint.h>

/* Known sensors, in TPMS_FL..TPMS_RR order (IDs found on the car 2026-12-22, see CLAUDE.md) */
enum { TPMS_FL, TPMS_FR, TPMS_RL, TPMS_RR, TPMS_WHEELS };
#define TPMS_IDS { 0x054b6f, 0x054de2, 0x1249b1, 0x93693b }

typedef struct {
    bool seen;          /* there is a reading: received since boot or restored from NVS */
    bool restored;      /* the reading is from before the last restart, its age is unknown */
    bool off;           /* the sensor reports no pressure (off the valve / flat) */
    int kpa;            /* gauge pressure, kPa (6.25 kPa steps) */
    int temp;           /* degC */
    int64_t ms;         /* esp_timer ms of the last frame */
} tpms_wheel_t;

/* Starts the receiver (decoding for the screen), raw burst output off. Called once at boot after
 * gpio_install_isr_service(); without a module it only logs an error. */
void cc1101_tpms_start(void);
/* true while the receiver runs */
bool cc1101_tpms_running(void);
/* last reading of wheel w (TPMS_FL..TPMS_RR) */
tpms_wheel_t cc1101_tpms_wheel(int w);
/* The sensors transmit only when the pressure changes, so the last readings are kept in NVS (obc/tpms).
 * restore: once at boot after nvs_flash_init(); save_step: from the main loop, writes only when something changed. */
void cc1101_tpms_restore(void);
void cc1101_tpms_save_step(void);
/* 'R': raw burst output on/off ("RF ..." lines for tools/rf_rec.py); starts the receiver if it is not running.
 * Decoded readings are logged ("TPMS FR 054de2 2.30 bar 24 C") whenever they change, raw output or not. */
void cc1101_tpms_toggle(void);
/* 'Q': noise filter on/off (on: only bursts with a run of >=12 equal high+low periods are printed) */
void cc1101_tpms_filter(void);
/* 'M': switch 2-FSK <-> OOK demodulator */
void cc1101_tpms_mode(void);
/* 'Y': next 2-FSK demodulator preset (deviation + channel bandwidth), applied at once while receiving */
void cc1101_tpms_profile(void);
