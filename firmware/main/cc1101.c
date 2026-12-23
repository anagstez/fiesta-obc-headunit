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
#include "nvs.h"
#include "freertos/portmacro.h"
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
static volatile bool raw_out;               /* 'R': print every burst ("RF ...") for tools/rf_rec.py */

static const uint32_t IDS[TPMS_WHEELS] = TPMS_IDS;
static const char *const WNAME[TPMS_WHEELS] = { "FL", "FR", "RL", "RR" };
static tpms_wheel_t wheel[TPMS_WHEELS];
static portMUX_TYPE wheel_mux = portMUX_INITIALIZER_UNLOCKED;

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

static uint16_t burst[BURST_MAX];             /* the last burst, copied out of the ring */

/* Prints a burst as signed microseconds: positive = GDO0 high, negative = low */
static void print_burst(uint32_t n, int peak, int fe)
{
    printf("RF %lld %s rssi=%d fe=%+d n=%u:", (long long)(esp_timer_get_time() / 1000), fsk ? "FSK" : "OOK", peak,
           fe * 26000 / 16384, (unsigned)n);
    for (uint32_t i = 0; i < n; i++) printf(" %d", burst[i] & 0x8000 ? burst[i] & 0x7FFF : -(int)(burst[i] & 0x7FFF));
    printf("\n");
}

/* ---- frame decoder, the same steps as tools/tpms_decode.py (format: CLAUDE.md, CC1101 section) ----
 * OOK, Manchester ('10' = 1, '01' = 0), 104 us symbols; 88 bits = our sync 0x9653 + 72 bits. rtl_433 tpms_gear_hive:
 * payload = our bits 14.. (+ 2 lost bits), p[0] = raw[0] ^ 0x94, p[i] = raw[i] ^ raw[i-1]. */
#define SYM_US 104
#define FRAME_BITS 88

static uint8_t sym[2 * BURST_MAX];           /* one entry per 104 us symbol: line level */
static uint8_t man[2][BURST_MAX];            /* Manchester bits for both phases: 0, 1 or 2 = invalid pair */

static bool frame_bits(uint32_t n, const uint8_t **bits)
{
    int m = 0, seg = 0, best = 0, best_len = 0;
    for (uint32_t i = 0; i <= n; i++) {
        const int d = i < n ? burst[i] & 0x7FFF : 0, k = (2 * d + SYM_US) / (2 * SYM_US);   /* round(d / 104) */
        if (i < n && k >= 1 && k <= 2) {
            for (int j = 0; j < k; j++) sym[m++] = burst[i] & 0x8000 ? 1 : 0;
            continue;
        }
        if (m - seg > best_len) { best_len = m - seg; best = seg; }   /* longest run of clean symbols */
        seg = m;
    }
    const uint8_t *d = sym + best;
    int k = 0;
    while (k + 2 <= best_len && d[k] == d[0] && d[k + 1] == d[1]) k += 2;   /* preamble 1010... */
    d += k;
    const int dl = best_len - k;
    int bad[2] = { 0, 0 }, len[2] = { 0, 0 };
    for (int off = 0; off < 2; off++)
        for (int j = off; j < dl - 1; j += 2) {
            const uint8_t v = d[j] == 1 && d[j + 1] == 0 ? 1 : d[j] == 0 && d[j + 1] == 1 ? 0 : 2;
            man[off][len[off]++] = v;
            bad[off] += v == 2;
        }
    const int o = bad[1] < bad[0];
    uint8_t *b = man[o];
    int i = 0;
    while (i < len[o] && b[i] != 1) i++;
    int fl = len[o] - i < FRAME_BITS ? len[o] - i : FRAME_BITS;
    if (fl == FRAME_BITS - 1) { b[i + fl] = 1; fl++; }   /* last bit 1: its closing low merges into the silence */
    if (fl != FRAME_BITS) return false;
    static const uint8_t SYNC[16] = { 1,0,0,1, 0,1,1,0, 0,1,0,1, 0,0,1,1 };   /* 0x9653 */
    for (int j = 0; j < FRAME_BITS; j++)
        if (b[i + j] == 2 || (j < 16 && b[i + j] != SYNC[j])) return false;
    *bits = b + i;
    return true;
}

static void tpms_decode(uint32_t n)
{
    const uint8_t *f;
    if (!frame_bits(n, &f)) return;
    uint8_t raw[9], p[9];
    for (int i = 0; i < 9; i++) {
        raw[i] = 0;
        for (int j = 0; j < 8; j++) {
            const int k = 14 + i * 8 + j;
            raw[i] = raw[i] << 1 | (k < FRAME_BITS ? f[k] : 0);
        }
        p[i] = i ? raw[i] ^ raw[i - 1] : raw[0] ^ 0x94;
    }
    if ((p[7] & 0x2F) != 0x26) return;      /* fixed bits seen in every frame of our sensors (bit 0x10 = pressure present) */
    const uint32_t id = (uint32_t)p[2] << 16 | p[3] << 8 | p[4];
    const int cls = p[1] & 0x0F;
    /* zero of the scale: rtl_433 has base = (80 + class * 64) & 0xff; our class 10 sensor (RR) reads 0 bar only with
     * base = (208 - 64 * class) & 0xff, which equals rtl_433's for odd classes (FR 1, RL 15, FL 1). Hypothesis, 3 sensors. */
    const int pr = (p[5] - ((208 - 64 * cls) & 0xFF) + 256) & 0xFF;
    const bool off = pr == 0xFF || !(p[7] & 0x10);
    /* temperature: rtl_433 takes 4 bits (p[6] & 3, p[7] >> 6) + 21 and calls p[6] bits 5..2 fixed 0x08; ours change with the
     * temperature (0x08 at 24 C on the bench, 0x07 at ~12 C in the car), so all 8 bits: 0x83 = 24 C on the TSD monitor */
    const int kpa = off ? 0 : (pr * 25 + 2) / 4, temp = ((p[6] & 0x3F) << 2 | p[7] >> 6) - 107;
    const int64_t now = esp_timer_get_time() / 1000;
    int w = 0;
    while (w < TPMS_WHEELS && IDS[w] != id) w++;
    if (w == TPMS_WHEELS) {
        ESP_LOGI(TAG, "TPMS ?? %06lx %d.%02d bar %d C class %d (unknown sensor)", (unsigned long)id, kpa / 100, kpa % 100, temp, cls);
        return;
    }
    portENTER_CRITICAL(&wheel_mux);
    const tpms_wheel_t was = wheel[w];
    wheel[w] = (tpms_wheel_t){ .seen = true, .off = off, .kpa = kpa, .temp = temp, .ms = now };
    portEXIT_CRITICAL(&wheel_mux);
    if (!was.seen || was.off != off || was.kpa != kpa || was.temp != temp)
        ESP_LOGI(TAG, "TPMS %s %06lx %d.%02d bar %d C%s", WNAME[w], (unsigned long)id, kpa / 100, kpa % 100, temp,
                 off ? " (no pressure: off the valve)" : "");
}

tpms_wheel_t cc1101_tpms_wheel(int w)
{
    portENTER_CRITICAL(&wheel_mux);
    const tpms_wheel_t r = wheel[w];
    portEXIT_CRITICAL(&wheel_mux);
    return r;
}

/* ---- last readings in NVS: the sensors are silent until the pressure changes, a restart must not lose them ---- */
#define SAVE_CHECK_MS  1000
#define SAVE_TEMP_MS   60000                /* a change of the temperature alone is written at most this often (flash wear) */
typedef struct { uint32_t id; int16_t kpa, temp; uint8_t seen, off, pad[2]; } tpms_nvs_t;
static tpms_nvs_t stored[TPMS_WHEELS];      /* what NVS holds now */

void cc1101_tpms_restore(void)
{
    nvs_handle_t h;
    tpms_nvs_t s[TPMS_WHEELS];
    size_t len = sizeof(s);
    if (nvs_open("obc", NVS_READONLY, &h) != ESP_OK) return;
    const esp_err_t err = nvs_get_blob(h, "tpms", s, &len);
    nvs_close(h);
    if (err != ESP_OK || len != sizeof(s)) return;
    memcpy(stored, s, sizeof(stored));
    for (int w = 0; w < TPMS_WHEELS; w++) {
        if (!s[w].seen || s[w].id != IDS[w]) continue;      /* the sensor of this wheel was replaced */
        portENTER_CRITICAL(&wheel_mux);
        if (!wheel[w].seen)                                 /* the receiver already runs: a new frame wins */
            wheel[w] = (tpms_wheel_t){ .seen = true, .restored = true, .off = s[w].off, .kpa = s[w].kpa, .temp = s[w].temp };
        portEXIT_CRITICAL(&wheel_mux);
        ESP_LOGI(TAG, "TPMS %s restored: %d.%02d bar %d C%s", WNAME[w], s[w].kpa / 100, s[w].kpa % 100, s[w].temp, s[w].off ? " (no pressure)" : "");
    }
}

void cc1101_tpms_save_step(void)
{
    static int64_t checked, written;
    const int64_t now = esp_timer_get_time() / 1000;
    if (now - checked < SAVE_CHECK_MS) return;
    checked = now;
    tpms_nvs_t s[TPMS_WHEELS] = { 0 };
    bool pressure = false, temp = false;
    for (int w = 0; w < TPMS_WHEELS; w++) {
        const tpms_wheel_t t = cc1101_tpms_wheel(w);
        if (!t.seen) continue;                              /* seen = 0: nothing to restore */
        s[w] = (tpms_nvs_t){ .id = IDS[w], .kpa = (int16_t)t.kpa, .temp = (int16_t)t.temp, .seen = 1, .off = t.off };
        if (!stored[w].seen || stored[w].id != s[w].id || stored[w].kpa != s[w].kpa || stored[w].off != s[w].off) pressure = true;
        else if (stored[w].temp != s[w].temp) temp = true;
    }
    if (!pressure && !(temp && now - written >= SAVE_TEMP_MS)) return;
    written = now;
    nvs_handle_t h;
    if (nvs_open("obc", NVS_READWRITE, &h) != ESP_OK) return;
    esp_err_t err = nvs_set_blob(h, "tpms", s, sizeof(s));
    if (err == ESP_OK) err = nvs_commit(h);
    nvs_close(h);
    if (err == ESP_OK) memcpy(stored, s, sizeof(stored));
    else ESP_LOGW(TAG, "TPMS save failed: %s", esp_err_to_name(err));
}

bool cc1101_tpms_running(void) { return run; }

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
            if (n >= BURST_MIN && (!filt || has_run(from, head))) {
                const uint32_t c = n > BURST_MAX ? BURST_MAX : n;
                for (uint32_t i = 0; i < c; i++) burst[i] = ring[(from + i) & (RING_N - 1)];   /* copy before the slow print */
                tpms_decode(c);
                if (raw_out) print_burst(c, peak, fe);
            }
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
    raw_out = !raw_out;
    if (!run && !task_up) { cc1101_tpms_start(); if (!run) raw_out = false; }
    if (run) ESP_LOGI(TAG, "%s", raw_out ? "tpms rx on, raw bursts printed" : "tpms raw output off (decoding goes on)");
}

void cc1101_tpms_start(void)
{
    if (run || task_up) return;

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
