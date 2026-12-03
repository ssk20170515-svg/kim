#!/bin/bash
# 임시 점검: 키보드를 내리거나 홈으로 갈 때 줄이 바로 없어지는지
set -x
APK=keyboard/build/outputs/apk/release/keyboard-release.apk
OUT=emu-out
mkdir -p $OUT
adb wait-for-device
adb install -r -g $APK
adb shell settings put secure enabled_accessibility_services com.kim.keyboard/com.kim.keyboard.OverlayService
adb shell settings put secure accessibility_enabled 1
sleep 6
adb logcat -c
adb shell am start -n com.kim.keyboard/.TryActivity
sleep 8
adb exec-out screencap -p > $OUT/1-empty.png
adb shell input text "hello%sworld"
sleep 4
adb exec-out screencap -p > $OUT/2-typed.png
# 키보드 내리기 → 0.4초 / 1.5초 뒤 화면
adb shell input keyevent 4
sleep 0.4
adb exec-out screencap -p > $OUT/3-back-0.4s.png
sleep 1.1
adb exec-out screencap -p > $OUT/4-back-1.5s.png
# 다시 올리고 홈으로
adb shell wm size > $OUT/size.txt; adb shell input tap 540 650
sleep 3
adb exec-out screencap -p > $OUT/5-reopen.png
adb shell input keyevent 3
sleep 0.5
adb exec-out screencap -p > $OUT/6-home-0.5s.png
adb shell dumpsys window windows > $OUT/windows.txt
adb logcat -d > $OUT/logcat.txt
exit 0
