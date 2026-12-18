# Fiesta Mk5 OBC + Head Unit

Один проєкт з двох частин, які працюють разом:

| Каталог | Що це | Походження |
|---|---|---|
| `firmware/` | Прошивка ESP32-S3 (ESP-IDF 6): читає CAN-шину Ford Fiesta Mk5, круглий дисплей GC9A01 240x240, OBD/ECO/DTC, шле телеметрію `$T` | копія `fiesta-mk5-obc-esp32-round` |
| `launcher/` | Android-лаунчер `local.moto.player` для moto g31: карта, плеєр, картка авто з телеметрії ESP32; Magisk-модуль `btsink` | копія `moto-car-headunit` (без старої `esp32/`) |

Зв'язок: ESP32 (`firmware/`) → кадри `$T` → лаунчер (`launcher/player/`) малює спідометр, двері, ліхтарі, поворотники.
Генератор тестових кадрів `$T` — `launcher/scripts/`.

Збірка: `firmware/` — `idf.py build`; `launcher/player/` — `./build.sh`.
Деталі — у `firmware/README.md`, `firmware/CLAUDE.md`, `launcher/README.md`.

Оригінальні проєкти не змінені. Git-історії не переносилися (`.git` не копіювався).
