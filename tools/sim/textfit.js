const { open } = require('./lib');
(async () => {
  const s = await open({ doc: 'test/sample.docx', name: 'B.docx', port: 9032 });
  await s.wait('opened'); await s.page.waitForTimeout(1500);
  const v = s.vendor();
  const st = () => v.evaluate(() => { const t = window.__officedraxTouch; return { zoom: +t.getZoom().toFixed(1), fit: +t.fitZoom().toFixed(1), tfz: +(t.textFitZoom() || 0).toFixed(1), on: t.textFit(), left: +(t.pageLeft() || 0).toFixed(1) }; });
  await v.evaluate(() => document.querySelector('a[data-tab="view"]').click());
  await s.page.waitForTimeout(1200);
  console.log('Knopf da:', await v.evaluate(() => !!document.querySelector('#slot-btn-officedrax-textfit button')), JSON.stringify(await st()));
  await v.evaluate(() => document.querySelector('#slot-btn-officedrax-textfit button').click());
  await s.page.waitForTimeout(1200);
  console.log('an', JSON.stringify(await st()));
  await s.page.screenshot({ path: 'textfit-on.png' });
  // schräg wischen: darf nicht seitlich verschieben
  await s.touch('touchStart', [[300, 600]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[300 - i * 12, 600 - i * 25]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(1500);
  console.log('gewischt', JSON.stringify(await st()));
  await s.page.screenshot({ path: 'textfit-swipe.png' });
  await v.evaluate(() => document.querySelector('#slot-btn-officedrax-textfit button').click());
  await s.page.waitForTimeout(1200);
  console.log('aus', JSON.stringify(await st()));
  console.log('errors', s.errors.slice(0, 3));
  await s.close();
  // gemerkt beim nächsten Öffnen?
  const s2 = await open({ doc: 'test/sample.docx', name: 'B.docx', port: 9033 });
  await s2.wait('opened'); await s2.page.waitForTimeout(2500);
  console.log('neu geöffnet (aus gemerkt)', JSON.stringify(await s2.vendor().evaluate(() => window.__officedraxTouch.textFit())));
  await s2.close();
})();
