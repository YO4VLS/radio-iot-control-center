#!/usr/bin/env bash
# Saves the emulator log. "adb logcat -d" sometimes ends in the middle of a line with exit 255, so the
# log is written on the device and then copied. Three failed attempts fail the job.
set -u
out="$1"; remote=/data/local/tmp/ci-logcat.txt
for attempt in 1 2 3; do
  adb wait-for-device
  if adb shell "rm -f $remote; logcat -d -f $remote" && adb pull "$remote" "$out" && [ -s "$out" ]; then exit 0; fi
  echo "log dump attempt $attempt failed"; sleep 3
done
exit 1
