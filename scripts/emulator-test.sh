#!/usr/bin/env bash
# Ende-zu-Ende-Test im Android-Emulator (CI): Dokument/Tabelle/Präsentation öffnen
# (leer und mit Inhalt), Oberfläche und Wischen prüfen, als PDF exportieren und im
# Originalformat speichern. Ergebnisse und Screenshots landen in ./emulator-results.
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
# Fall = Art:Quelle  (new = leere Vorlage, fixture = Testdatei mit Inhalt)
for CASE in WORD:new CELL:new SLIDE:new WORD:fixture CELL:fixture SLIDE:fixture; do
  KIND=${CASE%%:*}
  MODE=${CASE##*:}
  TAG="$KIND-$MODE"
  echo "==== $TAG ===="
  adb shell am force-stop $PKG
  adb logcat -c
  adb shell am start -W -n $PKG/.EditorActivity \
    --es $PKG.NEW_KIND $KIND --es $PKG.AUTOTEST $MODE >/dev/null
  result=TIMEOUT
  shot_mobile=0
  swiped=0
  for i in $(seq 1 150); do
    sleep 2
    log=$(adb logcat -d -s OfficeDraxTest:*)
    if [ $swiped = 0 ] && echo "$log" | grep -q "OFFICEDRAX_AUTOTEST state-before"; then
      # Mit dem Finger nach oben wischen (Dokument soll nach unten scrollen).
      adb shell input swipe 540 1750 540 950 350
      swiped=1
    fi
    if [ $shot_mobile = 0 ] && echo "$log" | grep -q "OFFICEDRAX_AUTOTEST state-after"; then
      adb exec-out screencap -p > "$OUT/$TAG-mobile.png"
      shot_mobile=1
    fi
    if echo "$log" | grep -q "OFFICEDRAX_AUTOTEST DONE"; then result=DONE; break; fi
    if echo "$log" | grep -q "OFFICEDRAX_AUTOTEST FAIL"; then result=FAIL; break; fi
  done
  adb logcat -d > "$OUT/$TAG-logcat.txt"
  echo "--- Test-Log $TAG"
  adb logcat -d -s OfficeDraxTest:* | grep OFFICEDRAX
  echo "--- JS-Fehler/Warnungen $TAG (Auszug)"
  adb logcat -d -s OfficeDraxJS:W OfficeDrax:* OfficeDraxServer:* | tail -40
  echo "RESULT $TAG $result"
  log=$(adb logcat -d -s OfficeDraxTest:*)
  pdf_ok=$(echo "$log" | grep "autotest-pdf" | grep -c "magic=%PDF")
  native_ok=$(echo "$log" | grep "autotest-native" | grep -c "magic=PK")
  pdf_bytes=$(echo "$log" | grep "autotest-pdf" | sed -n 's/.*bytes=\([0-9]*\).*/\1/p' | head -1)
  open_ms=$(echo "$log" | sed -n 's/.*openMs=\([0-9]*\).*/\1/p' | head -1)
  echo "CHECK $TAG pdf=$pdf_ok native=$native_ok pdf_bytes=${pdf_bytes:-0} openMs=${open_ms:-?}"
  if [ "$result" != DONE ] || [ "$pdf_ok" = 0 ] || [ "$native_ok" = 0 ]; then status=1; fi
  # Mit Inhalt muss das PDF Text und eingebettete Schriften enthalten.
  if [ "$MODE" = fixture ] && [ "${pdf_bytes:-0}" -lt 15000 ]; then echo "PDF zu klein für $TAG"; status=1; fi
  # Wischen muss das Dokument verschieben; linke Leiste und „Mehr“-Knopf dürfen nicht sichtbar sein.
  before_y=$(echo "$log" | grep "state-before" | sed -n 's/.*\\"y\\":\([0-9.]*\).*/\1/p' | head -1)
  after_y=$(echo "$log" | grep "state-after" | sed -n 's/.*\\"y\\":\([0-9.]*\).*/\1/p' | head -1)
  echo "CHECK $TAG scroll ${before_y:-?} -> ${after_y:-?}"
  if [ "$MODE" = fixture ]; then
    if [ -z "$after_y" ] || [ -z "$before_y" ] || ! awk "BEGIN{exit !($after_y > $before_y)}"; then
      echo "Wischen hat nicht gescrollt ($TAG)"; status=1
    fi
    if echo "$log" | grep "state-after" | grep -q '\\"leftMenu\\":true'; then echo "Linke Leiste sichtbar ($TAG)"; status=1; fi
    if echo "$log" | grep "state-after" | grep -q '\\"moreButton\\":true'; then echo "Mehr-Knopf sichtbar ($TAG)"; status=1; fi
    if echo "$log" | grep "state-after" | grep -q '\\"printButton\\":true'; then echo "Drucken-Knopf sichtbar ($TAG)"; status=1; fi
    if echo "$log" | grep "state-after" | grep -q '\\"copyButton\\":true'; then echo "Kopieren-Knopf sichtbar ($TAG)"; status=1; fi
    if echo "$log" | grep "state-after" | grep -q '\\"statusZoom\\":true'; then echo "Untere Leiste sichtbar ($TAG)"; status=1; fi
    if [ "$KIND" = CELL ] && ! echo "$log" | grep "state-after" | grep -q '\\"sheetTabs\\":true'; then echo "Blattregister fehlen ($TAG)"; status=1; fi
    if [ "$KIND" = WORD ] && ! echo "$log" | grep "state-after" | grep -q 'links.*view'; then echo "Reiter Verweise/Ansicht fehlen ($TAG)"; status=1; fi
    if [ "$KIND" = SLIDE ] && ! echo "$log" | grep "state-after" | grep -q 'transit.*animate.*view'; then echo "Reiter Übergänge/Animation/Ansicht fehlen ($TAG)"; status=1; fi
  fi
done
exit $status
