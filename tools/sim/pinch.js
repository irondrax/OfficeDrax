const { open } = require('./lib');
(async () => {
  const ext = process.argv[2] || 'docx';
  const s = await open({ doc: 'test/sample.' + ext, name: 'Beispiel.' + ext, port: 8924, throttle: +(process.env.THROTTLE || 1) });
  await s.wait('opened'); await s.page.waitForTimeout(1500);
  const t = s.touch;
  const st = async (label) => { const r = await s.page.evaluate(() => { const x = window.OfficeDrax.state(); return { zoom: Math.round(x.zoom), y: Math.round(x.y), snap: x.snapshot, tf: x.surfaceTransform }; }); console.log(label.padEnd(30), JSON.stringify(r)); return r; };
  const pinch = async (cx, cy, from, to, steps, shot) => {
    await t('touchStart', [[cx - from, cy], [cx + from, cy]]);
    for (let i = 1; i <= steps; i++) { const d = from + (to - from) * i / steps; await t('touchMove', [[cx - d, cy], [cx + d, cy]]); await s.page.waitForTimeout(16); }
    if (shot) { await s.page.waitForTimeout(50); await s.page.screenshot({ path: require('path').join(require('os').tmpdir(), `pinch-${ext}-${shot}-during.png`) }); await st('  during'); }
    await t('touchEnd', []);
    if (shot) { await s.page.waitForTimeout(40); await s.page.screenshot({ path: require('path').join(require('os').tmpdir(), `pinch-${ext}-${shot}-after.png`) }); await st('  40ms after'); }
  };
  await st('start');
  await pinch(190, 400, 40, 120, 10, 'in'); await s.page.waitForTimeout(700); await st('zoomed in');
  await s.page.screenshot({ path: require('path').join(require('os').tmpdir(), `pinch-${ext}-in-final.png`) });
  await pinch(190, 400, 120, 50, 10, 'out'); await s.page.waitForTimeout(700); await st('zoomed out');
  await s.page.screenshot({ path: require('path').join(require('os').tmpdir(), `pinch-${ext}-out-final.png`) });
  for (let k = 0; k < 6; k++) await pinch(190, 400, 40 + 10 * (k % 2), 110 - 30 * (k % 2), 4);
  await s.page.waitForTimeout(700); await st('after rapid series');
  // Hintergrund/Vordergrund simulieren
  await s.page.evaluate(() => window.OfficeDrax.cmd(JSON.stringify({ cmd: 'repaint' }))); await s.page.waitForTimeout(400); await st('after repaint');
  if (s.errors.length) console.log('errors', s.errors.slice(0, 5));
  await s.close();
})().catch(e => { console.error(e); process.exit(1); });
