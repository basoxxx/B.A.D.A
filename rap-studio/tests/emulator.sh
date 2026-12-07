#!/bin/bash
# Gira dentro l'emulatore di GitHub Actions: installa l'app, la usa con AppFlowTest e raccoglie screenshot e log.
set -x
mkdir -p emu
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell settings put global hide_error_dialogs 1
sleep 20 # lascia finire l avvio del sistema (launcher compreso)
adb logcat -c
adb shell am instrument -w -e class app.bada.rapstudio.AppFlowTest \
  app.bada.rapstudio.test/androidx.test.runner.AndroidJUnitRunner | tee emu/instrument.txt
adb pull /sdcard/Android/data/app.bada.rapstudio/files/screens emu/
adb logcat -d > emu/logcat.txt
adb shell dumpsys media.audio_flinger > emu/audio.txt 2>&1
grep -q "^OK (1 test)" emu/instrument.txt
