mkdir -p out; P=com.redbrickdev.NoteRead; M=$P/dev.nikhil.notepad.android.MainActivity
dump() { adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1; adb exec-out cat /sdcard/u.xml > out/u.xml; }
tap() {
  dump
  xy=$(python3 - "$1" <<'PY'
import re,sys
for n in re.findall(r'<node[^>]*>',open('out/u.xml').read()):
    if re.search(r'(text|content-desc)="%s"'%re.escape(sys.argv[1]),n):
        a=list(map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
)
  echo "tap $1: $xy"; [ -n "$xy" ] && adb shell input tap $xy; sleep 2; }
texts() { dump; echo "TEXTS $(grep -oE '(text|content-desc)="[^"]+"' out/u.xml | tr '\n' ' ' | cut -c1-900)"; }
top() { echo "TOP $(adb shell dumpsys activity activities | grep -m1 topResumedActivity) pid=$(adb shell pidof $P)"; }
begin() { echo "=== $1"; adb shell am force-stop $P; adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $M > /dev/null; sleep 5
  tap File; tap "Sign in to sync…"; tap "Sign in with Google"; sleep 7; top; }
end() { sleep 4; top; texts; sleep 12; echo "LATER"; texts; }
adb install androidApp/build/outputs/apk/release/androidApp-release.apk > /dev/null
adb logcat -c
ready() { for i in $(seq 30); do dump; grep -q 'Forgot email\|Create account' out/u.xml && break; sleep 3; done; top; }
begin "back"; ready; adb shell input keyevent BACK; sleep 2; adb shell dumpsys activity activities | grep -m1 topResumedActivity | grep -q gms && adb shell input keyevent BACK; end
tap Log; texts; tap Close
adb shell pm clear $P > /dev/null
begin "opened again from its icon"; ready; adb shell input keyevent HOME; sleep 2; adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $M; end
adb root > /dev/null; sleep 4; echo "=== the log"; adb shell cat /data/data/$P/no_backup/sync-log.txt | sed 's/^/LOG /' | tail -n 330
adb logcat -d | grep -E "FATAL|E AndroidRuntime|CredMan|CredentialManager|HiddenActivity|GetSignIn|CredProv" | tail -40
