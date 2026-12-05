const { chromium } = require('playwright');
const start = require('./server');
const path = require('path');
// Einspeise-Skript wie in der App aus den Teilen in assets/officedrax/inject/ zusammensetzen
const INJECT_DIR = path.join(__dirname, '../../app/src/main/assets/officedrax/inject');
const injectCode = () => require('fs').readdirSync(INJECT_DIR).filter(f => f.endsWith('.js')).sort()
  .map(f => require('fs').readFileSync(path.join(INJECT_DIR, f), 'utf8')).join('');
// Galaxy S24+: 384 x 832 dp (ohne System-/App-Leisten ca. 384 x 740), DPR 3
exports.open = async function ({ doc = 'test/sample.docx', name = 'Beispiel.docx', port = 8900, throttle = 1, lang = 'de-DE', query = '' } = {}) {
  const srv = start(port);
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: +(process.env.VW||384), height: 740 }, deviceScaleFactor: 3, hasTouch: true, isMobile: true, locale: 'de-DE' });
  const page = await ctx.newPage();
  const events = [];
  await page.exposeFunction('__nativeEvent', (type, json) => { events.push({ t: Date.now(), type, data: JSON.parse(json || '{}') }); });
  await page.addInitScript(() => {
    if (window.top === window) {
      window.OfficeDraxNative = { onEvent: (t, j) => window.__nativeEvent(t, j), beginTransfer: (id, name, mime, purpose) => window.__nativeEvent('begin', JSON.stringify({ id, name, mime, purpose })), appendTransfer: (id, b64) => { window.__bytes = (window.__bytes || 0) + b64.length * 3 / 4; }, endTransfer: (id) => window.__nativeEvent('end', JSON.stringify({ id, bytes: Math.round(window.__bytes) })) };
    }
  });
  await page.addInitScript({ content: injectCode() });
  const errors = [];
  // REQLOG=<Datei>: alle geladenen Pfade mitschreiben (welche Engine-Dateien braucht die App?)
  if (process.env.REQLOG) page.on('request', r => { try { require('fs').appendFileSync(process.env.REQLOG, new URL(r.url()).pathname + '\n'); } catch (e) {} });
  page.on('requestfailed', r => errors.push('requestfailed ' + r.url()));
  page.on('response', r => { if (r.status() >= 400) errors.push('http ' + r.status() + ' ' + r.url()); });
  page.on('pageerror', e => errors.push(e.message));
  const cdp = await ctx.newCDPSession(page);
  if (throttle > 1) await cdp.send('Emulation.setCPUThrottlingRate', { rate: throttle });
  const t0 = Date.now();
  await page.goto(`http://localhost:${port}/officedrax/host.html?mode=mobile&doc=${encodeURIComponent('/__doc/' + doc)}&name=${encodeURIComponent(name)}&ro=0&lang=${lang}${query}`);
  const wait = async (type, ms = 120000) => { const end = Date.now() + ms; while (Date.now() < end) { const e = events.find(e => e.type === type); if (e) return e; if (events.find(e => e.type === 'openFailed')) throw new Error('openFailed ' + JSON.stringify(events)); await page.waitForTimeout(50); } throw new Error('timeout ' + type); };
  const vendor = () => page.frames().find(f => f.name() === 'frameEditor');
  const touch = (type, pts) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: pts.map(([x, y], i) => ({ x, y, id: i })) });
  return { srv, browser, page, events, errors, t0, wait, vendor, touch, cdp, close: async () => { await browser.close(); srv.close(); } };
};
