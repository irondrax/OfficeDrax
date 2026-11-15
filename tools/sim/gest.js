const { open } = require('./lib');
(async () => {
  const ext = process.argv[2] || 'docx';
  const s = await open({ doc: 'test/sample.' + ext, name: 'Beispiel.' + ext, port: 8902 });
  await s.wait('opened'); await s.page.waitForTimeout(1200);
  const st = () => s.page.evaluate(() => { const x = window.OfficeDrax.state(); return { y: Math.round(x.y), zoom: Math.round(x.zoom) }; });
  const v = s.vendor();
  const tr = () => v.evaluate(() => { const el = document.getElementById(/spreadsheet/.test(location.pathname) ? 'ws-canvas-outer' : 'id_main_view'); return el.style.transform || '-'; });
  console.log('start', await st());
  // Wischen
  await s.touch('touchStart', [[190, 600]]);
  for (let y = 590; y >= 300; y -= 10) { await s.touch('touchMove', [[190, y]]); await s.page.waitForTimeout(8); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(900);
  console.log('after swipe', await st());
  // Zoom hinein (Finger auseinander)
  await s.touch('touchStart', [[150, 400], [230, 400]]);
  for (let d = 0; d <= 80; d += 8) { await s.touch('touchMove', [[150 - d, 400], [230 + d, 400]]); await s.page.waitForTimeout(16); }
  console.log('mid pinch transform', await tr(), await st());
  await s.page.screenshot({ path: require('path').join(require('os').tmpdir(), `pinch-mid-${ext}.png`) });
  await s.touch('touchEnd', []); await s.page.waitForTimeout(600);
  console.log('after pinch-out', await tr(), await st());
  await s.page.screenshot({ path: require('path').join(require('os').tmpdir(), `pinch-end-${ext}.png`) });
  // Zoom heraus
  await s.touch('touchStart', [[70, 400], [310, 400]]);
  for (let d = 0; d <= 80; d += 8) { await s.touch('touchMove', [[70 + d, 400], [310 - d, 400]]); await s.page.waitForTimeout(16); }
  await s.touch('touchEnd', []); await s.page.waitForTimeout(600);
  console.log('after pinch-in', await tr(), await st());
  // Tippen ins Dokument -> Tastatur erlaubt
  await s.touch('touchStart', [[150, 350]]); await s.touch('touchEnd', []); await s.page.waitForTimeout(300);
  console.log('after tap inputmode', (await s.page.evaluate(() => window.OfficeDrax.state())).area, 'focus', await v.evaluate(() => document.activeElement && document.activeElement.id));
  if (s.errors.length) console.log('errors', s.errors.slice(0, 5));
  await s.close();
})().catch(e => { console.error(e); process.exit(1); });
