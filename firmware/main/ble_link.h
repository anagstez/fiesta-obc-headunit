#pragma once
/* Telemetry over BLE (Nordic UART service, notify only). The first phone that pairs becomes the owner. */
void ble_link_init(void);                 /* NVS must be initialised already */
void ble_link_send(const char *line);     /* one telemetry line with '\n'; dropped if the owner is not connected */
void ble_link_forget(void);               /* drop the owner and all bonds */
