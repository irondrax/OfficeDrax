# OfficeDrax

**Office für Android – Word, Excel, PowerPoint, PDF und Pages in einer App, komplett offline.**

[![Build](https://github.com/irondrax/OfficeDrax/actions/workflows/build.yml/badge.svg)](https://github.com/irondrax/OfficeDrax/actions/workflows/build.yml)
[![Neueste Version](https://img.shields.io/github/v/release/irondrax/OfficeDrax?label=Version)](https://github.com/irondrax/OfficeDrax/releases/latest)
[![Lizenz: AGPL-3.0](https://img.shields.io/badge/Lizenz-AGPL--3.0-blue)](LICENSE)

OfficeDrax öffnet und bearbeitet Microsoft-Office-Dokumente seitengetreu direkt auf dem Handy.
Dahinter steckt dieselbe Engine wie in den ONLYOFFICE-Editoren – sie ist auf die Office-Formate
ausgelegt und stellt Dokumente mit echtem Seitenlayout dar, so wie sie am PC aussehen.
Die Bedienung ist für Touchscreens gemacht (entwickelt und getestet auf einem Samsung Galaxy S24+
mit One UI). Dokumente verlassen das Gerät nie: Es gibt keinen Server, kein Konto und keine Werbung.

**[⬇ OfficeDrax.apk herunterladen](https://github.com/irondrax/OfficeDrax/releases/latest/download/OfficeDrax.apk)** · [Alle Versionen](https://github.com/irondrax/OfficeDrax/releases)

---

## Funktionen

### Word, Excel, PowerPoint
- **Bearbeiten und speichern:** DOCX, XLSX, PPTX, ODT, ODS, ODP, RTF, TXT, CSV
- **Öffnen** (gespeichert wird als DOCX/XLSX/PPTX): DOC, XLS, PPT sowie DOCM, DOTX, XLSM, XLTX, PPTM, PPSX, POTX
- Neue Dokumente, Tabellen und Präsentationen direkt auf der Startseite anlegen
- Werkzeugleiste mit den wichtigen Reitern (z. B. Startseite, Einfügen, Layout, Verweise, Ansicht) –
  mit dem Finger seitlich verschiebbar
- **Als PDF speichern**, teilen und drucken (Android-Druckdienst)

### Für den Touchscreen gemacht
- **Mobilansicht für Word:** Der Text wird an die Bildschirmbreite umbrochen und gut lesbar
  dargestellt – zwei Finger ändern die Schriftgröße. Das ist nur eine Ansicht: Seitengröße, Ränder
  und Layout der Datei bleiben unverändert. Umschalten im Reiter Ansicht (die Wahl wird gemerkt)
- Word und PowerPoint öffnen auf **voller Bildschirmbreite**, ohne Bildlaufleisten
- **An Text anpassen** (Word, standardmäßig an; Schalter im Reiter Ansicht): zoomt so weit, dass die
  Textspalte ohne die leeren Seitenränder die Bildschirmbreite füllt – wird der Schalter
  ausgeschaltet, merkt sich die App das
- Wischen mit Schwung, flüssiges Scrollen (volle Bildwiederholrate), Zoomen mit zwei Fingern
- Bei voller Breite verrutscht die Seite beim Scrollen nicht seitlich
- Eingeklappte Werkzeugleiste: ein aufgeklappter Reiter klappt beim Berühren des Dokuments wieder zu
- Tippen setzt den Cursor, doppelt tippen markiert das Wort, lange drücken öffnet sofort das
  Kontextmenü (mit kurzem Vibrieren), lange drücken und ziehen markiert; Tippen neben ein offenes
  Menü schließt es
- Schmale Titelleiste im Editor mit **Rückgängig/Wiederholen** (Speichern, PDF, Teilen … im Menü ⋮) –
  die Werkzeugleiste darunter nutzt die volle Breite
- **Vollbild** über die kleine Taste unten links: Titel- und Systemleisten verschwinden ganz
  (dieselbe Taste oder „Zurück“ beendet es)
- **Ersetzen** (Word, Excel, PowerPoint): Werkzeug im Reiter Startseite mit Dialog „Suchen“,
  „Ersetzen“ und „Alle ersetzen“, wahlweise mit Groß-/Kleinschreibung und ganzen Wörtern;
  die Suche im Dokument steht im Menü ⋮ („Im Dokument suchen“)
- Option **Kompakte Werkzeugleiste** (Einstellungen): die Werkzeugleiste nur so hoch wie ihre Knöpfe – etwas mehr Platz für das Dokument
- Option **Werkzeugleiste beim Scrollen einklappen** (Einstellungen): nach unten scrollen blendet sie
  aus, nach oben wieder ein – das Dokument nutzt dann die ganze Höhe
- **Seitenanzeige** in Word und PDF: kleine, halbtransparente Pille unten rechts („3 / 12“) –
  antippen öffnet „Gehe zu Seite“
- **Schnellscroll-Griff** am rechten Rand bei langen Dokumenten: beim Scrollen erscheint ein Griff,
  den man zieht, um schnell durch viele Seiten zu fahren; die Seitenanzeige zeigt dabei die Zielseite
- Die Tastatur erscheint nur, wenn ins Dokument getippt wird – Scrollen öffnet sie nie, und wer
  einen Bildlauf mit dem Finger anhält, setzt dabei keinen Cursor; Satzanfänge schreibt der Editor groß
  (auch mit SwiftKey und der Samsung-Tastatur kein Großschreiben jedes Wortes)

### PDF
- Lesen mit denselben Gesten; standardmäßig **an den Text angepasst** – die leeren Ränder der
  Seiten liegen außerhalb des Bildes (Schalter im Reiter Anzeigen, klappt auch bei Scans)
- **Seitenanzeige** unten rechts („2 / 7“)
- **Mobilansicht für PDF** (Reiter Anzeigen): der Text der Seiten als umbrochene Absätze, Schrift
  mit A−/A+ größer oder kleiner – ohne Bilder und Layout (bei eingescannten Seiten nicht möglich)
- **Markieren:** Textmarker, Unterstreichen, Durchstreichen
- **Zeichnen:** drei Stifte und Radierer – solange ein Stift aktiv ist, zeichnet ein Finger
- Kommentare, Textkommentare, Stempel und „PDF bearbeiten“ (Text, Bilder, Formen, Schwärzen) – im Reiter Startseite
- **Unterschriften:** mit dem Finger zeichnen oder als Bild (PNG, JPG, WebP …) importieren –
  der helle Hintergrund eines Fotos wird automatisch durchsichtig. Unterschriften bleiben nur auf
  dem Gerät gespeichert, werden per Tippen eingefügt und lassen sich mit dem Finger verschieben
  und vergrößern
- Gespeichert wird wieder als PDF; Markierungen sind echte PDF-Anmerkungen

### Apple Pages (nur ansehen)
- Pages '09: originalgetreue Anzeige über die eingebettete PDF-Vorschau
- Pages 2013 und neuer: Text, Formatierung, Überschriften, Listen, Tabellen und Bilder werden
  ausgelesen und als Dokument angezeigt (Seitenlayout ungefähr)
- „Speichern“ legt eine Word- oder PDF-Kopie an

### Und außerdem
- **Standard-App** für Office-, PDF- und Pages-Dateien – OfficeDrax erscheint auch dann unter
  „Öffnen mit“, wenn eine App nur einen allgemeinen Dateityp meldet (z. B. Mail-Anhänge)
- **Einstellungen** gesammelt hinter dem Zahnrad auf der Startseite; das Suchfeld auf der Startseite
  filtert „Zuletzt verwendet“ beim Tippen nach dem Namen
- **Design:** immer in den Office-Farben (Word blau, Excel grün, PowerPoint orange, PDF rot);
  Erscheinungsbild Hell, Dunkel, AMOLED (tiefschwarz) oder wie das System – die Dokumentseiten
  bleiben immer weiß und originalgetreu
- **Updates in der App:** Einstellungen › Updates sucht hier nach neuen Versionen und lädt nur die
  **Änderungen** (Delta-Update, meist wenige MB statt der ganzen APK): Der Patch wird mit der
  installierten App Byte für Byte zur neuen APK zusammengesetzt und per SHA-256, Paketname, Version
  und Signatur geprüft; klappt das nicht, wird die ganze APK geladen. Auf Wunsch automatische Prüfung
  beim Start
- **Dokumente scannen** mit der Kamera: Ränder werden erkannt, Seiten geradegerückt; mehrere Seiten
  ergeben ein PDF (nutzt den Scanner der Google Play-Dienste)
- **Vorlesen** von Word, PowerPoint und PDF mit natürlicher Stimme (Deutsch und Englisch, zehn
  Stimmen, Tempo wählbar). Der gelesene Absatz wird im Dokument gezeigt; läuft bei ausgeschaltetem
  Bildschirm weiter
- **Passwortschutz:** geschützte DOCX, XLSX, PPTX und PDF öffnen, ändern und wieder geschützt speichern;
  eigene Dokumente mit Passwort versehen (AES-256)
- **Ältere Versionen:** Beim Speichern hebt die App die bisherige Fassung auf (bis zu 20 je Dokument) –
  ansehen oder wiederherstellen
- **Favoriten** oben auf der Startseite und **Ordner** vom Handy oder aus der Cloud direkt in der App
- „Zuletzt verwendet“ mit Filter, „Nur lesen“-Modus, Teilen

## Installation

1. **[OfficeDrax.apk](https://github.com/irondrax/OfficeDrax/releases/latest/download/OfficeDrax.apk)**
   auf dem Handy herunterladen und öffnen.
2. Android fragt einmalig, ob der Browser bzw. Dateimanager „unbekannte Apps installieren“ darf – erlauben.
3. Spätere Versionen kommen bequem über **Einstellungen (Zahnrad) › Updates** in der App – dabei
   werden nur die Änderungen geladen.

Voraussetzung: Android 8.0 oder neuer. Die komplette Editor-Engine samt Schriften ist enthalten –
dafür funktioniert alles ohne Internet. Ausnahme: Die großen Schriften für chinesische, japanische,
koreanische und tibetische Zeichen (gut 130 MB) lädt die App erst, wenn ein Dokument sie braucht,
einmalig nach; danach stehen sie ebenfalls offline zur Verfügung.

**Als Standard-App festlegen:** Startseite → Zahnrad → *Als Standard-App festlegen*. OfficeDrax zeigt je
Dateiart, welche App sie gerade öffnet, und führt in den Android-Dialog „Öffnen mit“ – dort
**OfficeDrax** und **Immer** wählen. (Android erlaubt Apps nicht, sich selbst als Standard einzutragen.)

## Datenschutz

- Dokumente werden ausschließlich auf dem Gerät geöffnet, bearbeitet und gespeichert.
- Die Editor-Engine wird aus der App selbst geladen – es gibt keinen Dokumentserver.
- Internetverbindungen gibt es nur für die Update-Prüfung (GitHub-Releases dieses Repositorys;
  lässt sich unter Einstellungen › Updates abschalten) und für das einmalige Nachladen asiatischer
  Schriften sowie – erst nach Rückfrage – der Stimme zum Vorlesen (rund 129 MB von GitHub). Dabei wird
  nur die jeweilige Datei abgerufen – vom Dokument wird nichts übertragen.
- Vorgelesen wird komplett auf dem Gerät. Passwörter speichert die App nicht.
- Ältere Versionen liegen unverschlüsselt bzw. so wie die Originaldatei im privaten App-Speicher und
  lassen sich in den Einstellungen abschalten und löschen.
- Das Scannen übernimmt der Dokumentscanner der Google Play-Dienste; die Bilder werden laut Google auf
  dem Gerät verarbeitet. OfficeDrax selbst braucht dafür keine Kamera-Berechtigung.
- Unterschriften liegen im privaten App-Speicher und verlassen das Gerät nicht.

## Warum die Kompatibilität hoch ist

OfficeDrax rendert nicht selbst, sondern bettet die **ONLYOFFICE-Editoren** (sdkjs/web-apps) und
deren Formatkonverter **x2t** (WebAssembly) ein – dieselbe Engine wie in ONLYOFFICE Docs und den
ONLYOFFICE-Desktop-Editoren. Für exakte Zeilenumbrüche liegen metrisch kompatible Schriften bei
(z. B. Carlito für Calibri, Liberation für Arial/Times New Roman). Die Engine stammt aus dem Projekt
[ranuts/document](https://github.com/ranuts/document), das ONLYOFFICE ohne Dokumentserver lauffähig
macht; die verwendete Version ist in `engine.lock` festgelegt.

## Aufbau

```
app/src/main/java/de/irondrax/officedrax/
  MainActivity.kt        Startseite: Neu, Zuletzt verwendet, Öffnen, Design, Updates
  EditorActivity.kt      Editor: WebView, Speichern/PDF/Drucken/Teilen, Unterschriften
  OfficeWebView.kt       WebView mit angepasster Tastaturanbindung
  AppServer.kt           liefert Engine und Dateien lokal an die WebView
  FontStore.kt           lädt ausgelagerte CJK-Schriften bei Bedarf (geprüft per SHA-256)
  DeltaPatch.kt          Delta-Updates anwenden (Format: scripts/make-delta.py)
  DiagLog.kt             Fehlerbericht (Abstürze, Fehler) – ohne Dokumentinhalte und Dateinamen
  WebViewWarmup.kt       bereitet auf der Startseite die Editor-WebView vor (schnellerer Start)
  InjectScript.kt        setzt das eingespeiste Skript aus assets/officedrax/inject/ zusammen
  Design*.kt             Office-Farben und Erscheinungsbild
  Signature*.kt          Unterschriften zeichnen, importieren, speichern
  Updater.kt, UpdateSheet.kt   Update-Prüfung und Installation
  Formats.kt, DefaultApps.kt, Prefs.kt, RecentStore.kt, PdfPrintAdapter.kt
app/src/test/…           Unit-Tests (./gradlew testReleaseUnitTest): Delta-Updates, Update-Auswahl,
                         Formate, Schriftenliste, Fehlerbericht
app/src/main/assets/officedrax/
  host.html, host.js     Brücke zwischen App und Editor (postMessage-API)
  inject/*.js            eingespeistes Skript in Teilen (mobile Oberfläche, Gesten, volle Breite,
                         Tastatur, Menüs, PDF-Werkzeuge); Prüfung: node scripts/check-inject.mjs
  pages.js               Pages-Leser (ZIP, Snappy, Protobuf → DOCX/PDF)
  templates/, test/      leere Vorlagen und Testdateien für den Emulator-Test
scripts/                 Engine-Build, Nachbearbeitung, Emulator-Test
tools/                   Manifest-Generator, lokale Simulation in Chromium (tools/sim)
```

## Selbst bauen

Voraussetzungen: JDK 17, Android SDK (compileSdk 36), Node.js ≥ 24, pnpm 11, git.

```bash
bash scripts/prepare-engine.sh     # Editor-Engine laden und nach app/src/main/assets/www bauen
./gradlew assembleRelease          # APK: app/build/outputs/apk/release/app-release.apk
```

Ohne eigenen Signaturschlüssel wird mit dem Debug-Schlüssel signiert. Eine so gebaute APK lässt sich
nicht als Update über die offizielle Version installieren.

### Builds und Releases (CI)

Jeder Push auf `main` baut die APK, testet sie in einem Android-Emulator (Word/Excel/PowerPoint/PDF/
Pages öffnen, Gesten, volle Breite, PDF-Export, Speichern, Unterschrift, Updater) und veröffentlicht
sie als Release `v1.0.N` mit den Änderungen aus der Commit-Nachricht.

Der Signaturschlüssel liegt **nicht** im Repository, sondern in den Repository-Secrets
`OFFICEDRAX_KEYSTORE_BASE64`, `OFFICEDRAX_KEYSTORE_PASSWORD`, `OFFICEDRAX_KEY_ALIAS` und
`OFFICEDRAX_KEY_PASSWORD`. Fehlen sie, baut und testet die CI trotzdem, veröffentlicht aber nichts.

## Lizenz

OfficeDrax steht unter der **GNU AGPL-3.0** (siehe [LICENSE](LICENSE)), da es die AGPL-lizenzierten
ONLYOFFICE-Editoren enthält. ONLYOFFICE ist eine Marke der Ascensio System SIA; OfficeDrax ist kein
offizielles ONLYOFFICE-Produkt und steht in keiner Verbindung zu Ascensio System SIA, Microsoft oder Apple.

Rechtschreibprüfung: Die Hunspell-Wörterbücher werden beim Bauen aus npm geladen
(`scripts/dictionaries.mjs`). Deutsch: igerman98, © Björn Jacke, GPL-2.0 oder GPL-3.0. Englisch: SCOWL,
MIT/BSD. Die Lizenztexte liegen in der App neben den Wörterbüchern.

Vorlesen: [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0) mit der Stimme Supertonic 3
(© Supertone Inc., Modell unter OpenRAIL-M; wird von der App direkt aus dem Release von sherpa-onnx
geladen). Geschützte PDFs: [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache-2.0).
Scannen: ML Kit Document Scanner (Google, nicht quelloffen).
