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
adb install /tmp/r.apk; adb logcat -c
adb push check/moby-dick.epub /sdcard/Download/moby-dick.epub
adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null; sleep 4
ID=$(adb shell content query --uri content://media/external/file --projection _id:_display_name | grep moby-dick | sed 's/.*_id=\([0-9]*\).*/\1/' | head -1); echo "id $ID" >> shots/taps.txt
adb shell am start -W -a android.intent.action.VIEW -t application/epub+zip --grant-read-uri-permission -d content://media/external/file/$ID -n $A | tee shots/start.txt
sleep 6; shot a1
for i in 1 2 3 4; do tapt "Next chapter" 1; done; sleep 1; shot a2
tapt "Read aloud" 4; shot a3
tapt "Download" 6; shot a4
for i in $(seq 1 40); do sleep 4; rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml > /dev/null; grep -q 'Download,\|Downloading\|Installing' u.xml || break; done; echo "download took about $((i*5)) s" >> shots/taps.txt
shot a5; sleep 6; shot a6; texts reading; sleep 8; shot a7
adb shell dumpsys media_session | grep -A25 'dev.nikhil' | head -50 > shots/session.txt
adb shell dumpsys activity services dev.nikhil.notepad | grep -E 'isForeground|types=' >> shots/session.txt
adb shell dumpsys audio | grep -iE 'dev.nikhil|USAGE_MEDIA' | tail -8 >> shots/session.txt
adb shell dumpsys meminfo dev.nikhil.notepad | grep -E 'TOTAL PSS|Native Heap' | head -3 >> shots/session.txt
adb shell cmd statusbar expand-notifications; sleep 2; shot b1; adb shell cmd statusbar collapse; sleep 1
adb shell input keyevent 3; sleep 1; adb shell input keyevent 26; sleep 25; echo "== screen off" >> shots/session.txt
adb shell dumpsys media_session | grep -m3 -E 'state=PlaybackState' >> shots/session.txt
adb shell input keyevent 26; sleep 2; shot b2; adb shell input keyevent 82; sleep 1
adb shell am start -W -n $A; sleep 3; shot b3; texts after-screen-off
adb shell cmd media_session dispatch pause; sleep 2; shot b4; adb shell cmd media_session dispatch play; sleep 3; texts resumed
tapt "Voices" 3; shot c1; adb shell input swipe 540 1700 540 700 300; sleep 1; shot c2; tapt "Close" 1
tapt "Stop reading" 2; tapt "Add bookmark" 1; tapt "Page look" 2; tapt "Sepia" 2; shot c3; tapt "Close" 1; shot c4
sleep 2; adb shell am force-stop dev.nikhil.notepad; adb shell am start -W -n $A; sleep 5; shot c5; texts restart
tapt "Read aloud" 6; shot c6; tapt "Voices" 2; tapt "English (United States) 2" 4; tapt "Close" 1; shot c7; texts device-voice; tapt "Contents" 2; tapt "Bookmarks" 1; shot c8; tapt "Close" 1
adb shell input keyevent 4; sleep 2; shot d1; adb shell input tap 540 900; sleep 2
adb shell input text 'The%squick%sfox%sran.%sIt%swas%slate.%sNobody%ssaw%sit%sgo.'; sleep 1; adb shell input keyevent 122; adb shell input keyevent 4; sleep 1
tapt "View" 1; shot d2; tapt "Read aloud" 5; shot d3; texts editor
sleep 12; texts finished; adb shell dumpsys activity services dev.nikhil.notepad | grep -c NarrationService >> shots/session.txt
adb logcat -d -b crash > shots/crash.txt
adb logcat -d | grep -E "AndroidRuntime|FATAL|dev.nikhil|sherpa|onnx|NarrationService" | tail -120 > shots/log.txt
