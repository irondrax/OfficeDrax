# Lokale Simulation

Stellt die App im Desktop-Chromium nach (gleiche Seiten wie in der WebView, Touch-Emulation
in S24+-Größe), um Oberfläche, Gesten und Ladezeit ohne Emulator zu prüfen.

Voraussetzung: Engine gebaut (`bash scripts/prepare-engine.sh`) und Playwright mit Chromium.

```bash
node tools/sim/shots.js            # öffnet DOCX/XLSX/PPTX, misst Ladezeit, Screenshots nach $TMPDIR
node tools/sim/gest.js docx        # Wischen, Zwei-Finger-Zoom, Tippen
node tools/sim/pinch.js docx       # Zoom-Vorschau: während/nach der Geste (THROTTLE=4 = langsames Gerät)
node tools/sim/save.js             # PDF-Export und Speichern
```
