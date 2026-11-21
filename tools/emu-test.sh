#!/usr/bin/env bash
# Проверка SSIsland на эмуляторе Android: ставим, включаем разрешения через adb,
# показываем примеры острова и снимаем экран. Снимки — в папку shots.
set -x
mkdir -p shots
shot() { sleep "${2:-1}"; adb exec-out screencap -p > "shots/$1.png"; }
adb shell cmd overlay enable com.android.internal.display.cutout.emulation.hole || true
sleep 3
adb install -r -g app.apk
adb shell settings put secure enabled_accessibility_services app.ssisland/app.ssisland.IslandService
adb shell settings put secure accessibility_enabled 1
adb shell cmd notification allow_listener app.ssisland/app.ssisland.Listener
sleep 6
adb shell am start -n app.ssisland/.MainActivity
shot 1-settings 5
adb shell input keyevent KEYCODE_HOME
shot 2-home 2
adb shell am start -n app.ssisland/.MainActivity --es demo media
shot 3-compact 4
adb shell am start -n app.ssisland/.MainActivity --es demo media-open
shot 4-player 4
adb shell input keyevent KEYCODE_HOME
sleep 1
adb shell am start -n app.ssisland/.MainActivity --es demo notif
shot 5-popup 2
sleep 5
adb shell am start -n app.ssisland/.MainActivity --es demo charge
shot 6-charge 2
sleep 4
adb shell cmd notification post -S bigtext -t "Анна" test1 "Привет! Настоящее уведомление из теста"
shot 7-notification 2
# шторка: остров прячется, пока она открыта, и возвращается после
adb shell am start -n app.ssisland/.MainActivity --es demo media
sleep 3
adb shell input keyevent KEYCODE_HOME
shot 8-do-shtorki 2
adb shell cmd statusbar expand-notifications
shot 9-shtorka 3
adb shell cmd statusbar expand-settings
shot 10-bystrye-nastrojki 2
adb shell cmd statusbar collapse
shot 11-posle-shtorki 3
adb shell input keyevent KEYCODE_VOLUME_DOWN
sleep 5
shot 12-posle-gromkosti 1
adb logcat -d -s SSIsland > shots/shade.txt
adb shell dumpsys accessibility | grep -i ssisland | head -5 > shots/accessibility.txt
adb logcat -d | grep -iE "ssisland|AndroidRuntime|FATAL" | tail -200 > shots/logcat.txt
true
