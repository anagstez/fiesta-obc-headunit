#!/bin/bash
# Builds Car Player, installs it on the moto g31, grants BLUETOOTH_CONNECT, launches it.
set -e
cd "$(dirname "$0")"
export JAVA_HOME=$(echo "$PWD"/../tools/jdk/*/Contents/Home)
export PATH="$JAVA_HOME/bin:$PATH"
A=../tools/platform/android-12/android.jar
B=$(dirname "$(ls ../tools/build-tools/*/aapt2)")
SERIAL=${SERIAL:-$(adb devices | awk 'NR>1 && $2=="device"{print $1; exit}')}

rm -rf out classes.dex unsigned.apk signed.apk
javac --release 8 -encoding UTF-8 -cp "$A" -d out src/*.java
"$B/d8" --min-api 29 --lib "$A" --output . out/local/moto/player/*.class
rm -f res.zip
"$B/aapt2" compile --dir res -o res.zip
rsync -a --delete ../map/web/ assets/map/
"$B/aapt2" link -o unsigned.apk --manifest AndroidManifest.xml -I ../tools/framework-res.apk -A assets res.zip
zip -q unsigned.apk classes.dex
(cd ../module && python3 -I sign.py ../player/unsigned.apk ../player/signed.apk)
"$B/zipalign" -f 4 signed.apk CarPlayer.apk
rm -f unsigned.apk signed.apk res.zip

adb -s "$SERIAL" install -r CarPlayer.apk
adb -s "$SERIAL" shell am start -n local.moto.player/.MainActivity
sleep 4
adb -s "$SERIAL" logcat -d | grep -E 'FATAL EXCEPTION|local.moto.player.*(Exception|denied)' | tail -4 || true
echo "== Done =="
