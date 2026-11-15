const { open } = require('./lib');
(async () => {
  for (const ext of (process.argv[2] || 'docx,xlsx,pptx').split(',')) {
    const s = await open({ doc: 'test/sample.' + ext, name: 'Beispiel.' + ext, port: 8901 });
    const opened = await s.wait('opened');
    await s.page.waitForTimeout(1500);
    const st = await s.page.evaluate(() => window.OfficeDrax.state());
    console.log(ext, 'opened', opened.t - s.t0, 'ms', JSON.stringify(st));
    if (s.errors.length) console.log('  errors', s.errors.slice(0, 4));
    await s.page.screenshot({ path: require('path').join(require('os').tmpdir(), `ui-${ext}.png`) });
    await s.close();
  }
})().catch(e => { console.error(e); process.exit(1); });
