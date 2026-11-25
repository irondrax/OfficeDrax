const { open } = require('./lib');
(async () => {
  const s = await open({ doc: 'test/sample.docx', name: 'B.docx', port: 9013 });
  await s.wait('opened'); await s.page.waitForTimeout(1500);
  const v = s.vendor();
  const fr = await (await v.frameElement()).boundingBox();
  const st = async (label) => {
    const r = await v.evaluate(() => { const p = Asc.editor.WordControl.m_oLogicDocument.GetCurrentParagraph(); return { area: document.getElementById('area_id').value, doc: p.GetText().replace(/\r\n$/, ''), sel: p.Selection.Use }; });
    console.log(label.padEnd(26), 'feld=' + JSON.stringify(r.area).padEnd(46), 'sel=' + r.sel, 'dok enthält Feld: ' + r.doc.includes(r.area), JSON.stringify(r.doc.slice(Math.max(0, r.doc.indexOf(r.area.trim()) + r.area.trim().length - 12), r.doc.indexOf(r.area.trim()) + r.area.trim().length + 20)));
  };
  // mitten in einen Absatz tippen
  await s.page.touchscreen.tap(fr.x + 200, fr.y + 330); await s.page.waitForTimeout(600);
  await st('nach Tippen in Absatz');
  await s.cdp.send('Input.insertText', { text: 'neues' });
  await s.cdp.send('Input.insertText', { text: ' ' });
  await s.page.waitForTimeout(100);
  await st('Wort eingefügt');
  // Rücktaste per Feld (deleteSurroundingText)
  await v.evaluate(() => { document.execCommand('delete'); document.execCommand('delete'); });
  await s.page.waitForTimeout(100);
  await st('2x löschen');
  // Wort erneut bearbeiten (Komposition über vorhandenem Wort "neu")
  const len = await v.evaluate(() => document.getElementById('area_id').value.length);
  await s.cdp.send('Input.imeSetComposition', { text: 'neu', selectionStart: 3, selectionEnd: 3, replacementStart: len - 3, replacementEnd: len });
  await s.page.waitForTimeout(60);
  await s.cdp.send('Input.imeSetComposition', { text: 'neuen', selectionStart: 5, selectionEnd: 5 });
  await s.page.waitForTimeout(60);
  await s.cdp.send('Input.insertText', { text: 'neuen' });
  await s.cdp.send('Input.insertText', { text: ' ' });
  await s.page.waitForTimeout(150);
  await st('Wort neu bearbeitet');
  console.log('errors', s.errors.slice(0, 3));
  await s.close();
})();
