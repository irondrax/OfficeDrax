  // ==== inject/18-vorlesen.js: Vorlesen: Text für die Sprachausgabe der App, Ansicht läuft mit.
  /**
   * Die App liest vor, der Editor liefert nur den Text: je Absatz ein Eintrag, dazu ab welchem
   * Absatz begonnen wird (Cursor bzw. sichtbare Seite/Folie). Während des Vorlesens meldet die App
   * den aktuellen Absatz – er wird markiert und in die Ansicht geholt.
   */
  function installSpeech() {
    var targets = []; // je Eintrag: Absatz (Word) oder Seiten-/Foliennummer
    var running = 0;

    function logic() {
      return Asc.editor.WordControl.m_oLogicDocument;
    }
    function textOf(para) {
      var t = '';
      try {
        t = para.GetText({ ParaEndToSpace: false, Numbering: false }) || '';
      } catch (e) {}
      return t.replace(/[\r\n\t\v\f]+/g, ' ').replace(/\s+/g, ' ').trim();
    }
    /** Alle Absätze in Lesereihenfolge – auch in Tabellen und Inhaltssteuerelementen. */
    function walk(list, visit) {
      (list || []).forEach(function (el) {
        if (!el) return;
        if (el.IsParagraph && el.IsParagraph()) visit(el);
        else if (el.IsTable && el.IsTable()) {
          (el.Content || []).forEach(function (row) {
            (row.Content || []).forEach(function (cell) {
              if (cell.Content) walk(cell.Content.Content, visit);
            });
          });
        } else if (el.Content && el.Content.Content) walk(el.Content.Content, visit);
      });
    }
    function word() {
      var paras = [];
      var start = -1;
      var d = logic();
      var here = d.GetCurrentParagraph && d.GetCurrentParagraph();
      walk(d.Content, function (p) {
        if (p === here) start = paras.length;
        var t = textOf(p);
        if (!t) return;
        paras.push(t);
        targets.push(p);
      });
      return { paras: paras, start: start >= paras.length ? 0 : Math.max(0, start) };
    }
    function slides() {
      var paras = [];
      var start = -1;
      var d = logic();
      function shapes(tree, n) {
        (tree || []).forEach(function (sp) {
          if (sp.spTree) return shapes(sp.spTree, n);
          var add = function (p) {
            var t = textOf(p);
            if (!t) return;
            paras.push(t);
            targets.push(n);
          };
          var table = sp.graphicObject;
          if (table && table.IsTable && table.IsTable()) return walk([table], add);
          var c = sp.getDocContent && sp.getDocContent();
          if (c) walk(c.Content, add);
        });
      }
      (d.Slides || []).forEach(function (s, n) {
        if (n === d.CurPage) start = paras.length;
        shapes(s.cSld && s.cSld.spTree, n);
      });
      return { paras: paras, start: start >= paras.length ? 0 : Math.max(0, start) };
    }
    /** PDF: Seite für Seite auslesen, dazwischen kurz Luft lassen (lange Dokumente). */
    function pdf(id, done) {
      var viewer = Asc.editor.getDocumentRenderer();
      var f = viewer.file;
      var paras = [];
      var start = -1;
      var here = viewer.currentPage || 0;
      var i = 0;
      (function step() {
        if (id !== running) return;
        for (var end = Math.min(f.pages.length, i + 4); i < end; i++) {
          if (i >= here && start < 0) start = paras.length;
          pdfPageLines(f, i).forEach(function (t) {
            paras.push(t);
            targets.push(i);
          });
        }
        try {
          f.removeSelection();
        } catch (e) {}
        if (i < f.pages.length) return setTimeout(step, 0);
        done({ paras: paras, start: start >= paras.length ? 0 : Math.max(0, start) });
      })();
    }
    function send(r) {
      try {
        var n = window.top.OfficeDraxNative;
        if (n) n.onEvent('speechText', JSON.stringify(r));
      } catch (e) {}
    }

    window.__officedraxSpeech = function (action, index) {
      if (action === 'text') {
        targets = [];
        var id = ++running;
        try {
          if (kind === 'word') send(word());
          else if (kind === 'slide') send(slides());
          else if (kind === 'pdf') pdf(id, send);
          else send({ paras: [], start: 0 });
        } catch (e) {
          console.error('[OfficeDrax] Vorlesen', e);
          send({ paras: [], start: 0 });
        }
      } else if (action === 'follow') {
        var t = targets[index];
        if (t === undefined) return;
        try {
          if (kind === 'word') followParagraph(t);
          else if (kind === 'slide') {
            if (logic().CurPage !== t) Asc.editor.WordControl.GoToPage(t);
          } else {
            var v = Asc.editor.getDocumentRenderer();
            if (v.currentPage !== t && v.navigateToPage) v.navigateToPage(t);
          }
        } catch (e) {}
      } else if (action === 'end') {
        running++;
        targets = [];
        if (kind === 'word') {
          try {
            logic().RemoveSelection();
            logic().UpdateSelection();
          } catch (e) {}
        }
      }
    };

    /** Absatz markieren und sichtbar machen. Das Dokument selbst bleibt unverändert. */
    function followParagraph(p) {
      var d = logic();
      if (p.IsUseInDocument && !p.IsUseInDocument()) return; // inzwischen gelöscht
      d.RemoveSelection();
      p.Document_SetThisElementCurrent(false);
      p.MoveCursorToStartPos(false);
      d.RecalculateCurPos();
      p.SelectAll(1);
      p.Document_SetThisElementCurrent(false);
      d.UpdateSelection();
    }
  }
