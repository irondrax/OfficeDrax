// Testlauf in Node: node run.js datei.pages [ausgabe]
require('/home/user/irondrax.github.io/OfficeDrax/app/src/main/assets/officedrax/pages.js');
const fs = require('fs');
const P = globalThis.OfficeDraxPages;
(async () => {
  const file = process.argv[2];
  const buf = new Uint8Array(fs.readFileSync(file));
  if (process.argv[3] === '--dump') {
    const I = P._internal; const zip = I.readZip(buf); const objects = {};
    for (const n of zip.names.filter(n => /\.iwa$/.test(n))) I.readObjects(I.iwaDecompress(await zip.read(n)), objects);
    const types = {}; for (const id in objects) types[objects[id].type] = (types[objects[id].type] || 0) + 1;
    console.log(JSON.stringify(types));
    const doc = new I.Doc(objects, {}); doc.dataNames = {};
    const body = doc.body(); const paras = doc.paragraphs(body, 0);
    for (const p of paras.slice(0, 60)) console.log(JSON.stringify({ s: p.style.name, l: p.list, lv: p.level, runs: p.runs.map(r => r.text !== undefined ? r.text.slice(0, 50) + (r.props.bold ? '[B]' : '') + (r.props.size ? '[' + r.props.size + ']' : '') : Object.keys(r)[0]) }));
    return;
  }
  const r = await P.convert(buf);
  console.log(r.format, r.bytes.length);
  fs.writeFileSync(process.argv[3] || '/tmp/claude-0/pages/out.' + r.format, r.bytes);
})().catch(e => { console.error(e); process.exit(1); });
