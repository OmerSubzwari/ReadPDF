#!/bin/sh
# Taps the first thing on the emulator's screen with this text or description (a pattern). For checking by hand.
export MSYS_NO_PATHCONV=1
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
"$ADB" shell uiautomator dump /data/local/tmp/ui.xml > /dev/null
place=$("$ADB" shell cat /data/local/tmp/ui.xml | tr '>' '\n' | grep -E "(text|content-desc)=\"($1)\"" | head -1 |
    sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/' | awk 'NF==4 {print int(($1+$3)/2), int(($2+$4)/2)}')
[ -n "$place" ] || { echo "not on the screen: $1"; exit 1; }
"$ADB" shell input tap $place
sleep 1
