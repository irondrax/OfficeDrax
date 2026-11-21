const { open } = require('./lib');
const fs = require('fs');
(async () => {
  const s = await open({ doc: 'variants/sample.pdf', name: 'Beispiel.pdf', port: 8970 });
  await s.wait('opened', 90000); await s.page.waitForTimeout(1500);
  await s.page.evaluate(() => { window.OfficeDraxNative.appendTransfer = (id, b64) => { (window.__chunks = window.__chunks || []).push(b64); }; });
  const v = s.vendor();
  const fr = await (await v.frameElement()).boundingBox();
  await v.evaluate(() => document.querySelector('a[data-tab="comment"]').click());
  await s.page.waitForTimeout(300);
  const btn = async id => { const p = await v.evaluate(id => { const b = document.querySelector('#' + id + ' button') || document.querySelector('#' + id); b.scrollIntoView({ inline: 'center' }); const r = b.getBoundingClientRect(); return [r.left + 12, r.top + r.height / 2]; }, id); await s.page.touchscreen.tap(fr.x + p[0], fr.y + p[1]); await s.page.waitForTimeout(400); };
  const drag = async (pts) => { await s.touch('touchStart', [pts[0]]); for (const p of pts.slice(1)) { await s.touch('touchMove', [p]); await s.page.waitForTimeout(16); } await s.touch('touchEnd', []); await s.page.waitForTimeout(600); };
  // 1) Textmarker-Modus (ohne Auswahl): über eine Zeile ziehen
  await btn('slot-btn-highlight');
  console.log('marker on', await v.evaluate(() => [Asc.editor.isMarkerFormat, window.__officedraxTouch.toolActive()]));
  const line = [];
  for (let i = 0; i <= 15; i++) line.push([45 + i * 18, 245]);
  await drag(line);
  await btn('slot-btn-highlight');
  console.log('marker off', await v.evaluate(() => [Asc.editor.isMarkerFormat, (Asc.editor.getPDFDoc().annots || []).map(a => a.GetType())]));
  // 2) Lange drücken + ziehen = Text auswählen, dann Unterstreichen
  await s.touch('touchStart', [[45, 290]]); await s.page.waitForTimeout(600);
  for (let i = 1; i <= 12; i++) { await s.touch('touchMove', [[45 + i * 20, 290]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(500);
  await btn('slot-btn-underline');
  await s.page.waitForTimeout(300);
  // 3) Stift
  await btn('slot-btn-draw-pen-0');
  const wave = []; for (let i = 0; i <= 20; i++) wave.push([60 + i * 12, 450 + Math.sin(i / 2) * 30]);
  await drag(wave);
  await btn('slot-btn-draw-pen-0');
  console.log('annots', await v.evaluate(() => (Asc.editor.getPDFDoc().annots || []).map(a => a.GetType())));
  await s.page.screenshot({ path: 'pdf10.png' });
  const n = s.events.length;
  await s.page.evaluate(() => window.OfficeDrax.cmd(JSON.stringify({ cmd: 'save', ext: 'pdf', purpose: 'test', id: 'n' })));
  const end = Date.now() + 40000; let done;
  while (Date.now() < end && !(done = s.events.slice(n).find(e => e.type === 'end' || e.type === 'saveFailed'))) await s.page.waitForTimeout(100);
  console.log('save', done && done.type);
  fs.writeFileSync('pdf10.pdf', Buffer.from(await s.page.evaluate(() => (window.__chunks || []).join('')), 'base64'));
  console.log('errors', s.errors.slice(0, 5));
  await s.close();
})();
