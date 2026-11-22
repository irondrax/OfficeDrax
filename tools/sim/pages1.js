const { open } = require('./lib');
(async () => {
  let port = 8980;
  for (const f of ['testPages2013', 'testPages']) {
    const s = await open({ doc: 'variants/' + f + '.pages', name: f + '.pages', port: port++ });
    try { await s.wait('opened', 90000); } catch (e) { console.log('ERR', e.message); }
    await s.page.waitForTimeout(2000);
    console.log(f, s.events.map(e => e.type + (e.type === 'converted' || e.type === 'opened' ? JSON.stringify(e.data) : '')).join(' '), 'errors', s.errors.slice(0, 3));
    const st = await s.page.evaluate(() => window.OfficeDrax.state());
    console.log('  state', JSON.stringify({ kind: st.kind, zoom: st.zoom, fit: st.fitZoom, tabs: st.tabs }));
    await s.page.screenshot({ path: 'pages-' + f + '.png' });
    await s.close();
  }
})();
