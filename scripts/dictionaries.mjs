// Rechtschreibung: Hunspell-Wörterbücher (Deutsch, Englisch) in die Engine einbauen.
//  - lädt fest vorgegebene Versionen aus der npm-Registry und prüft deren Prüfsumme
//  - legt sie als dictionaries/<Sprache>/<Sprache>.{aff,dic} samt Lizenz ab
//  - kürzt die Sprachliste der Engine auf das, was wirklich vorhanden ist (sonst sucht sie
//    vergeblich nach fehlenden Wörterbüchern)
// Aufruf: node dictionaries.mjs <www-Ordner>   (läuft auch aus postprocess-engine.mjs)
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import crypto from 'node:crypto';
import { pathToFileURL } from 'node:url';

const PACKAGES = [
  ['de_DE', 'dictionary-de', '3.0.0', 'sha512-0Xbq+YpWTscAL1e18aPPaqfG4goC2o9T595L/54v2OvOPC0/TJFFlclYanxuUoK73wutM5f9EgSuWGkvQXlOXw=='],
  ['de_AT', 'dictionary-de-at', '3.0.0', 'sha512-mCxRL8jOHITEuyN0BmvhlmSmHSpt37wFO0i78lS60IeBUiM901ERLUNWeF2ZS/+H4UvqiVLcLVN6zmOGKoPz2w=='],
  ['de_CH', 'dictionary-de-ch', '3.0.0', 'sha512-B1s1Go9GIfYkwZvlOFfXiB1BH1wFZPZhoADPvu45N1Q4qd5vAKMU1vH/x00j9p75ZQa6AB3XHbghOsPMQSVvMg=='],
  ['en_US', 'dictionary-en', '4.0.0', 'sha512-3NHnE1uq33ZE/CIwaZ6gqxa4BnglHnxeAcTM0GJ7cmtRGcvX9InMK/IqLtYcUMFCUpUNgybH+DzkqdgAo3F1zg=='],
  ['en_GB', 'dictionary-en-gb', '3.0.0', 'sha512-gU/dwC9xGYPh/0CCcmGNXO8OwSgOySAqevcSXxADCsgUD+tr6OJ52u7XaC7No7dNssvdUSfVjkzcqLrRZq3kPA=='],
];

// Sprachkennung (LCID) → Wörterbuch. Weitere Länder nutzen das nächstliegende.
const LANGUAGES = {
  1031: 'de_DE', 4103: 'de_DE', 3079: 'de_AT', 2055: 'de_CH', 5127: 'de_CH',
  1033: 'en_US', 4105: 'en_US', 2057: 'en_GB', 3081: 'en_GB', 5129: 'en_GB', 6153: 'en_GB', 7177: 'en_GB',
};

/** Dateien aus einem .tgz lesen (npm-Pakete: einfache Dateien unter „package/“). */
function untar(tgz) {
  const tar = zlib.gunzipSync(tgz);
  const files = {};
  for (let at = 0; at + 512 <= tar.length;) {
    const field = (from, len) => tar.toString('utf8', at + from, at + from + len).replace(/\0.*$/s, '').trim();
    const name = field(0, 100);
    if (!name) break;
    const size = parseInt(field(124, 12), 8) || 0;
    files[name] = tar.subarray(at + 512, at + 512 + size);
    at += 512 + Math.ceil(size / 512) * 512;
  }
  return files;
}

async function download(url) {
  for (let attempt = 1; ; attempt++) {
    try {
      const res = await fetch(url);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return Buffer.from(await res.arrayBuffer());
    } catch (e) {
      if (attempt >= 4) throw new Error(`${url}: ${e.message}`);
      await new Promise((r) => setTimeout(r, attempt * 2000));
    }
  }
}

export async function installDictionaries(out) {
  const root = path.join(out, 'dictionaries');
  fs.rmSync(root, { recursive: true, force: true });
  for (const [lang, name, version, integrity] of PACKAGES) {
    const tgz = await download(`https://registry.npmjs.org/${name}/-/${name}-${version}.tgz`);
    const hash = 'sha512-' + crypto.createHash('sha512').update(tgz).digest('base64');
    if (hash !== integrity) throw new Error(`Prüfsumme von ${name} stimmt nicht`);
    const files = untar(tgz);
    const dir = path.join(root, lang);
    fs.mkdirSync(dir, { recursive: true });
    for (const [from, to] of [['index.aff', `${lang}.aff`], ['index.dic', `${lang}.dic`], ['license', 'LICENSE.txt']]) {
      const data = files[`package/${from}`];
      if (!data || !data.length) throw new Error(`${name}: ${from} fehlt`);
      fs.writeFileSync(path.join(dir, to), data);
    }
    console.log(`Wörterbuch ${lang} (${name} ${version})`);
  }
  // Sprachliste der Engine; Silbentrennung (hyphen) hat keine Dateien und bleibt aus
  const list = '{' + Object.entries(LANGUAGES).map(([id, n]) => `${id}:{hyphen:!1,name:"${n}"}`).join(',') + '}';
  for (const app of ['word', 'slide', 'cell']) {
    const file = path.join(out, 'sdkjs', app, 'sdk-all-min.js');
    const code = fs.readFileSync(file, 'utf8');
    const at = /(AscCommon\.spellcheckGetLanguages=function\(\)\{return)\{(?:\s*\d+:\{[^{}]*\},?)+\}/;
    if (!at.test(code)) throw new Error(`${app}: Sprachliste der Rechtschreibung nicht gefunden`);
    fs.writeFileSync(file, code.replace(at, (_, head) => head + list));
  }
}

if (import.meta.url === pathToFileURL(process.argv[1] || '').href) await installDictionaries(process.argv[2]);
