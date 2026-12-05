  // ==== inject/07-seitenzahl.js: Seitenanzeige, „Gehe zu Seite“, Schnellscroll-Griff.
  /**
   * Word und PDF: Seitenanzeige „3 / 12“ unten rechts als kleine, halbtransparente Pille; Antippen
   * öffnet „Gehe zu Seite“. In der Mobilansicht ist sie ausgeblendet (dort gibt es keine Seiten).
   * Dazu ein Schnellscroll-Griff am rechten Rand für lange Dokumente.
   */
  var pageInfo = { current: 0, count: 0, shown: false };
  var lastPageSent = null;
  function installPageInfo() {
    var pill = null;
    // Sichtbare Seite: die mit dem größten sichtbaren Anteil (Seitenlage in CSS-Pixeln der Ansicht)
    function read() {
      var a = window.Asc && Asc.editor;
      if (kind === 'pdf') {
        try {
          var dr = a && a.getDocumentRenderer && a.getDocumentRenderer();
          if (!dr || !dr.file || !dr.file.pages) return;
          pageInfo.count = dr.file.pages.length;
          var top = dr.scrollY || 0;
          var vh = dr.height || 0;
          var bestP = -1;
          var bestV = 0;
          for (var j = 0; j < (dr.drawingPages || []).length; j++) {
            var q = dr.drawingPages[j];
            var t = q.Y - top;
            if (t > vh) break;
            var vis = Math.min(t + q.H, vh) - Math.max(t, 0);
            if (vis > bestV + 1) {
              bestV = vis;
              bestP = j;
            }
          }
          if (bestP < 0) bestP = dr.currentPage || 0;
          pageInfo.current = bestP + 1;
        } catch (e) {}
        return;
      }
      if (!a || !a.WordControl) return;
      try {
        var dd = a.WordControl.m_oDrawingDocument;
        var count = typeof a.getCountPages === 'function' ? a.getCountPages() : dd.m_lPagesCount;
        if (count > 0) pageInfo.count = count;
        var pages = dd.m_arrPages;
        var view = a.WordControl.m_oEditor && a.WordControl.m_oEditor.HtmlElement;
        var h = view ? view.clientHeight : 0;
        var best = -1;
        var bestVis = 0;
        if (pages && h) {
          for (var i = 0; i < pages.length; i++) {
            var dp = pages[i] && pages[i].drawingPage;
            if (!dp) continue;
            if (dp.top > h) break;
            var vis = Math.min(dp.bottom, h) - Math.max(dp.top, 0);
            if (vis > bestVis + 1) {
              bestVis = vis;
              best = i;
            }
          }
        }
        if (best < 0) best = typeof a.getCurrentPage === 'function' ? a.getCurrentPage() : dd.m_lCurrentPage;
        if (best >= 0) pageInfo.current = best + 1;
      } catch (e) {}
    }
    function bottomOffset() {
      var sb = document.getElementById('statusbar');
      return 10 + (sb && sb.offsetHeight > 0 && sb.offsetWidth > 0 ? sb.offsetHeight : 0);
    }
    function update() {
      if (!document.body) return;
      if (!pill) {
        pill = document.createElement('div');
        pill.id = 'officedrax-pageinfo';
        pill.setAttribute('role', 'button');
        pill.style.cssText =
          'position:fixed;right:10px;z-index:10000;pointer-events:none;padding:3px 10px;' +
          'border-radius:999px;background:rgba(32,33,36,.46);color:#fff;font:500 12px/16px ' +
          '-apple-system,Roboto,"Segoe UI",sans-serif;letter-spacing:.2px;' +
          '-webkit-backdrop-filter:blur(6px);backdrop-filter:blur(6px);transition:opacity .2s;opacity:0;';
        document.body.appendChild(pill);
      }
      var a = window.Asc && Asc.editor;
      var show = !!(a && a.isDocumentLoadComplete) && pageInfo.count > 0 && !readerOn();
      var text = Math.min(Math.max(pageInfo.current, 1), pageInfo.count) + ' / ' + pageInfo.count;
      if (pill.textContent !== text) pill.textContent = text;
      var b = bottomOffset() + 'px';
      if (pill.style.bottom !== b) pill.style.bottom = b;
      var op = show ? '1' : '0';
      if (pill.style.opacity !== op) pill.style.opacity = op;
      // antippbar (Gehe zu Seite), solange sichtbar
      var pe = show ? 'auto' : 'none';
      if (pill.style.pointerEvents !== pe) pill.style.pointerEvents = pe;
      if (!show && panel) closeGoto();
      pageInfo.shown = show;
      // Seitenzahl auch an die App (Info-Leiste im Vollbild)
      var pageKey = show ? text : '';
      if (pageKey !== lastPageSent) {
        lastPageSent = pageKey;
        try {
          var nat = window.top.OfficeDraxNative;
          if (nat) nat.onEvent('page', JSON.stringify({ text: pageKey }));
        } catch (e) {}
      }
      updateHandle(!!(a && a.isDocumentLoadComplete) && !(kind === 'pdf' && readerOn()));
    }

    // ---- Gehe zu Seite: Antippen der Seitenzahl öffnet ein kleines Eingabefeld ----------
    var panel = null;
    var gotoInput = null;
    function closeGoto() {
      if (!panel) return;
      panel.remove();
      panel = null;
      gotoInput = null;
    }
    function submitGoto() {
      var n = parseInt(gotoInput && gotoInput.value, 10);
      if (!(n >= 1)) return closeGoto();
      n = Math.min(n, pageInfo.count);
      try {
        Asc.editor.goToPage(n - 1);
      } catch (e) {}
      closeGoto();
      setTimeout(function () {
        read();
        update();
      }, 150);
    }
    function openGoto() {
      if (panel || !pageInfo.shown) return;
      panel = document.createElement('div');
      panel.id = 'officedrax-goto';
      panel.style.cssText =
        'position:fixed;right:10px;z-index:10001;display:flex;align-items:center;gap:8px;padding:8px 8px 8px 14px;' +
        'border-radius:16px;background:rgba(32,33,36,.92);color:#fff;font:500 14px/20px -apple-system,Roboto,sans-serif;' +
        'box-shadow:0 4px 18px rgba(0,0,0,.35);';
      panel.style.bottom = bottomOffset() + 40 + 'px';
      var label = document.createElement('span');
      label.textContent = 'Gehe zu Seite';
      gotoInput = document.createElement('input');
      gotoInput.type = 'number';
      gotoInput.min = '1';
      gotoInput.max = String(pageInfo.count);
      gotoInput.setAttribute('inputmode', 'numeric');
      gotoInput.setAttribute('enterkeyhint', 'go');
      gotoInput.placeholder = '1–' + pageInfo.count;
      gotoInput.style.cssText =
        'width:76px;height:34px;box-sizing:border-box;border:0;border-radius:10px;padding:0 8px;font:inherit;' +
        'text-align:center;color:#111;background:#fff;-moz-appearance:textfield;';
      var go = document.createElement('button');
      go.type = 'button';
      go.textContent = 'Los';
      go.tabIndex = -1;
      go.style.cssText =
        'height:34px;border:0;border-radius:10px;padding:0 14px;font:inherit;color:#fff;background:#4a86d8;';
      // Tippen auf „Los“ darf dem Feld den Fokus nicht nehmen
      go.addEventListener('pointerdown', function (e) {
        e.preventDefault();
      });
      go.addEventListener('click', submitGoto);
      gotoInput.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') {
          e.preventDefault();
          submitGoto();
        } else if (e.key === 'Escape') closeGoto();
      });
      // Fokus weg (z. B. Tippen ins Dokument) → Feld schließen
      gotoInput.addEventListener('blur', function () {
        setTimeout(closeGoto, 120);
      });
      panel.appendChild(label);
      panel.appendChild(gotoInput);
      panel.appendChild(go);
      document.body.appendChild(panel);
      gotoInput.focus();
      try {
        var n = window.top.OfficeDraxNative;
        if (n && n.showKeyboard) n.showKeyboard();
      } catch (e) {}
    }
    document.addEventListener('click', function (e) {
      if (e.target === pill && pageInfo.shown) {
        if (panel) closeGoto();
        else openGoto();
      }
    });

    // ---- Schnellscroll-Griff am rechten Rand --------------------------------------------
    //
    // Erscheint beim Scrollen (nur bei längeren Dokumenten) und blendet sich nach kurzer Zeit aus.
    // Ziehen bewegt das Dokument proportional zur Gesamtlänge; die Seitenzahl-Pille zeigt dabei
    // live die Zielseite.
    var handle = null;
    var handleBar = null;
    var dragging = null;
    var lastY = -1;
    var lastMove = 0;
    var HANDLE_H = 56;
    function scrollInfo() {
      try {
        var t = window.__officedraxTouch;
        var v = t && t.scrollApis().v;
        var view = document.getElementById('editor_sdk');
        if (!v || !view) return null;
        var max = v.maxScrollY || 0;
        var vr = view.getBoundingClientRect();
        if (!(vr.height > 0) || !(max > vr.height * 2.5)) return null; // erst ab ca. 3–4 Bildschirmen
        return { v: v, y: v.scrollVCurrentY || 0, max: max, top: vr.top, h: vr.height, t: t };
      } catch (e) {
        return null;
      }
    }
    function placeHandle(info) {
      var track = Math.max(1, info.h - 16 - HANDLE_H);
      var y = info.top + 8 + (Math.min(Math.max(info.y, 0), info.max) / info.max) * track;
      handle.style.top = y + 'px';
    }
    function updateHandle(docReady) {
      if (!document.body) return;
      var info = docReady ? scrollInfo() : null;
      if (!info) {
        if (handle) handle.style.opacity = '0';
        if (handle) handle.style.pointerEvents = 'none';
        return;
      }
      if (!handle) {
        handle = document.createElement('div');
        handle.id = 'officedrax-fastscroll';
        handle.setAttribute('aria-hidden', 'true');
        handle.style.cssText =
          'position:fixed;right:0;width:40px;height:' + HANDLE_H + 'px;z-index:10002;touch-action:none;' +
          'display:flex;align-items:center;justify-content:flex-end;transition:opacity .25s;opacity:0;pointer-events:none;';
        handleBar = document.createElement('div');
        handleBar.style.cssText =
          'width:8px;height:' + (HANDLE_H - 8) + 'px;margin-right:4px;border-radius:6px;background:rgba(32,33,36,.55);' +
          'box-shadow:0 0 0 1px rgba(255,255,255,.35);transition:width .15s,background .15s;';
        handle.appendChild(handleBar);
        document.body.appendChild(handle);
        handle.addEventListener('pointerdown', function (e) {
          var inf = scrollInfo();
          if (!inf) return;
          e.preventDefault();
          e.stopPropagation();
          try {
            handle.setPointerCapture(e.pointerId);
          } catch (x) {}
          var r = handle.getBoundingClientRect();
          dragging = { id: e.pointerId, grab: e.clientY - r.top };
          handleBar.style.width = '12px';
          handleBar.style.background = 'rgba(74,134,216,.9)';
          if (pill) pill.style.transform = 'scale(1.25)';
        });
        handle.addEventListener('pointermove', function (e) {
          if (!dragging || e.pointerId !== dragging.id) return;
          e.preventDefault();
          var inf = scrollInfo();
          if (!inf) return;
          var track = Math.max(1, inf.h - 16 - HANDLE_H);
          var f = (e.clientY - dragging.grab - inf.top - 8) / track;
          f = Math.min(1, Math.max(0, f));
          var want = f * inf.max;
          try {
            inf.t.scrollBy(0, want - inf.y);
          } catch (x) {}
          lastMove = Date.now();
          handle.style.top = inf.top + 8 + f * track + 'px';
          read();
          update();
        });
        var endDrag = function (e) {
          if (!dragging || e.pointerId !== dragging.id) return;
          dragging = null;
          handleBar.style.width = '8px';
          handleBar.style.background = 'rgba(32,33,36,.55)';
          if (pill) pill.style.transform = '';
          lastMove = Date.now();
        };
        handle.addEventListener('pointerup', endDrag);
        handle.addEventListener('pointercancel', endDrag);
      }
      if (Math.abs(info.y - lastY) > 1) {
        lastY = info.y;
        lastMove = Date.now();
      }
      var active = !!dragging || Date.now() - lastMove < 1600;
      if (!dragging) placeHandle(info);
      var op = active ? '1' : '0';
      if (handle.style.opacity !== op) handle.style.opacity = op;
      var pe2 = active ? 'auto' : 'none';
      if (handle.style.pointerEvents !== pe2) handle.style.pointerEvents = pe2;
    }

    every(function () {
      read();
      update();
    }, 300);
    // während des Scrollens häufiger nachführen (Griff folgt flüssig)
    every(function () {
      var a = window.Asc && Asc.editor;
      if (a && a.isDocumentLoadComplete && (Date.now() - lastMove < 1700 || lastY < 0)) updateHandle(true);
    }, 100);
  }

