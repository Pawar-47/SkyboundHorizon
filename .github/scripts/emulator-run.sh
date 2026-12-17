#!/bin/sh
# Runs the freshly built APK on the CI emulator, screenshots the start-up and collects the
# crash logs. It lives in a file because the emulator runner executes each line of a step in
# its own shell, so no loop can span two lines there. Every command is allowed to fail: the
# very thing being measured is whether the app dies, and the logs must survive it.
set -u

# The software-GL emulator is overloaded by the streaming world and can die a few seconds
# after the app starts, so everything is captured early: the title at 4 s, the flight right
# after the tap at 6 s, and the screenshots at 8 s, 10 s, 12 s and 14 s while it is alive.
# (The title now comes up as soon as the bird's plumage is baked, because the seven biome
# sets are no longer baked when the real 2K sets are in the APK.)
# Every adb call gets a hard cap because a dead emulator leaves adb in "waiting for device".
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
    4) shot screen0 ;;
    6)
      # tap TAKE FLIGHT in the title (640x320 capture: the button centre is x 142, y 155)
      # so the flight itself is captured, not only the menu
      adbx shell input tap 142 155
      ;;
    8) shot screen3 ;;
    10)
      adbx logcat -d -v time > logcat.txt || true
      shot screen4
      ;;
    12) shot screen1 ;;
    14) shot screen5 ;;
  esac
  sleep 1
  i=$((i + 1))
done

# dumpsys and one more logcat snapshot, all of which only work while the device is alive
adbx logcat -d -v time > logcat.txt
adbx shell dumpsys window windows > window.txt
adbx shell dumpsys activity activities > activity.txt
shot screen2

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