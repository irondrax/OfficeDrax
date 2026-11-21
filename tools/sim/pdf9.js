const { open } = require('./lib');
(async () => {
  const s = await open({ doc: 'variants/sample.pdf', name: 'Beispiel.pdf', port: 8968 });
  await s.wait('opened', 90000); await s.page.waitForTimeout(1500);
  const v = s.vendor();
  const st = () => v.evaluate(() => { const t = window.__officedraxTouch; const dr = Asc.editor.getDocumentRenderer(); return { w: dr.width, kind: (window.__officedraxState||{}).kind, zoom: +t.getZoom().toFixed(2), fit: +(t.fitZoom() || 0).toFixed(2), left: +(t.pageLeft() || 0).toFixed(1), y: dr.scrollY, sw: dr.scrollWidth, tool: t.toolActive() }; });
  console.log('open', JSON.stringify(await st()));
  await s.page.screenshot({ path: 'pdf9-open.png' });
  // senkrecht wischen
  await s.touch('touchStart', [[200, 600]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[200 - i * 3, 600 - i * 30]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []);
  await s.page.waitForTimeout(1500);
  console.log('swipe', JSON.stringify(await st()));
  // pinch in
  await s.touch('touchStart', [[150, 400], [230, 400]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[150 - i * 8, 400], [230 + i * 8, 400]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []);
  await s.page.waitForTimeout(800);
  console.log('pinch', JSON.stringify(await st()));
  await s.page.screenshot({ path: 'pdf9-pinch.png' });
  // pinch out back
  await s.touch('touchStart', [[70, 400], [310, 400]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[70 + i * 10, 400], [310 - i * 10, 400]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []);
  await s.page.waitForTimeout(800);
  console.log('pinch-out', JSON.stringify(await st()));
  // Stift: Kommentar-Reiter, Stift 1
  await v.evaluate(() => document.querySelector('a[data-tab="comment"]').click());
  await s.page.waitForTimeout(300);
  const pen = await v.evaluate(() => { const b = document.querySelector('#slot-btn-draw-pen-0 button') || document.querySelector('#slot-btn-draw-pen-0'); b.scrollIntoView({ inline: 'center' }); const r = b.getBoundingClientRect(); return [r.left + 12, r.top + r.height / 2]; });
  const fr = await (await v.frameElement()).boundingBox();
  await s.page.touchscreen.tap(fr.x + pen[0], fr.y + pen[1]);
  await s.page.waitForTimeout(500);
  console.log('pen', JSON.stringify(await st()));
  await s.touch('touchStart', [[80, 500]]);
  for (let i = 1; i <= 20; i++) { await s.touch('touchMove', [[80 + i * 12, 500 + Math.sin(i / 2) * 40]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []);
  await s.page.waitForTimeout(800);
  console.log('drawn', JSON.stringify(await st()), JSON.stringify(await v.evaluate(() => { const d = Asc.editor.getPDFDoc(); return { annots: (d.annots || []).length, inks: Asc.editor.asc_HaveInks && Asc.editor.asc_HaveInks() }; })));
  await s.page.screenshot({ path: 'pdf9-ink.png' });
  // Stift wieder aus: dann scrollt das Wischen wieder
  await s.page.touchscreen.tap(fr.x + pen[0], fr.y + pen[1]);
  await s.page.waitForTimeout(400);
  const y0 = (await st()).y;
  await s.touch('touchStart', [[200, 600]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[200, 600 - i * 20]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []);
  await s.page.waitForTimeout(1000);
  console.log('pen off swipe', y0, '->', JSON.stringify(await st()));
  console.log('errors', s.errors.slice(0, 5));
  await s.close();
})();
