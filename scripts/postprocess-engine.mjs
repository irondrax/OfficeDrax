// Passt die gebaute Engine an den App-Betrieb an.
//  1. x2t.wasm liegt Brotli-komprimiert vor (Webserver liefern es mit
//     "Content-Encoding: br"). In der App gibt es keinen Webserver, daher
//     wird die Datei hier einmalig entpackt.
//  2. Schriftzuordnung: "Calibri" zeigt im Katalog nur auf den Normalschnitt
//     von Carlito (metrisch identisch). Fett/Kursiv werden ergänzt, damit
//     Word-Dokumente exakt so umbrechen wie in Microsoft Office.
//  3. Source-Maps entfernen (werden nicht gebraucht, sparen Platz).
//  4. Verkleinern: Übersetzungen außer Deutsch/Englisch, KI-Laufzeit (wllama) und
//     Teile der Webseite, die die App nie lädt, entfernen.
//  5. Große Schriften für Chinesisch/Japanisch/Koreanisch/Tibetisch auslagern: Sie liegen
//     nicht in der APK, sondern als Download in einem GitHub-Release; die App lädt sie nur,
//     wenn ein Dokument sie braucht (fonts-ondemand.json beschreibt sie).
//  6. Wörterbücher für die Rechtschreibprüfung (dictionaries.mjs).
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import crypto from 'node:crypto';
import { installDictionaries } from './dictionaries.mjs';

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

// 4) Verkleinern
const KEEP_LANG = new Set(['de', 'en']);
const sizeOf = (p) => {
  const st = fs.statSync(p);
  if (!st.isDirectory()) return st.size;
  return fs.readdirSync(p).reduce((a, n) => a + sizeOf(path.join(p, n)), 0);
};
let freed = 0;
const drop = (p) => {
  if (!fs.existsSync(p)) return;
  freed += sizeOf(p);
  fs.rmSync(p, { recursive: true, force: true });
};
// a) Übersetzungen: in jedem Ordner "locale" nur de*/en* behalten
const langOf = (name) => {
  const m = name.match(/^([a-z]{2,3})(?:[-_][A-Za-z]{2,4})?(?=[._]|$)/);
  return m ? m[1] : null;
};
const pruneLocales = (dir, inLocale) => {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      pruneLocales(p, inLocale || entry.name === 'locale');
    } else if (inLocale) {
      const lang = langOf(entry.name);
      if (lang && !KEEP_LANG.has(lang)) drop(p);
    }
  }
};
pruneLocales(path.join(out, 'web-apps'), false);
// b) KI-Laufzeit (lokales Sprachmodell der Webseite) – die App nutzt sie nicht
for (const name of fs.readdirSync(path.join(out, 'assets'))) {
  if (/^wllama.*\.wasm$/.test(name)) drop(path.join(out, 'assets', name));
}
// c) Webseite: übersetzte Landingpages, Hilfe; Visio-Editor (die App öffnet keine Visio-Dateien)
for (const d of ['de', 'es', 'ja', 'ko', 'pt', 'zh-CN', 'help', 'social', 'web-apps/apps/visioeditor']) {
  drop(path.join(out, d));
}
console.log(`Verkleinert: ${(freed / 1048576).toFixed(1)} MB entfernt`);

// 5) CJK-Schriften auslagern
const extraDir = process.argv[3];
if (extraDir) {
  const window = {};
  // eslint-disable-next-line no-eval
  eval(fs.readFileSync(allFonts, 'utf8').replace(/^﻿/, ''));
  const files = window.__fonts_files;
  const names = {};
  for (const r of window.__fonts_infos) {
    for (let k = 1; k < 9; k += 2) if (r[k] >= 0) (names[r[k]] ||= new Set()).add(r[0]);
  }
  const CJK_NAME = /UKai|UMing|WenQuanYi|^FZ|LiSu|Takao|Noto (Sans|Serif) (KR|JP|SC|TC|CJK)|Nanum|Tibetan|FangSong|KaiTi|NSimSun|SimSun|SimHei|Microsoft YaHei|YouYuan|XiaoBiaoSong|^ST(Caiyun|Hupo|Liti|Xihei|Xingkai|Xinwei|Fangsong|Kaiti|Song|Zhongsong)$|Baekmuk|UnBatang|IPA[PE]?(Gothic|Mincho)/;
  const CJK_CHARS = /[\u3000-\u9fff\uac00-\ud7af]/;
  const CJK = { test: (n) => CJK_NAME.test(n) || CJK_CHARS.test(n) };
  fs.rmSync(extraDir, { recursive: true, force: true });
  fs.mkdirSync(extraDir, { recursive: true });
  const moved = [];
  files.forEach((f, i) => {
    const fam = [...(names[i] || [])];
    const p = path.join(out, 'fonts', f);
    if (!fam.length || !fs.existsSync(p) || !fam.every((n) => CJK.test(n))) return;
    const data = fs.readFileSync(p);
    moved.push({ file: f, size: data.length, sha256: crypto.createHash('sha256').update(data).digest('hex'), fonts: fam });
    fs.renameSync(p, path.join(extraDir, f));
  });
  // Release-Name aus dem Inhalt: gleiche Schriften → gleicher Download
  const tag = 'fonts-' + crypto.createHash('sha256').update(JSON.stringify(moved)).digest('hex').slice(0, 12);
  fs.writeFileSync(path.join(out, 'fonts-ondemand.json'), JSON.stringify({ tag, files: moved }));
  fs.writeFileSync(path.join(extraDir, 'TAG'), tag);
  const mb = moved.reduce((a, m) => a + m.size, 0) / 1048576;
  console.log(`${moved.length} Schriften (${mb.toFixed(1)} MB) ausgelagert → Release ${tag}`);
}

// 6) Wörterbücher
await installDictionaries(out);

// Pflichtdateien prüfen
for (const f of ['editor.html', 'web-apps/apps/api/documents/api.js', 'sdkjs/common/AllFonts.js', 'dictionaries/de_DE/de_DE.dic']) {
  if (!fs.existsSync(path.join(out, f))) {
    console.error(`Fehlt: ${f}`);
    process.exit(1);
  }
}
console.log('Engine bereit.');
