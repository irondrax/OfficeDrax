#!/usr/bin/env bash
# Ende-zu-Ende-Test im Android-Emulator (CI): neues Dokument/Tabelle/Präsentation
# öffnen, als PDF exportieren, im Originalformat speichern, in die
# Desktop-Ansicht wechseln. Ergebnisse und Screenshots landen in ./emulator-results.
set -u
APK="$1"
PKG=de.irondrax.officedrax
OUT=emulator-results
mkdir -p "$OUT"

adb install -r -g "$APK" || exit 1
adb shell settings put global window_animation_scale 0 || true
adb shell settings put global transition_animation_scale 0 || true
adb shell dumpsys webviewupdate | grep -i "current webview package" | tee "$OUT/webview.txt" || true

status=0
for KIND in WORD CELL SLIDE; do
  echo "==== $KIND ===="
  adb shell am force-stop $PKG
  adb logcat -c
  adb shell am start -W -n $PKG/.EditorActivity \
    --es $PKG.NEW_KIND $KIND --es $PKG.AUTOTEST 1 >/dev/null
  result=TIMEOUT
  shot_mobile=0
  for i in $(seq 1 150); do
    sleep 2
    log=$(adb logcat -d -s OfficeDraxTest:*)
    if [ $shot_mobile = 0 ] && echo "$log" | grep -q "OFFICEDRAX_AUTOTEST opened"; then
      adb exec-out screencap -p > "$OUT/$KIND-mobile.png"
      shot_mobile=1
    fi
    if echo "$log" | grep -q "OFFICEDRAX_AUTOTEST DONE"; then result=DONE; break; fi
    if echo "$log" | grep -q "OFFICEDRAX_AUTOTEST FAIL"; then result=FAIL; break; fi
  done
  sleep 3
  adb exec-out screencap -p > "$OUT/$KIND-desktop.png"
  adb logcat -d > "$OUT/$KIND-logcat.txt"
  echo "--- Test-Log $KIND"
  adb logcat -d -s OfficeDraxTest:* | grep OFFICEDRAX
  echo "--- JS-Fehler/Warnungen $KIND (Auszug)"
  adb logcat -d -s OfficeDraxJS:W OfficeDrax:* OfficeDraxServer:* | tail -40
  echo "RESULT $KIND $result"
  log=$(adb logcat -d -s OfficeDraxTest:*)
  pdf_ok=$(echo "$log" | grep "autotest-pdf" | grep -c "magic=%PDF")
  native_ok=$(echo "$log" | grep "autotest-native" | grep -c "magic=PK")
  echo "CHECK $KIND pdf=$pdf_ok native=$native_ok"
  if [ "$result" != DONE ] || [ "$pdf_ok" = 0 ] || [ "$native_ok" = 0 ]; then status=1; fi
done
exit $status
