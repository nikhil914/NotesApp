mkdir -p shots
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules
sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
export PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator
export ANDROID_AVD_HOME=$HOME/avd; mkdir -p $ANDROID_AVD_HOME
yes | sdkmanager "emulator" "platform-tools" "system-images;android-35;google_apis;x86_64" > /dev/null
echo no | avdmanager create avd -n t -k "system-images;android-35;google_apis;x86_64" -d pixel_6 --force
(emulator -avd t -memory 4096 -cores 4 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot > shots/emu.log 2>&1 &)
timeout 280 adb wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'
sleep 8
K=$ANDROID_HOME/build-tools/$(ls $ANDROID_HOME/build-tools | sort -V | tail -1)
keytool -genkeypair -keystore /tmp/k.jks -storepass password -keypass password -alias a -keyalg RSA -dname CN=Notepad -validity 10000
$K/zipalign -f -P 16 4 androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk /tmp/r.apk
$K/apksigner sign --ks /tmp/k.jks --ks-pass pass:password /tmp/r.apk
ls -l /tmp/r.apk > shots/sizes.txt; unzip -l /tmp/r.apk | grep '\.so' >> shots/sizes.txt
shot() { adb exec-out screencap -p > shots/$1.png; }
tapt() { rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; python3 - "$1" <<'P' > xy
import re,sys
for n in re.findall(r'<node [^>]*>', open('u.xml').read()):
    t=re.search(r' text="([^"]*)"',n).group(1); d=re.search(r'content-desc="([^"]*)"',n).group(1)
    if t.lower().startswith(sys.argv[1].lower()) or d.lower().startswith(sys.argv[1].lower()):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1)))); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
P
echo "$1 -> $(cat xy)" >> shots/taps.txt; [ -s xy ] && adb shell input tap $(cat xy); sleep ${2:-2}; }
texts() { rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; echo "== $1" >> shots/texts.txt; grep -oE '(text|content-desc)="[^"]+"' u.xml | cut -c1-160 >> shots/texts.txt; }
A=dev.nikhil.notepad/dev.nikhil.notepad.android.MainActivity
ls -l androidApp/build/outputs/bundle/release androidApp/build/outputs/apk/release > shots/sizes.txt
adb shell wm size 1080x1920; adb shell wm density 420
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0930
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false
adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 -e mobile hide
adb install /tmp/r.apk; adb logcat -c
for f in moby.azw3 Trip.txt; do adb push check/$f /sdcard/Download/$f; done
adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null; sleep 4
sleepuntil() { for i in $(seq 1 ${2:-40}); do rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; grep -q "$1" u.xml && break; sleep 4; done; echo "wait $1: $i" >> shots/taps.txt; }
pick() { for i in $(seq 1 12); do rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; grep -q "text=\"$1\"" u.xml && break; adb shell input swipe 540 1400 540 800 400; sleep 1; done; tapt "$1" 3; }
view() { ID=$(adb shell content query --uri content://media/external/file --projection _id:_display_name | grep "$1" | sed 's/.*_id=\([0-9]*\).*/\1/' | head -1); echo "$1 id $ID" >> shots/taps.txt
adb shell am start -W -a android.intent.action.VIEW -t $2 --grant-read-uri-permission -d content://media/external/file/$ID -n $A | tee -a shots/start.txt; sleep 6; }

view Trip.txt text/plain; shot t0
adb logcat -d | grep -iE 'mlkit|datatransport|firebase' > shots/before-first-use.txt
tapt "View" 2; adb shell input swipe 750 1500 750 700 300; sleep 1; shot t1; tapt "Translate with Google" 4; shot t2; texts dialog
tapt "To" 2; tapt "Choose" 2; pick "Hindi"; shot t3; texts download
tapt "Download" 5; sleepuntil 'Open in a new tab'; sleep 2; shot t4; texts translated
tapt "Open in a new tab" 3; shot t5; texts newtab
view Trip.txt text/plain; adb shell input swipe 400 700 400 700 900; sleep 2; shot t6; texts selection; tapt "Translate" 5; sleepuntil 'text="Replace"' 5; shot t7; tapt "Replace" 3; shot t8; texts replaced
view moby.azw3 application/octet-stream; for i in 1 2 3 4 5 6; do tapt "Next chapter" 1; done
shot b0; tapt "Translate with Google" 5; shot b1; texts bookdialog; tapt "Translate" 1; 
python3 - <<'P' > xy
import re
s=open('u.xml').read(); c=[]
for n in re.findall(r'<node [^>]*>', s):
    if re.search(r' text="Translate"',n): c.append(list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1)))))
a=c[-1]; print((a[0]+a[2])//2,(a[1]+a[3])//2)
P
adb shell input tap $(cat xy); sleep 4; shot b2; sleepuntil 'text="Powered by Google Translate"' 60; shot b3; texts book
adb shell input swipe 540 1400 540 500 300; sleep 2; shot b4
tapt "Next chapter" 5; shot b5; tapt "Translate with Google" 4; tapt "Show the original" 2; shot b6; tapt "Close" 2; shot b7
adb shell svc wifi disable; adb shell svc data disable; sleep 3; tapt "Next chapter" 8; shot b8; texts offline
tapt "Translate with Google" 4; tapt "Show original" 3; shot b9
adb logcat -d -b crash > shots/crash.txt; adb logcat -d | grep -iE 'mlkit|datatransport|firebase|translate' | tail -80 > shots/log.txt
