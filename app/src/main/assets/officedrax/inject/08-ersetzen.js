  // ==== inject/08-ersetzen.js: Suchen und Ersetzen.
  /**
   * Suchen und Ersetzen (Word, Excel, PowerPoint): eigener Dialog mit „Weiter suchen“, „Ersetzen“
   * und „Alle ersetzen“; geöffnet über einen Knopf neben der Lupe in der Reiterleiste.
   */
  function installReplace() {
    var dlg = null;
    var fields = {};
    function api() {
      return window.Asc && Asc.editor;
    }
    function settings(text, matchCase, whole) {
      if (kind === 'cell') {
        var o = new Asc.asc_CFindOptions();
        o.asc_setFindWhat(text);
        o.asc_setScanForward(true);
        o.asc_setIsMatchCase(!!matchCase);
        o.asc_setIsWholeCell(!!whole);
        o.asc_setScanOnOnlySheet(Asc.c_oAscSearchBy.Sheet);
        return o;
      }
      var p = new AscCommon.CSearchSettings();
      p.put_Text(text);
      p.put_MatchCase(!!matchCase);
      p.put_WholeWords(!!whole);
      return p;
    }
    function find(text, mc, whole, next) {
      return new Promise(function (resolve) {
        var done = false;
        function fin(c) {
          if (done) return;
          done = true;
          resolve(typeof c === 'number' ? c : (c && c.length != null ? c.length : parseInt(c, 10) || 0));
        }
        try {
          var a = api();
          if (kind === 'cell') a.asc_findText(settings(text, mc, whole), fin);
          else a.asc_findText(settings(text, mc, whole), next !== false, fin);
        } catch (e) {
          fin(0);
        }
        setTimeout(function () {
          fin(0);
        }, 3000);
      });
    }
    function status(t, bad) {
      fields.status.textContent = t;
      fields.status.style.color = bad ? '#FFB4AB' : '#C8D3E8';
    }
    function values() {
      return { f: fields.find.value, r: fields.repl.value, mc: fields.mc.checked, ww: fields.ww.checked };
    }
    function doFind() {
      var v = values();
      if (!v.f) return status('Suchbegriff eingeben', true);
      find(v.f, v.mc, v.ww, true).then(function (n) {
        status(n > 0 ? n + (n === 1 ? ' Treffer' : ' Treffer') : 'Nichts gefunden', n === 0);
      });
    }
    function doReplace(all) {
      var v = values();
      if (!v.f) return status('Suchbegriff eingeben', true);
      find(v.f, v.mc, v.ww, true).then(function (n) {
        if (!n) return status('Nichts gefunden', true);
        try {
          var a = api();
          if (kind === 'cell') {
            var o = settings(v.f, v.mc, v.ww);
            o.asc_setReplaceWith(v.r);
            o.asc_setIsReplaceAll(!!all);
            a.asc_replaceText(o);
          } else {
            a.asc_replaceText(settings(v.f, v.mc, v.ww), v.r, !!all);
          }
        } catch (e) {
          return status('Ersetzen nicht möglich (nur lesen?)', true);
        }
        status(all ? n + ' ersetzt' : '1 ersetzt', false);
        if (!all) setTimeout(doFind, 150);
      });
    }
    function closeDlg() {
      if (!dlg) return;
      dlg.remove();
      dlg = null;
      try {
        var a = api();
        if (a && a.asc_endFindText) a.asc_endFindText();
      } catch (e) {}
    }
    function btn(label, onClick, primary) {
      var b = document.createElement('button');
      b.type = 'button';
      b.textContent = label;
      b.style.cssText =
        'height:36px;border:0;border-radius:18px;padding:0 14px;font:600 13.5px/1 -apple-system,Roboto,sans-serif;' +
        'color:#fff;background:' + (primary ? '#4A86D8' : 'rgba(255,255,255,.14)') + ';';
      // Fokus im Feld lassen (Tastatur bleibt)
      b.addEventListener('pointerdown', function (e) {
        e.preventDefault();
      });
      b.addEventListener('click', onClick);
      return b;
    }
    function input(ph) {
      var i = document.createElement('input');
      i.type = 'text';
      i.placeholder = ph;
      i.setAttribute('autocomplete', 'off');
      i.setAttribute('autocapitalize', 'off');
      i.setAttribute('spellcheck', 'false');
      i.style.cssText =
        'width:100%;height:38px;box-sizing:border-box;border:0;border-radius:12px;padding:0 12px;font:15px -apple-system,Roboto,sans-serif;' +
        'color:#111;background:#fff;margin-bottom:8px;';
      i.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') {
          e.preventDefault();
          doFind();
        } else if (e.key === 'Escape') closeDlg();
      });
      return i;
    }
    function check(label) {
      var l = document.createElement('label');
      l.style.cssText = 'display:inline-flex;align-items:center;gap:6px;margin-right:14px;font:13px -apple-system,Roboto,sans-serif;color:#E3EAF7;';
      var c = document.createElement('input');
      c.type = 'checkbox';
      c.style.cssText = 'width:18px;height:18px;';
      l.appendChild(c);
      l.appendChild(document.createTextNode(label));
      return { label: l, box: c };
    }
    function openDlg() {
      if (dlg) return closeDlg();
      var top = 8;
      var tb = document.getElementById('toolbar');
      if (tb) top = Math.round(tb.getBoundingClientRect().bottom) + 8;
      dlg = document.createElement('div');
      dlg.id = 'officedrax-replace';
      dlg.style.cssText =
        'position:fixed;left:8px;right:8px;z-index:10003;padding:12px;border-radius:20px;background:rgba(28,31,40,.97);' +
        'box-shadow:0 8px 28px rgba(0,0,0,.4);color:#fff;top:' + top + 'px;';
      var head = document.createElement('div');
      head.style.cssText = 'display:flex;align-items:center;margin-bottom:8px;font:600 15px -apple-system,Roboto,sans-serif;';
      head.textContent = 'Suchen und Ersetzen';
      var x = btn('✕', closeDlg, false);
      x.style.marginLeft = 'auto';
      x.style.width = '36px';
      x.style.padding = '0';
      head.appendChild(x);
      fields.find = input('Suchen');
      fields.repl = input('Ersetzen durch');
      var c1 = check('Groß-/Kleinschreibung');
      var c2 = check(kind === 'cell' ? 'Ganze Zelle' : 'Ganze Wörter');
      fields.mc = c1.box;
      fields.ww = c2.box;
      var opts = document.createElement('div');
      opts.style.cssText = 'margin:2px 0 10px;';
      opts.appendChild(c1.label);
      opts.appendChild(c2.label);
      var row = document.createElement('div');
      row.style.cssText = 'display:flex;gap:8px;flex-wrap:wrap;';
      row.appendChild(btn('Suchen', doFind, false));
      row.appendChild(btn('Ersetzen', function () {
        doReplace(false);
      }, false));
      row.appendChild(btn('Alle ersetzen', function () {
        doReplace(true);
      }, true));
      fields.status = document.createElement('div');
      fields.status.style.cssText = 'margin-top:10px;min-height:18px;font:13px -apple-system,Roboto,sans-serif;';
      [head, fields.find, fields.repl, opts, row, fields.status].forEach(function (e) {
        dlg.appendChild(e);
      });
      document.body.appendChild(dlg);
      fields.find.focus();
      try {
        var n = window.top.OfficeDraxNative;
        if (n && n.showKeyboard) n.showKeyboard();
      } catch (e) {}
    }
    window.__officedraxReplace = { open: openDlg, close: closeDlg };
    // Der vorhandene „Ersetzen“-Knopf im Reiter Startseite öffnet bei der Engine eine linke Leiste, die
    // es hier nicht gibt – er öffnet stattdessen diesen Dialog und bekommt eine Beschriftung.
    every(function () {
      var slot = document.getElementById('slot-btn-replace');
      var button = slot && slot.querySelector('button');
      if (!button || button.__officedraxReplace) return;
      button.__officedraxReplace = true;
      button.addEventListener(
        'click',
        function (e) {
          e.preventDefault();
          e.stopImmediatePropagation();
          openDlg();
        },
        true,
      );
      button.setAttribute('aria-label', 'Ersetzen');
      if (!button.querySelector('.officedrax-caption')) {
        var cap = document.createElement('span');
        cap.className = 'officedrax-caption';
        cap.textContent = 'Ersetzen';
        cap.style.cssText = 'margin-left:4px;font-size:12px;vertical-align:middle;';
        button.appendChild(cap);
        button.style.width = 'auto';
        button.style.paddingRight = '8px';
        slot.style.width = 'auto';
      }
    }, 800);
    // Menü ⋮ der App: Suche im Dokument (die Lupe in der Reiterleiste entfällt)
    window.__officedraxFind = function () {
      var slot = document.getElementById('slot-btn-search');
      var button = slot && (slot.querySelector('button') || slot);
      if (button) button.click();
    };
  }

