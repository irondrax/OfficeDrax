// Setzt das Einspeise-Skript aus assets/officedrax/inject/*.js zusammen (wie die App) und prüft
// die Syntax. Aufruf: node scripts/check-inject.mjs [Ausgabedatei]
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '..');
const dir = path.join(root, 'app/src/main/assets/officedrax/inject');
const files = fs.readdirSync(dir).filter((f) => f.endsWith('.js')).sort();
const code = files.map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('');
try {
  new vm.Script(code, { filename: 'inject.js' });
} catch (e) {
  console.error('Syntaxfehler im zusammengesetzten inject.js:', e.message);
  console.error(e.stack.split('\n').slice(0, 3).join('\n'));
  process.exit(1);
}
if (process.argv[2]) fs.writeFileSync(process.argv[2], code);
console.log(`inject.js: ${files.length} Teile, ${code.length} Zeichen, Syntax ok`);
