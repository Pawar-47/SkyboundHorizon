#!/bin/sh
# Runs the freshly built APK on the CI emulator, screenshots the start-up and collects the
# crash logs. It lives in a file because the emulator runner executes each line of a step in
# its own shell, so no loop can span two lines there. Every command is allowed to fail: the
# very thing being measured is whether the app dies, and the logs must survive it.
set -u

# The device dies ~31-34 s after the app starts, every run. So the logcat is snapshotted
# at t=25 s and again at t=30 s while the device is still alive - the evidence that
# survives the death - and a streaming copy runs in the background as a bonus. Every adb
# call gets a hard cap because a dead emulator leaves adb hanging in "waiting for device".
adbx() {
  timeout 15 adb "$@" 2>&1 || true
}
# Screenshots go through the sdcard: a raw exec-out screencap can come back as a 40 byte
# error line, and a pulled file can be checked for size right away.
shot() {
  adbx shell screencap -p "/sdcard/$1.png" > /dev/null 2>&1
  timeout 20 adb pull "/sdcard/$1.png" "$1.png" > /dev/null 2>&1 || true
  ls -l "$1.png" 2>/dev/null || true
}

( timeout 240 sh -c 'adb wait-for-device logcat -v time' > logcat_stream.txt 2>&1 ) &
LOGPID=$!

adbx install -r apk/app-release.apk
adbx shell am start -n com.pawar.skyboundhorizon/.MainActivity
rm -f probe.txt

i=1
while [ "$i" -le 30 ]; do
  if [ "$(timeout 5 adb get-state 2>/dev/null || true)" != "device" ]; then
    echo "t=${i}s device gone" >> probe.txt
    break
  fi
  pid=$(adbx shell pidof com.pawar.skyboundhorizon | tr -d '\r')
  echo "t=${i}s pid=${pid:-gone}" >> probe.txt
  case "$i" in
    6) shot screen0 ;;
    20) shot screen1 ;;
    25) adbx logcat -d -v time > logcat_25s.txt || true ;;
    30) adbx logcat -d -v time > logcat.txt || true ;;
  esac
  sleep 1
  i=$((i + 1))
done

# dumpsys and one more logcat snapshot, all of which only work while the device is alive
adbx logcat -d -v time > logcat.txt
adbx shell dumpsys window windows > window.txt
adbx shell dumpsys activity activities > activity.txt
shot screen2

# tap TAKE FLIGHT so the flight itself is captured too, not only the menu
adbx shell input tap 142 190
sleep 12
shot screen3

# tap the pause button in the HUD (top right) to prove the pause menu opens over the flight
adbx shell input tap 616 48
sleep 2
shot screen4

kill $LOGPID 2>/dev/null || true
pkill -f "adb logcat" 2>/dev/null || true
sleep 1

# logcat.txt is far too large to read on a phone, so keep the interesting part small
grep -iE "Skybound|filament|Fatal|AndroidRuntime|SIGSEGV|SIGABRT|signal [0-9]|libc |ANR in|lowmemorykiller|am_kill|Force stopping|died|Killing" \
  logcat.txt | tail -300 > crash.txt || true
tail -120 logcat.txt > tail.txt || true

echo "== probe"
cat probe.txt
echo "== crash"
cat crash.txt
exit 0