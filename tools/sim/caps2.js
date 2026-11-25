const { open } = require('./lib');
(async () => {
  for (const [doc, name, port] of [['templates/blank.docx', 'Leer.docx', 9001], ['test/sample.docx', 'B.docx', 9002]]) {
    const s = await open({ doc, name, port });
    await s.wait('opened'); await s.page.waitForTimeout(1500);
    const v = s.vendor();
    const fr = await (await v.frameElement()).boundingBox();
    await s.page.touchscreen.tap(fr.x + 120, fr.y + 180); await s.page.waitForTimeout(400);
    if (name === 'B.docx') { await s.page.keyboard.press('End'); await s.page.keyboard.press('Enter'); }
    await s.page.keyboard.type('hallo welt. das ist gut! und noch mehr text ', { delay: 25 });
    await s.page.waitForTimeout(500);
    const txt = await v.evaluate(() => { const d = Asc.editor.WordControl.m_oLogicDocument; const p = d.GetCurrentParagraph(); return p.GetText ? p.GetText() : JSON.stringify(Object.keys(p)).slice(0, 80); });
    console.log(name, JSON.stringify(txt), 'errors', s.errors.slice(0, 2));
    await s.close();
  }
})();
