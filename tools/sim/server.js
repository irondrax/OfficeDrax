// Stellt den AppServer der App nach: /officedrax/* aus dem Repo, /__doc/* Testdateien, sonst Engine.
const http = require('http'), fs = require('fs'), path = require('path');
const ASSETS = path.join(__dirname, '../../app/src/main/assets/officedrax');
// Engine: vorher scripts/prepare-engine.sh ausführen (oder WWW=<Ordner> setzen).
const WWW = process.env.WWW || path.join(__dirname, '../../app/src/main/assets/www');
const mime = { html: 'text/html', js: 'text/javascript', mjs: 'text/javascript', css: 'text/css', json: 'application/json', svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', gif: 'image/gif', woff: 'font/woff', woff2: 'font/woff2', wasm: 'application/wasm', br: 'application/wasm' };
const CACHE = process.env.CACHE || 'no-cache';
module.exports = function start(port) {
  return http.createServer((req, res) => {
    const u = new URL(req.url, 'http://x');
    let p = decodeURIComponent(u.pathname).replace(/\/{2,}/g, '/');
    let file, headers = { 'Access-Control-Allow-Origin': '*', 'Cache-Control': CACHE };
    if (p.startsWith('/__doc/')) { file = path.join(ASSETS, p.slice(7)); headers['Cache-Control'] = 'no-store'; }
    else if (p.startsWith('/officedrax/')) file = path.join(ASSETS, p.slice(12));
    else {
      let rel = p.replace(/^\//, ''); if (!rel || rel.endsWith('/')) rel += 'index.html';
      const c = path.extname(rel) ? [rel] : [rel + '.html', rel + '/index.html', rel];
      file = c.map(x => path.join(WWW, x)).find(x => fs.existsSync(x) && fs.statSync(x).isFile());
    }
    // Ausgelagerte Schrift (in der App: Download, offline Ersatzschrift) – hier immer der Ersatz
    if ((!file || !fs.existsSync(file)) && /^\/fonts\/[^/]+$/.test(p) && process.env.FONT_FALLBACK !== '0') {
      const dir = path.join(WWW, 'fonts');
      const first = fs.existsSync(dir) && fs.readdirSync(dir).sort()[0];
      if (first) { file = path.join(dir, first); headers['Cache-Control'] = 'no-store'; }
    }
    if (!file || !fs.existsSync(file)) { res.writeHead(404); return res.end(); }
    const ext = file.split('.').pop();
    res.writeHead(200, { ...headers, 'Content-Type': mime[ext] || 'application/octet-stream' });
    fs.createReadStream(file).pipe(res);
  }).listen(port);
};
if (require.main === module) { module.exports(8900); console.log('listening 8900'); }
