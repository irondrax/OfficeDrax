const { open } = require('./lib');
const fs = require('fs');
(async () => {
  const s = await open({ doc: 'test/sample.docx', name: 'B.docx', port: 9025, query: '&mv=1' });
  await s.wait('opened'); await s.page.waitForTimeout(2000);
  await s.page.evaluate(() => { window.OfficeDraxNative.appendTransfer = (id, b64) => { (window.__chunks = window.__chunks || []).push(b64); }; });
  const v = s.vendor();
  await v.evaluate(() => { for (let i = 0; i < 4; i++) Asc.editor.IncreaseReaderFontSize(); });
  await s.page.waitForTimeout(500);
  const fr = await (await v.frameElement()).boundingBox();
  await s.page.touchscreen.tap(fr.x + 150, fr.y + 300); await s.page.waitForTimeout(400);
  await s.page.keyboard.type('neu ', { delay: 20 });
  // gespeichert wird in der Mobilansicht (ohne Zurückschalten)
  const n = s.events.length;
  await s.page.evaluate(() => window.OfficeDrax.cmd(JSON.stringify({ cmd: 'save', ext: 'docx', purpose: 'test', id: 'n' })));
  const end = Date.now() + 30000; let done;
  while (Date.now() < end && !(done = s.events.slice(n).find(e => e.type === 'end' || e.type === 'saveFailed'))) await s.page.waitForTimeout(100);
  fs.writeFileSync('mv2.docx', Buffer.from(await s.page.evaluate(() => (window.__chunks || []).join('')), 'base64'));
  console.log('gespeichert', done && done.type, s.errors.slice(0, 3));
  await s.close();
})();
