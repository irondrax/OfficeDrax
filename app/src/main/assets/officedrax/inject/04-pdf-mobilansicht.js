  // ==== inject/04-pdf-mobilansicht.js: PDF-Mobilansicht: Text der Seiten als umbrochene Absätze.
  // ---- PDF-Mobilansicht --------------------------------------------------------------------
  var pdfReader = null;
  var pdfFont = 18;
  try {
    pdfFont = parseInt(localStorage.getItem('officedrax-pdfreader-font'), 10) || 18;
  } catch (e) {}
  /** Zeilen einer Seite zu Absätzen zusammenfügen (PDF kennt nur Zeilen). */
  function reflow(lines) {
    var paras = [];
    var cur = '';
    for (var i = 0; i < lines.length; i++) {
      var l = lines[i].replace(/\s+/g, ' ').trim();
      if (!l) {
        if (cur) paras.push(cur);
        cur = '';
        continue;
      }
      if (!cur) {
        cur = l;
        continue;
      }
      var endsSentence = /[.!?:;…)"“”»]$/.test(cur);
      var startsLower = /^[a-zäöüß0-9,(]/.test(l);
      if (/[A-Za-zÄÖÜäöüß]-$/.test(cur) && /^[a-zäöüß]/.test(l)) cur = cur.slice(0, -1) + l;
      else if (!endsSentence || startsLower) cur += ' ' + l;
      else {
        paras.push(cur);
        cur = l;
      }
    }
    if (cur) paras.push(cur);
    return paras;
  }
  /** Text einer PDF-Seite als Absätze (die Markierung danach mit removeSelection aufheben). */
  function pdfPageLines(f, page) {
    var lines = [];
    try {
      f.selectWholePage(page);
      var doc = new DOMParser().parseFromString('<div>' + (f.copy() || '') + '</div>', 'text/html');
      doc.querySelectorAll('p').forEach(function (p) {
        lines.push(p.textContent || '');
      });
    } catch (e) {}
    return reflow(lines);
  }
  function pdfReaderFont(delta) {
    pdfFont = Math.max(12, Math.min(34, pdfFont + delta));
    try {
      localStorage.setItem('officedrax-pdfreader-font', String(pdfFont));
    } catch (e) {}
    if (pdfReader) pdfReader.body.style.fontSize = pdfFont + 'px';
  }
  function openPdfReader() {
    var dr;
    try {
      dr = Asc.editor.getDocumentRenderer();
    } catch (e) {}
    var f = dr && dr.file;
    if (!f || !f.pages || typeof f.selectWholePage !== 'function' || typeof f.copy !== 'function') return;
    var tb = document.getElementById('toolbar');
    var top = tb ? Math.round(tb.getBoundingClientRect().bottom) : 0;
    var el = document.createElement('div');
    el.id = 'officedrax-pdfreader';
    el.style.cssText =
      'position:fixed;left:0;right:0;bottom:0;top:' + top + 'px;z-index:4;background:#fff;color:#16181d;overflow-y:auto;' +
      '-webkit-overflow-scrolling:touch;touch-action:pan-y;overscroll-behavior:contain;';
    var bar = document.createElement('div');
    bar.style.cssText =
      'position:sticky;top:0;display:flex;justify-content:flex-end;gap:6px;padding:8px 10px;background:rgba(255,255,255,.92);' +
      'z-index:1;border-bottom:1px solid #e6e8ee;';
    function fbtn(label, d) {
      var b = document.createElement('button');
      b.type = 'button';
      b.textContent = label;
      b.style.cssText = 'height:32px;min-width:44px;border:0;border-radius:16px;background:#eef1f6;color:#222;font:600 15px -apple-system,Roboto,sans-serif;';
      b.addEventListener('click', function () {
        pdfReaderFont(d);
      });
      return b;
    }
    bar.appendChild(fbtn('A−', -2));
    bar.appendChild(fbtn('A+', 2));
    var body = document.createElement('div');
    body.style.cssText = 'padding:4px 18px 80px;font:' + pdfFont + 'px/1.55 Georgia,"Noto Serif",serif;word-wrap:break-word;';
    el.appendChild(bar);
    el.appendChild(body);
    document.body.appendChild(el);
    pdfReader = { el: el, body: body };
    var n = f.pages.length;
    var i = 0;
    var anyText = false;
    function step() {
      if (!pdfReader || pdfReader.el !== el) return;
      var end = Math.min(n, i + 4);
      for (; i < end; i++) {
        var lines = pdfPageLines(f, i);
        var h = document.createElement('div');
        h.textContent = 'Seite ' + (i + 1);
        h.style.cssText = 'margin:22px 0 8px;font:600 12px -apple-system,Roboto,sans-serif;letter-spacing:.06em;text-transform:uppercase;color:#8a93a6;';
        body.appendChild(h);
        lines.forEach(function (t) {
          anyText = true;
          var pEl = document.createElement('p');
          pEl.textContent = t;
          pEl.style.cssText = 'margin:0 0 .8em;';
          body.appendChild(pEl);
        });
      }
      try {
        f.removeSelection();
      } catch (e) {}
      if (i < n) setTimeout(step, 0);
      else if (!anyText) {
        var m = document.createElement('p');
        m.textContent = 'In diesem PDF wurde kein Text gefunden (z. B. eingescannte Seiten). Die Mobilansicht ist dafür nicht möglich.';
        m.style.cssText = 'color:#8a93a6;font:15px -apple-system,Roboto,sans-serif;';
        body.appendChild(m);
      }
    }
    step();
    notifyMobileView();
  }
  function closePdfReader() {
    if (!pdfReader) return;
    pdfReader.el.remove();
    pdfReader = null;
    try {
      Asc.editor.getDocumentRenderer().file.removeSelection();
    } catch (e) {}
    notifyMobileView();
  }
  window.__officedraxSetMobile = function (on) {
    mobileWanted = !!on;
    try {
      localStorage.setItem(MOBILE_KEY, on ? '1' : '0');
    } catch (e) {}
    ensureMobileView();
    return readerOn();
  };
  window.__officedraxMobileView = function (on) {
    mobileWanted = !!on;
    ensureMobileView();
    return readerOn();
  };

