#!/bin/sh
# Opens a test PDF in the installed debug app and saves screenshots. For checking by eye.
# Usage: tools/show.sh <pdf in testfiles> <screenshot name> [adb shell input command, or "sleep N" ...]
# One screenshot is taken after opening, and one after each command.
cd "$(dirname "$0")/.." || exit 1
export MSYS_NO_PATHCONV=1
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
"$ADB" push "testfiles/$1" "/data/local/tmp/$1" > /dev/null
"$ADB" shell "run-as com.personal.readpdf sh -c 'mkdir -p files && cp /data/local/tmp/$1 files/$1'"
"$ADB" shell am start -W -a android.intent.action.VIEW -t application/pdf -d "content://com.personal.readpdf.testprovider/files/$1" -n com.personal.readpdf/.MainActivity > /dev/null
name=$2; shift 2; sleep 2; n=0
"$ADB" exec-out screencap -p > "results/$name-$n.png"
for command in "$@"; do
    n=$((n + 1))
    case $command in sleep*) $command ;; *) "$ADB" shell input $command; sleep 1 ;; esac
    "$ADB" exec-out screencap -p > "results/$name-$n.png"
done
