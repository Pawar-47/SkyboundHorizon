#!/bin/sh
# Runs the freshly built APK on the CI emulator, screenshots the start-up and collects the
# crash logs. It lives in a file because the emulator runner executes each line of a step in
# its own shell, so no loop can span two lines there. Every command is allowed to fail: the
# very thing being measured is whether the app dies, and the logs must survive it.
set -u

adb logcat -c || true
adb install -r apk/app-release.apk || true
adb shell am start -n com.pawar.skyboundhorizon/.MainActivity || true
rm -f probe.txt

i=1
while [ "$i" -le 45 ]; do
  pid=$(adb shell pidof com.pawar.skyboundhorizon | tr -d '\r' || true)
  echo "t=${i}s pid=${pid:-gone}" >> probe.txt
  case "$i" in
    6) adb exec-out screencap -p > screen0.png || true ;;
    20) adb exec-out screencap -p > screen1.png || true ;;
    34) adb exec-out screencap -p > screen2.png || true ;;
  esac
  sleep 1
  i=$((i + 1))
done

adb exec-out screencap -p > screen3.png || true

# tap TAKE FLIGHT so the flight itself is captured too, not only the menu
adb shell input tap 142 190 || true
sleep 12
adb exec-out screencap -p > screen4.png || true

# tap the pause button in the HUD (top right) to prove the pause menu opens over the flight
adb shell input tap 616 48 || true
sleep 2
adb exec-out screencap -p > screen5.png || true

adb logcat -d > logcat.txt || true
adb shell dumpsys window windows > window.txt || true
adb shell dumpsys activity activities > activity.txt || true

# logcat.txt is far too large to read on a phone, so keep the interesting part small
grep -iE "Skybound|filament|Fatal|AndroidRuntime|SIGSEGV|SIGABRT|signal [0-9]|libc |ANR in|lowmemorykiller|am_kill|Force stopping|died" \
  logcat.txt | tail -300 > crash.txt || true
tail -120 logcat.txt > tail.txt || true

echo "== probe"
cat probe.txt
echo "== crash"
cat crash.txt
exit 0
