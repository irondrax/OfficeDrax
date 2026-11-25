const { open } = require('./lib');
(async () => {
  const s = await open({ doc: 'templates/blank.docx', name: 'Leer.docx', port: 9012 });
  await s.wait('opened'); await s.page.waitForTimeout(1500);
  const v = s.vendor();
  const fr = await (await v.frameElement()).boundingBox();
  await s.page.touchscreen.tap(fr.x + 150, fr.y + 160); await s.page.waitForTimeout(500);
  const st = async (label) => {
    const r = await v.evaluate(() => ({ area: document.getElementById('area_id').value, doc: Asc.editor.WordControl.m_oLogicDocument.GetCurrentParagraph().GetText().replace(/\r\n$/, ''), sel: Asc.editor.WordControl.m_oLogicDocument.GetCurrentParagraph().Selection.Use }));
    console.log(label.padEnd(28), 'feld=' + JSON.stringify(r.area).padEnd(34), 'dok=' + JSON.stringify(r.doc));
    return r;
  };
  await st('start');
  // wie eine Tastatur: Text übernehmen (commitText)
  for (const w of ['hallo', ' ', 'welt', ' ', 'das', ' ', 'ist', ' ', 'gut', '.', ' ', 'neuer', ' ', 'satz', ' ']) {
    await s.cdp.send('Input.insertText', { text: w });
    await s.page.waitForTimeout(40);
  }
  await st('nach Tippen');
  // Löschen wie SwiftKey (deleteSurroundingText → Feld wird kürzer)
  await v.evaluate(() => { const a = document.getElementById('area_id'); a.focus(); a.setSelectionRange(a.value.length, a.value.length); document.execCommand('delete'); });
  await s.page.waitForTimeout(100);
  await st('1x löschen (Feld)');
  await v.evaluate(() => { document.execCommand('delete'); document.execCommand('delete'); document.execCommand('delete'); document.execCommand('delete'); });
  await s.page.waitForTimeout(100);
  await st('Wort gelöscht');
  // Wortkorrektur: letztes Wort ersetzen
  await s.cdp.send('Input.insertText', { text: 'nnes' });
  await s.page.waitForTimeout(60);
  await v.evaluate(() => { const a = document.getElementById('area_id'); a.setSelectionRange(a.value.length - 9, a.value.length); });
  await s.cdp.send('Input.insertText', { text: 'schönes ' });
  await s.page.waitForTimeout(100);
  await st('Korrektur „schönes“');
  // Rücktaste als Tastenereignis
  await s.page.keyboard.press('Backspace');
  await s.page.waitForTimeout(100);
  await st('Backspace-Taste');
  // Komposition (Wortvorschläge)
  await s.cdp.send('Input.imeSetComposition', { text: 'wor', selectionStart: 3, selectionEnd: 3 });
  await s.cdp.send('Input.imeSetComposition', { text: 'wort', selectionStart: 4, selectionEnd: 4 });
  await s.cdp.send('Input.insertText', { text: 'wort' });
  await s.cdp.send('Input.insertText', { text: ' ' });
  await s.page.waitForTimeout(100);
  await st('Komposition');
  // Enter: neuer Absatz → leerer Kontext
  await s.page.keyboard.press('Enter');
  await s.page.waitForTimeout(100);
  await st('Enter');
  await s.cdp.send('Input.insertText', { text: 'zweiter' });
  await s.cdp.send('Input.insertText', { text: ' ' });
  await s.page.waitForTimeout(100);
  await st('neuer Absatz');
  console.log('errors', s.errors.slice(0, 3));
  await s.close();
})();
