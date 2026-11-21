const { open } = require('./lib');
const fs = require('fs');
(async () => {
  const s = await open({ doc: 'variants/sample.pdf', name: 'Beispiel.pdf', port: 8971 });
  await s.wait('opened', 90000); await s.page.waitForTimeout(1500);
  await s.page.evaluate(() => { window.OfficeDraxNative.appendTransfer = (id, b64) => { (window.__chunks = window.__chunks || []).push(b64); }; });
  const v = s.vendor();
  const fr = await (await v.frameElement()).boundingBox();
  const sig = 'data:image/png;base64,' + fs.readFileSync('variants/sig.png').toString('base64');
  await s.page.evaluate(sig => window.OfficeDrax.insertImage(sig), sig);
  await s.page.waitForTimeout(800);
  console.log('events', s.events.slice(-2).map(e => e.type + JSON.stringify(e.data)));
  const box = () => v.evaluate(() => {
    const doc = Asc.editor.getPDFDoc(), dr = doc.Viewer; const obj = doc.GetController().selectedObjects[0];
    if (!obj) return null;
    const pg = dr.drawingPages[0], k = pg.W / doc.GetPageWidthMM(0), x = obj.getXfrm();
    const m = document.getElementById('id_main').getBoundingClientRect(); return { l: m.left + pg.X - dr.scrollX + x.offX * k, t: m.top + pg.Y - dr.scrollY + x.offY * k, w: x.extX * k, h: x.extY * k, y: dr.scrollY };
  });
  let b = await box(); console.log('inserted', JSON.stringify(b));
  await s.page.screenshot({ path: 'pdf11-a.png' });
  // verschieben: in der Mitte greifen, 80 px nach unten/links ziehen
  const cx = fr.x + b.l + b.w / 2, cy = fr.y + b.t + b.h / 2;
  await s.touch('touchStart', [[cx, cy]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[cx - i * 4, cy + i * 8]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(500);
  const b2 = await box(); console.log('moved', JSON.stringify(b2));
  // vergrößern: rechte untere Ecke ziehen
  const rx = fr.x + b2.l + b2.w + 12, ry = fr.y + b2.t + b2.h + 10;
  await s.touch('touchStart', [[rx, ry]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[rx + i * 4, ry + i * 2]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(500);
  const b3 = await box(); console.log('resized', JSON.stringify(b3));
  await s.page.screenshot({ path: 'pdf11-b.png' });
  // woanders wischen: scrollt
  await s.touch('touchStart', [[200, 650]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[200, 650 - i * 20]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(1000);
  console.log('swipe', JSON.stringify(await box()));
  const n = s.events.length;
  await s.page.evaluate(() => window.OfficeDrax.cmd(JSON.stringify({ cmd: 'save', ext: 'pdf', purpose: 'test', id: 'n' })));
  const end = Date.now() + 40000; let done;
  while (Date.now() < end && !(done = s.events.slice(n).find(e => e.type === 'end' || e.type === 'saveFailed'))) await s.page.waitForTimeout(100);
  console.log('save', done && done.type);
  fs.writeFileSync('pdf11.pdf', Buffer.from(await s.page.evaluate(() => (window.__chunks || []).join('')), 'base64'));
  console.log('errors', s.errors.slice(0, 5));
  await s.close();
})();
