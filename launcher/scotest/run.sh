#!/bin/bash
# Call-audio test. Start a call from the iPhone FIRST, then run this while the call is active.
set -e
cd "$(dirname "$0")"
export JAVA_HOME=$(echo "$PWD"/../tools/jdk/*/Contents/Home)
export PATH="$JAVA_HOME/bin:$PATH"
A=../tools/platform/android-12/android.jar
SERIAL=ZY22FVPNRZ
ADDR=BC:09:63:91:5B:0D

rm -rf out
javac --release 8 -cp "$A" -d out ScoTest.java 2>&1 | grep -vE 'warning|Note' || true
"$(ls ../tools/build-tools/*/d8)" --min-api 31 --lib "$A" --output scotest.jar out/*.class
adb -s "$SERIAL" push scotest.jar /data/local/tmp/
adb -s "$SERIAL" shell "dumpsys bluetooth_manager | grep -E 'name=HeadsetClientStateMachine'" | cut -c1-120
echo "== Test running ~25 s. Speak on the far end; listen for beeps there. =="
adb -s "$SERIAL" shell "su -c 'CLASSPATH=/data/local/tmp/scotest.jar timeout 45 app_process /system/bin ScoTest run $ADDR on'" | tee test_out.txt
adb -s "$SERIAL" logcat -d > test_logcat.txt
echo "bad_rx=$(grep -cE 'wrong header|packet lost' test_logcat.txt) rx_waits=$(grep -c 'readDataFromBTCVSD(), skip' test_logcat.txt)"
adb -s "$SERIAL" shell rm -f /data/local/tmp/scotest.jar
echo "== Done. Tell Claude whether the far end heard beeps and whether you heard their voice. =="
