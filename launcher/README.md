# Moto Car Head Unit

Автомагнітола зі старого **Motorola moto g31(w)** (Android 12, root через Magisk). iPhone підключається по Bluetooth і грає музику (A2DP / AVRCP), дзвінки лишаються на iPhone. Власний лаунчер `local.moto.player` замінює домашній екран, показує офлайн-карту, плеєр і дані бортового комп'ютера з **ESP32** (CAN-шина Ford Fiesta Mk5).

| Головний екран | Рух, ближнє світло |
|---|---|
| ![home](docs/screenshots/01-home-no-can.png) | ![drive](docs/screenshots/02-driving-low-beam.png) |

## Можливості

- **Карта на весь екран** (офлайн, PMTiles + MapLibre GL у WebView), позиція з GPS, банер поворотів з навігатора (Organic Maps / Google Maps через `NotificationListenerService`).
- **Картка авто**: спідометр із кільцем обертів, плитки (об/хв, температура, напруга, витрата), статус замка, помилок і залишку палива.
- **2D-модель авто зверху**: двері й багажник відчиняються з анімацією, ліхтарі гальма та заднього ходу, габарити/ближнє (жовтий промінь) і дальнє (синій промінь, що йде за край картки), поворотники, аварійка, ручник «P».
- **Нижня панель зі свайпом вгору**: Застосунки, Плеєр, Недавні (через `UsageStatsManager`).
- **Плеєр**: показує те, що грає зараз. Це YouTube/Chrome чи будь-яка програма, а якщо нічого не грає, то iPhone по Bluetooth. Назва й виконавець біжать по колу, якщо не вміщаються.
- **Режим «кіоск»**: лише ландшафт, без екрана блокування, екран не гасне під час заряджання.

| Дальнє + лівий поворотник | Гальмування + правий поворотник |
|---|---|
| ![hb](docs/screenshots/03-high-beam-left-turn-signal.png) | ![brake](docs/screenshots/04-braking-right-turn-signal.png) |
| **Двері відчинені** | **Багажник + помилка двигуна** |
| ![doors](docs/screenshots/05-doors-open.png) | ![trunk](docs/screenshots/06-tailgate-and-engine-fault.png) |
| **Задній хід** | **Ручник** |
| ![rev](docs/screenshots/07-reverse.png) | ![park](docs/screenshots/08-parked-handbrake.png) |
| **Недавні програми** | **Усі програми** |
| ![recents](docs/screenshots/10-recent-apps.png) | ![all](docs/screenshots/11-all-apps.png) |

Знімки зроблено з тестовими кадрами телеметрії (див. нижче) і тестовою позицією GPS.

## Структура репозиторію

| Каталог | Що там |
|---|---|
| `player/` | Android-лаунчер (чиста Java без Gradle, збірка `build.sh`) |
| `map/web/` | Сторінка карти (MapLibre GL JS, шрифти, спрайти). Файл тайлів `ukraine.pmtiles` у репозиторії **не** лежить |
| `module/` | Magisk-модуль `btsink`: overlay, що вмикає A2DP sink / AVRCP controller / PBAP client |
| (ESP32) | Прошивка ESP32-S3 тепер у сусідньому каталозі `../firmware/` (спільний монорепозиторій) |
| `scripts/` | Генератор тестових кадрів `$T` і готові приклади |
| `experiments/` | Відкладена програмна 3D-модель авто (`CarView3D.java.txt`) |

## Зв'язок ESP32 з телефоном

ESP32 підключається до мото по USB-OTG або по Bluetooth LE (пристрій `Fiesta OBC`, Nordic UART service) і 4 рази на секунду шле рядок:

```
$T,live,speed,rpm,cool,volt10,gas,flow10,doors,locked,brake,reverse,left10,dtc,mil,arrows,lights*XX
```

`XX` це XOR байтів між `$` і `*` (hex). Двері: FL `0x80`, FR `0x40`, RL `0x20`, RR `0x10`, багажник `0x08`. Поворотники (`arrows`): ліво `0x20`, право `0x40`. Світло (`lights`): габарити `0x80`, дальнє `0x40`, ручник `0x10`. Дані вважаються свіжими 2,5 с. Старі кадри без двох останніх полів лаунчер теж розуміє.

По BLE перший спарений телефон стає власником, інші плата від'єднує. Щоб спарити інший телефон, надішли платі по USB команду `K` і видали стару пару в налаштуваннях Bluetooth.

### Перевірка без авто

DUMP-захищені broadcast-и працюють лише з `adb shell`:

```bash
python3 scripts/mkframe.py /tmp/f.txt 1 74 3480 92 142 28 62 0 1 0 0 31 0 0 32 208
adb shell "am broadcast -a local.moto.player.OBC --es line '$(cat /tmp/f.txt)'"   # повторювати частіше, ніж раз на 2,5 с
adb shell am broadcast -a local.moto.player.GPS --ef lat 50.4501 --ef lon 30.5234 --ef brg 20 --ef kmh 45
```

Готові кадри: `scripts/*.frame`.

## Збірка

Потрібні JDK 21, Android SDK build-tools (`aapt2`, `d8`, `zipalign`), `android.jar` платформи 31 і `framework-res.apk` у каталозі `tools/` поруч із репозиторієм, як у `player/build.sh`.

```bash
# лаунчер: збирає, підписує, ставить і запускає
bash player/build.sh                      # SERIAL=... якщо підключено кілька пристроїв

# ключ підпису Magisk-модуля (власний, не комітиться)
mkdir -p module/key && openssl req -x509 -newkey rsa:2048 -nodes -days 9999 \
  -subj "/CN=btsink" -keyout module/key/key.pem -out module/key/cert.pem
bash module/build.sh                      # збирає модуль, ставить через Magisk, перезавантажує

# прошивка ESP32-S3
cd ../firmware && idf.py -p /dev/cu.usbmodemXXXX flash
```

Після першої інсталяції лаунчера потрібні дозволи, які видаються через `adb`:

```bash
adb shell appops set local.moto.player GET_USAGE_STATS allow          # «Недавні»
# доступ до сповіщень (NavListener) вмикається у Налаштуваннях: Доступ до сповіщень
```

### Офлайн-карта

Тайли очікуються у `/sdcard/Android/data/local.moto.player/files/ukraine.pmtiles`. Створити область можна утилітою `pmtiles extract` із
[збірки Protomaps](https://maps.protomaps.com/builds/) з потрібним `--bbox` і максимальним масштабом (тут `--maxzoom=14`).

## Ліцензії та джерела

- Код проєкту: MIT (`LICENSE`).
- Карта: дані OpenStreetMap (ODbL) через Protomaps; MapLibre GL JS (BSD-3); шрифти Noto Sans (OFL).
- ESP32: власний проєкт автора, MIT.
