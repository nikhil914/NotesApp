IMAGE="system-images;android-35;google_apis;x86_64"
. check/base.sh
hold() { adb shell input swipe $1 $2 $1 $2 900; sleep 2; }
view Player.kt text/plain; view Trip.txt text/plain; adb shell input keyevent 111; sleep 1; shot note
view Player.kt text/plain; tapt "Find" 2; adb shell input text player; sleep 2; shot find; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
adb shell input tap 700 1330; sleep 1; adb shell input keyevent 4; adb shell cmd uimode night yes; sleep 2; shot dark; adb shell cmd uimode night no; sleep 2
tapt "File" 2; tapt "Open web page" 3; adb shell input text "https://example.com/a-long-read"; sleep 1; shot web; adb shell input keyevent 4; sleep 1; tapt "Cancel" 1
view moby.azw3 application/octet-stream; for i in 1 2 3 4 5 6; do tapt "Next chapter" 1; done
hold 150 545; shot s1; adb shell input swipe 270 600 480 740 1500; sleep 2; shot s2; tapt "Highlight yellow" 2; adb shell input tap 540 1690; sleep 1
hold 540 970; shot s3; tapt "Highlight blue" 2; hold 540 970; tapt "Note" 3; adb shell input text "Look%sthis%sup"; sleep 1; tapt "Save" 3; shot plain; hold 300 1330; shot highlight
adb shell input tap 540 1690; sleep 1; tapt "Contents, bookmarks" 2; tapt "Highlights" 2; shot list; tapt "Close" 2
tapt "Read aloud" 4; tapt "Download" 6; for i in $(seq 1 40); do sleep 4; rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml > /dev/null; grep -q 'Download,\|Downloading\|Installing' u.xml || break; done
sleep 14; shot listen; sleep 4; shot listen2
