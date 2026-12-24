. check/base.sh
view moby.azw3 application/octet-stream; for i in 1 2 3 4 5 6; do tapt "Next chapter" 1; done
shot b0; tapt "More" 2; shot b0b; tapt "Translate with Google" 5; tapt "Choose" 2; pick "Hindi"; shot b1; texts bookdialog
tapt "Download" 5; sleepuntil 'Show the original' 1; for i in $(seq 1 40); do rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; grep -q "Downloading\|Download, about" u.xml || break; sleep 2; done; shot b1b
python3 - <<'P' > xy
import re
s=open('u.xml').read(); c=[]
for n in re.findall(r'<node [^>]*>', s):
    if re.search(r' text="Translate"',n): c.append(list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1)))))
a=c[-1]; print((a[0]+a[2])//2,(a[1]+a[3])//2)
P
adb shell input tap $(cat xy)
S=$(date +%s); sleep 3; shot b2; sleepuntil 'text="Powered by Google Translate"' 60; echo "chapter took $(( $(date +%s)-S )) s" >> shots/taps.txt; shot b3; texts book
adb shell input swipe 540 1400 540 500 300; sleep 2; shot b4
tapt "Change" 4; tapt "Show the original" 2; shot b6; tapt "Close" 2; shot b7
adb shell input swipe 540 700 540 700 900; sleep 2; shot b7b; tapt "Translate" 5; shot b7c; texts selection; tapt "Close" 2; adb shell input tap 540 1500; sleep 1
adb shell svc wifi disable; adb shell svc data disable; sleep 3; tapt "Next chapter" 8; shot b8; texts offline
tapt "Show original" 3; shot b9; texts original
