. check/base.sh
S() { adb shell wm size $1; adb shell wm density $2; adb shell settings put system font_scale $3; sleep 3; }
back() { adb shell input keyevent 4; sleep 2; }
front() { adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' >> shots/front.txt; }
adb shell am start -W -n $A; sleep 5
S 720x1280 360 2.0; tapt "View" 2; shot b4; texts view; back
view moby.azw3 application/octet-stream; tapt "More" 2; shot b8; back; adb shell input swipe 300 600 300 600 900; sleep 2; tapt "Edit text" 4; tapt "OK" 2; shot b7; back; shot b7b; back; back
front; back; front; shot c1; back; front
