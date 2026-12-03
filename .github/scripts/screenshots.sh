#!/usr/bin/env bash
# Installs the app in the running emulator, adds sample cards and screenshots each screen.
set -euo pipefail
APP=nl.steefyo.mywallet
ACT=$APP/.MainActivity
mkdir -p shots

adb install -r "${RUNNER_TEMP:-android/app/build/outputs/apk/debug}/app-debug.apk"
adb shell pm grant $APP android.permission.CAMERA || true

# Let the freshly booted emulator settle; System UI is slow on CI runners.
sleep 45

# Clean status bar: fixed clock, full battery, no notifications.
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0941
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false

shot() {
  sleep "$2"
  # Dismiss any "isn't responding" dialog from the emulator itself.
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null || true
  sleep 1
  adb exec-out screencap -p > "shots/$1.png"
  echo "saved $1"
}

# First launch is slow (cold start + sample cards); screenshot home at the end.
adb shell am start -n $ACT --ez demo_seed true
sleep 20
adb shell am start -n $ACT --el card_id 1
shot 2-card 5
adb shell am start -n $ACT --el card_id 5
shot 3-card-qr 5
adb shell am start -n $ACT --es demo_route "edit/1"
shot 4-edit 5
adb shell am start -n $ACT --es demo_route "edit/1?crop=true"
shot 5-crop 8
adb shell am start -n $ACT --es demo_route "edit/-1"
shot 6-new-card 5
adb shell input keyevent KEYCODE_BACK
shot 1-home 5
ls -la shots
