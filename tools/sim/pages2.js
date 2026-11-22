const { open } = require('./lib');
(async () => {
  const s = await open({ doc: 'variants/testPages2013.pages', name: 'Brief.pages', port: 8990, query: '&ro=1' });
  await s.wait('opened', 90000); await s.page.waitForTimeout(1000);
  for (const [ext, id] of [['docx', 'a'], ['pdf', 'b']]) {
    const n = s.events.length;
    await s.page.evaluate(([ext, id]) => { window.__bytes = 0; window.OfficeDrax.cmd(JSON.stringify({ cmd: 'save', ext, purpose: 'saveas', id })); }, [ext, id]);
    const end = Date.now() + 40000; let done;
    while (Date.now() < end && !(done = s.events.slice(n).find(e => e.type === 'end' || e.type === 'saveFailed'))) await s.page.waitForTimeout(100);
    const begin = s.events.slice(n).find(e => e.type === 'begin');
    console.log(ext, done && done.type, begin && begin.data.name, done && JSON.stringify(done.data));
  }
  console.log('errors', s.errors.slice(0, 3));
  await s.close();
})();
