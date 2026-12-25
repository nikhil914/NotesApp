. check/base.sh
crashes() { adb logcat -d -b crash > shots/crash.txt; adb logcat -d | grep -E "FATAL EXCEPTION|NoSuchMethodError" >> shots/crash.txt; }
trap crashes EXIT
page() { adb shell "am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$1' -n $A" >> shots/start.txt; for i in $(seq 1 15); do sleep 2; rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; grep -q 'Getting the page' u.xml || break; done; sleep 2; }
adb shell am start -W -n $A >> shots/start.txt; sleep 6; shot s1; texts start
page https://www.paulgraham.com/avg.html; shot p1; texts page1
page https://www.gutenberg.org/files/1342/1342-h/1342-h.htm; shot p2; texts page2
tapt "Next chapter" 3; adb shell input swipe 540 1250 540 1250 900; sleep 2; shot h1; tapt "Highlight" 2; shot h2; texts highlight
view moby.azw3 application/octet-stream; shot m1; texts moby
tapt "Close the book" 3; view Trip.txt text/plain; adb shell input tap 540 900; sleep 1; adb shell input text "hello"; sleep 2; shot t1; texts trip
adb shell input keyevent 67; adb shell input keyevent 4; sleep 1; shot t2
if [ $API -ge 29 ]; then
  adb shell cmd overlay enable com.android.internal.display.cutout.emulation.tall; adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton; sleep 4; shot e1
fi
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot e2
view moby.azw3 application/octet-stream; shot e3
adb shell settings put system user_rotation 0; sleep 3; shot e4
adb shell pidof $P >> shots/start.txt
