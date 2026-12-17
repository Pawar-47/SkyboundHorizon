#!/bin/sh
# Runs the freshly built APK on the CI emulator, screenshots the start-up and collects the
# crash logs. It lives in a file because the emulator runner executes each line of a step in
# its own shell, so no loop can span two lines there. Every command is allowed to fail: the
# very thing being measured is whether the app dies, and the logs must survive it.
set -u

# When the emulator process itself dies, its transport stays on adb's list as "offline" and
# every adb shell call hangs forever in "- waiting for device -". So every adb call gets a
# hard cap, and the probing loop stops the moment the device is no longer reachable.
adbx() {
  timeout 15 adb "$@" 2>&1 || true
}

# The device dies ~31 s in on this emulator, so the logcat must be STREAMED to a file from
# the start: whatever the app logged before the kill survives it, and the file shows whether
# the guest killed the app (lowmemorykiller, SIGSEGV, ANR) or the log simply went silent,
# which means the emulator process itself died.
adbx logcat -c
( timeout 240 adb logcat -v time > logcat.txt ) &
LOGPID=$!
adbx install -r apk/app-release.apk
adbx shell am start -n com.pawar.skyboundhorizon/.MainActivity
rm -f probe.txt

i=1
while [ "$i" -le 45 ]; do
  if [ "$(timeout 5 adb get-state 2>/dev/null || true)" != "device" ]; then
    echo "t=${i}s device gone" >> probe.txt
    break
  fi
  pid=$(adbx shell pidof com.pawar.skyboundhorizon | tr -d '\r')
  echo "t=${i}s pid=${pid:-gone}" >> probe.txt
  case "$i" in
    6) adbx exec-out screencap -p > screen0.png ;;
    20) adbx exec-out screencap -p > screen1.png ;;
    34) adbx exec-out screencap -p > screen2.png ;;
  esac
  sleep 1
  i=$((i + 1))
done

adbx exec-out screencap -p > screen3.png

# tap TAKE FLIGHT so the flight itself is captured too, not only the menu
adbx shell input tap 142 190
sleep 12
adbx exec-out screencap -p > screen4.png

# tap the pause button in the HUD (top right) to prove the pause menu opens over the flight
adbx shell input tap 616 48
sleep 2
adbx exec-out screencap -p > screen5.png

adbx logcat -d > logcat.txt
adbx shell dumpsys window windows > window.txt
adbx shell dumpsys activity activities > activity.txt

kill $LOGPID 2>/dev/null || true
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