mkdir -p out; P=com.redbrickdev.NoteRead
dump() { adb shell uiautomator dump /sdcard/u.xml > /dev/null; adb exec-out cat /sdcard/u.xml > out/u.xml; }
tap() {
  dump
  xy=$(python3 - "$1" <<'PY'
import re,sys
for n in re.findall(r'<node[^>]*>',open('out/u.xml').read()):
    if re.search(r'(text|content-desc)="%s"'%re.escape(sys.argv[1]),n):
        a=list(map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
)
  echo "tap $1: $xy"; [ -n "$xy" ] && adb shell input tap $xy; sleep 3; }
shot() { adb exec-out screencap -p > out/$1.png; }
texts() { dump; grep -oE '(text|content-desc)="[^"]+"' out/u.xml | tr '\n' ' '; echo; }
adb install androidApp/build/outputs/apk/release/androidApp-release.apk
adb logcat -c; adb shell am start -W -n $P/dev.nikhil.notepad.android.MainActivity; sleep 8
shot 1; texts
tap Menu; shot 2; texts; tap File; shot 3; tap "Sign in to sync…"; shot 4; tap "Sign in with Google"; sleep 8; shot 5; texts
adb shell dumpsys activity activities | grep ResumedActivity; adb shell input keyevent BACK; sleep 3; shot 6; texts
adb shell pidof $P && echo ALIVE
adb logcat -d | grep -E "FATAL|AndroidRuntime|CredMan|CredentialManager|GetSignIn" | tail -40
