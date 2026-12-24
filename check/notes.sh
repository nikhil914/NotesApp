. check/base.sh
view Trip.txt text/plain; shot t0
tapt "View" 2; adb shell input swipe 750 1500 750 700 300; sleep 1; shot t1; tapt "Translate with Google" 5; shot t2; texts dialog
tapt "Choose" 2; pick "Hindi"; shot t3; texts download
tapt "Download" 4; shot t3b; sleepuntil 'Open in a new tab'; sleep 1; shot t4; texts translated
tapt "Hindi" 2; shot t4b; tapt "Back" 2
tapt "Open in a new tab" 3; shot t5; texts newtab
view Trip.txt text/plain; adb shell input swipe 420 562 420 562 900; sleep 2; shot t6; texts selection; tapt "Translate" 4; sleepuntil 'text="Replace"' 5; sleep 2; shot t7; tapt "Replace" 3; shot t8; tapt "Undo" 2; shot t9; texts replaced
