#!/bin/bash
# Gira dentro l'emulatore di GitHub Actions: installa l'app, la usa con AppFlowTest e raccoglie screenshot e log.
set -x
mkdir -p emu
adb install -r -g app/build/outputs/apk/studio/debug/app-studio-debug.apk
adb install -r app/build/outputs/apk/androidTest/studio/debug/app-studio-debug-androidTest.apk
adb shell settings put global hide_error_dialogs 1
sleep 20 # lascia finire l avvio del sistema (launcher compreso)
adb logcat -c
adb shell am instrument -w -e class app.bada.rapstudio.AppFlowTest \
  app.bada.rapstudio.test/androidx.test.runner.AndroidJUnitRunner | tee emu/instrument.txt
adb pull /sdcard/Android/data/app.bada.rapstudio/files/screens emu/
adb logcat -d > emu/logcat.txt
adb shell dumpsys media.audio_flinger > emu/audio.txt 2>&1
# FreeMusic (solo musica): si apre e si fotografa la Home, poi Impostazioni (solo resoconto)
adb install -r -g app/build/outputs/apk/freemusic/debug/app-freemusic-debug.apk
adb shell monkey -p app.bada.freemusic -c android.intent.category.LAUNCHER 1
sleep 8
adb shell screencap -p /sdcard/fm_home.png && adb pull /sdcard/fm_home.png emu/freemusic_home.png
echo "freemusic in esecuzione: $(adb shell pidof app.bada.freemusic)" | tee emu/freemusic.txt
adb logcat -d | grep -E "FATAL|AndroidRuntime" | grep -i -A20 freemusic >> emu/freemusic.txt
grep -q "^OK (1 test)" emu/instrument.txt
