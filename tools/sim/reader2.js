const { open } = require('./lib');
const fs = require('fs');
(async () => {
  const s = await open({ doc: 'test/sample.docx', name: 'B.docx', port: 9021 });
  await s.wait('opened'); await s.page.waitForTimeout(1200);
  await s.page.evaluate(() => { window.OfficeDraxNative.appendTransfer = (id, b64) => { (window.__chunks = window.__chunks || []).push(b64); }; });
  const v = s.vendor();
  const st = () => v.evaluate(() => ({ reader: Asc.editor.WordControl.ReaderModeCurrent, zoom: +window.__officedraxTouch.getZoom().toFixed(1), fit: window.__officedraxTouch.fitZoom() && +window.__officedraxTouch.fitZoom().toFixed(1), y: window.__officedraxTouch.scrollApis().v && window.__officedraxTouch.scrollApis().v.scrollVCurrentY, left: window.__officedraxTouch.pageLeft() }));
  console.log('normal', JSON.stringify(await st()));
  await v.evaluate(() => Asc.editor.ChangeReaderMode());
  await s.page.waitForTimeout(1500);
  console.log('mobil', JSON.stringify(await st()));
  await s.page.waitForTimeout(1500);
  console.log('mobil +1.5s', JSON.stringify(await st()));
  await s.touch('touchStart', [[200, 600]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[200, 600 - i * 30]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(1200);
  console.log('gewischt', JSON.stringify(await st()));
  await s.page.screenshot({ path: 'reader2-scroll.png' });
  // tippen ins Dokument und schreiben
  const fr = await (await v.frameElement()).boundingBox();
  await s.page.touchscreen.tap(fr.x + 150, fr.y + 300); await s.page.waitForTimeout(400);
  await s.page.keyboard.type('MOBILTEST ', { delay: 20 });
  await s.page.waitForTimeout(500);
  console.log('getippt', JSON.stringify(await v.evaluate(() => Asc.editor.WordControl.m_oLogicDocument.GetCurrentParagraph().GetText().slice(0, 80))));
  await s.page.screenshot({ path: 'reader2-typed.png' });
  await v.evaluate(() => Asc.editor.ChangeReaderMode());
  await s.page.waitForTimeout(1500);
  console.log('zurück', JSON.stringify(await st()));
  const n = s.events.length;
  await s.page.evaluate(() => window.OfficeDrax.cmd(JSON.stringify({ cmd: 'save', ext: 'docx', purpose: 'test', id: 'n' })));
  const end = Date.now() + 30000; let done;
  while (Date.now() < end && !(done = s.events.slice(n).find(e => e.type === 'end' || e.type === 'saveFailed'))) await s.page.waitForTimeout(100);
  fs.writeFileSync('reader2.docx', Buffer.from(await s.page.evaluate(() => (window.__chunks || []).join('')), 'base64'));
  console.log('gespeichert', done && done.type, s.errors.slice(0, 3));
  await s.close();
})();
