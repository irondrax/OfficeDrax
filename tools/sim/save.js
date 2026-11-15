const { open } = require('./lib');
(async () => {
  for (const ext of ['docx', 'xlsx', 'pptx']) {
    const s = await open({ doc: 'test/sample.' + ext, name: 'Beispiel.' + ext, port: 8906 });
    const o = await s.wait('opened'); await s.page.waitForTimeout(800);
    for (const [target, id] of [['pdf', 'p'], [ext, 'n']]) {
      const n = s.events.length; const t = Date.now();
      await s.page.evaluate(([target, id]) => { window.__bytes = 0; window.OfficeDrax.cmd(JSON.stringify({ cmd: 'save', ext: target, purpose: 'test', id })); }, [target, id]);
      const end = Date.now() + 60000; let done;
      while (Date.now() < end && !(done = s.events.slice(n).find(e => e.type === 'end' || e.type === 'saveFailed'))) await s.page.waitForTimeout(50);
      const begin = s.events.slice(n).find(e => e.type === 'begin');
      console.log(ext, '->', target, done ? done.type : 'TIMEOUT', begin && begin.data.name, done && JSON.stringify(done.data), (Date.now() - t) + 'ms');
    }
    console.log(ext, 'opened', o.t - s.t0, 'ms; errors:', s.errors.length ? s.errors.slice(0, 3) : 'none');
    await s.close();
  }
})().catch(e => { console.error(e); process.exit(1); });
