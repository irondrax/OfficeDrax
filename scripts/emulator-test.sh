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
# Fehler-/„reagiert nicht“-Dialoge des Systems (z. B. vom überlasteten Launcher) unterdrücken –
# sie würden sich über die App legen und Wischgesten abfangen.
adb shell settings put global hide_error_dialogs 1 || true
# Bildschirmtastatur auch bei „Hardware-Tastatur“ des Emulators zeigen (für die Tastaturprüfung)
adb shell settings put secure show_ime_with_hard_keyboard 1 || true
adb shell dumpsys webviewupdate | grep -i "current webview package" | tee "$OUT/webview.txt" || true

status=0

# ---- Wird OfficeDrax zum Öffnen angeboten? (Liste „Öffnen mit“ bzw. Standard-App)
check_offer() { # Beschreibung, erwartet (yes/no), Pfad, MIME
  out=$(adb shell cmd package query-activities --brief -a android.intent.action.VIEW -d "content://com.example.files$3" -t "$4" 2>&1)
  if echo "$out" | grep -q "$PKG/"; then got=yes; else got=no; fi
  echo "OFFER $1: $got (erwartet $2)"
  if [ "$got" != "$2" ]; then status=1; fi
}
check_offer "Word (DOCX)" yes /Download/Bericht.docx application/vnd.openxmlformats-officedocument.wordprocessingml.document
check_offer "Excel (XLSX)" yes /Download/Liste.xlsx application/vnd.openxmlformats-officedocument.spreadsheetml.sheet
check_offer "PowerPoint (PPTX)" yes /Download/Folien.pptx application/vnd.openxmlformats-officedocument.presentationml.presentation
check_offer "Word alt (DOC)" yes /Download/Alt.doc application/msword
check_offer "Bildschirmpraesentation (PPSX)" yes /x/Show.ppsx application/vnd.openxmlformats-officedocument.presentationml.slideshow
check_offer "Makro-Dokument (DOCM)" yes /x/Makro.docm application/vnd.ms-word.document.macroEnabled.12
check_offer "DOCX als octet-stream" yes /Download/Bericht.final.v2.docx application/octet-stream
check_offer "XLSX als octet-stream, Grossbuchstaben" yes /0/WhatsApp/LISTE.XLSX application/octet-stream
check_offer "PPTX als zip" yes /mail/att/Folien.pptx application/zip
check_offer "PDF" yes /Download/Vertrag.pdf application/pdf
check_offer "PDF als octet-stream" yes /Download/Scan.2024.PDF application/octet-stream
check_offer "Apple Pages" yes /Download/Brief.pages application/vnd.apple.pages
check_offer "Apple Pages als octet-stream" yes /Download/Brief.pages application/octet-stream
check_offer "ZIP-Archiv (darf nicht)" no /Download/Archiv.zip application/zip
check_offer "Bild (darf nicht)" no /DCIM/Foto.jpg image/jpeg
# Fall = Art:Quelle  (new = leere Vorlage, fixture = Testdatei mit Inhalt)
# Letzter Fall: Design „AMOLED + Mobilansicht“ (bleibt danach gesetzt, daher zuletzt).
for CASE in WORD:new CELL:new SLIDE:new WORD:fixture CELL:fixture SLIDE:fixture WORD:variant CELL:variant SLIDE:variant PDF:fixture WORD:locked PDF:locked WORD:pages WORD:fixture:AMOLED:MOBILE; do
  KIND=${CASE%%:*}
  rest=${CASE#*:}
  MODE=${rest%%:*}
  DESIGN=""
  case "$rest" in *:*) DESIGN=${rest#*:} ;; esac
  TAG="$KIND-$MODE${DESIGN:+-${DESIGN%%:*}}"
  echo "==== $TAG ===="
  adb shell am force-stop $PKG
  adb logcat -c
  adb shell am start -W -n $PKG/.EditorActivity \
    --es $PKG.NEW_KIND $KIND --es $PKG.AUTOTEST $MODE ${DESIGN:+--es $PKG.TEST_DESIGN $DESIGN} >/dev/null
  result=TIMEOUT
  shot_mobile=0
  swiped=0
  for i in $(seq 1 150); do
    sleep 2
    log=$(adb logcat -d -s OfficeDraxTest:*)
    if [ $swiped = 0 ] && echo "$log" | grep -q "OFFICEDRAX_AUTOTEST state-before"; then
      # Mit dem Finger nach oben wischen (Dokument soll nach unten scrollen).
      adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
      # leicht schräg: bei voller Breite darf sich die Seite dabei nicht seitlich verschieben
      adb shell input swipe 600 1750 470 950 350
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
  # PDFs werden wieder als PDF gespeichert – mit eingefügter Unterschrift (Bild mit Transparenz).
  if [ "$KIND" = PDF ]; then
    native_ok=$(echo "$log" | grep "autotest-native" | grep -c "magic=%PDF")
    smask=$(echo "$log" | grep "autotest-native" | sed -n 's/.*smask=\([0-9]*\).*/\1/p' | head -1)
    echo "CHECK $TAG signatur: $(echo "$log" | grep -c "signature-inserted") eingefuegt, smask=${smask:-?}"
    if ! echo "$log" | grep -q "signature-inserted"; then echo "Unterschrift nicht eingefuegt ($TAG)"; status=1; fi
    if [ "${smask:-0}" -lt 1 ]; then echo "Unterschrift nicht im gespeicherten PDF ($TAG)"; status=1; fi
  fi
  # Varianten (DOCM/XLTX/PPSX) werden als DOCX/XLSX/PPTX gespeichert.
  if [ "$MODE" = variant ] && ! echo "$log" | grep "autotest-native" | grep -q "name=Beispiel\.\(docx\|xlsx\|pptx\) "; then
    echo "Variante nicht als OOXML gespeichert ($TAG)"; status=1
  fi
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
    if [ "$KIND" != CELL ]; then
      # Word/PowerPoint: keine Bildlaufleiste, beim Öffnen exakt volle Breite, Seite bündig links.
      # Word (Seitenansicht) und PDF: standardmäßig „An Text anpassen“ – Textspalte füllt die Breite.
      sb=$(echo "$log" | grep "state-before" | sed -n 's/.*\\"scrollbar\\":\([0-9]*\).*/\1/p' | head -1)
      z=$(echo "$log" | grep "state-before" | sed -n 's/.*\\"zoom\\":\([0-9.]*\).*/\1/p' | head -1)
      fz=$(echo "$log" | grep "state-before" | sed -n 's/.*\\"fitZoom\\":\([0-9.]*\).*/\1/p' | head -1)
      pl=$(echo "$log" | grep "state-before" | sed -n 's/.*\\"pageLeft\\":\(-\{0,1\}[0-9.]*\).*/\1/p' | head -1)
      textfit=0
      if { [ "$KIND" = WORD ] || [ "$KIND" = PDF ]; } && [ -z "$DESIGN" ]; then
        textfit=1
        tfz=$(echo "$log" | grep "state-before" | sed -n 's/.*\\"textFitZoom\\":\([0-9.]*\).*/\1/p' | head -1)
        echo "CHECK $TAG an-text-anpassen=$(echo "$log" | grep "state-before" | grep -o 'textFit\\":[a-z]*' | head -1) textFitZoom=${tfz:-?}"
        if ! echo "$log" | grep "state-before" | grep -q 'textFit\\":true'; then echo "„An Text anpassen“ nicht aktiv ($TAG)"; status=1; fi
        fz=$tfz
      fi
      echo "CHECK $TAG scrollbar=${sb:-?} zoom=${z:-?} fit=${fz:-?} pageLeft=${pl:-?}"
      if [ "${sb:-1}" != 0 ]; then echo "Bildlaufleiste sichtbar ($TAG)"; status=1; fi
      if [ -z "$z" ] || [ -z "$fz" ] || ! awk "BEGIN{d=$z-$fz; if (d<0) d=-d; exit !(d < 0.5)}"; then echo "Nicht auf voller Breite geöffnet ($TAG)"; status=1; fi
      if [ "$textfit" = 0 ] && { [ -z "$pl" ] || ! awk "BEGIN{d=$pl; if (d<0) d=-d; exit !(d < 2)}"; }; then echo "Seite nicht bündig ($TAG)"; status=1; fi
      pl2=$(echo "$log" | grep "state-after" | sed -n 's/.*\\"pageLeft\\":\(-\{0,1\}[0-9.]*\).*/\1/p' | head -1)
      echo "CHECK $TAG pageLeft nach schraegem Wischen=${pl2:-?}"
      [ "$textfit" = 1 ] && pl2=$(awk "BEGIN{print ${pl2:-999} - ${pl:-0}}")
      if [ -z "$pl2" ] || ! awk "BEGIN{d=$pl2; if (d<0) d=-d; exit !(d < 2)}"; then echo "Seite seitlich verschoben ($TAG)"; status=1; fi
    fi
    if [ "$KIND" = CELL ] && ! echo "$log" | grep "state-after" | grep -q '\\"sheetTabs\\":true'; then echo "Blattregister fehlen ($TAG)"; status=1; fi
    if [ "$KIND" = WORD ] && ! echo "$log" | grep "state-after" | grep -q 'links.*view'; then echo "Reiter Verweise/Ansicht fehlen ($TAG)"; status=1; fi
    if [ "$KIND" = WORD ] && ! echo "$log" | grep "state-after" | grep -q 'textFitButton\\":true'; then echo "Knopf „An Text anpassen“ fehlt ($TAG)"; status=1; fi
    if [ "$KIND" = WORD ] && ! echo "$log" | grep "state-after" | grep -q 'mobileButton\\":true'; then echo "Knopf „Mobilansicht“ im Reiter Ansicht fehlt ($TAG)"; status=1; fi
    if { [ "$KIND" = WORD ] || [ "$KIND" = PDF ]; } && [ -z "$DESIGN" ] && [ "$MODE" != pages ]; then
      pi=$(echo "$log" | grep "state-after" | sed -n 's/.*\\"pageInfo\\":\\"\([0-9]*\/[0-9]*\)\\".*/\1/p' | head -1)
      echo "CHECK $TAG seitenanzeige=${pi:-keine}"
      if [ -z "$pi" ]; then echo "Seitenanzeige fehlt ($TAG)"; status=1; fi
    fi
    # Rückgängig/Wiederholen sitzen in der Titelleiste der App, nicht mehr in der Werkzeugleiste
    if echo "$log" | grep "state-after" | grep -q 'undoInToolbar\\":true'; then echo "Rückgängig noch in der Werkzeugleiste ($TAG)"; status=1; fi
    # Werkzeugleiste darf unten nicht abgeschnitten sein
    if echo "$log" | grep "state-after" | grep -q 'headerClipped\\":true'; then echo "Werkzeugleiste unten abgeschnitten ($TAG)"; status=1; fi
    gap=$(echo "$log" | grep "state-after" | grep -o 'tabsGap\\":[0-9-]*' | tail -1 | grep -o '[0-9-]*$')
    if [ -n "$gap" ] && [ "$gap" -gt 12 ]; then echo "Lücke rechts neben den Reitern: ${gap}px ($TAG)"; status=1; fi
    # Suchen und Ersetzen: Knopf neben der Lupe (Word, Excel, PowerPoint)
    if [ "$KIND" != PDF ] && ! echo "$log" | grep "state-after" | grep -q 'replaceButton\\":true'; then echo "Knopf „Ersetzen“ fehlt ($TAG)"; status=1; fi
    if [ "$KIND" = SLIDE ] && ! echo "$log" | grep "state-after" | grep -q 'transit.*animate.*view'; then echo "Reiter Übergänge/Animation/Ansicht fehlen ($TAG)"; status=1; fi
    if [ "$KIND" = PDF ] && ! echo "$log" | grep "state-after" | grep -q 'mobileButton\\":true'; then echo "Knopf „Mobilansicht“ (PDF) fehlt ($TAG)"; status=1; fi
    if [ "$KIND" = PDF ] && ! echo "$log" | grep "state-after" | grep -q 'textFitButton\\":true'; then echo "Knopf „An Text anpassen“ (PDF) fehlt ($TAG)"; status=1; fi
    if [ "$KIND" = PDF ] && ! echo "$log" | grep "state-after" | grep -q '"comment'; then echo "Reiter Kommentar fehlt ($TAG)"; status=1; fi
  fi
  if [ "$TAG" = WORD-fixture ]; then
    # Einmal ins Dokument tippen – schon das erste Tippen muss die Tastatur verbinden;
    # deren automatische Großschreibung muss aus sein.
    adb shell input tap 540 1500; sleep 4
    adb logcat -d -s OfficeDraxJS:* OfficeDraxIme:* | grep -E '\[kbd\]|showKeyboard' | tail -12
    adb exec-out screencap -p > "$OUT/$TAG-keyboard.png"
    adb shell dumpsys input_method | grep -iE "inputType|mServedView|mInputShown|imeOptions" | head -8
    adb logcat -d -s OfficeDraxIme:* | tail -3
    # Tippen ins Dokument muss die Tastatur über die App anfordern
    kb=$(adb logcat -d -s OfficeDraxIme:* | grep -c "showKeyboard")
    echo "CHECK $TAG tastatur angefordert: ${kb}x"
    if [ "${kb:-0}" -lt 1 ]; then echo "Tippen fordert keine Tastatur an ($TAG)"; status=1; fi
    ime=$(adb logcat -d -s OfficeDraxIme:* | grep "caps=off" | tail -1)
    echo "CHECK $TAG tastatur: ${ime:-keine Verbindung}"
    # 0x1000/0x2000/0x4000 = automatische Großschreibung (Zeichen/Wörter/Sätze)
    itype=$(echo "$ime" | sed -n 's/.*inputType=0x\([0-9a-f]*\).*/\1/p')
    # Im Emulator ist oft keine Bildschirmtastatur aktiv – dann nur Hinweis, kein Fehler.
    if [ -z "$itype" ]; then echo "Tastatur verbindet sich nach dem Tippen nicht ($TAG)"; status=1
    elif [ $(( 0x$itype & 0x7000 )) -ne 0 ]; then echo "Großschreibung der Tastatur noch an ($TAG)"; status=1; fi
  fi
  if [ "$MODE" = locked ]; then
    # Geschützte Datei öffnen und beim Speichern wieder verschlüsseln
    lock=$(echo "$log" | grep "relocked" | tail -1)
    echo "CHECK $TAG $(echo "$log" | grep -o "unlocked [a-z]*" | head -1), ${lock#*AUTOTEST }"
    if ! echo "$log" | grep -q "unlocked true"; then echo "Geschützte Datei nicht entsperrt ($TAG)"; status=1; fi
    if ! echo "$lock" | grep -q "state=LOCKED wrong=false right=true"; then echo "Gespeicherte Datei nicht geschützt ($TAG)"; status=1; fi
  fi
  if [ "$MODE" = pages ]; then
    # Pages wird in Word übersetzt und schreibgeschützt angezeigt.
    echo "CHECK $TAG $(echo "$log" | grep -o "converted [a-z]*" | head -1)"
    if ! echo "$log" | grep -q "converted docx"; then echo "Pages nicht umgewandelt ($TAG)"; status=1; fi
  fi
  if [ -n "$DESIGN" ]; then
    # Editor-Oberfläche AMOLED (schwarz), Kopfzeile in Word-Blau mit voller Deckkraft.
    if ! echo "$log" | grep "state-after" | grep -q 'uiTheme\\":\\"theme-night'; then echo "AMOLED-Design nicht aktiv ($TAG)"; status=1; fi
    hdr=$(echo "$log" | grep "state-after" | sed -n 's/.*\\"header\\":\\"\([^\\]*\)\\".*/\1/p' | head -1)
    echo "CHECK $TAG header=${hdr:-?}"
    if [ -z "$hdr" ] || ! echo "$hdr" | grep -q "43, 87, 154"; then echo "Kopfzeile nicht in Word-Blau ($TAG)"; status=1; fi
    # Werkzeugleiste auf voller Breite (moderne Themes rücken sie sonst ein)
    if ! echo "$log" | grep "state-after" | grep -q 'toolbarPad\\":\\"0px'; then echo "Werkzeugleiste eingerückt ($TAG)"; status=1; fi
    # In der Mobilansicht gibt es keine Seiten – keine Seitenanzeige
    if ! echo "$log" | grep "state-after" | grep -q 'pageInfo\\":null'; then echo "Seitenanzeige in der Mobilansicht sichtbar ($TAG)"; status=1; fi
    # Mobilansicht (Word): Text an die Bildschirmbreite umbrochen
    if ! echo "$log" | grep "state-after" | grep -q 'mobileView\\":true'; then echo "Mobilansicht nicht aktiv ($TAG)"; status=1; fi
    echo "CHECK $TAG mobilansicht=$(echo "$log" | grep "state-after" | grep -o 'mobileView\\":[a-z]*' | head -1)"
  fi
done

# Vorlesen: Stimme laden, auspacken, zwei Sätze sprechen (Dienst und Benachrichtigung inklusive).
adb shell am force-stop $PKG
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity --ez $PKG.TEST_SPEECH true >/dev/null
speech=""
for i in $(seq 1 120); do
  sleep 3
  speech=$(adb logcat -d -s OfficeDraxTest:* | grep -E "OFFICEDRAX_SPEECH (ENDE|Failed)" | tail -1)
  [ -n "$speech" ] && break
  adb shell pidof $PKG >/dev/null || break
done
adb logcat -d -s OfficeDraxTest:* | grep OFFICEDRAX_SPEECH
echo "CHECK vorlesen: ${speech#*OFFICEDRAX_SPEECH }"
if ! echo "$speech" | grep -q "ENDE satz=1 fehler=null.*rate=44100"; then
  echo "Vorlesen funktioniert nicht"; status=1
  adb logcat -d | grep -E "AndroidRuntime|sherpa|DEBUG|FATAL|Vorlesen|SpeechService" | tail -60
fi

# Updater: neueste Version im (privaten) Repository finden und Download-Link auflösen.
if [ -n "${UPDATE_TOKEN:-}" ]; then
  adb shell am force-stop $PKG
  adb logcat -c
  adb shell am start -W -n $PKG/.MainActivity --es $PKG.TEST_UPDATE_TOKEN "$UPDATE_TOKEN" >/dev/null
  upd=""
  for i in $(seq 1 20); do
    sleep 2
    upd=$(adb logcat -d -s OfficeDraxTest:* | grep "OFFICEDRAX_UPDATE" | tail -1)
    [ -n "$upd" ] && break
  done
  echo "CHECK updater: ${upd#*OFFICEDRAX_UPDATE }"
  # Das Repository muss erreichbar sein; gibt es dort schon ein Release, muss auch der Download klappen.
  if ! echo "$upd" | grep -qE "result=(UpToDate|Available) "; then
    echo "Updater erreicht das Repository nicht"; status=1
  elif echo "$upd" | grep -qE "latest=[0-9]+" && ! echo "$upd" | grep -qE "download=30[27]"; then
    echo "Updater findet keinen Download"; status=1
  fi
else
  echo "HINWEIS: kein Token für die Updater-Prüfung"
fi

# Delta-Update: aus der installierten APK und einem Patch eine andere APK (das vorige Release)
# Byte für Byte zusammensetzen – dieselbe Logik wie beim echten Update.
PREV=$(mktemp -d)
if curl -sfL -o "$PREV/prev.apk" "https://github.com/${GITHUB_REPOSITORY:-irondrax/OfficeDrax}/releases/latest/download/OfficeDrax.apk" &&
   python3 scripts/make-delta.py "$APK" "$PREV/prev.apk" 0 0 "$PREV/delta-test.odpatch"; then
  want=$(sha256sum "$PREV/prev.apk" | cut -d' ' -f1)
  ext=/sdcard/Android/data/$PKG/files
  adb shell mkdir -p "$ext" >/dev/null 2>&1
  if adb push "$PREV/delta-test.odpatch" "$ext/delta-test.odpatch" >/dev/null 2>&1; then
    adb shell am force-stop $PKG
    adb logcat -c
    adb shell am start -W -n $PKG/.MainActivity --ez $PKG.TEST_DELTA true >/dev/null
    dl=""
    for i in $(seq 1 30); do
      sleep 2
      dl=$(adb logcat -d -s OfficeDraxTest:* | grep "OFFICEDRAX_DELTA" | tail -1)
      [ -n "$dl" ] && break
    done
    echo "CHECK delta: ${dl#*OFFICEDRAX_DELTA } (erwartet sha=$want)"
    if ! echo "$dl" | grep -q "ok sha=$want"; then echo "Delta-Update setzt die APK nicht korrekt zusammen"; status=1; fi
    adb shell rm -f "$ext/delta-test.odpatch" >/dev/null 2>&1
  else
    echo "HINWEIS: Patch konnte nicht aufs Gerät kopiert werden – Delta-Test übersprungen"
  fi
else
  echo "HINWEIS: kein voriges Release oder Patch-Erzeugung fehlgeschlagen – Delta-Test übersprungen"
fi
rm -rf "$PREV"

# Automatische Sicherung: tippen, App in den Hintergrund, Prozess beenden – der Text muss wieder da sein.
recovery_wait() { # Muster
  for i in $(seq 1 45); do
    sleep 2
    line=$(adb logcat -d -s OfficeDraxTest:* | grep "$1" | tail -1)
    [ -n "$line" ] && return 0
  done
  return 1
}
start_recovery() {
  adb shell am start -W -n $PKG/.EditorActivity --es $PKG.NEW_KIND WORD --es $PKG.AUTOTEST recovery >/dev/null
}
adb shell am force-stop $PKG
adb logcat -c
start_recovery
recovery_wait "recovery-edited" || { echo "Sicherung: Text nicht eingefügt"; status=1; }
sleep 1
adb shell input keyevent KEYCODE_HOME
if recovery_wait "recovery-saved ok=true"; then echo "CHECK sicherung angelegt"; else echo "Keine automatische Sicherung angelegt"; status=1; fi
# 1. Android beendet den Prozess im Hintergrund und baut den Editor beim Zurückkehren neu auf
sleep 3
adb shell am kill $PKG
sleep 2
echo "CHECK sicherung prozess nach am kill: $(adb shell pidof $PKG || echo beendet)"
adb logcat -c
start_recovery
recovery_wait "recovered via=" || true
echo "CHECK sicherung neustart: ${line#*OFFICEDRAX_AUTOTEST }"
if ! echo "$line" | grep -q "via=neustart dirty=true.*NEU1"; then echo "Text nach dem Neustart des Editors verloren"; status=1; fi
# 2. App ganz beendet: Wiederherstellen über die Startseite
adb shell am force-stop $PKG
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity --ez $PKG.TEST_RECOVERY true >/dev/null
recovery_wait "recovered via=" || true
echo "CHECK sicherung startseite: ${line#*OFFICEDRAX_AUTOTEST }"
if ! echo "$line" | grep -q "via=liste dirty=true.*NEU1"; then echo "Text über die Startseite nicht wiederhergestellt"; status=1; fi
# 3. Rückfrage auf der Startseite (Bildschirmfoto)
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity >/dev/null
sleep 4
adb exec-out screencap -p > "$OUT/recovery.png"
adb shell pm clear $PKG >/dev/null

# Startseite ohne Dialog (Bildschirmfoto fürs Log).
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity >/dev/null
sleep 4
adb exec-out screencap -p > "$OUT/home.png"

# Ordner-Ansicht (leer öffnet sie die Ordnerauswahl des Systems – das Bild zeigt, was der Nutzer sieht)
adb shell am force-stop $PKG
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity --ez $PKG.TEST_FOLDERS true >/dev/null
sleep 6
adb exec-out screencap -p > "$OUT/folders-picker.png"
adb shell input keyevent KEYCODE_BACK; sleep 3
adb exec-out screencap -p > "$OUT/folders.png"
if adb shell dumpsys activity activities | grep -qE "Resumed[A-Za-z]*:? .*$PKG/.FolderActivity" && ! adb logcat -d | grep -q "FATAL EXCEPTION"; then echo "CHECK ordner ok"
else echo "Ordner-Ansicht nicht aktiv"; status=1; adb logcat -d | grep -A15 "FATAL EXCEPTION" | head -40; fi

# Startseite mit geöffnetem Design-Dialog (Bildschirmfoto fürs Log).
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --ez $PKG.SHOW_DESIGN true >/dev/null
sleep 4
adb exec-out screencap -p > "$OUT/design-sheet.png"
if adb shell dumpsys activity activities | grep -qE "Resumed[A-Za-z]*:? .*$PKG"; then echo "CHECK design-sheet ok"; else echo "Startseite mit Design-Dialog nicht aktiv"; status=1; fi

# Einstellungsmenü der Startseite (Bildschirmfoto fürs Log)
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity --ez $PKG.SHOW_SETTINGS true >/dev/null
sleep 4
adb exec-out screencap -p > "$OUT/settings-sheet.png"
if adb shell dumpsys activity activities | grep -qE "Resumed[A-Za-z]*:? .*$PKG"; then echo "CHECK settings-sheet ok"; else echo "Startseite mit Einstellungen nicht aktiv"; status=1; fi

# Von Hand gestarteter Lauf: neue Ansichten zusätzlich ins Log (die Artefakte sind nicht überall abrufbar)
if [ "${GITHUB_EVENT_NAME:-}" != pull_request ]; then
  for shot in home folders settings-sheet; do
    echo "BILD $shot ANFANG"; base64 "$OUT/$shot.png"; echo "BILD $shot ENDE"
  done
fi
exit $status
