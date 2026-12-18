idf_component_register(SRCS "main.c" "mcp2515.c" "elm.c" "service.c" "cc1101.c" "ble_link.c"
                       INCLUDE_DIRS "."
                       REQUIRES esp_lcd driver esp_driver_ledc esp_driver_spi esp_driver_gpio esp_driver_usb_serial_jtag esp_driver_uart esp_driver_twai nvs_flash esp_wifi esp_netif esp_event esp_hw_support esp_timer esp_rom lwip bt)
