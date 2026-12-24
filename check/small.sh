. check/base.sh
S() { adb shell wm size $1; adb shell wm density $2; adb shell settings put system font_scale $3; sleep 3; }
back() { adb shell input keyevent 4; sleep 2; }
front() { adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' >> shots/front.txt; }
# Without a connection from the start.
adb shell svc wifi disable; adb shell svc data disable; sleep 3
adb shell am start -W -n $A; sleep 5; shot a1; texts first; adb shell input text "Typed%soffline"; sleep 1
S 720x1280 360 2.0; shot b1; texts large; tapt "File" 2; shot b2; texts file; back; tapt "Edit" 2; shot b3; back; tapt "View" 2; shot b4; back
view moby.azw3 application/octet-stream; for i in 1 2 3; do tapt "Next chapter" 1; done; shot b5; texts book
adb shell input swipe 300 600 300 600 900; sleep 2; shot b6; texts menu; tapt "Edit text" 3; shot b7; back; back
tapt "More" 2; shot b8; tapt "Translate with Google" 4; tapt "Choose" 2; shot b9; tapt "Hindi" 2; tapt "Download" 5; shot b10; texts offlinetranslate; back; back
tapt "Read aloud" 4; shot b11; tapt "Download" 6; shot b12; texts offlinevoices; back
front; back; front; shot c1; back; front
adb shell am start -W -n $A; sleep 3; shot c2; texts again
tapt "File" 2; tapt "Open web page" 3; adb shell input text "example.com/x"; sleep 1; adb shell input keyevent 66; sleep 5; shot c3; texts offlineweb; back; back
S 720x1280 320 1.0; adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3; shot d1; texts land; adb shell settings put system user_rotation 0; sleep 3; shot d2; texts port
view moby.azw3 application/octet-stream; adb shell settings put system user_rotation 1; sleep 3; shot d3; texts landbook; adb shell settings put system user_rotation 0; sleep 2
S 480x800 240 1.3; shot e1; tapt "More" 1; shot e2; back
S 1600x2560 320 1.0; shot f1; adb shell settings put system user_rotation 1; sleep 3; shot f2
adb shell am kill dev.nikhil.notepad; adb shell am start -W -n $A; sleep 4; shot f3
adb shell appops get dev.nikhil.notepad > shots/appops.txt; adb shell dumpsys package dev.nikhil.notepad | grep -E 'permission|versionCode|targetSdk|flags' > shots/package.txt
