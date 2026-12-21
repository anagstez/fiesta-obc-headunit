#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/gpio.h"
#include "esp_attr.h"
#include "esp_log.h"
#include "esp_rom_sys.h"
#include "esp_timer.h"
#include "cc1101.h"

#define RING_N     2048      /* edge ring, power of two */
#define BURST_MAX  1024      /* longest burst printed, edges */
#define BURST_MIN  40        /* shorter ones are noise */
#define PRE_EDGES  48        /* kept from before RSSI crossed the threshold (preamble) */
#define RSSI_OVER  12        /* dB above the noise floor that starts a burst */

static const char *TAG = "cc1101";

static volatile uint16_t ring[RING_N];      /* bit 15 = level that just ended, bits 0..14 = its length, us */
static volatile uint32_t head;
static int64_t last_edge;
static volatile bool run, fsk = false, retune;   /* OOK by default: the sensor is ASK (see CLAUDE.md) */
static bool task_up;
static volatile bool filt = true;           /* print only bursts with a regular run of edges */

/* 2-FSK demodulator presets, 'Y' cycles them (tuning to the sensor: deviation and channel bandwidth).
 * DEVIATN: f = 26 MHz / 2^17 * (8 + M) * 2^E; MDMCFG4 high nibble: BW = 26 MHz / (8 * (4 + M) * 2^E), low nibble = DRATE_E 8 */
static const struct { uint8_t deviatn, mdmcfg4; const char *name; } FSK_PROF[] = {
    { 0x47, 0x58, "dev 47.6 kHz, bw 325 kHz" },
    { 0x43, 0x88, "dev 34.9 kHz, bw 203 kHz" },
    { 0x35, 0x98, "dev 20.6 kHz, bw 162 kHz" },
    { 0x35, 0xA8, "dev 20.6 kHz, bw 135 kHz" },
    { 0x27, 0xC8, "dev 11.9 kHz, bw 102 kHz" },
};
#define FSK_PROFS (int)(sizeof(FSK_PROF) / sizeof(FSK_PROF[0]))
static volatile int prof;

#define RUN_PERIODS 12       /* a preamble/clock run: this many consecutive high+low periods of one length (+-20 %) */
#define RUN_MIN_US 25        /* shorter edges are receiver glitches */
#define RUN_MAX_US 1500

static void IRAM_ATTR on_gdo0(void *arg)
{
    const int64_t t = esp_timer_get_time();
    int64_t d = t - last_edge;
    last_edge = t;
    if (d > 0x7FFF) d = 0x7FFF;
    ring[head & (RING_N - 1)] = (uint16_t)d | (gpio_get_level(CC_PIN_GDO0) ? 0 : 0x8000);
    head++;
}

static uint8_t xfer(uint8_t v)               /* SPI mode 0, MSB first, ~500 kHz */
{
    uint8_t in = 0;
    for (int i = 0; i < 8; i++, v <<= 1) {
        gpio_set_level(CC_PIN_MOSI, v >> 7);
        esp_rom_delay_us(1);
        gpio_set_level(CC_PIN_SCK, 1);
        in = (uint8_t)(in << 1 | gpio_get_level(CC_PIN_MISO));
        esp_rom_delay_us(1);
        gpio_set_level(CC_PIN_SCK, 0);
    }
    return in;
}

static void cs_low(void)                     /* then wait for CHIP_RDYn (SO low), bounded */
{
    gpio_set_level(CC_PIN_CS, 0);
    for (int i = 0; i < 1000 && gpio_get_level(CC_PIN_MISO); i++) esp_rom_delay_us(1);
}

static void strobe(uint8_t s)  { cs_low(); xfer(s); gpio_set_level(CC_PIN_CS, 1); }
static void wr(uint8_t a, uint8_t v) { cs_low(); xfer(a); xfer(v); gpio_set_level(CC_PIN_CS, 1); }

static uint8_t status_reg(uint8_t a)
{
    cs_low();
    xfer(a | 0xC0);
    const uint8_t v = xfer(0);
    gpio_set_level(CC_PIN_CS, 1);
    return v;
}

static int rssi_dbm(void)
{
    const int v = status_reg(0x34);
    return (v >= 128 ? v - 256 : v) / 2 - 74;
}

/* 433.92 MHz, 26 MHz crystal, asynchronous serial output on GDO0, no sync word, 325 kHz bandwidth */
static void configure(bool use_fsk)
{
    static const uint8_t common[][2] = {
        { 0x02, 0x0D },                     /* IOCFG0: serial data out */
        { 0x08, 0x32 },                     /* PKTCTRL0: asynchronous serial, infinite length */
        { 0x0B, 0x06 },                     /* FSCTRL1 */
        { 0x0D, 0x10 }, { 0x0E, 0xB0 }, { 0x0F, 0x71 },   /* FREQ = 433.92 MHz */
        { 0x18, 0x18 },                     /* MCSM0: calibrate on IDLE -> RX */
        { 0x19, 0x16 }, { 0x1A, 0x6C },     /* FOCCFG, BSCFG */
        { 0x21, 0x56 },                     /* FREND1 */
        { 0x23, 0xE9 }, { 0x24, 0x2A }, { 0x25, 0x00 }, { 0x26, 0x1F },   /* FSCAL */
        { 0x2C, 0x81 }, { 0x2D, 0x35 }, { 0x2E, 0x09 },                   /* TEST2..0 */
    };
    static const uint8_t fsk_regs[][2] = {  /* 2-FSK, ~9.8 kBd (bench sensor: 102 us symbols, Manchester), deviation ~47 kHz */
        { 0x10, 0x58 }, { 0x11, 0x8B }, { 0x12, 0x00 }, { 0x15, 0x47 },
        { 0x1B, 0x43 }, { 0x1C, 0x40 }, { 0x1D, 0x91 }, { 0x22, 0x10 },
    };
    static const uint8_t ook_regs[][2] = {  /* OOK, ~9.8 kBd (bench sensor: 102 us symbols; its monitor has an ASK-only receiver) */
        { 0x10, 0x58 }, { 0x11, 0x8B }, { 0x12, 0x30 }, { 0x15, 0x15 },
        { 0x1B, 0x07 }, { 0x1C, 0x00 }, { 0x1D, 0x91 }, { 0x22, 0x11 },
    };
    strobe(0x36);                           /* SIDLE */
    for (unsigned i = 0; i < sizeof(common) / 2; i++) wr(common[i][0], common[i][1]);
    const uint8_t (*m)[2] = use_fsk ? fsk_regs : ook_regs;
    for (unsigned i = 0; i < sizeof(fsk_regs) / 2; i++) wr(m[i][0], m[i][1]);
    if (use_fsk) {
        wr(0x10, FSK_PROF[prof].mdmcfg4);
        wr(0x15, FSK_PROF[prof].deviatn);
    }
    strobe(0x34);                           /* SRX */
}

static bool probe(void)
{
    gpio_set_level(CC_PIN_CS, 1);
    esp_rom_delay_us(50);
    strobe(0x30);                           /* SRES */
    vTaskDelay(pdMS_TO_TICKS(2));
    const uint8_t part = status_reg(0x30), ver = status_reg(0x31);
    ESP_LOGI(TAG, "PARTNUM=0x%02x VERSION=0x%02x", part, ver);
    return part == 0x00 && ver != 0x00 && ver != 0xFF;
}

/* Real sensor packets start with a preamble (1010...), so a run of equal periods exists; receiver noise has random
 * edge lengths. A period = one edge + the next one (high + low): with a frequency offset the FSK demodulator makes
 * highs longer and lows shorter (sensor on the bench: +135/-70 us), so single edges differ but their sum does not. */
static bool has_run(uint32_t from, uint32_t to)
{
    uint32_t run = 0;
    int ref = 0;
    for (uint32_t i = from; i + 1 < to; i++) {
        const int a = ring[i & (RING_N - 1)] & 0x7FFF, b = ring[(i + 1) & (RING_N - 1)] & 0x7FFF;
        const bool ok = a >= RUN_MIN_US && a <= RUN_MAX_US && b >= RUN_MIN_US && b <= RUN_MAX_US;
        const int p = a + b;
        if (ok && ref && p * 5 >= ref * 4 && p * 4 <= ref * 5) {
            if (++run >= RUN_PERIODS) return true;
        } else {
            ref = ok ? p : 0;
            run = 1;
        }
    }
    return false;
}

/* Prints a burst as signed microseconds: positive = GDO0 high, negative = low */
static void print_burst(uint32_t from, uint32_t to, int peak, int fe)
{
    static uint16_t b[BURST_MAX];
    uint32_t n = to - from;
    if (n > BURST_MAX) n = BURST_MAX;
    for (uint32_t i = 0; i < n; i++) b[i] = ring[(from + i) & (RING_N - 1)];   /* copy before the slow print */
    printf("RF %lld %s rssi=%d fe=%+d n=%u:", (long long)(esp_timer_get_time() / 1000), fsk ? "FSK" : "OOK", peak,
           fe * 26000 / 16384, (unsigned)n);
    for (uint32_t i = 0; i < n; i++) printf(" %d", b[i] & 0x8000 ? b[i] & 0x7FFF : -(int)(b[i] & 0x7FFF));
    printf("\n");
}

static void tpms_task(void *arg)
{
    int floor10 = rssi_dbm() * 10;          /* noise floor, 0.1 dB, slow average (starts at the first reading) */
    bool in_burst = false;
    uint32_t from = 0;
    int peak = -200, quiet = 0, fe = 0;      /* fe: FREQEST at the RSSI peak, 26 MHz / 2^14 = 1.59 kHz steps */
    while (run) {
        if (retune) {
            retune = false;
            configure(fsk);
            in_burst = false;
            if (fsk) ESP_LOGI(TAG, "demodulator 2-FSK, profile %d: %s", prof, FSK_PROF[prof].name);
            else ESP_LOGI(TAG, "demodulator OOK");
        }
        vTaskDelay(1);
        const int r = rssi_dbm();
        const bool loud = r * 10 > floor10 + RSSI_OVER * 10;
        if (!in_burst) {
            if (loud) {
                in_burst = true;
                from = head - (head < PRE_EDGES ? head : PRE_EDGES);
                peak = r;
                fe = (int8_t)status_reg(0x32);
                quiet = 0;
            } else floor10 += (r * 10 - floor10) / 16;
            continue;
        }
        if (r > peak) { peak = r; fe = (int8_t)status_reg(0x32); }
        quiet = loud ? 0 : quiet + 1;
        const uint32_t n = head - from;
        if (quiet >= 3 || n >= BURST_MAX) {
            in_burst = false;
            if (n >= BURST_MIN && (!filt || has_run(from, head))) print_burst(from, head, peak, fe);
            if (n >= BURST_MAX) floor10 += (r * 10 - floor10) / 4;   /* a carrier that never stops becomes floor */
        }
    }
    gpio_intr_disable(CC_PIN_GDO0);
    gpio_isr_handler_remove(CC_PIN_GDO0);
    strobe(0x36);
    ESP_LOGI(TAG, "tpms rx off");
    task_up = false;
    vTaskDelete(NULL);
}

void cc1101_tpms_toggle(void)
{
    if (run) { run = false; return; }
    if (task_up) return;                    /* still stopping */

    const gpio_config_t out = { .pin_bit_mask = 1ULL << CC_PIN_SCK | 1ULL << CC_PIN_MOSI | 1ULL << CC_PIN_CS,
                                .mode = GPIO_MODE_OUTPUT };
    const gpio_config_t miso = { .pin_bit_mask = 1ULL << CC_PIN_MISO, .mode = GPIO_MODE_INPUT, .pull_up_en = 1 };
    const gpio_config_t gdo = { .pin_bit_mask = 1ULL << CC_PIN_GDO0, .mode = GPIO_MODE_INPUT, .intr_type = GPIO_INTR_ANYEDGE };
    gpio_config(&out);
    gpio_config(&miso);
    gpio_config(&gdo);
    gpio_set_level(CC_PIN_SCK, 0);

    if (!probe()) {
        gpio_intr_disable(CC_PIN_GDO0);     /* gpio_config() enabled it; the pin floats without a module */
        ESP_LOGE(TAG, "no module: check 3V3, SCK=%d SI=%d SO=%d CSN=%d", CC_PIN_SCK, CC_PIN_MOSI, CC_PIN_MISO, CC_PIN_CS);
        return;
    }
    configure(fsk);
    ESP_ERROR_CHECK(gpio_isr_handler_add(CC_PIN_GDO0, on_gdo0, NULL));
    gpio_intr_enable(CC_PIN_GDO0);
    run = task_up = true;
    xTaskCreate(tpms_task, "cc1101", 3072, NULL, 2, NULL);
    ESP_LOGI(TAG, "tpms rx on, 433.92 MHz %s ('M' switches)", fsk ? "2-FSK" : "OOK");
    if (fsk) ESP_LOGI(TAG, "fsk profile %d: %s ('Y' cycles)", prof, FSK_PROF[prof].name);
}

void cc1101_tpms_filter(void)
{
    filt = !filt;
    ESP_LOGI(TAG, "noise filter %s", filt ? "ON (bursts with a regular edge run only)" : "OFF (every burst)");
}

void cc1101_tpms_profile(void)
{
    prof = (prof + 1) % FSK_PROFS;
    if (run && fsk) retune = true;
    else ESP_LOGI(TAG, "fsk profile %d: %s", prof, FSK_PROF[prof].name);
}

void cc1101_tpms_mode(void)
{
    fsk = !fsk;
    retune = true;
    if (!run) ESP_LOGI(TAG, "next start: %s", fsk ? "2-FSK" : "OOK");
}
