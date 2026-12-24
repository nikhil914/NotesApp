mkdir -p results
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules
sudo udevadm control --reload-rules; sudo udevadm trigger --name-match=kvm
export PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator
export ANDROID_AVD_HOME=$HOME/avd; mkdir -p $ANDROID_AVD_HOME
yes | sdkmanager "emulator" "platform-tools" "system-images;android-35;google_apis;x86_64" > /dev/null
echo no | avdmanager create avd -n t -k "system-images;android-35;google_apis;x86_64" -d pixel_6 --force
(emulator -avd t -memory 4096 -cores 4 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot > results/emu.log 2>&1 &)
timeout 280 adb wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'
sleep 8
K=$ANDROID_HOME/build-tools/$(ls $ANDROID_HOME/build-tools | sort -V | tail -1)
keytool -genkeypair -keystore /tmp/k.jks -storepass password -keypass password -alias a -keyalg RSA -dname CN=Notepad -validity 10000
$K/zipalign -f -P 16 4 androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk /tmp/r.apk
cp androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk /tmp/p.apk; zip -qd /tmp/p.apk 'lib/x86_64/*'; $K/zipalign -f -P 16 4 /tmp/p.apk results/phone-unsigned.apk
$K/apksigner sign --ks /tmp/k.jks --ks-pass pass:password /tmp/r.apk
ls -l /tmp/r.apk > results/sizes.txt; unzip -l /tmp/r.apk | grep '\.so' >> results/sizes.txt
shot() { adb exec-out screencap -p > results/$1.png; }
tapt() { rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; python3 - "$1" <<'P' > xy
import re,sys
for n in re.findall(r'<node [^>]*>', open('u.xml').read()):
    t=re.search(r' text="([^"]*)"',n).group(1); d=re.search(r'content-desc="([^"]*)"',n).group(1)
    if t.lower().startswith(sys.argv[1].lower()) or d.lower().startswith(sys.argv[1].lower()):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1)))); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
P
echo "$1 -> $(cat xy)" >> results/taps.txt; [ -s xy ] && adb shell input tap $(cat xy); sleep ${2:-2}; }
texts() { rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; echo "== $1" >> results/texts.txt; grep -oE '(text|content-desc)="[^"]+"' u.xml | cut -c1-160 >> results/texts.txt; }
A=dev.nikhil.notepad/dev.nikhil.notepad.android.MainActivity
adb shell wm size 1080x1920; adb shell wm density 420
adb install /tmp/r.apk; adb logcat -c
waitpage() { for i in $(seq 1 15); do sleep 2; rm -f u.xml; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull -q /sdcard/u.xml u.xml >/dev/null; grep -q 'Getting the page' u.xml || break; done; sleep 2; }
share() { adb shell "am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$2' -n $A" >> results/start.txt; waitpage; shot $1; texts $1; }
adb shell am start -W -n $A; sleep 5; tapt File 2; shot menu; tapt "Open web page" 2; adb shell input text "paulgraham.com/greatwork.html"; sleep 1; shot dialog; tapt "Open" 0; adb shell input keyevent 66; waitpage; shot typed; texts typed
share article "Lucid https://techcrunch.com/2026/12/23/inside-lucids-race-to-mass-produce-robotaxis-for-uber/"
adb shell input swipe 540 1500 540 500 300; sleep 2; shot article2
share book "https://www.gutenberg.org/files/1342/1342-h/1342-h.htm"
tapt "Contents and" 2; shot contents; adb shell input keyevent 4; sleep 1
share bad "https://nosuchhost.example/page"
share bad2 "https://nosuchhost.example/other"
adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
adb shell svc wifi disable; adb shell svc data disable; sleep 3
adb shell am force-stop dev.nikhil.notepad; adb shell am start -W -n $A; sleep 6; shot restored; texts restored
adb shell input keyevent 4; sleep 2; tapt File 2; tapt "Recent files" 2; texts recent; tapt "Inside" 5; shot offline; texts offline
adb logcat -d -b crash > results/crash.txt
