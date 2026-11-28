> **Umgezogen:** OfficeDrax wird jetzt im eigenen Repository https://github.com/irondrax/OfficeDrax weiterentwickelt. Dort gibt es auch die Releases; der Updater der App sucht ab Version 1.0.25 dort.

# OfficeDrax

Office-App für Android (getestet für One UI / Android 15–17) zum **Anzeigen und Bearbeiten von
DOCX, XLSX, PPTX und PDF** – komplett offline auf dem Gerät.

| | |
|---|---|
| **Bearbeiten & speichern** | DOCX, XLSX, PPTX, ODT, ODS, ODP, RTF, TXT, CSV |
| **Öffnen (Speichern als OOXML)** | DOC, XLS, PPT sowie DOCM, DOTX, XLSM, XLTX, PPTM, PPSX, POTX |
| **PDF** | Lesen, Markieren (Textmarker, Unterstreichen, Durchstreichen), Stifte & Radierer, Kommentare, Textfelder, Stempel, „PDF bearbeiten“ (Text/Bilder/Formen). **Unterschriften**: mit dem Finger zeichnen oder als Bild (PNG, JPG …) importieren, lokal speichern und per Tippen einfügen – danach verschieben und an den Ecken skalieren. Gespeichert wird wieder als PDF. |
| **Apple Pages** | Nur Ansicht: Pages '09 exakt (eingebettete PDF-Vorschau), Pages 2013+ als nachgebautes Dokument (Text, Formate, Listen, Tabellen, Bilder; Seitenlayout nur ungefähr). „Speichern“ legt eine Word- oder PDF-Kopie an. |
| **Updates** | ⋮ › Updates: sucht im GitHub-Repository nach neuen Versionen, lädt und installiert sie (prüft Paket, Version und Signatur). Für das private Repository ist ein GitHub-Token mit „Contents: Read-only“ nötig (verschlüsselt gespeichert). Optional automatische Prüfung beim Start. |
| **Export** | PDF, sowie jedes der obigen Formate („Speichern unter …“) |
| **Ansicht** | Seitengetreue Darstellung (echtes Seitenlayout). Word und PowerPoint öffnen auf voller Bildschirmbreite; mit zwei Fingern lässt sich hineinzoomen (nicht kleiner als volle Breite). Keine Bildlaufleisten – gescrollt wird mit dem Finger. |
| **Weiteres** | Drucken (Android-Druckdienst), Teilen, „Nur lesen“-Modus, „Zuletzt verwendet“, „Öffnen mit …“ aus anderen Apps |

## Warum die Kompatibilität hoch ist

OfficeDrax rendert nicht selbst, sondern bettet die **ONLYOFFICE-Editoren** (sdkjs/web-apps)
und deren Formatkonverter **x2t** (als WebAssembly) ein – dieselbe Engine, die in ONLYOFFICE Docs
und den ONLYOFFICE-Desktop-Editoren arbeitet und auf die Microsoft-Office-Formate ausgelegt ist.
Dokumente werden seitengetreu (Seitenlayout wie in Word) dargestellt. Für exakte Zeilenumbrüche
liegen metrisch kompatible Schriften bei (z. B. Carlito für Calibri, Liberation für Arial/Times New Roman).

Die Engine stammt aus dem Projekt [ranuts/document](https://github.com/ranuts/document), das
ONLYOFFICE ohne Dokumentserver lauffähig macht. Die verwendete Version ist in `engine.lock` festgelegt.

## Installieren

1. Im Repository unter **Actions → „OfficeDrax APK“** den neuesten erfolgreichen Lauf öffnen.
2. Unter *Artifacts* **OfficeDrax-APK** herunterladen und entpacken.
3. Die `.apk` auf dem Handy öffnen und die Installation erlauben („Unbekannte Apps installieren“).

Updates lassen sich einfach darüber installieren (gleicher Signaturschlüssel).

## Als Standard-App festlegen

Startseite → ⋮ → **Als Standard-App festlegen** (oder die Karte auf der Startseite). OfficeDrax zeigt für
Word-, Excel- und PowerPoint-Dateien, welche App sie gerade öffnet, und führt mit einem Tipp in den
Android-Dialog „Öffnen mit“ – dort **OfficeDrax** und **Immer** wählen. Ist bereits eine andere App
Standard, öffnet OfficeDrax deren App-Infos, wo man unter „Als Standard festlegen“ die
Standardeinstellungen löscht; danach geht es automatisch weiter. (Android erlaubt Apps nicht, sich
selbst zur Standard-App zu machen.)

OfficeDrax erscheint auch dann in „Öffnen mit“, wenn eine App nur einen allgemeinen Dateityp
meldet (z. B. Anhänge als `application/octet-stream`) – entscheidend ist dann die Dateiendung.
Die Dateityp-Filter im Manifest erzeugt `tools/make_intent_filters.py`.

## Bedienung

- **Startseite:** „Neu erstellen“ (Dokument / Tabelle / Präsentation), „Zuletzt verwendet“ mit Filter,
  Knopf **Öffnen** (Android-Dateiauswahl, auch Google Drive, OneDrive usw.).
- **App-Leiste im Editor:** 💾 **Speichern** (schreibt in die Originaldatei zurück; DOC/XLS/PPT werden als
  DOCX/XLSX/PPTX gespeichert), 📄 **Als PDF speichern**, ⋮ Speichern unter …, Als PDF teilen, Datei teilen,
  Drucken, Nur lesen.
- **Werkzeugleiste:** Reiter je nach Dateiart – Word: Startseite, Einfügen, Layout, Verweise, Ansicht ·
  PowerPoint: Startseite, Einfügen, Design, Übergänge, Animation, Ansicht · Excel: Startseite, Einfügen,
  Layout, Formel, Daten, Ansicht. Die Leiste lässt sich mit dem Finger seitlich verschieben.
- **Fingergesten im Dokument:** Wischen = scrollen (mit Schwung), Tippen = Cursor setzen,
  zweimal Tippen = Wort markieren (in Tabellen: Zelle bearbeiten), lange drücken = Kontextmenü
  (Kopieren, Einfügen …), lange drücken und ziehen = markieren, zwei Finger = zoomen.
- Die Tastatur erscheint nur beim Tippen ins Dokument. Eine untere Statusleiste gibt es nicht
  (in Tabellen bleiben dort nur die Blattregister).
- **Einstellungen** (Startseite ⋮): Editor-Design (hell oder wie System).

## Selbst bauen

Voraussetzungen: JDK 17, Android SDK (compileSdk 36), Node.js ≥ 24, pnpm 11, git.

```bash
cd OfficeDrax
bash scripts/prepare-engine.sh     # lädt & baut die Editor-Engine nach app/src/main/assets/www
./gradlew assembleRelease          # APK: app/build/outputs/apk/release/app-release.apk
```

Die CI (`.github/workflows/officedrax.yml`) macht genau das und testet die APK anschließend in einem
Android-Emulator (Dokument/Tabelle/Präsentation öffnen → Oberfläche und Wischen prüfen → PDF-Export → Speichern).

### Signatur

Zum Signieren liegt `keystore/officedrax.jks` bei (Passwort `officedrax`), damit Updates ohne
Neuinstallation funktionieren. Wer einen eigenen, geheimen Schlüssel möchte, hinterlegt ihn als
Repository-Secrets `OFFICEDRAX_KEYSTORE_BASE64`, `OFFICEDRAX_KEYSTORE_PASSWORD`,
`OFFICEDRAX_KEY_ALIAS`, `OFFICEDRAX_KEY_PASSWORD` (danach einmal deinstallieren und neu installieren).

## Aufbau

```
app/src/main/java/de/irondrax/officedrax/
  MainActivity.kt      Startseite (Neu, Zuletzt verwendet, Öffnen, Einstellungen)
  EditorActivity.kt    Editor: WebView, Speichern/PDF/Drucken/Teilen
  AppServer.kt         liefert Engine & Dateien lokal an die WebView (kein Netzwerk)
  Formats.kt, Prefs.kt, RecentStore.kt, PdfPrintAdapter.kt
app/src/main/assets/officedrax/
  host.html, host.js   Brücke zwischen App und Editor (postMessage-Embed-API)
  inject.js            schlanke Oberfläche, Fingergesten (Scrollen/Zoomen), Download-Umleitung
  templates/           leere Vorlagen (A4, Calibri 11 / 16:9)
  test/                Beispieldateien mit Inhalt für den Emulator-Test
scripts/               Engine-Build, Nachbearbeitung, Emulator-Test
tools/sim/             lokale Simulation der App in Chromium (Oberfläche, Gesten, Ladezeit)
```

## Lizenz

OfficeDrax steht unter der **GNU AGPL-3.0** (siehe `LICENSE`), da es die AGPL-lizenzierten
ONLYOFFICE-Editoren enthält. ONLYOFFICE ist eine Marke der Ascensio System SIA; OfficeDrax ist kein
offizielles ONLYOFFICE-Produkt und steht in keiner Verbindung zu Ascensio System SIA oder Microsoft.
