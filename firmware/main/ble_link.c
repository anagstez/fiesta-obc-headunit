#include <string.h>
#include "ble_link.h"
#include "esp_log.h"
#include "esp_system.h"
#include "nvs.h"
#include "nimble/nimble_port.h"
#include "nimble/nimble_port_freertos.h"
#include "host/ble_hs.h"
#include "host/ble_store.h"
#include "host/util/util.h"
#include "services/gap/ble_svc_gap.h"
#include "services/gatt/ble_svc_gatt.h"

#define DEV_NAME "Fiesta OBC"

void ble_store_config_init(void);

static const char *TAG = "ble";

/* 6e400001-b5a3-f393-e0a9-e50e24dcca9e (service), 6e400003-... (TX notify), little-endian */
static const ble_uuid128_t SVC_UUID = BLE_UUID128_INIT(0x9e, 0xca, 0xdc, 0x24, 0x0e, 0xe5, 0xa9, 0xe0, 0x93, 0xf3, 0xa3, 0xb5, 0x01, 0x00, 0x40, 0x6e);
static const ble_uuid128_t TX_UUID  = BLE_UUID128_INIT(0x9e, 0xca, 0xdc, 0x24, 0x0e, 0xe5, 0xa9, 0xe0, 0x93, 0xf3, 0xa3, 0xb5, 0x03, 0x00, 0x40, 0x6e);

static uint16_t tx_handle;
static volatile uint16_t conn = BLE_HS_CONN_HANDLE_NONE;
static volatile bool authorized;          /* encrypted link with the owner */
static uint8_t addr_type;
static bool ready;

static void advertise(void);

static bool owner_load(ble_addr_t *a)
{
    nvs_handle_t h;
    size_t len = sizeof(*a);
    if (nvs_open("ble", NVS_READONLY, &h) != ESP_OK) return false;
    const bool ok = nvs_get_blob(h, "owner", a, &len) == ESP_OK && len == sizeof(*a);
    nvs_close(h);
    return ok;
}

static void owner_save(const ble_addr_t *a)
{
    nvs_handle_t h;
    if (nvs_open("ble", NVS_READWRITE, &h) != ESP_OK) return;
    nvs_set_blob(h, "owner", a, sizeof(*a));
    nvs_commit(h);
    nvs_close(h);
}

static int on_access(uint16_t c, uint16_t attr, struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    return 0;                             /* notify only: nothing to read or write */
}

static const struct ble_gatt_svc_def SERVICES[] = {
    { .type = BLE_GATT_SVC_TYPE_PRIMARY, .uuid = &SVC_UUID.u,
      .characteristics = (struct ble_gatt_chr_def[]) {
          { .uuid = &TX_UUID.u, .access_cb = on_access, .val_handle = &tx_handle, .flags = BLE_GATT_CHR_F_NOTIFY },
          { 0 } } },
    { 0 },
};

static int on_gap(struct ble_gap_event *ev, void *arg)
{
    struct ble_gap_conn_desc d;
    switch (ev->type) {
    case BLE_GAP_EVENT_CONNECT:
        if (ev->connect.status != 0) { advertise(); break; }
        conn = ev->connect.conn_handle;
        authorized = false;
        ble_gap_security_initiate(conn);
        break;
    case BLE_GAP_EVENT_DISCONNECT:
        conn = BLE_HS_CONN_HANDLE_NONE;
        authorized = false;
        advertise();
        break;
    case BLE_GAP_EVENT_ENC_CHANGE: {
        if (ev->enc_change.status != 0 || ble_gap_conn_find(ev->enc_change.conn_handle, &d) != 0 || !d.sec_state.encrypted) {
            ble_gap_terminate(ev->enc_change.conn_handle, BLE_ERR_REM_USER_CONN_TERM);
            break;
        }
        ble_addr_t owner;
        if (!owner_load(&owner)) {
            owner_save(&d.peer_id_addr);
            ESP_LOGI(TAG, "owner paired");
        } else if (ble_addr_cmp(&owner, &d.peer_id_addr) != 0) {
            ESP_LOGW(TAG, "not the owner, disconnecting ('K' forgets the owner)");
            ble_gap_unpair(&d.peer_id_addr);                 /* also terminates the link */
            break;
        }
        authorized = true;
        break;
    }
    case BLE_GAP_EVENT_REPEAT_PAIRING:                       /* the phone forgot us: drop the old keys and pair again */
        if (ble_gap_conn_find(ev->repeat_pairing.conn_handle, &d) == 0) ble_store_util_delete_peer(&d.peer_id_addr);
        return BLE_GAP_REPEAT_PAIRING_RETRY;
    case BLE_GAP_EVENT_ADV_COMPLETE:
        advertise();
        break;
    default:
        break;
    }
    return 0;
}

static void advertise(void)
{
    struct ble_hs_adv_fields f = { .flags = BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP,
                                   .uuids128 = &SVC_UUID, .num_uuids128 = 1, .uuids128_is_complete = 1 };
    struct ble_hs_adv_fields r = { .name = (const uint8_t *)DEV_NAME, .name_len = strlen(DEV_NAME), .name_is_complete = 1 };
    struct ble_gap_adv_params p = { .conn_mode = BLE_GAP_CONN_MODE_UND, .disc_mode = BLE_GAP_DISC_MODE_GEN };
    int rc = ble_gap_adv_set_fields(&f);
    if (!rc) rc = ble_gap_adv_rsp_set_fields(&r);
    if (!rc) rc = ble_gap_adv_start(addr_type, NULL, BLE_HS_FOREVER, &p, on_gap, NULL);
    if (rc && rc != BLE_HS_EALREADY) ESP_LOGW(TAG, "advertising failed: %d", rc);
}

static void on_sync(void)
{
    ble_hs_util_ensure_addr(0);
    ble_hs_id_infer_auto(0, &addr_type);
    advertise();
    ESP_LOGI(TAG, "advertising as %s, free heap %u", DEV_NAME, (unsigned)esp_get_free_heap_size());
}

static void host_task(void *arg)
{
    nimble_port_run();
    nimble_port_freertos_deinit();
}

void ble_link_init(void)
{
    if (nimble_port_init() != ESP_OK) { ESP_LOGE(TAG, "nimble_port_init failed, BLE off"); return; }
    ble_hs_cfg.sync_cb = on_sync;
    ble_hs_cfg.store_status_cb = ble_store_util_status_rr;
    ble_hs_cfg.sm_io_cap = BLE_SM_IO_CAP_NO_IO;              /* "Just Works" */
    ble_hs_cfg.sm_bonding = 1;
    ble_hs_cfg.sm_sc = 1;
    ble_hs_cfg.sm_our_key_dist = BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID;
    ble_hs_cfg.sm_their_key_dist = BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID;
    ble_svc_gap_init();
    ble_svc_gatt_init();
    if (ble_gatts_count_cfg(SERVICES) != 0 || ble_gatts_add_svcs(SERVICES) != 0) { ESP_LOGE(TAG, "GATT setup failed, BLE off"); return; }
    ble_svc_gap_device_name_set(DEV_NAME);
    ble_store_config_init();
    nimble_port_freertos_init(host_task);
    ready = true;
}

void ble_link_send(const char *line)
{
    const uint16_t c = conn;
    if (!ready || !authorized || c == BLE_HS_CONN_HANDLE_NONE) return;
    const int len = strlen(line);
    const int mtu = ble_att_mtu(c);
    if (mtu <= 3) return;
    for (int off = 0; off < len; off += mtu - 3) {           /* the receiver joins the pieces up to '\n' */
        struct os_mbuf *om = ble_hs_mbuf_from_flat(line + off, len - off < mtu - 3 ? len - off : mtu - 3);
        if (!om || ble_gatts_notify_custom(c, tx_handle, om) != 0) break;
    }
}

void ble_link_forget(void)
{
    if (!ready) return;
    nvs_handle_t h;
    if (nvs_open("ble", NVS_READWRITE, &h) == ESP_OK) {
        nvs_erase_all(h);
        nvs_commit(h);
        nvs_close(h);
    }
    ble_store_clear();
    authorized = false;
    if (conn != BLE_HS_CONN_HANDLE_NONE) ble_gap_terminate(conn, BLE_ERR_REM_USER_CONN_TERM);
}
