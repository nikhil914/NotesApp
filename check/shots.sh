. check/base.sh
hold() { adb shell input swipe $1 $2 $1 $2 900; sleep 2; }
view Player.kt text/plain; view Trip.txt text/plain; adb shell input keyevent 111; sleep 1; shot note; texts note
view Player.kt text/plain; tapt "Find" 2; adb shell input text player; sleep 2; shot find; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
view Player.kt text/plain; adb shell cmd uimode night yes; sleep 2; shot dark; adb shell cmd uimode night no; sleep 2
tapt "File" 2; tapt "Open web page" 3; adb shell input text "https://example.com/a-long-read"; sleep 1; shot web; adb shell input keyevent 4; sleep 1; tapt "Cancel" 1
view moby.azw3 application/octet-stream; for i in 1 2 3 4 5 6; do tapt "Next chapter" 1; done; shot chapter
hold 400 560; tapt "Highlight yellow" 2; adb shell input tap 540 1600; sleep 1; hold 500 1000; tapt "Highlight blue" 2; hold 500 1000; tapt "Note" 3; adb shell input text "Look%sthis%sup"; sleep 1; tapt "Save" 3; hold 300 1250; shot highlight; texts highlight
adb shell input tap 540 1650; sleep 1; tapt "Contents, bookmarks" 2; tapt "Highlights" 2; shot list; texts list; tapt "Close" 2
tapt "Search the book" 2; adb shell input text "whale"; sleep 1; adb shell input keyevent 66; sleep 5; shot search; texts search; adb shell input keyevent 4; sleep 1; tapt "Close" 1; 
tapt "Read aloud" 4; tapt "Download" 6; for i in $(seq 1 40); do sleep 4; rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml > /dev/null; grep -q 'Download,\|Downloading\|Installing' u.xml || break; done
sleep 10; shot listen; texts listen; adb shell input keyevent 3; sleep 4; adb shell dumpsys activity services dev.nikhil.notepad | grep -iE 'isForeground|foregroundServiceType' > shots/service.txt; adb shell dumpsys notification --noredact | grep -A3 'pkg=dev.nikhil' | head -8 >> shots/service.txt
adb shell am start -W -n $A; sleep 3; tapt "Stop reading" 3; tapt "Contents, bookmarks" 2; shot contents
