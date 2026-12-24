. check/base.sh
waitpage() { for i in $(seq 1 15); do sleep 2; rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; grep -q 'Getting the page' u.xml || break; done; sleep 2; }
# A web page as a book, with a highlight, an edit and a translation on it.
adb shell "am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://www.gutenberg.org/files/1342/1342-h/1342-h.htm' -n $A" >> shots/start.txt; waitpage; tapt "Next chapter" 2; shot w1; texts web
adb shell input swipe 540 1250 540 1250 900; sleep 2; shot w2; texts selection
tapt "Highlight" 2; shot w3; texts highlighted
adb shell input tap 540 1700; sleep 1
adb shell input swipe 540 1250 540 1250 900; sleep 2; shot w4; texts second; tapt "Edit text" 3; shot w5; texts edit; adb shell input text "Changed"; sleep 1; shot w6; tapt "Save" 3; shot w6b; texts edited; adb shell input swipe 540 1400 540 1400 900; sleep 2; tapt "Note" 3; adb shell input text "Mine"; sleep 1; shot n1; tapt "Save" 3; shot n2
tapt "More" 2; shot w7; texts bookmenu; tapt "Translate with Google" 5; tapt "Choose" 2; pick "Hindi"; tapt "Download" 5
for i in $(seq 1 40); do rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; grep -q "Downloading\|Download, about" u.xml || break; sleep 2; done; shot w8; texts ready
python3 - <<'P' > xy
import re
c=[]
for n in re.findall(r'<node [^>]*>', open('u.xml').read()):
    if re.search(r' text="Translate"',n): c.append(list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1)))))
if c: a=c[-1]; print((a[0]+a[2])//2,(a[1]+a[3])//2)
P
[ -s xy ] && adb shell input tap $(cat xy); sleepuntil 'text="Powered by Google Translate"' 15; sleep 2; shot w9; texts translated
adb shell am force-stop dev.nikhil.notepad; adb shell am start -W -n $A; sleep 6; shot r1; texts restored
adb shell input keyevent 4; sleep 2; tapt "View" 2; adb shell input swipe 750 1500 750 500 300; sleep 1; tapt "About" 2; shot r2; texts about; tapt "Close" 2
view moby.azw3 application/octet-stream; shot m1; view Trip.txt text/plain; shot t1; texts trip
cp check/service.mp4 shots/
