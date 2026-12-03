#!/bin/bash
# 에뮬레이터에서 떠 있는 버튼이 실제로 뜨는지 확인 (임시)
set -x
APK=keyboard/build/outputs/apk/release/keyboard-release.apk
OUT=emu-out
mkdir -p $OUT
adb wait-for-device
adb install -r -g $APK
adb shell settings put secure enabled_accessibility_services com.kim.keyboard/com.kim.keyboard.OverlayService
adb shell settings put secure accessibility_enabled 1
sleep 6
adb shell ime list -s > $OUT/ime.txt
adb shell dumpsys accessibility > $OUT/a11y.txt
adb logcat -c
adb shell am start -n com.kim.keyboard/.TryActivity
sleep 8
adb exec-out screencap -p > $OUT/1-empty.png
adb shell input text "hello%sworld"
sleep 6
adb exec-out screencap -p > $OUT/2-typed.png
adb shell dumpsys window windows > $OUT/windows.txt
adb logcat -d > $OUT/logcat.txt
adb shell dumpsys meminfo com.kim.keyboard > $OUT/mem.txt; ls -l $APK > $OUT/size.txt
adb shell am start -n com.kim.keyboard/.SetupActivity
sleep 4
adb exec-out screencap -p > $OUT/3-setup.png
exit 0
