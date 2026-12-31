set -eu
mkdir -p captures
adb shell wm size 720x1560
adb shell wm density 320
adb install -g app/build/outputs/apk/debug/app-debug.apk
for i in 5 4 3 2 1; do
  file=demo.mp3
  if [ "$i" = 4 ]; then file=red.mp3; fi
  adb push "$file" "/sdcard/Music/demo$i.mp3"
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Music/demo$i.mp3
  sleep 2
done
sleep 4
adb shell am start -W -n com.yohandeku.muse/.Main
sleep 9
snap() { adb exec-out screencap -p > captures/$1.png; }
snap home
adb shell input tap 160 490
sleep 6
adb shell input tap 385 1062
sleep 2
snap ambient
sleep 4
snap drift
adb shell input tap 360 455
sleep 4
snap immersive
adb shell input tap 360 455
sleep 4
snap restored
adb shell input tap 360 1248
sleep 2
snap paused
adb shell input swipe 360 450 360 1340 430
sleep 3
snap recent
adb shell input tap 170 1280
sleep 3
adb shell input tap 360 455
sleep 2
adb shell input swipe 360 1380 360 580 450
sleep 2
snap queue
adb shell input keyevent 4
sleep 2
adb shell 'input tap 590 1248; input tap 590 1248; input tap 590 1248'
sleep 2
snap rapid
adb logcat -d -b crash
python3 ci/visual.py check
