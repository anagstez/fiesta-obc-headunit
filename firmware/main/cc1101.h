#pragma once

/* CC1101 433.92 MHz TPMS receiver: aftermarket tyre pressure/temperature sensors only.
 * Receive only, never transmits. Other 433 MHz devices (keys, fobs, remotes) are out of scope and not analysed.
 * Software SPI (both SPI hosts are taken by the LCD and the MCP2515). 3.3 V module only. */
#define CC_PIN_SCK   39
#define CC_PIN_MOSI  40      /* module SI */
#define CC_PIN_MISO  41      /* module SO / GDO1 */
#define CC_PIN_CS    42      /* module CSN */
#define CC_PIN_GDO0  21      /* raw demodulated data */

/* 'R': start/stop. The chip is probed on every start; without a module it only logs an error.
 * gpio_install_isr_service() must have been called before. */
void cc1101_tpms_toggle(void);
/* 'Q': noise filter on/off (on: only bursts with a run of >=12 equal high+low periods are printed) */
void cc1101_tpms_filter(void);
/* 'M': switch 2-FSK <-> OOK demodulator */
void cc1101_tpms_mode(void);
/* 'Y': next 2-FSK demodulator preset (deviation + channel bandwidth), applied at once while receiving */
void cc1101_tpms_profile(void);
