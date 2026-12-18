#!/bin/bash
# Temporary test: closes the voice channel the iPhone opens on the moto, for 5 minutes.
# Nothing is installed permanently; the process ends by itself (or Ctrl+C).
set -e
cd "$(dirname "$0")"
export JAVA_HOME=$(echo "$PWD"/../tools/jdk/*/Contents/Home)
export PATH="$JAVA_HOME/bin:$PATH"
A=../tools/platform/android-12/android.jar
rm -rf out
"$JAVA_HOME/bin/javac" --release 8 -cp "$A" -d out ScoGuard.java 2>&1 | grep -vE 'warning|Note' || true
"$(ls ../tools/build-tools/*/d8)" --min-api 31 --lib "$A" --output scoguard.jar out/*.class
adb -s ZY22FVPNRZ push scoguard.jar /data/local/tmp/
echo "== Test started. Now call from the iPhone. Ctrl+C to stop. =="
adb -s ZY22FVPNRZ shell "su -c 'CLASSPATH=/data/local/tmp/scoguard.jar app_process /system/bin ScoGuard drop'" | tee guard_log.txt
