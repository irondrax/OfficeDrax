/*
 * OfficeDrax – Betrachter für Apple-Pages-Dateien (.pages), nur lesen.
 *
 * Die Engine kann Pages nicht öffnen. Deshalb wird die Datei hier in ein anderes
 * Format übersetzt, das der Editor schreibgeschützt anzeigt:
 *   • Pages '09 (XML): enthält eine vollständige PDF-Vorschau (QuickLook/Preview.pdf)
 *     → genau so, wie Pages sie gedruckt hätte.
 *   • Pages 2013 und neuer (IWA): Text, Absatz-/Zeichenformate, Listen, Bilder und
 *     Tabellen werden ausgelesen und als Word-Dokument (DOCX) aufgebaut.
 *
 * IWA = ZIP mit Snappy-komprimierten Protobuf-Nachrichten (Apples iWork-Archivformat).
 * Feldnummern nach den veröffentlichten Formatbeschreibungen (keynote-parser, numbers-parser).
 */
(function (root) {
  'use strict';

  // ------------------------------------------------------------------ ZIP lesen

  function u16(b, o) { return b[o] | (b[o + 1] << 8); }
  function u32(b, o) { return (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24)) >>> 0; }

  function readZip(bytes) {
    var eocd = -1;
    for (var i = bytes.length - 22; i >= Math.max(0, bytes.length - 65557); i--) {
      if (u32(bytes, i) === 0x06054b50) { eocd = i; break; }
    }
    if (eocd < 0) throw new Error('Keine gültige Pages-Datei (kein ZIP-Archiv).');
    var count = u16(bytes, eocd + 10);
    var off = u32(bytes, eocd + 16);
    var entries = {};
    var dec = new TextDecoder();
    for (var n = 0; n < count; n++) {
      if (u32(bytes, off) !== 0x02014b50) break;
      var method = u16(bytes, off + 10);
      var csize = u32(bytes, off + 20);
      var nameLen = u16(bytes, off + 28);
      var extraLen = u16(bytes, off + 30);
      var commentLen = u16(bytes, off + 32);
      var local = u32(bytes, off + 42);
      var name = dec.decode(bytes.subarray(off + 46, off + 46 + nameLen));
      entries[name] = { method: method, csize: csize, local: local };
      off += 46 + nameLen + extraLen + commentLen;
    }
    function read(name) {
      var e = entries[name];
      if (!e) return Promise.resolve(null);
      var lo = e.local;
      var start = lo + 30 + u16(bytes, lo + 26) + u16(bytes, lo + 28);
      var data = bytes.subarray(start, start + e.csize);
      if (e.method === 0) return Promise.resolve(data);
      if (e.method !== 8) return Promise.reject(new Error('Unbekannte Komprimierung in ' + name));
      var stream = new Blob([data]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
      return new Response(stream).arrayBuffer().then(function (ab) { return new Uint8Array(ab); });
    }
    return { names: Object.keys(entries), read: read };
  }

  // ------------------------------------------------------------------ Snappy (IWA-Rahmen)

  function snappyBlock(src) {
    var pos = 0;
    var len = 0;
    var shift = 0;
    var c;
    do {
      c = src[pos++];
      len |= (c & 0x7f) << shift;
      shift += 7;
    } while (c & 0x80);
    var out = new Uint8Array(len);
    var op = 0;
    while (pos < src.length) {
      var tag = src[pos++];
      var t = tag & 3;
      if (t === 0) {
        var l = tag >>> 2;
        if (l >= 60) {
          var nb = l - 59;
          l = 0;
          for (var k = 0; k < nb; k++) l |= src[pos++] << (8 * k);
        }
        l += 1;
        out.set(src.subarray(pos, pos + l), op);
        pos += l;
        op += l;
      } else {
        var length;
        var offset;
        if (t === 1) {
          length = ((tag >>> 2) & 7) + 4;
          offset = ((tag >>> 5) << 8) | src[pos++];
        } else if (t === 2) {
          length = (tag >>> 2) + 1;
          offset = src[pos] | (src[pos + 1] << 8);
          pos += 2;
        } else {
          length = (tag >>> 2) + 1;
          offset = u32(src, pos);
          pos += 4;
        }
        for (var j = 0; j < length; j++) {
          out[op] = out[op - offset];
          op++;
        }
      }
    }
    return out;
  }

  function iwaDecompress(buf) {
    var parts = [];
    var total = 0;
    var p = 0;
    while (p + 4 <= buf.length) {
      var type = buf[p];
      var len = buf[p + 1] | (buf[p + 2] << 8) | (buf[p + 3] << 16);
      p += 4;
      var chunk = buf.subarray(p, p + len);
      p += len;
      var d = type === 0 ? snappyBlock(chunk) : chunk;
      parts.push(d);
      total += d.length;
    }
    var out = new Uint8Array(total);
    var o = 0;
    parts.forEach(function (d) { out.set(d, o); o += d.length; });
    return out;
  }

  // ------------------------------------------------------------------ Protobuf (ohne Schema)

  /** Nachricht → { Feldnummer: [Werte] }; Varints als Number, Längenfelder als Uint8Array. */
  function pb(buf) {
    var f = {};
    var p = 0;
    function varint() {
      var lo = 0;
      var mul = 1;
      var b;
      do {
        b = buf[p++];
        lo += (b & 0x7f) * mul;
        mul *= 128;
      } while (b & 0x80 && p < buf.length);
      return lo;
    }
    while (p < buf.length) {
      var key = varint();
      var no = Math.floor(key / 8);
      var wt = key & 7;
      var v;
      if (wt === 0) v = varint();
      else if (wt === 1) { v = buf.subarray(p, p + 8); p += 8; }
      else if (wt === 2) { var l = varint(); v = buf.subarray(p, p + l); p += l; }
      else if (wt === 5) { v = buf.subarray(p, p + 4); p += 4; }
      else break; // unbekannt → Rest ignorieren
      (f[no] || (f[no] = [])).push(v);
    }
    return f;
  }
  function one(f, no) { return f && f[no] ? f[no][0] : undefined; }
  function all(f, no) { return (f && f[no]) || []; }
  function msg(f, no) { var v = one(f, no); return v instanceof Uint8Array ? pb(v) : null; }
  function str(f, no) { var v = one(f, no); return v instanceof Uint8Array ? new TextDecoder().decode(v) : undefined; }
  function flt(f, no) {
    var v = one(f, no);
    if (!(v instanceof Uint8Array) || v.length !== 4) return undefined;
    return new DataView(v.buffer, v.byteOffset, 4).getFloat32(0, true);
  }
  function dbl(f, no) {
    var v = one(f, no);
    if (!(v instanceof Uint8Array) || v.length !== 8) return undefined;
    return new DataView(v.buffer, v.byteOffset, 8).getFloat64(0, true);
  }
  function ref(f, no) { var r = msg(f, no); return r ? one(r, 1) : undefined; }

  /** IWA-Datei → Objekte { id: { type, data } } */
  function readObjects(buf, objects) {
    var p = 0;
    function varint() {
      var v = 0;
      var mul = 1;
      var b;
      do { b = buf[p++]; v += (b & 0x7f) * mul; mul *= 128; } while (b & 0x80);
      return v;
    }
    while (p < buf.length) {
      var infoLen = varint();
      var info = pb(buf.subarray(p, p + infoLen));
      p += infoLen;
      var id = one(info, 1);
      var infos = all(info, 2).map(pb);
      infos.forEach(function (mi, i) {
        var len = one(mi, 3) || 0;
        var data = buf.subarray(p, p + len);
        p += len;
        if (i === 0) objects[id] = { type: one(mi, 1), data: data };
      });
    }
  }

  // ------------------------------------------------------------------ Dokument auslesen

  var T = {
    STORAGE: [2001, 2005],
    DRAWABLE_ATTACHMENT: 2003,
    SHAPE_INFO: 2011,
    CHAR_STYLE: 2021,
    PARA_STYLE: 2022,
    LIST_STYLE: 2023,
    IMAGE: 3005,
    PACKAGE_METADATA: 11006,
    TABLE_INFO: 6000,
    TABLE_MODEL: 6001,
  };

  function Doc(objects, files) {
    this.objects = objects;
    this.files = files;
    this.cache = {};
  }
  Doc.prototype.get = function (id) {
    if (id == null) return null;
    if (this.cache[id]) return this.cache[id];
    var o = this.objects[id];
    if (!o) return null;
    var r = { id: id, type: o.type, f: pb(o.data) };
    this.cache[id] = r;
    return r;
  };
  Doc.prototype.ofType = function (types) {
    var out = [];
    for (var id in this.objects) if (types.indexOf(this.objects[id].type) >= 0) out.push(this.get(Number(id)));
    return out;
  };

  /** Zeichen-Eigenschaften (CharacterStylePropertiesArchive) */
  function charProps(f) {
    if (!f) return {};
    var p = {};
    if (f[1]) p.bold = !!one(f, 1);
    if (f[2]) p.italic = !!one(f, 2);
    if (f[3]) p.size = flt(f, 3);
    if (f[5] && !one(f, 4)) p.font = str(f, 5);
    if (f[7] && !one(f, 6)) p.color = color(msg(f, 7));
    if (f[10]) p.vert = one(f, 10); // 1 hoch, 2 tief
    if (f[11]) p.underline = one(f, 11) > 0;
    if (f[12]) p.strike = one(f, 12) > 0;
    if (f[26] && !one(f, 25)) p.highlight = color(msg(f, 26));
    return p;
  }
  function paraProps(f) {
    if (!f) return {};
    var p = {};
    if (f[1]) p.align = one(f, 1); // 0 links, 1 rechts, 2 zentriert, 3 Blocksatz
    if (f[7]) p.firstIndent = flt(f, 7);
    if (f[11]) p.left = flt(f, 11);
    if (f[19]) p.right = flt(f, 19);
    if (f[20]) p.after = flt(f, 20);
    if (f[21]) p.before = flt(f, 21);
    if (f[14]) p.pageBreak = !!one(f, 14);
    if (f[27] && one(f, 27) < 10) p.outline = one(f, 27);
    var ls = msg(f, 13);
    if (ls && !one(f, 12)) {
      // LineSpacingArchive: 1 mode, 2 amount
      p.lineMode = one(ls, 1) || 0;
      p.lineAmount = flt(ls, 2);
    }
    return p;
  }
  /** TSP.Color: 1 model, 3 r, 4 g, 5 b, 6 a (0…1) */
  function color(c) {
    if (!c) return null;
    var r = flt(c, 3);
    var g = flt(c, 4);
    var b = flt(c, 5);
    var a = flt(c, 6);
    if (r == null && g == null && b == null) {
      var w = flt(c, 11); // Graustufe
      if (w == null) return null;
      r = g = b = w;
    }
    if (a != null && a < 0.05) return null;
    function h(x) { return ('0' + Math.round(Math.max(0, Math.min(1, x || 0)) * 255).toString(16)).slice(-2); }
    return h(r) + h(g) + h(b);
  }
  function merge(a, b) {
    var o = {};
    var k;
    for (k in a) o[k] = a[k];
    for (k in b) if (b[k] !== undefined) o[k] = b[k];
    return o;
  }

  /** Stil inkl. Elternkette auflösen → { name, para, char } */
  Doc.prototype.style = function (id) {
    var key = 's' + id;
    if (this.cache[key]) return this.cache[key];
    var s = this.get(id);
    var out = { name: '', para: {}, char: {} };
    if (s) {
      var sup = msg(s.f, 1);
      var parentId = sup ? ref(sup, 3) : undefined;
      var parent = parentId && parentId !== id ? this.style(parentId) : null;
      out.name = (sup && str(sup, 1)) || (parent && parent.name) || '';
      out.char = merge(parent ? parent.char : {}, charProps(msg(s.f, 11)));
      out.para = merge(parent ? parent.para : {}, s.type === T.PARA_STYLE ? paraProps(msg(s.f, 12)) : {});
      if (s.type === T.PARA_STYLE) {
        var pp = msg(s.f, 12);
        var list = pp && !one(pp, 39) ? ref(pp, 40) : undefined;
        out.para.list = list !== undefined ? list : parent ? parent.para.list : undefined;
      }
    }
    this.cache[key] = out;
    return out;
  };

  /** ListStyleArchive: 11 list_types (0 none, 1 bullet, 2 image, 3 number) je Ebene */
  Doc.prototype.listKind = function (id, level) {
    var s = this.get(id);
    if (!s) return 0;
    var types = all(s.f, 11);
    if (!types.length) {
      var sup = msg(s.f, 1);
      var parent = sup ? ref(sup, 3) : undefined;
      return parent && parent !== id ? this.listKind(parent, level) : 0;
    }
    var t = types[Math.min(level, types.length - 1)];
    return typeof t === 'number' ? t : 0;
  };

  function table(f, no) {
    var t = msg(f, no);
    return t ? all(t, 1).map(function (e) {
      var a = pb(e);
      return { at: one(a, 1) || 0, obj: ref(a, 2), first: one(a, 2), second: one(a, 3) };
    }) : [];
  }
  function at(entries, index) {
    var found = null;
    for (var i = 0; i < entries.length && entries[i].at <= index; i++) found = entries[i];
    return found;
  }
  /** Wie at(), aber Einträge ohne Objekt erben das zuletzt gesetzte (Absatzformate). */
  function atSet(entries, index) {
    var found = null;
    for (var i = 0; i < entries.length && entries[i].at <= index; i++) if (entries[i].obj) found = entries[i];
    return found;
  }

  /** Text einer StorageArchive in Absätze mit Läufen zerlegen. */
  Doc.prototype.paragraphs = function (storage, depth) {
    var self = this;
    var f = storage.f;
    var text = all(f, 3).map(function (b) { return new TextDecoder().decode(b); }).join('');
    var paraStyles = table(f, 5);
    var paraData = table(f, 6);
    var listStyles = table(f, 7);
    var charStyles = table(f, 8);
    var attachments = table(f, 9);
    var paras = [];
    var start = 0;
    var chars = Array.from ? Array.from(text) : text.split('');
    // Index in UTF-16-Einheiten (wie Apple) → Position im String
    var units = [];
    var u = 0;
    for (var c = 0; c < chars.length; c++) { units.push(u); u += chars[c].length; }
    function flush(endIdx) {
      var ps = atSet(paraStyles, units[start] || 0);
      var style = ps ? self.style(ps.obj) : { name: '', para: {}, char: {} };
      var pd = at(paraData, units[start] || 0);
      var level = pd ? pd.first || 0 : 0;
      var lsEntry = at(listStyles, units[start] || 0);
      var listId = lsEntry && lsEntry.obj ? lsEntry.obj : style.para.list;
      var listKind = listId ? self.listKind(listId, level) : 0;
      var para = { style: style, level: level, list: listKind, runs: [] };
      var run = null;
      for (var i = start; i < endIdx; i++) {
        var ch = chars[i];
        var pos = units[i];
        if (ch === '\ufffc') {
          var att = at(attachments, pos);
          if (att && att.at === pos) {
            var parts = self.attachment(att.obj, depth);
            if (parts) {
              run = null;
              para.runs.push(parts);
            }
          }
          continue;
        }
        var cs = at(charStyles, pos);
        var props = merge(style.char, cs && cs.obj ? self.style(cs.obj).char : {});
        var key = JSON.stringify(props);
        if (ch === '\u2028' || ch === '\u000b') ch = '\n'; // Zeilenumbruch im Absatz
        if (ch === '\u0004' || ch === '\u0005' || ch === '\u000c' || ch === '\u000e') {
          // Seiten-/Abschnitts-/Spaltenumbruch
          para.runs.push({ pageBreak: true });
          run = null;
          continue;
        }
        if (!run || run.key !== key) {
          run = { key: key, props: props, text: '' };
          para.runs.push(run);
        }
        run.text += ch;
      }
      paras.push(para);
    }
    for (var i = 0; i < chars.length; i++) {
      if (chars[i] === '\n' || chars[i] === '\u2029') {
        flush(i);
        start = i + 1;
      }
    }
    if (start < chars.length) flush(chars.length);
    return paras;
  };

  /** Angehängtes Objekt (Bild, Tabelle, Textfeld) an der Stelle U+FFFC */
  Doc.prototype.attachment = function (id, depth) {
    var att = this.get(id);
    if (!att) return null;
    var drawableId = att.type === T.DRAWABLE_ATTACHMENT ? ref(att.f, 1) : id;
    return this.drawable(drawableId, depth || 0);
  };

  Doc.prototype.drawable = function (id, depth) {
    try {
      return this.drawableInner(id, depth);
    } catch (e) {
      console.warn('[Pages] Objekt übersprungen', id, e);
      return null;
    }
  };

  Doc.prototype.drawableInner = function (id, depth) {
    var d = this.get(id);
    if (!d || depth > 4) return null;
    this.used = this.used || {};
    this.used[id] = true;
    if (d.type === T.IMAGE) return this.image(d);
    if (d.type === T.SHAPE_INFO) {
      // Textfeld/Form: eigener Text (owned_storage = Feld 4, früher Feld 2)
      var storage = this.get(ref(d.f, 4) || ref(d.f, 2));
      if (storage && T.STORAGE.indexOf(storage.type) >= 0) {
        return { block: this.paragraphs(storage, depth + 1) };
      }
      return null;
    }
    if (d.type === T.TABLE_INFO) {
      var model = this.get(ref(d.f, 2));
      return model ? this.table(model) : null;
    }
    // Gruppen (TSD.GroupArchive 3008): Kinder in Feld 2
    if (d.type === 3008) {
      var self = this;
      var blocks = [];
      all(d.f, 2).forEach(function (r) {
        var child = self.drawable(one(pb(r), 1), depth + 1);
        if (child) blocks.push(child);
      });
      return blocks.length ? { group: blocks } : null;
    }
    return null;
  };

  Doc.prototype.image = function (img) {
    // DataReference: Feld 1 = Kennung der Datei
    var dataRef = msg(img.f, 11) || msg(img.f, 13) || msg(img.f, 12);
    var dataId = dataRef ? one(dataRef, 1) : undefined;
    var name = dataId !== undefined ? this.dataNames[dataId] : null;
    if (!name) return null;
    // Größe aus der Geometrie (DrawableArchive.geometry = 1 → size = 2 {w,h})
    var sup = msg(img.f, 1);
    var geo = sup ? msg(sup, 1) : null;
    var size = geo ? msg(geo, 2) : null;
    var w = size ? flt(size, 1) : null;
    var h = size ? flt(size, 2) : null;
    if (!w || !h) {
      var nat = msg(img.f, 9) || msg(img.f, 4);
      w = nat ? flt(nat, 1) : 200;
      h = nat ? flt(nat, 2) : 150;
    }
    return { image: name, w: w, h: h };
  };

  /**
   * Tabelle (TST.TableModelArchive): Zeilen/Spalten, Zelltexte aus den Datenlisten.
   * Zellen sind in Kacheln (TileStorage) als Binärpuffer abgelegt.
   */
  Doc.prototype.table = function (model) {
    var self = this;
    var f = model.f;
    var rows = one(f, 6) || 0; // number_of_rows
    var cols = one(f, 7) || 0; // number_of_columns
    var store = msg(f, 4); // DataStore
    if (!store || !rows || !cols || rows * cols > 20000) return null;
    var strings = this.dataList(ref(store, 4)); // stringTable
    var richText = this.dataList(ref(store, 17)); // rich_text_table (Payload-Referenzen)
    var grid = [];
    for (var r = 0; r < rows; r++) {
      grid.push(new Array(cols).fill(''));
    }
    var tiles = msg(store, 3); // TileStorage
    if (tiles) {
      var tileSize = one(tiles, 2) || 256;
      all(tiles, 1).forEach(function (t) {
        var tf = pb(t);
        var tileStart = (one(tf, 1) || 0) * tileSize; // tileid → erste Zeile der Kachel
        var tile = self.get(ref(tf, 2));
        if (!tile) return;
        all(tile.f, 5).forEach(function (rowBuf) {
          var rf = pb(rowBuf);
          var row = tileStart + (one(rf, 1) || 0);
          var cellStorage = one(rf, 6) || one(rf, 3);
          var offsets = one(rf, 7) || one(rf, 4);
          if (!(cellStorage instanceof Uint8Array) || !(offsets instanceof Uint8Array)) return;
          var wide = !!one(rf, 8);
          var dv = new DataView(offsets.buffer, offsets.byteOffset, offsets.length);
          for (var c = 0; c < Math.min(cols, offsets.length / 2); c++) {
            var off = dv.getInt16(c * 2, true);
            if (off < 0) continue;
            if (wide) off *= 4;
            var value = cellValue(cellStorage, off, strings, richText, self);
            if (value !== null && grid[row]) grid[row][c] = value;
          }
        });
      });
    }
    return { table: grid };
  };

  /** Datenliste (TST.TableDataList, 6005): Kennung → String bzw. Objektreferenz */
  Doc.prototype.dataList = function (id) {
    var list = this.get(id);
    var out = {};
    if (!list) return out;
    all(list.f, 3).forEach(function (e) {
      var ef = pb(e);
      var key = one(ef, 1);
      var s = str(ef, 3);
      if (s !== undefined) out[key] = s;
      else if (ef[9]) out[key] = { ref: ref(ef, 9) };
      else if (ef[4]) out[key] = { ref: ref(ef, 4) };
    });
    return out;
  };

  /** Zelle im Format v5 (Pages/Numbers ab 2019; ältere v4 ähnlich) */
  function cellValue(buf, off, strings, rich, doc) {
    if (off + 12 > buf.length) return null;
    var dv = new DataView(buf.buffer, buf.byteOffset, buf.length);
    var version = buf[off];
    var type = buf[off + 1];
    if (version >= 5) {
      var flags = dv.getUint32(off + 8, true);
      var p = off + 12;
      var dec = null;
      var num = null;
      var date = null;
      var sid = null;
      var rid = null;
      if (flags & 0x1) { dec = decimal128(buf, p); p += 16; }
      if (flags & 0x2) { num = dv.getFloat64(p, true); p += 8; }
      if (flags & 0x4) { date = dv.getFloat64(p, true); p += 8; }
      if (flags & 0x8) { sid = dv.getInt32(p, true); p += 4; }
      if (flags & 0x10) { rid = dv.getInt32(p, true); p += 4; }
      if (sid !== null && strings[sid] !== undefined) return strings[sid];
      if (rid !== null && rich[rid] && rich[rid].ref) return doc.richCell(rich[rid].ref);
      if (dec !== null) return formatNumber(dec);
      if (num !== null) return type === 7 ? (num ? 'WAHR' : 'FALSCH') : formatNumber(num);
      if (date !== null) {
        var d = new Date(Date.UTC(2001, 0, 1) + date * 1000);
        return d.toLocaleDateString('de-DE');
      }
      return '';
    }
    // v4 (ältere Dateien): Kennzeichen ab Byte 4, Werte ab Byte 12
    var flags4 = dv.getUint32(off + 4, true);
    var q = off + 12;
    if (flags4 & 0x2) q += 4; // Zellstil
    if (flags4 & 0x80) q += 4; // Textstil
    if (flags4 & 0x400) q += 4; // bedingter Stil
    if (flags4 & 0x800) q += 4; // angewandte Regel
    if (flags4 & 0x4) q += 4; // Format
    if (flags4 & 0x8) q += 4; // Formel
    if (flags4 & 0x10) {
      var s4 = dv.getInt32(q, true);
      return strings[s4] !== undefined ? strings[s4] : '';
    }
    if (flags4 & 0x20) {
      var n4 = dv.getFloat64(q, true);
      return type === 6 ? (n4 ? 'WAHR' : 'FALSCH') : formatNumber(n4);
    }
    if (flags4 & 0x40) {
      var d4 = new Date(Date.UTC(2001, 0, 1) + dv.getFloat64(q, true) * 1000);
      return d4.toLocaleDateString('de-DE');
    }
    if (flags4 & 0x200) {
      var r4 = dv.getInt32(q, true);
      return rich[r4] && rich[r4].ref ? doc.richCell(rich[r4].ref) : '';
    }
    return '';
  }
  function decimal128(buf, p) {
    // IEEE 754 decimal128 (BID): reicht für übliche Tabellenwerte
    var lo = 0;
    for (var i = 13; i >= 0; i--) lo = lo * 256 + buf[p + i];
    var hi = buf[p + 15] * 256 + buf[p + 14];
    var exp = ((hi & 0x7ffe) >> 1) - 0x1820;
    var sign = hi & 0x8000 ? -1 : 1;
    return sign * lo * Math.pow(10, exp);
  }
  function formatNumber(n) {
    if (!isFinite(n)) return '';
    return Number(n.toPrecision(12)).toLocaleString('de-DE', { maximumFractionDigits: 10 });
  }
  Doc.prototype.richCell = function (id) {
    var payload = this.get(id);
    var storage = payload && this.get(ref(payload.f, 1));
    if (!storage || T.STORAGE.indexOf(storage.type) < 0) return '';
    return all(storage.f, 3).map(function (b) { return new TextDecoder().decode(b); }).join('').replace(/[\u2029\n]+$/, '');
  };

  /**
   * Frei platzierte Objekte (nicht im Textfluss verankert): Bilder, Tabellen, Textfelder,
   * die bisher nicht vorkamen. Sie werden am Ende angehängt.
   */
  Doc.prototype.floating = function () {
    var self = this;
    var out = [];
    this.used = this.used || {};
    var bodyId = this.bodyId;
    this.ofType([T.IMAGE, T.TABLE_INFO, T.SHAPE_INFO]).forEach(function (d) {
      if (self.used[d.id]) return;
      if (d.type === T.SHAPE_INFO) {
        var st = self.get(ref(d.f, 4) || ref(d.f, 2));
        if (!st || st.id === bodyId) return;
        var txt = all(st.f, 3).map(function (b) { return new TextDecoder().decode(b); }).join('').trim();
        if (!txt) return;
      }
      var part = self.drawable(d.id, 1);
      if (part) out.push(part);
    });
    return out;
  };

  /** Haupttext: die größte Textablage vom Typ BODY */
  Doc.prototype.body = function () {
    var best = null;
    var bestLen = -1;
    this.ofType(T.STORAGE).forEach(function (s) {
      var kind = one(s.f, 1) || 0;
      if (kind !== 0) return;
      var len = all(s.f, 3).reduce(function (n, b) { return n + b.length; }, 0);
      if (len > bestLen) { best = s; bestLen = len; }
    });
    this.bodyId = best ? best.id : null;
    return best;
  };

  // ------------------------------------------------------------------ DOCX schreiben

  function esc(s) {
    return String(s).replace(/[&<>"]/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]; })
      // in XML unzulässige Steuerzeichen entfernen
      .replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\ufffe\uffff]/g, '');
  }
  var TW = 20; // Punkt → Twips

  function Writer(files) {
    this.files = files;
    this.media = [];
    this.body = [];
    this.imageId = 0;
  }
  Writer.prototype.runXml = function (run) {
    if (run.pageBreak) return '<w:r><w:br w:type="page"/></w:r>';
    var p = run.props || {};
    var rpr = '';
    if (p.font) rpr += '<w:rFonts w:ascii="' + esc(fontName(p.font)) + '" w:hAnsi="' + esc(fontName(p.font)) + '" w:cs="' + esc(fontName(p.font)) + '"/>';
    if (p.bold) rpr += '<w:b/>';
    if (p.italic) rpr += '<w:i/>';
    if (p.strike) rpr += '<w:strike/>';
    if (p.color && p.color !== '000000') rpr += '<w:color w:val="' + p.color + '"/>';
    if (p.size) rpr += '<w:sz w:val="' + Math.round(p.size * 2) + '"/>';
    if (p.highlight && p.highlight !== 'ffffff') rpr += '<w:shd w:val="clear" w:color="auto" w:fill="' + p.highlight + '"/>';
    if (p.underline) rpr += '<w:u w:val="single"/>';
    if (p.vert === 1) rpr += '<w:vertAlign w:val="superscript"/>';
    if (p.vert === 2) rpr += '<w:vertAlign w:val="subscript"/>';
    var out = '';
    var pieces = run.text.split('\n');
    for (var i = 0; i < pieces.length; i++) {
      if (i > 0) out += '<w:br/>';
      var tabs = pieces[i].split('\t');
      for (var j = 0; j < tabs.length; j++) {
        if (j > 0) out += '<w:tab/>';
        if (tabs[j]) out += '<w:t xml:space="preserve">' + esc(tabs[j]) + '</w:t>';
      }
    }
    return '<w:r>' + (rpr ? '<w:rPr>' + rpr + '</w:rPr>' : '') + out + '</w:r>';
  };

  function fontName(name) {
    // PostScript-Namen (z. B. „HelveticaNeue-Bold“) auf Familiennamen zurückführen
    var base = String(name).split('-')[0];
    var map = {
      HelveticaNeue: 'Helvetica Neue', Helvetica: 'Helvetica', TimesNewRomanPSMT: 'Times New Roman',
      TimesNewRomanPS: 'Times New Roman', ArialMT: 'Arial', 'Arial': 'Arial', Georgia: 'Georgia',
      Avenir: 'Avenir', AvenirNext: 'Avenir Next', '.SFUI': 'Helvetica Neue', SFPro: 'Helvetica Neue',
      Baskerville: 'Baskerville', Palatino: 'Palatino', Optima: 'Optima', Futura: 'Futura', Cochin: 'Cochin',
      GillSans: 'Gill Sans', Didot: 'Didot', Menlo: 'Menlo', Courier: 'Courier New', CourierNewPSMT: 'Courier New',
    };
    if (map[base]) return map[base];
    return base.replace(/PSMT$|MT$|PS$/, '').replace(/([a-z])([A-Z])/g, '$1 $2');
  }

  Writer.prototype.imageXml = function (img) {
    var data = this.files[img.image];
    if (!data) return '';
    var ext = (img.image.split('.').pop() || 'png').toLowerCase();
    if (ext === 'jpeg') ext = 'jpg';
    if (['png', 'jpg', 'gif', 'bmp', 'tif', 'tiff'].indexOf(ext) < 0) return '';
    var n = ++this.imageId;
    var target = 'media/bild' + n + '.' + ext;
    this.media.push({ name: 'word/' + target, data: data, ext: ext, rid: 'rIdImg' + n, target: target });
    // höchstens Satzspiegelbreite (16 cm)
    var maxW = 453;
    var w = img.w;
    var h = img.h;
    if (w > maxW) { h = h * maxW / w; w = maxW; }
    var cx = Math.round(w * 12700);
    var cy = Math.round(h * 12700);
    return '<w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="' + cx + '" cy="' + cy + '"/>' +
      '<wp:docPr id="' + n + '" name="Bild ' + n + '"/><a:graphic xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">' +
      '<a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">' +
      '<pic:nvPicPr><pic:cNvPr id="' + n + '" name="Bild ' + n + '"/><pic:cNvPicPr/></pic:nvPicPr>' +
      '<pic:blipFill><a:blip r:embed="rIdImg' + n + '"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>' +
      '<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="' + cx + '" cy="' + cy + '"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr>' +
      '</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>';
  };

  Writer.prototype.tableXml = function (grid) {
    var cols = grid.reduce(function (m, r) { return Math.max(m, r.length); }, 0);
    if (!cols) return '';
    var colW = Math.floor(9070 / cols);
    var x = '<w:tbl><w:tblPr><w:tblStyle w:val="Tabellenraster"/><w:tblW w:w="0" w:type="auto"/>' +
      '<w:tblBorders><w:top w:val="single" w:sz="4" w:color="A0A0A0"/><w:left w:val="single" w:sz="4" w:color="A0A0A0"/>' +
      '<w:bottom w:val="single" w:sz="4" w:color="A0A0A0"/><w:right w:val="single" w:sz="4" w:color="A0A0A0"/>' +
      '<w:insideH w:val="single" w:sz="4" w:color="A0A0A0"/><w:insideV w:val="single" w:sz="4" w:color="A0A0A0"/></w:tblBorders>' +
      '</w:tblPr><w:tblGrid>';
    for (var c = 0; c < cols; c++) x += '<w:gridCol w:w="' + colW + '"/>';
    x += '</w:tblGrid>';
    grid.forEach(function (row, ri) {
      x += '<w:tr>';
      for (var c2 = 0; c2 < cols; c2++) {
        var v = row[c2] == null ? '' : String(row[c2]);
        x += '<w:tc><w:tcPr><w:tcW w:w="' + colW + '" w:type="dxa"/></w:tcPr><w:p><w:pPr><w:spacing w:before="40" w:after="40"/></w:pPr>' +
          (v ? '<w:r>' + (ri === 0 ? '<w:rPr><w:b/></w:rPr>' : '') + '<w:t xml:space="preserve">' + esc(v) + '</w:t></w:r>' : '') + '</w:p></w:tc>';
      }
      x += '</w:tr>';
    });
    return x + '</w:tbl><w:p/>';
  };

  Writer.prototype.paragraphs = function (paras) {
    var self = this;
    paras.forEach(function (para) {
      var inline = '';
      var blocks = [];
      para.runs.forEach(function (r) {
        if (r.image) inline += self.imageXml(r);
        else if (r.table) blocks.push(r);
        else if (r.block) blocks.push(r);
        else if (r.group) r.group.forEach(function (g) { if (g.image) inline += self.imageXml(g); else blocks.push(g); });
        else inline += self.runXml(r);
      });
      var hasText = para.runs.some(function (r) { return (r.text && r.text.trim()) || r.image || r.pageBreak; });
      if (hasText || !blocks.length) self.body.push('<w:p>' + self.pPr(para) + inline + '</w:p>');
      blocks.forEach(function (b) {
        if (b.table) self.body.push(self.tableXml(b.table));
        else if (b.block) self.paragraphs(b.block);
      });
    });
  };

  Writer.prototype.pPr = function (para) {
    var p = para.style.para || {};
    var x = '';
    var heading = headingLevel(para.style);
    if (heading) x += '<w:pStyle w:val="' + heading + '"/>';
    if (p.pageBreak) x += '<w:pageBreakBefore/>';
    if (para.list === 1 || para.list === 2 || para.list === 3) {
      x += '<w:numPr><w:ilvl w:val="' + Math.min(8, para.level || 0) + '"/><w:numId w:val="' + (para.list === 3 ? 2 : 1) + '"/></w:numPr>';
    }
    var sp = '';
    if (p.before != null) sp += ' w:before="' + Math.round(p.before * TW) + '"';
    if (p.after != null) sp += ' w:after="' + Math.round(p.after * TW) + '"';
    if (p.lineAmount) {
      if (p.lineMode === 0) sp += ' w:line="' + Math.round(240 * p.lineAmount) + '" w:lineRule="auto"';
      else if (p.lineMode === 1) sp += ' w:line="' + Math.round(p.lineAmount * TW) + '" w:lineRule="atLeast"';
      else if (p.lineMode === 2) sp += ' w:line="' + Math.round(p.lineAmount * TW) + '" w:lineRule="exact"';
    }
    if (sp) x += '<w:spacing' + sp + '/>';
    if (!para.list && (p.left || p.right || p.firstIndent)) {
      x += '<w:ind w:left="' + Math.round((p.left || 0) * TW) + '" w:right="' + Math.round((p.right || 0) * TW) + '"' +
        (p.firstIndent ? ' w:firstLine="' + Math.round(p.firstIndent * TW) + '"' : '') + '/>';
    }
    var jc = { 1: 'right', 2: 'center', 3: 'both' }[p.align];
    if (jc) x += '<w:jc w:val="' + jc + '"/>';
    return x ? '<w:pPr>' + x + '</w:pPr>' : '';
  };

  function headingLevel(style) {
    var n = (style.name || '').toLowerCase();
    if (/^(title|titel)$/.test(n)) return 'Title';
    var m = /(heading|überschrift|ueberschrift)\s*(\d)?/.exec(n);
    if (m) return 'Heading' + (m[2] || '1');
    if (style.para && style.para.outline) return 'Heading' + Math.min(6, style.para.outline);
    return '';
  }

  Writer.prototype.docx = function (title) {
    var docXml = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" ' +
      'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" ' +
      'xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing">' +
      '<w:body>' + this.body.join('') +
      '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1417" w:right="1417" w:bottom="1134" w:left="1417" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr>' +
      '</w:body></w:document>';
    var rels = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      '<Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>' +
      '<Relationship Id="rIdNum" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>' +
      this.media.map(function (m) {
        return '<Relationship Id="' + m.rid + '" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="' + m.target + '"/>';
      }).join('') + '</Relationships>';
    var exts = {};
    this.media.forEach(function (m) { exts[m.ext] = true; });
    var mime = { png: 'image/png', jpg: 'image/jpeg', gif: 'image/gif', bmp: 'image/bmp', tif: 'image/tiff', tiff: 'image/tiff' };
    var types = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>' +
      Object.keys(exts).map(function (e) { return '<Default Extension="' + e + '" ContentType="' + mime[e] + '"/>'; }).join('') +
      '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>' +
      '<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>' +
      '<Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/>' +
      '<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>' +
      '</Types>';
    var rootRels = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>' +
      '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>' +
      '</Relationships>';
    var core = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" ' +
      'xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>' + esc(title || '') + '</dc:title><dc:creator>OfficeDrax (aus Pages)</dc:creator></cp:coreProperties>';
    var entries = [
      ['[Content_Types].xml', types], ['_rels/.rels', rootRels], ['docProps/core.xml', core],
      ['word/document.xml', docXml], ['word/_rels/document.xml.rels', rels],
      ['word/styles.xml', STYLES], ['word/numbering.xml', NUMBERING],
    ];
    var enc = new TextEncoder();
    var list = entries.map(function (e) { return { name: e[0], data: enc.encode(e[1]) }; });
    this.media.forEach(function (m) { list.push({ name: m.name, data: m.data }); });
    return writeZip(list);
  };

  var STYLES = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
    '<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">' +
    '<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Helvetica Neue" w:hAnsi="Helvetica Neue" w:cs="Helvetica Neue" w:eastAsia="Helvetica Neue"/>' +
    '<w:sz w:val="22"/><w:lang w:val="de-DE"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="264" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>' +
    '<w:style w:type="paragraph" w:default="1" w:styleId="Standard"><w:name w:val="Normal"/></w:style>' +
    '<w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Standard"/><w:next w:val="Standard"/><w:pPr><w:spacing w:after="240"/></w:pPr><w:rPr><w:b/><w:sz w:val="48"/></w:rPr></w:style>' +
    [1, 2, 3, 4, 5, 6].map(function (i) {
      var size = [0, 36, 30, 26, 24, 22, 22][i];
      return '<w:style w:type="paragraph" w:styleId="Heading' + i + '"><w:name w:val="heading ' + i + '"/><w:basedOn w:val="Standard"/><w:next w:val="Standard"/>' +
        '<w:pPr><w:keepNext/><w:spacing w:before="240" w:after="120"/><w:outlineLvl w:val="' + (i - 1) + '"/></w:pPr><w:rPr><w:b/><w:sz w:val="' + size + '"/></w:rPr></w:style>';
    }).join('') +
    '<w:style w:type="table" w:styleId="Tabellenraster"><w:name w:val="Table Grid"/><w:tblPr><w:tblCellMar><w:left w:w="80" w:type="dxa"/><w:right w:w="80" w:type="dxa"/></w:tblCellMar></w:tblPr></w:style>' +
    '</w:styles>';

  var NUMBERING = (function () {
    var bullets = ['•', '◦', '▪'];
    function levels(kind) {
      var x = '';
      for (var l = 0; l < 9; l++) {
        var ind = 360 + l * 360;
        x += '<w:lvl w:ilvl="' + l + '"><w:start w:val="1"/>' +
          (kind === 'bullet'
            ? '<w:numFmt w:val="bullet"/><w:lvlText w:val="' + bullets[l % 3] + '"/>'
            : '<w:numFmt w:val="' + ['decimal', 'lowerLetter', 'lowerRoman'][l % 3] + '"/><w:lvlText w:val="%' + (l + 1) + '."/>') +
          '<w:lvlJc w:val="left"/><w:pPr><w:ind w:left="' + ind + '" w:hanging="360"/></w:pPr></w:lvl>';
      }
      return x;
    }
    return '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">' +
      '<w:abstractNum w:abstractNumId="0">' + levels('bullet') + '</w:abstractNum>' +
      '<w:abstractNum w:abstractNumId="1">' + levels('number') + '</w:abstractNum>' +
      '<w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num><w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num>' +
      '</w:numbering>';
  })();

  // ------------------------------------------------------------------ ZIP schreiben (ungepackt)

  var CRC = (function () {
    var t = new Uint32Array(256);
    for (var n = 0; n < 256; n++) {
      var c = n;
      for (var k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
      t[n] = c >>> 0;
    }
    return t;
  })();
  function crc32(d) {
    var c = 0xffffffff;
    for (var i = 0; i < d.length; i++) c = CRC[(c ^ d[i]) & 0xff] ^ (c >>> 8);
    return (c ^ 0xffffffff) >>> 0;
  }
  function writeZip(list) {
    var enc = new TextEncoder();
    var chunks = [];
    var central = [];
    var offset = 0;
    list.forEach(function (f) {
      var name = enc.encode(f.name);
      var crc = crc32(f.data);
      var h = new DataView(new ArrayBuffer(30));
      h.setUint32(0, 0x04034b50, true); h.setUint16(4, 20, true); h.setUint16(6, 0x0800, true);
      h.setUint16(8, 0, true); h.setUint32(14, crc, true); h.setUint32(18, f.data.length, true);
      h.setUint32(22, f.data.length, true); h.setUint16(26, name.length, true);
      chunks.push(new Uint8Array(h.buffer), name, f.data);
      var c = new DataView(new ArrayBuffer(46));
      c.setUint32(0, 0x02014b50, true); c.setUint16(4, 20, true); c.setUint16(6, 20, true); c.setUint16(8, 0x0800, true);
      c.setUint32(16, crc, true); c.setUint32(20, f.data.length, true); c.setUint32(24, f.data.length, true);
      c.setUint16(28, name.length, true); c.setUint32(42, offset, true);
      central.push(new Uint8Array(c.buffer), name);
      offset += 30 + name.length + f.data.length;
    });
    var cdSize = central.reduce(function (n, b) { return n + b.length; }, 0);
    var e = new DataView(new ArrayBuffer(22));
    e.setUint32(0, 0x06054b50, true); e.setUint16(8, list.length, true); e.setUint16(10, list.length, true);
    e.setUint32(12, cdSize, true); e.setUint32(16, offset, true);
    var parts = chunks.concat(central, [new Uint8Array(e.buffer)]);
    var total = parts.reduce(function (n, b) { return n + b.length; }, 0);
    var out = new Uint8Array(total);
    var o = 0;
    parts.forEach(function (b) { out.set(b, o); o += b.length; });
    return out;
  }

  // ------------------------------------------------------------------ Einstieg

  /**
   * .pages (ArrayBuffer/Uint8Array) → { format: 'pdf' | 'docx', bytes: Uint8Array, note? }
   */
  function convert(input) {
    var bytes = input instanceof Uint8Array ? input : new Uint8Array(input);
    var zip = readZip(bytes);
    var names = zip.names;
    var has = function (n) { return names.indexOf(n) >= 0; };
    // Pages '09: vollständige PDF-Vorschau
    var pdfName = names.filter(function (n) { return /(^|\/)QuickLook\/Preview\.pdf$/i.test(n); })[0];
    if (pdfName && !names.some(function (n) { return /\.iwa$/.test(n); })) {
      return zip.read(pdfName).then(function (pdf) { return { format: 'pdf', bytes: pdf }; });
    }
    var iwa = names.filter(function (n) { return /(^|\/)Index\/.*\.iwa$/.test(n); });
    if (!iwa.length) {
      if (pdfName) return zip.read(pdfName).then(function (pdf) { return { format: 'pdf', bytes: pdf }; });
      return Promise.reject(new Error('Diese Pages-Datei enthält keine lesbaren Inhalte.'));
    }
    var objects = {};
    return Promise.all(iwa.map(function (n) {
      return zip.read(n).then(function (buf) {
        try { readObjects(iwaDecompress(buf), objects); } catch (e) { console.warn('[Pages] ' + n, e); }
      });
    })).then(function () {
      var doc = new Doc(objects, {});
      // Dateinamen der eingebetteten Bilder (TSP.PackageMetadata.datas)
      doc.dataNames = {};
      doc.ofType([T.PACKAGE_METADATA]).forEach(function (m) {
        all(m.f, 4).forEach(function (d) {
          var df = pb(d);
          doc.dataNames[one(df, 1)] = 'Data/' + (str(df, 4) || str(df, 3));
        });
      });
      var body = doc.body();
      if (!body) throw new Error('Kein Text in der Pages-Datei gefunden.');
      var paras = doc.paragraphs(body, 0);
      var extra = doc.floating();
      if (extra.length) {
        paras.push({ style: { name: '', para: {}, char: {} }, level: 0, list: 0, runs: [] });
        paras.push({
          style: { name: 'Heading 3', para: {}, char: {} }, level: 0, list: 0,
          runs: [{ key: 'h', props: {}, text: 'Frei platzierte Inhalte' }],
        });
        extra.forEach(function (e) {
          paras.push({ style: { name: '', para: {}, char: {} }, level: 0, list: 0, runs: [e] });
        });
      }
      // Benötigte Bilder laden
      var needed = {};
      (function collect(list) {
        list.forEach(function (p) {
          p.runs.forEach(function (r) {
            if (r.image) needed[r.image] = true;
            if (r.block) collect(r.block);
            if (r.group) r.group.forEach(function (g) { if (g.image) needed[g.image] = true; if (g.block) collect(g.block); });
          });
        });
      })(paras);
      var files = {};
      return Promise.all(Object.keys(needed).map(function (n) {
        var actual = has(n) ? n : names.filter(function (x) { return x.toLowerCase() === n.toLowerCase(); })[0];
        return actual ? zip.read(actual).then(function (d) { files[n] = d; }) : null;
      })).then(function () {
        var w = new Writer(files);
        w.paragraphs(paras);
        return { format: 'docx', bytes: w.docx() };
      });
    });
  }

  root.OfficeDraxPages = { convert: convert, _internal: { readZip: readZip, iwaDecompress: iwaDecompress, readObjects: readObjects, pb: pb, Doc: Doc } };
})(typeof window !== 'undefined' ? window : globalThis);
