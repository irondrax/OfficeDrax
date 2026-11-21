const { open } = require('./lib');
(async () => {
  const cases = [['theme-light', '#005A9C', 'test/sample.docx', 'a.docx'], ['theme-night', '#8E2A3B', 'test/sample.xlsx', 'a.xlsx']];
  let port = 8930;
  for (const [ui, hc, doc, name] of cases) {
    const s = await open({ doc, name, port: port++, query: `&hc=${encodeURIComponent(hc)}&ui=${ui}` });
    try {
      await s.wait('opened');
      await s.page.waitForTimeout(4000);
      const v = s.vendor();
      const r = await v.evaluate(() => {
        const h = document.querySelector('#app-title, .toolbar .box-tabs, #toolbar') ;
        const bodyCls = document.body.className;
        const cs = getComputedStyle(document.body);
        const tabs = document.querySelector('.toolbar .box-tabs') || document.querySelector('.toolbar');
        return { id: Common.UI.Themes.currentThemeId(), body: bodyCls.split(' ').filter(c => /theme/.test(c)).join(' '),
          hdr: cs.getPropertyValue('--toolbar-header-document').trim() + '|' + cs.getPropertyValue('--toolbar-header-presentation').trim(),
          tabsBg: tabs && getComputedStyle(tabs).backgroundColor };
      });
      console.log(ui, hc, JSON.stringify(r), 'errors', s.errors.length);
      await s.page.screenshot({ path: `design-${ui}.png` });
    } catch (e) { console.log(ui, 'FAIL', e.message); }
    await s.close();
  }
})();
