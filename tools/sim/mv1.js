const { open } = require('./lib');
(async () => {
  let s = await open({ doc: 'test/sample.docx', name: 'B.docx', port: 9023, query: '&mv=1&tx=lines&hc=%23005A9C&ui=theme-light' });
  await s.wait('opened'); await s.page.waitForTimeout(2000);
  const v = s.vendor();
  const st = () => s.page.evaluate(() => { const x = window.OfficeDrax.state(); return { mv: x.mobileView, zoom: Math.round(x.zoom), fit: Math.round(x.fitZoom), left: x.pageLeft, y: Math.round(x.y || 0) }; });
  console.log('start', JSON.stringify(await st()), s.events.filter(e => e.type === 'mobileview').map(e => JSON.stringify(e.data)));
  await s.page.screenshot({ path: 'mv1-start.png' });
  const fs1 = await v.evaluate(() => Asc.editor.WordControl.m_oDrawingDocument && Asc.editor.WordControl.ReaderFontSizeCur);
  await s.touch('touchStart', [[150, 400], [230, 400]]);
  for (let i = 1; i <= 10; i++) { await s.touch('touchMove', [[150 - i * 6, 400], [230 + i * 6, 400]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(800);
  console.log('pinch', JSON.stringify(await st()), 'font', fs1, '->', await v.evaluate(() => Asc.editor.WordControl.ReaderFontSizeCur));
  await s.page.screenshot({ path: 'mv1-pinch.png' });
  await s.page.evaluate(() => window.OfficeDrax.cmd(JSON.stringify({ cmd: 'mobileview', value: false })));
  await s.page.waitForTimeout(2000);
  console.log('aus', JSON.stringify(await st()), s.events.filter(e => e.type === 'mobileview').map(e => JSON.stringify(e.data)).join(' '));
  console.log('errors', s.errors.slice(0, 3));
  await s.close();
  s = await open({ doc: 'variants/sample.pdf', name: 'B.pdf', port: 9024, query: '&tx=dots&hc=%23B3261E' });
  await s.wait('opened'); await s.page.waitForTimeout(1500);
  const v2 = s.vendor();
  for (const tab of ['home', 'comment', 'view', 'home']) {
    await v2.evaluate(t => document.querySelector(`a[data-tab="${t}"]`).click(), tab);
    await s.page.waitForTimeout(900);
    console.log('pdf', tab, (await s.page.evaluate(() => window.OfficeDrax.state())).pdfEditVisible);
  }
  await s.page.screenshot({ path: 'mv1-pdf.png' });
  await s.close();
})();
