#!/bin/sh
# Builds, then runs the PC tests and the emulator tests at the same time.
# Usage: ./run-tests.sh <log name> [emulator test class ...], for example: ./run-tests.sh t1 engine.EngineTest
cd "$(dirname "$0")" || exit 1
export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
mkdir -p results; log=results/$1.log; shift
./gradlew assembleDebug assembleDebugAndroidTest --console=plain -q > "$log" 2>&1 || { grep -E '^e: |^w: |error:|ERROR|What went wrong|FAILED' -A2 "$log" | head -60; exit 1; }
grep -E '^w: ' "$log"
./gradlew testDebugUnitTest --console=plain -q > "$log.pc" 2>&1 & pc=$!
for apk in $(find app/build/outputs/apk/debug app/build/outputs/apk/androidTest/debug -name '*.apk'); do "$ADB" install -r -t "$apk" > /dev/null || exit 1; done
# The big scan is too large to pack into the test app
if [ "$("$ADB" shell run-as com.personal.readpdf stat -c %s files/scan.pdf 2>/dev/null | tr -d '\r')" != "$(stat -c %s testfiles/scan.pdf)" ]; then
    export MSYS_NO_PATHCONV=1 # Git Bash would turn /data into a Windows path
    "$ADB" push testfiles/scan.pdf /data/local/tmp/scan.pdf > /dev/null
    "$ADB" shell "run-as com.personal.readpdf sh -c 'mkdir -p files && cp /data/local/tmp/scan.pdf files/scan.pdf'"
fi
filter=""
[ $# -gt 0 ] && filter="-e class $(for c in "$@"; do printf 'com.personal.readpdf.%s,' "$c"; done | sed 's/,$//')"
"$ADB" logcat -c
"$ADB" shell am instrument -w $filter com.personal.readpdf.test/androidx.test.runner.AndroidJUnitRunner > "$log" 2>&1
grep -vE '^\s+at (java|androidx|org\.junit|android|jdk|kotlinx?)\.' "$log" | head -90
grep -q '^OK (' "$log"; emulator=$?
wait $pc || { echo 'PC TESTS FAILED'; grep -vE '^\s+at ' "$log.pc" | head -60; exit 1; }
echo 'PC tests passed'; exit $emulator
