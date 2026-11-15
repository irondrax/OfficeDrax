// Passt die gebaute Engine an den App-Betrieb an.
//  1. x2t.wasm liegt Brotli-komprimiert vor (Webserver liefern es mit
//     "Content-Encoding: br"). In der App gibt es keinen Webserver, daher
//     wird die Datei hier einmalig entpackt.
//  2. Schriftzuordnung: "Calibri" zeigt im Katalog nur auf den Normalschnitt
//     von Carlito (metrisch identisch). Fett/Kursiv werden ergänzt, damit
//     Word-Dokumente exakt so umbrechen wie in Microsoft Office.
//  3. Source-Maps entfernen (werden nicht gebraucht, sparen Platz).
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

const out = process.argv[2];
if (!out || !fs.existsSync(out)) {
  console.error('Aufruf: node postprocess-engine.mjs <www-Ordner>');
  process.exit(1);
}

// 1) x2t.wasm entpacken
const wasm = path.join(out, 'sdkjs/common/wasm/x2t/x2t.wasm.br');
if (!fs.existsSync(wasm)) {
  console.error('x2t.wasm.br nicht gefunden – hat sich die Engine-Struktur geändert?');
  process.exit(1);
}
let bytes = fs.readFileSync(wasm);
const isWasm = (b) => b[0] === 0x00 && b[1] === 0x61 && b[2] === 0x73 && b[3] === 0x6d;
if (!isWasm(bytes)) {
  bytes = zlib.brotliDecompressSync(bytes);
  if (!isWasm(bytes)) {
    console.error('x2t.wasm.br ist nach dem Entpacken kein WebAssembly');
    process.exit(1);
  }
  fs.writeFileSync(wasm, bytes);
  console.log(`x2t.wasm entpackt (${(bytes.length / 1048576).toFixed(1)} MB)`);
} else {
  console.log('x2t.wasm ist bereits entpackt');
}

// 2) Calibri -> Carlito (alle Schnitte)
const allFonts = path.join(out, 'sdkjs/common/AllFonts.js');
let fonts = fs.readFileSync(allFonts, 'utf8');
const row = (name) => new RegExp(`\\["${name}"((?:,-?\\d+){8})\\]`);
const carlito = fonts.match(row('Carlito'));
const calibri = fonts.match(row('Calibri'));
if (carlito && calibri) {
  fonts = fonts.replace(calibri[0], `["Calibri"${carlito[1]}]`);
  fs.writeFileSync(allFonts, fonts);
  console.log(`Calibri ${calibri[1]} -> ${carlito[1]}`);
} else {
  console.warn('Calibri/Carlito-Zeile nicht gefunden – Schriftzuordnung unverändert');
}

// 3) Source-Maps entfernen
let removed = 0;
const walk = (dir) => {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(p);
    else if (entry.name.endsWith('.map')) {
      fs.rmSync(p);
      removed++;
    }
  }
};
walk(out);
console.log(`${removed} Source-Maps entfernt`);

// Pflichtdateien prüfen
for (const f of ['editor.html', 'web-apps/apps/api/documents/api.js', 'sdkjs/common/AllFonts.js']) {
  if (!fs.existsSync(path.join(out, f))) {
    console.error(`Fehlt: ${f}`);
    process.exit(1);
  }
}
console.log('Engine bereit.');
