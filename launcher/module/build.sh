#!/bin/bash
# Rebuilds the btsink overlay module, installs it into Magisk on the moto g31 and reboots the phone.
set -e
cd "$(dirname "$0")"
B=$(dirname "$(ls ../tools/build-tools/*/aapt2)")
SERIAL=${SERIAL:-$(adb devices | awk 'NR>1 && $2=="device"{print $1; exit}')}

rm -rf res.zip unsigned.apk signed.apk btsink.zip
"$B/aapt2" compile --dir res -o res.zip
"$B/aapt2" link -o unsigned.apk --manifest AndroidManifest.xml -I ../tools/framework-res.apk res.zip
python3 -I sign.py unsigned.apk signed.apk
"$B/zipalign" -f 4 signed.apk zip/system/product/overlay/BtSinkOverlay.apk
rm -f unsigned.apk signed.apk
(cd zip && zip -qr ../btsink.zip .)

adb -s "$SERIAL" push btsink.zip /sdcard/Download/
adb -s "$SERIAL" shell su -c 'magisk --install-module /sdcard/Download/btsink.zip'
adb -s "$SERIAL" reboot
adb -s "$SERIAL" wait-for-device
for i in $(seq 1 60); do
  [ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  sleep 5
done
sleep 30
echo "--- overlay value:"
adb -s "$SERIAL" shell cmd overlay lookup com.android.bluetooth com.android.bluetooth:bool/profile_supported_hs_hfp
echo "--- Bluetooth profiles:"
adb -s "$SERIAL" shell 'dumpsys bluetooth_manager | grep -E "^  state:|Profile: (Headset|A2dp|HeadsetClient|A2dpSink)Service|crashed"'
echo "== Done. Reconnect the iPhone if needed, then tell Claude. =="
