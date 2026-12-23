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
cp androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk /tmp/p.apk; zip -qd /tmp/p.apk 'lib/x86_64/*'; $K/zipalign -f -P 16 4 /tmp/p.apk /tmp/phone.apk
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
adb install /tmp/r.apk; adb logcat -c
for f in moby.pdf moby.azw3 scan.pdf; do adb push check/$f /sdcard/Download/$f; done
adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null; sleep 4
view() { ID=$(adb shell content query --uri content://media/external/file --projection _id:_display_name | grep "$1" | sed 's/.*_id=\([0-9]*\).*/\1/' | head -1); echo "$1 id $ID" >> shots/taps.txt
adb shell am start -W -a android.intent.action.VIEW -t $2 --grant-read-uri-permission -d content://media/external/file/$ID $3 | tee -a shots/start.txt; sleep 6; }
view moby.pdf application/pdf "-n $A"; shot a1; texts pdf
for i in 1 2 3 4 5; do tapt "Next chapter" 1; done; sleep 2; shot a2; texts pdf-chapter
tapt "Show original pages" 4; shot a3
adb shell input tap 540 1200; adb shell input tap 540 1200; sleep 4; shot a4
adb shell input tap 540 1200; adb shell input tap 540 1200; sleep 3; adb shell input swipe 540 1700 540 500 300; sleep 3; shot a5
adb shell dumpsys meminfo dev.nikhil.notepad | grep -E 'TOTAL PSS|Native Heap' | head -3 >> shots/session.txt
tapt "Show as text" 3; shot a6
tapt "Read aloud" 4; tapt "Download" 6
for i in $(seq 1 40); do sleep 4; rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml > /dev/null; grep -q 'Download,\|Downloading\|Installing' u.xml || break; done
sleep 8; shot b1; texts pdf-reading; tapt "Show original pages" 4; shot b2; sleep 15; shot b3; texts pdf-reading-pages
sleep 2; adb shell am force-stop dev.nikhil.notepad; adb shell am start -W -n $A; sleep 6; shot b4; texts pdf-restart
view moby.azw3 application/octet-stream "-n $A"; for i in 1 2 3 4 5 6; do tapt "Next chapter" 1; done; sleep 1; shot c1; texts azw3; tapt "Read aloud" 8; shot c2; tapt "Stop reading" 2
tapt "Contents" 2; shot c3; tapt "Close" 1
view scan.pdf application/pdf "-n $A"; shot d1; tapt "Read aloud" 1; shot d2; texts scan
adb shell cmd package query-activities -a android.intent.action.VIEW -t application/pdf -d content://x/a.pdf | grep -i notepad >> shots/session.txt
adb shell cmd package query-activities -a android.intent.action.VIEW -t application/octet-stream -d content://x/a.b.azw3 | grep -i notepad >> shots/session.txt
adb logcat -d -b crash > shots/crash.txt
adb logcat -d | grep -E "AndroidRuntime|FATAL|pdfium|Pdfium|dev.nikhil|sherpa|onnx|NarrationService" | tail -120 > shots/log.txt
