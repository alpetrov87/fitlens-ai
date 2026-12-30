#!/bin/bash
set -eu
mkdir -p renders
adb shell am instrument -w -e class com.fitlens.ai.archive.PairingDeviceTest com.fitlens.ai.test/androidx.test.runner.AndroidJUnitRunner | tee renders/pairing.txt
grep -q "OK (" renders/pairing.txt
adb shell wm density 320
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
for size in 720x1600 824x1830 640x1440 1600x720; do
  adb shell wm size "$size"
  adb shell pm clear com.fitlens.ai
  adb shell am instrument -w -e class com.fitlens.ai.ui.HomeRenderTest com.fitlens.ai.test/androidx.test.runner.AndroidJUnitRunner | tee "renders/$size.txt"
  for image in $(adb shell run-as com.fitlens.ai ls files | grep '\.png$'); do
    adb exec-out run-as com.fitlens.ai cat "files/$image" >"renders/$size-$image"
  done
  if ! grep -q "OK (1 test)" "renders/$size.txt"; then failed=1; fi
done
exit "${failed:-0}"
