  // ==== inject/13-gesten.js: Touch-Gesten: Scrollen, Zoomen, Tippen, Doppeltippen, langes Drücken, volle Breite.
  // ---------------------------------------------------------------- Touch-Gesten

  /**
   * Der Desktop-Editor deutet einen Fingerwisch als Mausziehen (= markieren).
   * Hier wird das wie in Office-Apps umgedeutet:
   *   Wischen = scrollen (mit Schwung), Tippen = Cursor setzen,
   *   zweimal Tippen = Wort markieren, lange drücken = Kontextmenü,
   *   lange drücken + ziehen = markieren, zwei Finger = zoomen.
   */
  function installTouch() {
    var MOVE_SLOP = 10;
    var LONG_PRESS_MS = 450;
    var ZOOM_RANGE = { word: [25, 400], slide: [15, 400], cell: [50, 300], pdf: [10, 500] }[kind];
    var MAX_FIT_FACTOR = 8; // höchstens 8-fach über „volle Breite“
    var fitMode = kind !== 'cell'; // Word/PowerPoint starten mit voller Breite
    var state = null;
    var pinch = null;
    var touches = {};
    var fling = 0;
    var lastTap = { t: 0, x: 0, y: 0 };
    var owned = {}; // Zeiger-IDs, die zu einer OfficeDrax-Geste gehören

    function editor() {
      return window.Asc && window.Asc.editor;
    }

    /** PDF: der Seitenbetrachter (eigene Bildlauf- und Zoomlogik). */
    function viewer() {
      var a = editor();
      try {
        return kind === 'pdf' && a && a.getDocumentRenderer ? a.getDocumentRenderer() : null;
      } catch (e) {
        return null;
      }
    }

    /** PDF: Bildlaufleisten des Betrachters entfernen (er reserviert sonst 14 px am Rand). */
    function pdfNoScrollbars() {
      var dr = viewer();
      if (!dr || dr.scrollWidth === 0 || typeof dr.resize !== 'function') return;
      dr.scrollWidth = 0;
      try {
        dr.resize();
      } catch (e) {}
    }

    /** PDF: Ist gerade ein Werkzeug aktiv (Stift, Radierer, Textmarker, Form/Textfeld setzen)? */
    function toolActive() {
      if (kind !== 'pdf') return false;
      var a = editor();
      try {
        return !!(
          (a.isInkDrawerOn && a.isInkDrawerOn()) ||
          a.isMarkerFormat ||
          a.isStartAddShape ||
          (a.IsRedactTool && a.IsRedactTool())
        );
      } catch (e) {
        return false;
      }
    }

    /**
     * PDF: Liegt der Finger auf einem ausgewählten Objekt (z. B. eingefügte Unterschrift) oder
     * seinen Anfassern? Dann verschiebt/skaliert die Geste das Objekt statt zu scrollen.
     * Der Editor verrät das über den Mauszeiger, den er beim Darüberfahren setzt.
     */
    /**
     * PDF: Anfasser (Ecken, Kanten, Drehpunkt) des ausgewählten Objekts sind für den Finger winzig.
     * Liegt die Berührung in ihrer Nähe, wird sie genau auf den Anfasser gelegt.
     * Rückgabe: Versatz {dx, dy} oder null.
     */
    function handleSnap(p) {
      try {
        var doc = editor().getPDFDoc();
        var obj = doc.GetController().selectedObjects[0];
        if (!obj || !obj.getXfrm) return null;
        var dr = doc.Viewer;
        var page = obj.GetPage ? obj.GetPage() : dr.currentPage;
        var pg = dr.drawingPages[page];
        var main = document.getElementById('id_main');
        if (!pg || !main) return null;
        var m = main.getBoundingClientRect();
        var k = pg.W / doc.GetPageWidthMM(page);
        var x = obj.getXfrm();
        var w = x.extX * k;
        var h = x.extY * k;
        // Mitte des Objekts auf der ungedrehten Seite → Bildschirm (die Seite kann gedreht sein)
        var u = (x.offX + x.extX / 2) * k;
        var v = (x.offY + x.extY / 2) * k;
        var turn = pdfRotation(dr, page);
        var c = turn === 90 ? [pg.H - v, u] : turn === 180 ? [pg.W - u, pg.H - v] : turn === 270 ? [v, pg.W - u] : [u, v];
        var cx = m.left + pg.X - dr.scrollX + c[0];
        var cy = m.top + pg.Y - dr.scrollY + c[1];
        // Drehung des Objekts selbst plus Seitendrehung
        var angle = (x.rot || 0) + (turn * Math.PI) / 180;
        var cos = Math.cos(angle);
        var sin = Math.sin(angle);
        var points = [
          [-w / 2, -h / 2], [w / 2, -h / 2], [-w / 2, h / 2], [w / 2, h / 2],
          [0, -h / 2], [0, h / 2], [-w / 2, 0], [w / 2, 0],
        ].map(function (q) {
          return [cx + q[0] * cos - q[1] * sin, cy + q[0] * sin + q[1] * cos];
        });
        var best = null;
        // Fingerradius in CSS-Pixeln; innerhalb des Objekts kleiner, damit Verschieben möglich bleibt.
        var px = p.clientX - cx;
        var py = p.clientY - cy;
        var inside = Math.abs(px * cos + py * sin) < w / 2 && Math.abs(py * cos - px * sin) < h / 2;
        var bestD = inside ? Math.min(26, Math.min(w, h) * 0.3) : 26;
        for (var i = 0; i < points.length; i++) {
          var d = Math.hypot(points[i][0] - p.clientX, points[i][1] - p.clientY);
          if (d < bestD) {
            bestD = d;
            best = { dx: points[i][0] - p.clientX, dy: points[i][1] - p.clientY };
          }
        }
        return best;
      } catch (e) {
        return null;
      }
    }

    function shifted(p, off) {
      if (!off) return p;
      return {
        clientX: p.clientX + off.dx,
        clientY: p.clientY + off.dy,
        screenX: p.screenX + off.dx,
        screenY: p.screenY + off.dy,
      };
    }

    /** Word/PowerPoint: ausgewählte Formen, Bilder, Diagramme (leer, wenn keine). */
    function selectedDrawings() {
      try {
        var d = editor().WordControl.m_oLogicDocument;
        if (kind === 'word') return (d.DrawingObjects && d.DrawingObjects.selectedObjects) || [];
        var slide = d.GetCurrentSlide && d.GetCurrentSlide();
        return (slide && slide.graphicObjects && slide.graphicObjects.selectedObjects) || [];
      } catch (e) {
        return [];
      }
    }

    /** Umriss eines ausgewählten Objekts in Fensterkoordinaten (oder null). */
    function drawingRect(o) {
      try {
        var dd = editor().WordControl.m_oDrawingDocument;
        var b = o.bounds;
        if (!b || !(b.r > b.l)) return null;
        var page = kind === 'word' ? (o.parent && o.parent.PageNum) || o.selectStartPage || 0 : 0;
        var a = dd.ConvertCoordsToCursorWR(b.l, b.t, page);
        var z = dd.ConvertCoordsToCursorWR(b.r, b.b, page);
        // relativ zur Zeichenfläche
        var m = document.getElementById('id_main').getBoundingClientRect();
        return { l: a.X + m.left, t: a.Y + m.top, r: z.X + m.left, b: z.Y + m.top };
      } catch (e) {
        return null;
      }
    }

    /** Mauszeiger, den der Editor über dieser Stelle zeigt (er verrät, was dort liegt). */
    function hoverCursor(p, target) {
      fire('pointermove', p, target, -1, true);
      var el = document.elementFromPoint(p.clientX, p.clientY) || target;
      for (var n = el; n && n !== document.body; n = n.parentElement) {
        var c = n.style && n.style.cursor;
        if (c && c !== 'default' && c !== 'auto') return c;
      }
      return '';
    }

    /**
     * Word/PowerPoint: Liegt der Finger auf einer ausgewählten Form (oder einem Bild, Diagramm)
     * bzw. in der Nähe eines ihrer Anfasser? Dann verschiebt, vergrößert oder dreht die Geste die
     * Form, statt zu scrollen. Die Anfasser sind für den Finger winzig: Rund um die Berührung wird
     * nach einem gesucht und die Geste genau darauf gelegt.
     * Rückgabe: null (nein) oder {dx, dy} (Versatz zum Anfasser, 0/0 = direkt).
     */
    function drawingGrab(p, target) {
      var sel = selectedDrawings();
      if (!sel.length) return null;
      // Ecken/Kanten (n-resize … se-resize) und Drehpunkt (crosshair) – nicht die Spalten- und
      // Zeilengrenzen von Tabellen (col-/row-resize)
      var HANDLE = /(^|\s)[nsew]{1,2}-resize|crosshair/;
      var best = null;
      var probes = [[0, 0]];
      [12, 24].forEach(function (r) {
        for (var k = 0; k < 8; k++) {
          var w = (k * Math.PI) / 4;
          probes.push([Math.round(r * Math.cos(w)), Math.round(r * Math.sin(w))]);
        }
      });
      var here = '';
      for (var i = 0; i < probes.length; i++) {
        var q = shifted(p, { dx: probes[i][0], dy: probes[i][1] });
        var c = hoverCursor(q, target);
        if (i === 0) here = c;
        if (HANDLE.test(c)) {
          best = { dx: probes[i][0], dy: probes[i][1] };
          break; // Probepunkte sind nach Abstand sortiert: der erste Treffer ist der nächste
        }
      }
      if (best) {
        hoverCursor(shifted(p, best), target);
        return best;
      }
      if (!/move|grab/.test(here)) return null;
      // „Verschieben“ zeigt der Editor auch über nicht ausgewählten Formen – nur die ausgewählte
      // soll sich bewegen, sonst wird gescrollt.
      for (var j = 0; j < sel.length; j++) {
        var r = drawingRect(sel[j]);
        if (r && p.clientX >= r.l - 6 && p.clientX <= r.r + 6 && p.clientY >= r.t - 6 && p.clientY <= r.b + 6) {
          return { dx: 0, dy: 0 };
        }
      }
      return null;
    }

    function onSelectedObject(p, target) {
      if (kind !== 'pdf') return false;
      var a = editor();
      try {
        var doc = a.getPDFDoc();
        var ctrl = doc && doc.GetController && doc.GetController();
        var selected = (doc.GetActiveObject && doc.GetActiveObject()) ||
          (ctrl && ctrl.selectedObjects && ctrl.selectedObjects.length);
        if (!selected) return false;
        fire('pointermove', p, target, -1, true);
        var el = document.elementFromPoint(p.clientX, p.clientY) || target;
        var cursor = '';
        for (var n = el; n && n !== document.body && !cursor; n = n.parentElement) {
          if (n.style && n.style.cursor && n.style.cursor !== 'default' && n.style.cursor !== 'auto') cursor = n.style.cursor;
        }
        return /move|resize|grab|pointer/.test(cursor);
      } catch (e) {
        return false;
      }
    }

    function inDocument(target) {
      if (!target || !target.closest) return false;
      if (target.closest('[id*="scroll"], #id_panel_thumbnails, #id_vert_ruler, #id_hor_ruler, .asc-window, .dropdown-menu')) {
        return false;
      }
      return !!target.closest('#id_main_view, #id_main, #id_viewer, #ws-canvas-outer, #editor_sdk');
    }

    function scrollApis() {
      var a = editor();
      if (!a) return {};
      var ctrl = a.wb && (a.controller || a.wb.controller);
      if (ctrl && ctrl.vsbApi) return { v: ctrl.vsbApi, h: ctrl.hsbApi };
      var dr = viewer();
      if (dr) return { v: dr.m_oScrollVerApi, h: dr.m_oScrollHorApi };
      var w = a.WordControl;
      return w ? { v: w.m_oScrollVerApi, h: w.m_oScrollHorApi } : {};
    }

    /** Steht das Dokument auf voller Breite (oder darunter)? Dann gibt es nichts seitlich zu verschieben. */
    function atFit() {
      if (kind === 'cell') return false;
      var fit = fitZoom();
      return !!fit && getZoom() <= fit + 0.3;
    }

    /**
     * Der Editor zeichnet sonst höchstens alle 40 ms neu (25 Bilder/s). Beim Scrollen und
     * Zoomen wird die Bremse gelöst – dann zeichnet er bei jedem Bild des Displays (60–120 Hz).
     * Kurz nach dem Ende kehrt er zum sparsamen Takt zurück.
     */
    var boostTimer = 0;
    function boostPaint() {
      var a = editor();
      var loop = a && a.WordControl && a.WordControl.paintMessageLoop;
      if (!loop) return;
      if (loop.isUseInterval) loop.isUseInterval = false;
      clearTimeout(boostTimer);
      boostTimer = setTimeout(function () {
        loop.isUseInterval = true;
      }, 600);
    }

    /**
     * Word (Seitenansicht) und PDF: kein Streifen über der ersten Seite – ganz oben liegt die
     * Seite direkt unter der Werkzeugleiste.
     */
    function hideTopGap() {
      if (kind === 'pdf') {
        try {
          var dr = viewer();
          var first = dr && dr.drawingPages && dr.drawingPages[0];
          var pv = scrollApis().v;
          if (!first || !pv) return;
          var py = dr.scrollY || 0;
          if (first.Y > 0.5 && first.Y < 80 && py < first.Y - 0.5) pv.scrollByY(first.Y - py);
        } catch (e) {}
        return;
      }
      if (kind !== 'word' || readerOn()) return;
      try {
        var d = editor().WordControl.m_oDrawingDocument;
        var page = d.m_arrPages && d.m_arrPages[0];
        var v = scrollApis().v;
        if (!page || !page.drawingPage || !v) return;
        var y = v.scrollVCurrentY || 0;
        var gap = page.drawingPage.top + y; // Abstand über der ersten Seite bei Bildlauf 0
        if (gap > 0.5 && gap < 80 && y < gap - 0.5) v.scrollByY(gap - y);
      } catch (e) {}
    }

    /**
     * Option „Werkzeugleiste beim Scrollen einklappen“: nach unten scrollen klappt die Werkzeugleiste
     * ein, nach oben scrollen klappt sie wieder aus (nur die Reiterleiste bleibt stehen).
     */
    var ahAcc = 0;
    var ahFullH = 0;
    /** Dokumentfläche nach dem Ein-/Ausklappen an die neue Höhe der Werkzeugleiste anpassen. */
    function foldLayout(folded) {
      try {
        var t = document.getElementById('toolbar');
        var mid = document.querySelector('.layout-item.middle');
        if (!t || !mid) return;
        if (!ahFullH) ahFullH = headerFullH || parseInt(t.style.height, 10) || t.offsetHeight;
        var tabs = document.querySelector('.toolbar .box-tabs');
        var h = folded ? (tabs && tabs.offsetHeight) || 32 : ahFullH;
        var sb = document.getElementById('statusbar');
        var sh = sb && sb.offsetHeight > 0 ? sb.offsetHeight : 0;
        var total = t.parentElement.getBoundingClientRect().height;
        t.style.height = h + 'px';
        mid.style.top = h - HEADER_OVERLAP + 'px';
        mid.style.height = total - h + HEADER_OVERLAP - sh + 'px';
        var a = editor();
        if (a && a.WordControl && a.WordControl.OnResize) a.WordControl.OnResize(true);
        else window.dispatchEvent(new Event('resize'));
      } catch (e) {}
    }
    function autoHideToolbar(dy) {
      if (!design.autoHide || !dy) return;
      if ((ahAcc > 0) !== (dy > 0)) ahAcc = 0; // Richtungswechsel
      ahAcc += dy;
      try {
        var app = window.DE || window.PE || window.SSE || window.PDFE;
        var t = app && app.getController('Toolbar').toolbar;
        if (!t || typeof t.setFolded !== 'function') return;
        if (ahAcc > 70 && !t.isFolded) {
          if (!ahFullH) foldLayout(false); // volle Höhe merken
          t.setFolded(true);
          setTimeout(function () {
            foldLayout(true);
          }, 30);
          ahAcc = 0;
        } else if (ahAcc < -70 && t.isFolded) {
          t.setFolded(false);
          setTimeout(function () {
            foldLayout(false);
          }, 30);
          ahAcc = 0;
        }
      } catch (e) {}
    }

    function scrollBy(dx, dy) {
      if (dx && (atFit() || textFit)) dx = 0; // volle Breite / an Text angepasst: kein seitliches Verschieben
      boostPaint();
      try {
        var s = scrollApis();
        if (dy && s.v) s.v.scrollByY(dy);
        if (dx && s.h) s.h.scrollByX(dx);
      } catch (e) {}
    }

    /** PDF-Seite um 90° oder 270° gedreht? */
    function pdfLandscape(dr, i) {
      try {
        return !!dr.isLandscapePage(i);
      } catch (e) {
        return false;
      }
    }

    /** Sichtbare Breite/Höhe einer gezeichneten PDF-Seite (drawingPages zählt ungedreht). */
    function pdfBox(dr, i) {
      var pg = dr.drawingPages[i];
      if (!pg) return null;
      return pdfLandscape(dr, i) ? { w: pg.H, h: pg.W } : { w: pg.W, h: pg.H };
    }

    /** Drehung einer PDF-Seite in Grad (0, 90, 180, 270). */
    function pdfRotation(dr, i) {
      try {
        return ((dr.getPageRotate(i) || 0) % 360 + 360) % 360;
      } catch (e) {
        return 0;
      }
    }

    /** Zoom, bei dem die Seite/Folie genau die Bildschirmbreite füllt (Word/PowerPoint). */
    function fitZoom() {
      var a = editor();
      if (!a || !a.WordControl || kind === 'cell') return null;
      if (kind === 'pdf') {
        var dr = viewer();
        if (!dr || !dr.file || !dr.file.pages || !dr.file.pages.length || !(dr.width > 0)) return null;
        var widest = 0;
        for (var i = 0; i < dr.file.pages.length; i++) {
          var pg = dr.file.pages[i];
          // um 90°/270° gedrehte Seiten (Querformat per Seitendrehung) stehen quer: Breite = Höhe
          widest = Math.max(widest, ((pdfLandscape(dr, i) ? pg.H : pg.W) * 96) / (pg.Dpi || 72));
        }
        return widest > 0 ? (100 * dr.width) / widest : null;
      }
      try {
        var w = a.WordControl;
        var viewMm = w.m_oEditor.AbsolutePosition.R - w.m_oEditor.AbsolutePosition.L;
        var pageMm;
        if (kind === 'slide') {
          // Folienbreite; ohne sie (Dokument noch nicht fertig) lieber gar nicht anpassen.
          if (!w.m_oLogicDocument || typeof w.m_oLogicDocument.GetWidthMM !== 'function') return null;
          pageMm = w.m_oLogicDocument.GetWidthMM();
        } else {
          pageMm = w.m_dDocumentPageWidth; // breiteste Seite des Dokuments
        }
        if (!(viewMm > 0) || !(pageMm > 0)) return null;
        return (100 * viewMm) / pageMm;
      } catch (e) {
        return null;
      }
    }

    function zoomLimits() {
      var fit = fitZoom();
      if (fit) return [fit, Math.min(ZOOM_RANGE[1], fit * MAX_FIT_FACTOR)];
      return ZOOM_RANGE;
    }

    /**
     * „An Breite anpassen“ des Editors lässt 10 mm Rand. Auf die exakte volle Breite
     * umleiten – gilt für den Knopf im Reiter „Ansicht“ und für interne Aufrufe.
     */
    function patchFitToWidth() {
      var a = editor();
      if (!a || kind === 'cell' || a.__officedraxFit || typeof a.zoomFitToWidth !== 'function') return;
      a.__officedraxFit = true;
      a.zoomFitToWidth = function () {
        fitWidth();
      };
    }

    /** Linke Kante der Seite/Folie im Bild (CSS-Pixel relativ zur Dokumentfläche). */
    function pageLeft() {
      var a = editor();
      try {
        if (kind === 'pdf') {
          var dr = viewer();
          var pg = dr && dr.drawingPages && dr.drawingPages[dr.startVisiblePage || 0];
          return pg ? pg.X - (dr.scrollX || 0) : null;
        }
        var d = a.WordControl.m_oDrawingDocument;
        if (kind === 'slide') return d.SlideCurrectRect ? d.SlideCurrectRect.left : null;
        var page = d.m_arrPages[d.m_lDrawingFirst];
        return page && page.drawingPage ? page.drawingPage.left : null;
      } catch (e) {
        return null;
      }
    }

    /** Bei voller Breite die Seite bündig halten (z. B. nachdem der Editor zum Cursor gescrollt hat). */
    function keepAligned() {
      if (textFit) alignText();
      else if (atFit()) alignLeft();
    }

    // ---- Word: „An Text anpassen“ (Ansicht) -------------------------------------
    //
    // Zoomt so weit, dass die Textspalte (Seitenbreite minus linker und rechter Rand) die
    // Bildschirmbreite füllt. Die ungenutzten Ränder liegen dann außerhalb des Bildes; seitlich
    // verschieben ist gesperrt. Gespeichert wird nichts im Dokument – nur die Ansicht ändert sich.
    // Standardmäßig an. Gemerkt wird nur, was mit dem Knopf gewählt wurde (neuer Schlüssel, damit
    // ältere, automatisch gespeicherte „aus“-Werte nicht mehr gelten).
    var TEXT_FIT_KEY = kind === 'pdf' ? 'officedrax-textfit-pdf' : 'officedrax-textfit-v2';
    var textFitKind = kind === 'word' || kind === 'pdf';
    var textFit = false;
    var textFitSince = 0;
    var lastUserTouch = 0; // letzte Berührung (Dokument oder Werkzeugleiste)
    // beim Öffnen einmal anwenden; eigenes Zoomen (Geste, Zoom-Knöpfe) bricht das ab
    var textFitWanted = false;
    try {
      textFitWanted = textFitKind && localStorage.getItem(TEXT_FIT_KEY) !== '0';
    } catch (e) {
      textFitWanted = textFitKind;
    }

    /**
     * PDF: Ränder aus dem Seiteninhalt. Einige Seiten werden klein gerendert und die äußersten
     * nicht weißen Spalten gesucht – klappt auch bei eingescannten Seiten. Ergebnis als Anteile
     * der Seitenbreite (w = 1), mit etwas Luft.
     */
    var pdfMarginCache = null;
    function pdfMargins() {
      var dr = viewer();
      var f = dr && dr.file;
      if (!f || !f.pages || !f.pages.length || typeof f.getPage !== 'function') return null;
      if (pdfMarginCache && pdfMarginCache.n === f.pages.length) return pdfMarginCache.m;
      var minL = 1;
      var maxR = 0;
      var n = f.pages.length;
      var idx = [];
      for (var i = 0; i < Math.min(n, 4); i++) idx.push(i);
      if (n > 4) idx.push(Math.floor(n / 2), n - 1);
      for (var k = 0; k < idx.length; k++) {
        try {
          var pg = f.pages[idx[k]];
          var w = 240;
          var h = Math.max(1, Math.round((w * pg.H) / pg.W));
          var c = f.getPage(idx[k], w, h, true, 0xffffff);
          if (!c || !c.getContext) continue;
          var data = c.getContext('2d').getImageData(0, 0, c.width, c.height).data;
          var cw = c.width;
          var ch = c.height;
          // Die Seite wird ungedreht gezeichnet; bei 90°/270° liegen die Ränder der
          // Bildschirmansicht oben/unten im Bild.
          var rot = pdfRotation(dr, idx[k]);
          var side = rot === 90 || rot === 270;
          var len = side ? ch : cw;
          var ink = new Uint16Array(len);
          for (var y = 0; y < ch; y++) {
            for (var x = 0; x < cw; x++) {
              var o = (y * cw + x) * 4;
              if (data[o] < 230 || data[o + 1] < 230 || data[o + 2] < 230) ink[side ? y : x]++;
            }
          }
          // einzelne Staubpunkte (Scans) ignorieren
          var need = Math.max(1, Math.round((side ? cw : ch) * 0.004));
          var l = -1;
          var r = -1;
          for (x = 0; x < len; x++) if (ink[x] >= need) { l = x; break; }
          for (x = len - 1; x >= 0; x--) if (ink[x] >= need) { r = x; break; }
          if (l < 0 || r <= l) continue;
          // 90° im Uhrzeigersinn: der untere Rand liegt links; 180°: links und rechts vertauscht
          if (rot === 90 || rot === 180) {
            var t0 = l;
            l = len - 1 - r;
            r = len - 1 - t0;
          }
          minL = Math.min(minL, l / len);
          maxR = Math.max(maxR, (r + 1) / len);
        } catch (e) {}
      }
      var m = null;
      if (maxR > minL) {
        var air = 0.012;
        var L = Math.max(0, minL - air);
        var R = Math.max(0, 1 - maxR - air);
        if (1 - L - R > 0.2) m = { w: 1, l: L, r: R };
      }
      pdfMarginCache = { n: n, m: m };
      return m;
    }

    function sectionMargins() {
      if (kind === 'pdf') return pdfMargins();
      try {
        var sp = editor().asc_GetSectionProps();
        var w = sp.get_W();
        var l = sp.get_LeftMargin();
        var r = sp.get_RightMargin();
        // 3 mm Luft lassen, damit der Text nicht am Bildschirmrand klebt
        l = Math.max(0, l - 3);
        r = Math.max(0, r - 3);
        if (w > 0 && w - l - r > 20) return { w: w, l: l, r: r };
      } catch (e) {}
      return null;
    }

    function textFitZoom() {
      var fit = fitZoom();
      var m = sectionMargins();
      if (!fit || !m) return null;
      return (fit * m.w) / (m.w - m.l - m.r);
    }

    /** Linken Seitenrand aus dem Bild schieben: Textbeginn bündig am linken Rand. */
    function alignText() {
      var m = sectionMargins();
      var apis = scrollApis();
      if (kind === 'pdf') {
        try {
          var dr = viewer();
          var first = dr && dr.startVisiblePage || 0;
          var pg = dr && dr.drawingPages && dr.drawingPages[first];
          if (!m || !pg || !apis.h) return;
          // linke Kante des Inhalts an den linken Bildrand
          var off = pg.X - (dr.scrollX || 0) + m.l * pdfBox(dr, first).w;
          if (Math.abs(off) > 0.5) apis.h.scrollByX(off);
        } catch (e) {}
        return;
      }
      try {
        var d = editor().WordControl.m_oDrawingDocument;
        var page = d.m_arrPages[d.m_lDrawingFirst];
        if (!m || !page || !page.drawingPage || !apis.h) return;
        var pxPerMm = (page.drawingPage.right - page.drawingPage.left) / page.width_mm;
        var want = -m.l * pxPerMm; // linke Seitenkante liegt um den Rand links außerhalb
        var diff = page.drawingPage.left - want;
        if (Math.abs(diff) > 0.5) apis.h.scrollByX(diff);
      } catch (e) {}
    }

    function setTextFit(on) {
      if (!textFitKind) return false;
      if (on && readerOn()) return false; // in der Mobilansicht gibt es keine Ränder
      var z = on ? textFitZoom() : null;
      if (on && !z) return false;
      textFit = !!on;
      textFitWanted = false;
      textFitSince = Date.now();
      if (textFit) {
        fitMode = false;
        // Stand die Ansicht am Dokumentanfang, bleibt sie dort (Zoomen verschiebt sonst nach unten)
        var atTop = false;
        try {
          var v0 = scrollApis().v;
          if (kind === 'pdf') {
            var dp0 = viewer().drawingPages[0];
            atTop = !!v0 && (viewer().scrollY || 0) <= (dp0 ? dp0.Y : 0) + 2;
          } else {
            var p0 = editor().WordControl.m_oDrawingDocument.m_arrPages[0].drawingPage;
            atTop = !!v0 && p0.top > -2;
          }
        } catch (e) {}
        var toTop = function () {
          if (!atTop) return;
          try {
            var v = scrollApis().v;
            if (kind === 'pdf') {
              // Seitenanfang direkt unter die Leiste (ohne den Abstand über der ersten Seite)
              var dv = viewer();
              var fy = dv.drawingPages[0] ? dv.drawingPages[0].Y : 0;
              var py = dv.scrollY || 0;
              if (v && Math.abs(py - fy) > 0.5) v.scrollByY(fy - py);
              return;
            }
            var cy = v && v.scrollVCurrentY;
            if (v && cy) v.scrollByY(-cy);
          } catch (e) {}
          hideTopGap();
        };
        setZoom(z);
        alignText();
        toTop();
        setTimeout(function () {
          alignText();
          toTop();
        }, 60);
        setTimeout(function () {
          alignText();
          toTop();
        }, 250);
      } else {
        fitWidth();
      }
      updateTextFitButton();
      return textFit;
    }

    /** Schaltfläche „An Text anpassen“ im Reiter Ansicht (neben „An Breite anpassen“). */
    function ensureTextFitButton() {
      if (!textFitKind || document.getElementById('slot-btn-officedrax-textfit')) return;
      // Word: direkt hinter der Gruppe „Seite anpassen / An Breite anpassen“ (= vor „Auf 100 % zoomen“);
      // PDF: hinter der Gruppe mit Zoom, „Seite anpassen“ und „Breite anpassen“
      var group;
      var before;
      if (kind === 'pdf') {
        var zf = document.querySelector('.panel[data-tab="view"] .slot-field-zoom');
        group = zf && zf.closest('.group');
        // die Gruppe „Seite anpassen / Breite anpassen“ folgt direkt auf das Zoomfeld
        var fitGroup = group && group.nextElementSibling;
        if (fitGroup && fitGroup.classList.contains('group')) group = fitGroup;
        before = group && group.nextSibling;
      } else {
        var zoom100 = document.getElementById('slot-btn-zoom-100');
        group = zoom100 && zoom100.closest('.group');
        before = group;
      }
      if (!group || !group.parentNode) return;
      var g = document.createElement('div');
      g.className = 'group small';
      g.innerHTML =
        '<span class="btn-slot text" id="slot-btn-officedrax-textfit" style="text-align:center;">' +
        '<button type="button" class="btn btn-toolbar" style="display:flex;align-items:center;">' +
        '<svg viewBox="0 0 20 20" width="20" height="20" style="margin-right:4px;fill:none;stroke:currentColor;stroke-width:1.3">' +
        '<rect x="2.5" y="2.5" width="15" height="15" rx="1"/>' +
        '<path d="M6 7h8M6 10h8M6 13h6"/><path d="M2.5 10H0.8M19.2 10h-1.7"/></svg>' +
        '<span class="caption">An Text anpassen</span></button></span>';
      group.parentNode.insertBefore(g, before);
      g.querySelector('button').addEventListener('click', function (e) {
        e.preventDefault();
        setTextFit(!textFit);
        try {
          localStorage.setItem(TEXT_FIT_KEY, textFit ? '1' : '0');
        } catch (e2) {}
      });
      // „Mobilansicht“ gleich dahinter (Text an die Bildschirmbreite umbrochen)
      var m = document.createElement('div');
      m.className = 'group small';
      m.innerHTML =
        '<span class="btn-slot text" id="slot-btn-officedrax-mobile" style="text-align:center;">' +
        '<button type="button" class="btn btn-toolbar" style="display:flex;align-items:center;">' +
        '<svg viewBox="0 0 20 20" width="20" height="20" style="margin-right:4px;fill:none;stroke:currentColor;stroke-width:1.3">' +
        '<rect x="5.5" y="1.5" width="9" height="17" rx="1.8"/><path d="M8.5 15.5h3M7.8 5.5h4.4M7.8 8h4.4M7.8 10.5h3"/></svg>' +
        '<span class="caption">Mobilansicht</span></button></span>';
      g.parentNode.insertBefore(m, g.nextSibling);
      m.querySelector('button').addEventListener('click', function (e) {
        e.preventDefault();
        window.__officedraxSetMobile(!readerOn());
        notifyMobileView();
        updateTextFitButton();
      });
      updateTextFitButton();
    }

    function updateTextFitButton() {
      var mb = document.querySelector('#slot-btn-officedrax-mobile button');
      if (mb) mb.classList.toggle('active', readerOn());
      var b = document.querySelector('#slot-btn-officedrax-textfit button');
      if (!b) return;
      b.classList.toggle('active', textFit);
      var disabled = readerOn();
      b.disabled = disabled;
      b.style.opacity = disabled ? '0.4' : '';
    }

    /** Bei voller Breite: Seite bündig an den linken Rand schieben (kein Versatz, nichts abgeschnitten). */
    function alignLeft() {
      var left = pageLeft();
      var apis = scrollApis();
      if (left == null || !apis.h || Math.abs(left) < 0.5) return;
      try {
        apis.h.scrollByX(left);
      } catch (e) {}
    }

    /** Auf volle Breite stellen (Standard beim Öffnen, nach dem Drehen, beim Rauszoomen). */
    function fitWidth() {
      pdfNoScrollbars();
      patchFitToWidth();
      var fit = fitZoom();
      if (!fit) return false;
      fitMode = true;
      if (Math.abs(getZoom() - fit) > 0.05) setZoom(fit);
      alignLeft();
      setTimeout(alignLeft, 60);
      return true;
    }

    function getZoom() {
      var a = editor();
      try {
        if (a.wb && a.asc_getZoom) return a.asc_getZoom() * 100;
        var dr = viewer();
        if (dr) return dr.zoom * 100;
        return a.WordControl.m_nZoomValue;
      } catch (e) {
        return 100;
      }
    }

    function setZoom(percent) {
      var a = editor();
      if (!a) return;
      var limits = zoomLimits();
      var p = Math.max(limits[0], Math.min(limits[1], percent));
      if (kind === 'cell') p = Math.round(p);
      try {
        if (a.wb && a.asc_setZoom) a.asc_setZoom(p / 100);
        else if (a.zoom) a.zoom(p);
      } catch (e) {}
    }

    // ---- Zoomen mit zwei Fingern ------------------------------------------------
    //
    // Während der Geste wird eine Momentaufnahme der Dokumentfläche skaliert, die über
    // dem Editor liegt (flüssig, ohne Neuberechnung). Der Editor selbst wird dabei nie
    // verzerrt. Beim Loslassen rechnet er einmal scharf neu; erst danach verschwindet
    // die Momentaufnahme.

    var SNAPSHOT_CANVASES = {
      word: ['id_viewer', 'id_viewer_overlay'],
      slide: ['id_viewer', 'id_viewer_overlay'],
      cell: ['ws-canvas', 'ws-canvas-graphic', 'ws-canvas-overlay', 'ws-canvas-graphic-overlay'],
      pdf: ['id_viewer', 'id_forms', 'id_overlay'],
    }[kind];
    var snapshot = null; // { box, canvas, timer }

    function zoomSurface() {
      return document.getElementById(kind === 'cell' ? 'ws-canvas-outer' : kind === 'pdf' ? 'id_main' : 'id_main_view') ||
        document.getElementById('editor_sdk');
    }

    function removeSnapshot() {
      var snap = snapshot;
      snapshot = null;
      if (!snap) return;
      clearTimeout(snap.timer);
      if (snap.box.parentNode) snap.box.parentNode.removeChild(snap.box);
    }

    function createSnapshot(el) {
      removeSnapshot();
      var rect = el.getBoundingClientRect();
      if (rect.width < 10 || rect.height < 10) return null;
      var dpr = window.devicePixelRatio || 1;
      var canvas = document.createElement('canvas');
      canvas.width = Math.round(rect.width * dpr);
      canvas.height = Math.round(rect.height * dpr);
      var ctx = canvas.getContext('2d');
      // Hintergrund rund um die Seiten (Word/PowerPoint grau, Tabellen weiß wie die Zellen)
      var background = kind === 'cell' ? '#ffffff' : 'rgb(226,226,226)';
      for (var i = 0; i < SNAPSHOT_CANVASES.length; i++) {
        var src = document.getElementById(SNAPSHOT_CANVASES[i]);
        if (!src || !src.width || !src.offsetWidth) continue;
        var r = src.getBoundingClientRect();
        try {
          ctx.drawImage(src, (r.left - rect.left) * dpr, (r.top - rect.top) * dpr, r.width * dpr, r.height * dpr);
        } catch (e) {}
      }
      var box = document.createElement('div');
      box.style.cssText =
        'position:fixed;overflow:hidden;pointer-events:none;z-index:2147483000;contain:strict;' +
        'left:' + rect.left + 'px;top:' + rect.top + 'px;width:' + rect.width + 'px;height:' + rect.height + 'px;' +
        'background:' + background + ';';
      // Die Dokumentfläche reicht ein Stück unter die Werkzeugleiste – diese nicht überdecken
      var bar = document.getElementById('toolbar');
      var hidden = bar ? bar.getBoundingClientRect().bottom - rect.top : 0;
      if (hidden > 0) box.style.clipPath = 'inset(' + hidden + 'px 0 0 0)';
      canvas.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;will-change:transform;';
      box.appendChild(canvas);
      document.body.appendChild(box);
      snapshot = { box: box, canvas: canvas, timer: 0 };
      // Sicherheitsnetz: nie länger als 3 s stehen lassen.
      snapshot.timer = setTimeout(removeSnapshot, 3000);
      return snapshot;
    }

    function beginPinch(a, b) {
      // Zoomen öffnet keine Tastatur: Der Editor fokussiert beim Neuzeichnen sein Eingabefeld –
      // ist die Tastatur zu, bleibt sie zu (ist sie offen, bleibt sie offen).
      if (!keyboardOpen()) setKeyboard(false);
      var el = zoomSurface();
      if (!el) return;
      var rect = el.getBoundingClientRect();
      var fx = (a.clientX + b.clientX) / 2 - rect.left;
      var fy = (a.clientY + b.clientY) / 2 - rect.top;
      if (kind === 'cell') {
        fx = 0; // Tabellen behalten die linke obere Zelle – dorthin skalieren, dann springt nichts.
        fy = 0;
      } else if (kind === 'slide') {
        fx = rect.width / 2; // Folien bleiben zentriert
        fy = rect.height / 2;
      }
      var zoom = getZoom();
      var limits = zoomLimits();
      var reader = kind === 'word' && readerOn();
      var snap = createSnapshot(el);
      if (snap) snap.canvas.style.transformOrigin = fx + 'px ' + fy + 'px';
      pinch = {
        snap: snap,
        fx: fx,
        fy: fy,
        dist: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) || 1,
        zoom: zoom,
        min: reader ? 0.5 : Math.min(1, limits[0] / zoom),
        max: reader ? 2.5 : Math.max(1, limits[1] / zoom),
        reader: reader,
        ratio: 1,
        raf: 0,
      };
    }

    function movePinch(a, b) {
      if (!pinch) return;
      var r = Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) / pinch.dist;
      pinch.ratio = Math.max(pinch.min, Math.min(pinch.max, r));
      if (!pinch.raf && pinch.snap) {
        var p = pinch;
        p.raf = requestAnimationFrame(function () {
          p.raf = 0;
          if (snapshot === p.snap) p.snap.canvas.style.transform = 'scale(' + p.ratio.toFixed(4) + ')';
        });
      }
    }

    /** Lässt den Editor alles neu und scharf zeichnen. */
    function repaint() {
      var a = editor();
      if (!a) return;
      try {
        if (a.wb) {
          window.dispatchEvent(new Event('resize'));
        } else if (viewer()) {
          viewer().resize();
        } else if (a.WordControl) {
          var d = a.WordControl.m_oDrawingDocument;
          if (d && d.ClearCachePages) d.ClearCachePages();
          a.WordControl.OnResize(true);
        }
      } catch (e) {}
    }

    /** Merkt sich vor dem Zoomen, welche Stelle des Dokuments unter den Fingern liegt. */
    function captureAnchor(p) {
      var a = editor();
      try {
        if (kind === 'word') {
          var d = a.WordControl.m_oDrawingDocument;
          for (var i = d.m_lDrawingFirst; i <= d.m_lDrawingEnd; i++) {
            var r = d.m_arrPages[i] && d.m_arrPages[i].drawingPage;
            if (!r) continue;
            // Seite unter dem Fokuspunkt (oder die letzte sichtbare davor)
            if (p.fy <= r.bottom + 10 || i === d.m_lDrawingEnd) {
              var apis = scrollApis();
              return {
                page: i,
                rx: (p.fx - r.left) / (r.right - r.left),
                ry: (p.fy - r.top) / (r.bottom - r.top),
                h: r.bottom - r.top,
                docTop: r.top + (apis.v ? apis.v.scrollVCurrentY || 0 : 0),
              };
            }
          }
        } else if (kind === 'cell') {
          var vr = a.wb.getWorksheet().visibleRange;
          return { r1: vr.r1, c1: vr.c1 };
        } else if (kind === 'pdf') {
          var dr = viewer();
          var pages = dr.drawingPages;
          for (var k = 0; k < pages.length; k++) {
            var pg = pages[k];
            var box = pdfBox(dr, k);
            var top = pg.Y - dr.scrollY;
            if (p.fy <= top + box.h + dr.betweenPages / 2 || k === pages.length - 1) {
              return { page: k, rx: (p.fx - (pg.X - dr.scrollX)) / box.w, ry: (p.fy - top) / box.h, w: box.w };
            }
          }
        }
      } catch (e) {}
      return null;
    }

    /** Stellt nach dem Zoomen die gemerkte Stelle wieder unter die Finger. */
    function restoreAnchor(p, anchor, ratio) {
      var a = editor();
      if (!anchor || !a) return;
      try {
        if (kind === 'word') {
          var GAP = 20; // fester Abstand zwischen den Seiten (skaliert nicht mit)
          var apis = scrollApis();
          var d = a.WordControl.m_oDrawingDocument;
          // Senkrecht: Seitenhöhen skalieren, Abstände nicht.
          var gaps = GAP * (anchor.page + 1);
          var docTop = gaps + (anchor.docTop - gaps) * ratio;
          var wantY = docTop + anchor.ry * anchor.h * ratio - p.fy;
          if (apis.v) apis.v.scrollByY(wantY - (apis.v.scrollVCurrentY || 0));
          // Waagerecht: nur wenn die Seite breiter als der Bildschirm ist.
          var r = d.m_arrPages[d.m_lDrawingFirst] && d.m_arrPages[d.m_lDrawingFirst].drawingPage;
          if (r && apis.h && !fitMode) {
            var x = apis.h.scrollHCurrentX || 0;
            var wantLeft = p.fx - anchor.rx * (r.right - r.left);
            apis.h.scrollByX(r.left - wantLeft);
          }
        } else if (kind === 'pdf') {
          var dr = viewer();
          var place = function () {
            var pg = dr.drawingPages[anchor.page];
            if (!pg) return;
            var box = pdfBox(dr, anchor.page);
            var apis = scrollApis();
            var wantY = pg.Y + anchor.ry * box.h - p.fy;
            if (apis.v) apis.v.scrollByY(wantY - dr.scrollY);
            if (apis.h && !fitMode) apis.h.scrollByX(pg.X + anchor.rx * box.w - p.fx - dr.scrollX);
          };
          // Der Betrachter rechnet die Seitenmaße evtl. erst im nächsten Bild neu.
          var nowBox = pdfBox(dr, anchor.page);
          if (nowBox && Math.abs(nowBox.w - anchor.w * ratio) > 2) {
            requestAnimationFrame(function () {
              place();
              if (fitMode) alignLeft();
            });
          } else {
            place();
          }
        } else if (kind === 'cell') {
          var ctrl = a.controller || a.wb.controller;
          for (var n = 0; n < 3; n++) {
            var vr = a.wb.getWorksheet().visibleRange;
            if (vr.r1 === anchor.r1 && vr.c1 === anchor.c1) break;
            if (vr.r1 !== anchor.r1) ctrl.scrollVertical(anchor.r1 - vr.r1);
            if (vr.c1 !== anchor.c1) ctrl.scrollHorizontal(anchor.c1 - vr.c1);
          }
        }
      } catch (e) {}
    }

    function endPinch() {
      var p = pinch;
      pinch = null;
      if (!p) return;
      if (!keyboardOpen()) setKeyboard(false);
      if (p.raf) cancelAnimationFrame(p.raf);
      if (p.reader) {
        // Mobilansicht: zwei Finger ändern die Schriftgröße (Schritte von etwa 25 %).
        var steps = Math.round(Math.log(p.ratio) / Math.log(1.25));
        var api = editor();
        for (var k = 0; k < Math.abs(steps); k++) {
          try {
            if (steps > 0) api.IncreaseReaderFontSize();
            else api.DecreaseReaderFontSize();
          } catch (e) {}
        }
        var snapR = p.snap;
        setTimeout(function () {
          if (snapshot === snapR) removeSnapshot();
        }, 120);
        return;
      }
      var target = p.zoom * p.ratio;
      var fit = fitZoom();
      // Nahe an „volle Breite“ einrasten
      if (fit && target <= fit * 1.04) target = fit;
      fitMode = !!fit && target === fit;
      if (textFit) {
        textFit = false; // eigener Zoom per Geste beendet „An Text anpassen“
        updateTextFitButton();
      }
      if (textFitWanted) {
        textFitWanted = false; // nicht mehr nachträglich einschalten
      }
      if (Math.abs(target - p.zoom) < 0.5) {
        removeSnapshot();
        return;
      }
      var anchor = captureAnchor(p);
      setZoom(target);
      restoreAnchor(p, anchor, getZoom() / p.zoom);
      if (fitMode) {
        alignLeft();
        setTimeout(alignLeft, 60);
      }
      // Die Momentaufnahme erst entfernen, wenn der Editor neu gezeichnet hat
      // (sein Zeichentakt läuft über Timer; zwei Bilder später ist er sicher durch).
      var snap = p.snap;
      setTimeout(function () {
        requestAnimationFrame(function () {
          requestAnimationFrame(function () {
            if (snapshot === snap) removeSnapshot();
          });
        });
      }, 90);
    }

    // ---- Zeiger-Ereignisse ---------------------------------------------------

    function fire(type, src, target, button, hover) {
      var down = !hover && (type === 'pointerdown' || type === 'pointermove');
      var init = {
        bubbles: true,
        cancelable: true,
        composed: true,
        view: window,
        clientX: src.clientX,
        clientY: src.clientY,
        screenX: src.screenX,
        screenY: src.screenY,
        pointerId: 1,
        pointerType: 'mouse',
        isPrimary: true,
        button: type === 'pointermove' ? -1 : button,
        buttons: down ? (button === 2 ? 2 : 1) : 0,
        detail: 1,
      };
      var ev = new PointerEvent(type, init);
      ev.__officedrax = true;
      (target.isConnected ? target : document.elementFromPoint(src.clientX, src.clientY) || target).dispatchEvent(ev);
    }

    function point(e) {
      return { clientX: e.clientX, clientY: e.clientY, screenX: e.screenX, screenY: e.screenY };
    }

    function stopFling() {
      if (fling) cancelAnimationFrame(fling);
      fling = 0;
    }

    function startFling(vx, vy) {
      stopFling();
      var last = performance.now();
      function step(now) {
        var dt = Math.min(48, now - last);
        last = now;
        var decay = Math.pow(0.95, dt / 16);
        vx *= decay;
        vy *= decay;
        if (Math.abs(vx) < 0.02 && Math.abs(vy) < 0.02) {
          fling = 0;
          keepAligned();
          return;
        }
        scrollBy(vx * dt, vy * dt);
        fling = requestAnimationFrame(step);
      }
      fling = requestAnimationFrame(step);
    }

    /** Kontextmenü (Ausschneiden, Kopieren, Einfügen …) an der Stelle des Fingers öffnen. */
    function showContextMenu(st) {
      st.menuShown = true;
      setKeyboard(false);
      fire('pointerdown', st.start, st.target, 2);
      fire('pointerup', st.start, st.target, 2);
      var ctx = new MouseEvent('contextmenu', {
        bubbles: true,
        cancelable: true,
        view: window,
        clientX: st.start.clientX,
        clientY: st.start.clientY,
        button: 2,
      });
      ctx.__officedrax = true;
      (st.target.isConnected ? st.target : document.body).dispatchEvent(ctx);
      try {
        var n = window.top.OfficeDraxNative;
        if (n && n.haptic) n.haptic();
      } catch (e) {}
    }

    /** Word/PowerPoint: Wort am Cursor markieren (falls der Doppelklick nichts markiert hat). */
    function selectWordAtCursor() {
      try {
        var a = editor();
        var d = a && a.WordControl && a.WordControl.m_oLogicDocument;
        if (!d) return;
        var txt = typeof d.GetSelectedText === 'function' ? d.GetSelectedText(false) : null;
        if (txt) return;
        var p = typeof d.GetCurrentParagraph === 'function' ? d.GetCurrentParagraph() : null;
        if (!p || typeof p.SelectCurrentWord !== 'function' || !p.SelectCurrentWord()) return;
        ['UpdateSelection', 'Document_UpdateSelectionState', 'UpdateInterface', 'Document_UpdateInterfaceState'].forEach(
          function (fn) {
            try {
              if (typeof d[fn] === 'function') d[fn]();
            } catch (e) {}
          },
        );
        if (a.WordControl.OnUpdateOverlay) a.WordControl.OnUpdateOverlay();
      } catch (e) {}
    }

    // ---- Links ---------------------------------------------------------------

    var linkOffered = 0;
    var tapSeq = 0;

    /** Link an der Cursorstelle (nach dem Antippen) oder null. */
    function linkAtCursor() {
      var a = editor();
      if (!a) return null;
      try {
        if (kind === 'cell') {
          var info = a.asc_getCellInfo && a.asc_getCellInfo();
          var h = info && info.asc_getHyperlink && info.asc_getHyperlink();
          if (!h) return null;
          var u = (h.asc_getHyperlinkUrl && h.asc_getHyperlinkUrl()) || '';
          var loc = (h.asc_getLocation && h.asc_getLocation()) || '';
          // Verweise innerhalb der Mappe führt die Tabelle beim Antippen selbst aus
          if (!u) return null;
          return { url: u, text: (h.asc_getText && h.asc_getText()) || '', target: loc };
        }
        var d = a.WordControl && a.WordControl.m_oLogicDocument;
        if (d && d.IsSelectionUse && d.IsSelectionUse() && d.GetSelectedText && d.GetSelectedText(false)) return null;
        var els = typeof a.getSelectedElements === 'function' ? a.getSelectedElements(true) : [];
        for (var i = 0; i < (els || []).length; i++) {
          if (els[i].get_ObjectType() !== Asc.c_oAscTypeSelectElement.Hyperlink) continue;
          var v = els[i].get_ObjectValue();
          if (!v) continue;
          var url = (v.get_Value && v.get_Value()) || '';
          // PowerPoint: Sprung zu einer Folie
          if (/^ppaction:\/\//i.test(url)) {
            var label = slideJumpLabel(url);
            if (!label) continue;
            return { url: '', text: (v.get_Text && v.get_Text()) || '', target: label, jump: url };
          }
          // Sprungziel im Dokument (Textmarke, Überschrift, Dokumentanfang)
          var anchor = (v.get_Bookmark && v.get_Bookmark()) || '';
          var heading = v.get_Heading && v.get_Heading();
          var top = v.is_TopOfDocument && v.is_TopOfDocument();
          if (!url && !anchor && !heading && !top) continue;
          return { url: url, text: (v.get_Text && v.get_Text()) || '', target: anchor || (heading || top ? '#' : '') };
        }
      } catch (e) {}
      return null;
    }

    function offerLink(link) {
      try {
        var n = window.top.OfficeDraxNative;
        if (n) n.onEvent('link', JSON.stringify(link));
      } catch (e) {}
      return true;
    }

    // PDF: zuletzt angebotener Link (zum Öffnen von Sprungzielen im Dokument)
    var pdfPending = null;

    /** PDF: Link an dieser Stelle ({url, text, target}) oder null. */
    function pdfLinkAt(p, target) {
      var dr = viewer();
      if (!dr || !dr.getPageLinkByMouse) return null;
      try {
        // Lage des Fingers an den Editor melden (er prüft Links an der letzten Mausposition)
        fire('pointermove', p, target, -1, true);
        var l = dr.getPageLinkByMouse();
        if (l && typeof l.link === 'string' && l.link) {
          if (l.link.charAt(0) === '#') {
            pdfPending = { link: l };
            return { url: '', text: '', target: 'Seite ' + (parseInt(l.link.substring(1), 10) + 1), noedit: true };
          }
          pdfPending = null;
          return { url: l.link, text: '', target: '', noedit: true };
        }
        var an = dr.getPageAnnotByMouse && dr.getPageAnnotByMouse();
        if (!an || !an.IsLink || !an.IsLink()) return null;
        var lists = (an.GetListActions && an.GetListActions()) || [];
        for (var i = 0; i < lists.length; i++) {
          var acts = (lists[i].GetActions && lists[i].GetActions()) || lists[i].Actions || [];
          for (var j = 0; j < acts.length; j++) {
            var act = acts[j];
            if (!act) continue;
            var uri = (act.GetURI && act.GetURI()) || act.uri || act.url || act.URI || '';
            if (typeof uri === 'string' && uri) {
              pdfPending = null;
              return { url: uri, text: '', target: '', noedit: true };
            }
            if (act.GetPageIdx && typeof act.Do === 'function') {
              var pg = act.GetPageIdx();
              pdfPending = { action: act };
              return { url: '', text: '', target: pg >= 0 ? 'Seite ' + (pg + 1) : '', noedit: true };
            }
          }
        }
      } catch (e) {}
      return null;
    }

    /** PowerPoint: Folie, auf die ein Sprung-Link zeigt (Index ab 0), oder -1. */
    function slideJumpIndex(url) {
      var a = editor();
      var cur = a.getCurrentPage ? a.getCurrentPage() : 0;
      var count = a.getCountPages ? a.getCountPages() : 0;
      var m = /hlinksldjumpslide(\d+)/i.exec(url);
      var n = m ? parseInt(m[1], 10)
        : /jump=firstslide/i.test(url) ? 0
          : /jump=lastslide/i.test(url) ? count - 1
            : /jump=nextslide/i.test(url) ? cur + 1
              : /jump=previousslide/i.test(url) ? cur - 1 : -1;
      return n >= 0 && n < count ? n : -1;
    }

    function slideJumpLabel(url) {
      try {
        var n = slideJumpIndex(url);
        return n >= 0 ? 'Folie ' + (n + 1) : '';
      } catch (e) {
        return '';
      }
    }

    /** Sprungziel im Dokument ansteuern (Textmarke, Dokumentanfang, Folie). */
    function followLink() {
      var a = editor();
      if (!a) return;
      try {
        if (kind === 'pdf') {
          var pp = pdfPending;
          if (!pp) return;
          if (pp.link) viewer().navigateToLink(pp.link);
          else if (pp.action) pp.action.Do();
          return;
        }
        if (kind === 'slide') {
          var link = linkAtCursor();
          var n = link && link.jump ? slideJumpIndex(link.jump) : -1;
          if (n >= 0) a.goToPage(n);
          return;
        }
        var d = a.WordControl && a.WordControl.m_oLogicDocument;
        var h = d && d.IsCursorInHyperlink && d.IsCursorInHyperlink(false);
        if (!h) return;
        if (h.IsTopOfDocument && h.IsTopOfDocument()) {
          d.MoveCursorToStartOfDocument();
        } else {
          var name = h.GetAnchor && h.GetAnchor();
          var bm = name && d.BookmarksManager && d.BookmarksManager.GetBookmarkByName(name);
          if (bm && bm[0]) bm[0].GoToBookmark();
        }
        if (d.UpdateSelection) d.UpdateSelection();
        if (d.UpdateInterface) d.UpdateInterface();
      } catch (e) {}
    }

    /** „Link bearbeiten“-Fenster der Engine (Adresse und angezeigter Text). */
    function editLink() {
      try {
        if (window.DE) {
          var links = DE.getController('Links');
          if (links && links.onHyperlinkClick) return links.onHyperlinkClick();
        }
        if (window.PE) {
          var tb = PE.getController('Toolbar');
          if (tb && tb.onHyperlinkClick) return tb.onHyperlinkClick(tb.toolbar && tb.toolbar.btnInsertHyperlink);
        }
      } catch (e) {}
      var b = document.querySelector('#tlbtn-insertlink button, #slot-btn-inshyperlink button, .slot-inshyperlink button');
      if (b) b.click();
    }

    // Tabellen öffnen einen Link schon beim einfachen Klicken (window.open). Beim Antippen
    // fragt stattdessen die App – das direkte Öffnen genau dieses Links unterdrücken.
    if (kind === 'cell') {
      var origOpen = window.open;
      window.open = function (u) {
        if (Date.now() - lastUserTouch < 1500) {
          var cur = linkAtCursor();
          if (cur && cur.url && String(u || '') === cur.url) return null;
        }
        return origOpen.apply(window, arguments);
      };
    }

    window.__officedraxLink = function (action) {
      if (action === 'edit') editLink();
      else if (action === 'follow') followLink();
    };

    function swallow(e) {
      e.preventDefault();
      e.stopImmediatePropagation();
    }

    function twoTouches() {
      var ids = Object.keys(touches);
      return ids.length >= 2 ? [touches[ids[0]], touches[ids[1]]] : null;
    }

    window.addEventListener(
      'pointerdown',
      function (e) {
        if (e.__officedrax || e.pointerType !== 'touch') return;
        lastUserTouch = Date.now();
        if (window.__officedraxKbdDebug) console.warn('[kbd] down inDoc=' + inDocument(e.target) + ' fling=' + !!fling + ' t=' + (e.target && (e.target.id || e.target.tagName)));
        if (!inDocument(e.target)) {
          // Werkzeugleiste & Co.: keine Tastatur aufklappen lassen.
          setKeyboard(false);
          return;
        }
        // Ein Finger, der einen laufenden Bildlauf anhält, ist kein Tippen ins Dokument.
        var stopsFling = !!fling;
        stopFling();
        collapseTempToolbar();
        touches[e.pointerId] = point(e);
        owned[e.pointerId] = true;
        swallow(e);
        var count = Object.keys(touches).length;
        if (count === 2) {
          // Zweiter Finger: zoomen.
          if (state && state.timer) clearTimeout(state.timer);
          if (state && (state.mode === 'select' || state.mode === 'direct')) fire('pointerup', state.last, state.target, 0);
          state = null;
          var pair = twoTouches();
          beginPinch(pair[0], pair[1]);
          return;
        }
        if (count > 2) return;
        var p = point(e);
        state = {
          id: e.pointerId,
          target: e.target,
          start: p,
          last: p,
          mode: 'pending',
          stopsFling: stopsFling,
          t: performance.now(),
          vx: 0,
          vy: 0,
        };
        // PDF: Stift/Textmarker aktiv oder Finger auf ausgewähltem Objekt → direkt an den Editor.
        var tool = toolActive();
        var snap = tool ? null : kind === 'pdf' ? handleSnap(p) : null;
        // Word/PowerPoint: ausgewählte Form verschieben, vergrößern oder drehen
        var grab = kind === 'word' || kind === 'slide' ? drawingGrab(p, e.target) : null;
        if (grab) snap = grab.dx || grab.dy ? grab : null;
        if (tool || grab || onSelectedObject(shifted(p, snap), e.target)) {
          state.mode = 'direct';
          state.offset = snap;
          setKeyboard(false);
          fire('pointerdown', shifted(p, snap), e.target, 0);
          return;
        }
        state.timer = setTimeout(function () {
          if (state && state.mode === 'pending') {
            state.mode = 'hold';
            // Langes Drücken: Kontextmenü sofort zeigen (Finger liegt noch auf)
            showContextMenu(state);
          }
        }, LONG_PRESS_MS);
      },
      true,
    );

    window.addEventListener(
      'pointermove',
      function (e) {
        if (e.__officedrax || e.pointerType !== 'touch') return;
        if (touches[e.pointerId]) touches[e.pointerId] = point(e);
        else if (owned[e.pointerId]) swallow(e);
        if (pinch) {
          var pair = twoTouches();
          if (pair) movePinch(pair[0], pair[1]);
          swallow(e);
          return;
        }
        if (!state || e.pointerId !== state.id) return;
        swallow(e);
        var p = point(e);
        var dx = p.clientX - state.start.clientX;
        var dy = p.clientY - state.start.clientY;
        if (state.mode === 'pending' && Math.hypot(dx, dy) > MOVE_SLOP) {
          clearTimeout(state.timer);
          state.mode = 'scroll';
          // Scrollen öffnet keine Tastatur: ist sie zu, bleibt sie zu (auch wenn der Editor dabei
          // das Eingabefeld wieder fokussiert). Ist sie offen, bleibt sie offen.
          if (!keyboardOpen()) setKeyboard(false);
          // Achse festlegen wie in Office-Apps: überwiegend senkrecht = nur senkrecht scrollen.
          var ax = Math.abs(dx);
          var ay = Math.abs(dy);
          state.axis = ay > ax * 1.3 ? 'y' : ax > ay * 1.3 ? 'x' : 'xy';
        } else if (state.mode === 'hold' && Math.hypot(dx, dy) > MOVE_SLOP) {
          // Nach dem langen Drücken weiterziehen: Menü weg, Text markieren
          state.mode = 'select';
          if (state.menuShown) closeOpenMenus();
          setKeyboard(false);
          fire('pointerdown', state.start, state.target, 0);
        }
        if (state.mode === 'scroll') {
          var now2 = performance.now();
          var mx = state.axis === 'y' ? 0 : state.last.clientX - p.clientX;
          var my = state.axis === 'x' ? 0 : state.last.clientY - p.clientY;
          var dt = Math.max(1, now2 - state.t);
          state.vx = 0.7 * (mx / dt) + 0.3 * state.vx;
          state.vy = 0.7 * (my / dt) + 0.3 * state.vy;
          state.t = now2;
          scrollBy(mx, my);
          autoHideToolbar(my);
        } else if (state.mode === 'select' || state.mode === 'direct') {
          fire('pointermove', shifted(p, state.offset), state.target, 0);
        }
        state.last = p;
      },
      true,
    );

    function end(e) {
      if (e.__officedrax || e.pointerType !== 'touch') return;
      delete touches[e.pointerId];
      var wasOwned = owned[e.pointerId];
      delete owned[e.pointerId];
      if (pinch) {
        if (Object.keys(touches).length < 2) endPinch();
        swallow(e);
        return;
      }
      if (!state || e.pointerId !== state.id) {
        if (wasOwned) swallow(e);
        return;
      }
      swallow(e);
      clearTimeout(state.timer);
      var s = state;
      state = null;
      if (e.type === 'pointercancel') {
        if (s.mode === 'select' || s.mode === 'direct') fire('pointerup', s.last, s.target, 0);
        return;
      }
      if (s.mode === 'direct') {
        fire('pointerup', shifted(s.last, s.offset), s.target, 0);
        return;
      }
      if (s.mode === 'scroll') {
        if (performance.now() - s.t < 80 && (Math.abs(s.vx) > 0.15 || Math.abs(s.vy) > 0.15)) startFling(s.vx, s.vy);
        else keepAligned();
      } else if (s.mode === 'select') {
        fire('pointerup', s.last, s.target, 0);
      } else if (s.mode === 'hold') {
        // Langes Drücken: das Kontextmenü ist schon beim Halten erschienen
        if (!s.menuShown) showContextMenu(s);
      } else if (window.__officedraxKbdDebug && console.warn('[kbd] end mode=' + s.mode + ' stopsFling=' + s.stopsFling)) {
        // nur Diagnose
      } else if (s.stopsFling) {
        // Bildlauf angehalten: weder Cursor setzen noch Tastatur öffnen
        keepAligned();
      } else {
        // Tippen: Cursor setzen. In Tabellen erst beim Doppeltippen (Zelle bearbeiten)
        // die Tastatur zeigen – wie in den Office-Apps.
        var now = performance.now();
        var isDouble =
          now - lastTap.t < 500 && Math.hypot(s.start.clientX - lastTap.x, s.start.clientY - lastTap.y) < 40;
        lastTap = { t: isDouble ? 0 : now, x: s.start.clientX, y: s.start.clientY };
        // PDF: Link angetippt → nicht anklicken (würde im Bearbeiten-Modus nur die Link-Fläche
        // auswählen), sondern die App fragen, ob er geöffnet werden soll.
        if (kind === 'pdf' && !toolActive()) {
          var pl = pdfLinkAt(s.start, s.target);
          if (pl) {
            tapSeq++;
            var pseq = tapSeq;
            setKeyboard(false);
            setTimeout(function () {
              if (pseq === tapSeq) offerLink(pl);
            }, 200);
            return;
          }
        }
        // PDF: Text gibt es nur in Kommentaren/Textfeldern – Tastatur erst beim Doppeltippen.
        // Formularfelder: Textfeld mit Tastatur, Auswahlliste mit Liste, Kästchen ohne beides.
        var formField = kind === 'pdf' && !toolActive() ? pdfFieldAt(viewer(), s.start.clientX, s.start.clientY) : null;
        var wantKeyboard = formField ? formField.text : (kind !== 'cell' && kind !== 'pdf') || isDouble;
        if (kind === 'pdf') finishPdfWord();
        setKeyboard(wantKeyboard);
        fire('pointerdown', s.start, s.target, 0);
        fire('pointerup', s.start, s.target, 0);
        if (formField && formField.list) {
          setTimeout(function () {
            showFieldList(formField.field, s.start.clientX, s.start.clientY);
          }, 60);
        }
        // Doppeltippen markiert das Wort. Die Engine erkennt den Doppelklick selbst nur, wenn beide
        // Klicks dicht beieinander liegen (öffnet sich dazwischen die Tastatur, klappt das nicht
        // immer) – dann das Wort am Cursor direkt markieren.
        if (isDouble && (kind === 'word' || kind === 'slide')) setTimeout(selectWordAtCursor, 40);
        // Der Editor scrollt beim Tippen evtl. seitlich zum Cursor – bei voller Breite zurück.
        setTimeout(keepAligned, 30);
        setTimeout(function () {
          if (window.__officedraxSeedContext) window.__officedraxSeedContext();
        }, 80);
        // Link angetippt (nicht beim Doppeltippen – das markiert bzw. bearbeitet)? Dann fragt die App,
        // ob er geöffnet oder bearbeitet werden soll – und die Tastatur bleibt zu.
        tapSeq++;
        var linkCheck = !isDouble && (kind === 'word' || kind === 'slide' || kind === 'cell');
        if (linkCheck) {
          var seq = tapSeq;
          setTimeout(function () {
            var link = linkAtCursor();
            if (!link) return;
            setKeyboard(false);
            linkOffered = performance.now();
            // erst nach der Doppeltipp-Zeit fragen: zweimal Tippen markiert bzw. bearbeitet
            setTimeout(function () {
              if (seq === tapSeq) offerLink(link);
            }, 330);
          }, 40);
        }
        // Tastatur über die App öffnen (Android zeigt sie hier nicht von selbst)
        if (wantKeyboard && !keyboardOpen()) {
          setTimeout(function () {
            if (linkOffered && performance.now() - linkOffered < 400) return;
            try {
              var n = window.top.OfficeDraxNative;
              var act = document.activeElement;
              if (window.__officedraxKbdDebug) console.warn('[kbd] request active=' + (act && (act.id || act.tagName)) + ' native=' + !!(n && n.showKeyboard));
              if (act && act.id !== 'area_id') {
                var areaF = document.getElementById('area_id');
                if (areaF) areaF.focus();
              }
              if (n && n.showKeyboard) n.showKeyboard();
            } catch (e) {
              console.warn('[kbd] ' + e);
            }
          }, 60);
        } else if (window.__officedraxKbdDebug) {
          console.warn('[kbd] no request want=' + wantKeyboard + ' open=' + keyboardOpen() + ' h=' + window.top.innerHeight + ' sh=' + window.top.screen.height);
        }
        setTimeout(keepAligned, 250);
      }
    }

    window.addEventListener('pointerup', end, true);
    window.addEventListener('pointercancel', end, true);
    // Rohe Touch-Ereignisse auf dem Dokument nicht an den Editor weiterreichen
    // (er würde sie sonst zusätzlich als Mausklick auswerten).
    ['touchstart', 'touchmove', 'touchend', 'touchcancel'].forEach(function (type) {
      window.addEventListener(
        type,
        function (e) {
          if (!inDocument(e.target)) return;
          e.stopImmediatePropagation();
          if (e.cancelable) e.preventDefault();
        },
        { capture: true, passive: false },
      );
    });
    // Vom Browser aus der Berührung abgeleitete Kontextmenüs nicht doppelt auswerten.
    window.addEventListener(
      'contextmenu',
      function (e) {
        if (!e.__officedrax && inDocument(e.target) && e.sourceCapabilities && e.sourceCapabilities.firesTouchEvents) {
          swallow(e);
        }
      },
      true,
    );

    if (kind !== 'cell') {
      var resizeTimer = 0;
      window.addEventListener('resize', function () {
        clearTimeout(resizeTimer);
        resizeTimer = setTimeout(function () {
          if (textFit) setTextFit(true);
          else if (fitMode) fitWidth();
        }, 200);
      });
      // Zoom-Knöpfe des Editors (Reiter „Ansicht“) dürfen nicht unter „volle Breite“ gehen;
      // ändert sich die verfügbare Breite (Drehen), bleibt „volle Breite“ erhalten.
      var lastFit = 0;
      every(function () {
        pdfNoScrollbars();
        patchFitToWidth();
        var fit = fitZoom();
        if (!fit || pinch || !(window.Asc && Asc.editor && Asc.editor.isDocumentLoadComplete)) return;
        var z = getZoom();
        var widthChanged = lastFit && Math.abs(fit - lastFit) > 0.3;
        lastFit = fit;
        if (kind === 'word' || kind === 'pdf') {
          ensureTextFitButton();
          updateTextFitButton();
          if (!state && !fling) hideTopGap();
          if (textFit && readerOn()) {
            textFit = false;
            textFitWanted = true; // nach der Mobilansicht wieder an Text anpassen
            updateTextFitButton();
          }
          // gemerkte Ansicht beim Öffnen wiederherstellen
          if (textFitWanted && !textFit && !readerOn() && !state && !fling) setTextFit(true);
          if (textFit) {
            var tz = textFitZoom();
            if (widthChanged && tz) setTextFit(true);
            else if (tz && Math.abs(z - tz) > 0.5 && lastUserTouch < textFitSince) {
              // ohne Berührung geändert (z. B. das Öffnen zoomt noch einmal auf volle Breite)
              setTextFit(true);
            } else if (tz && Math.abs(z - tz) > 0.5) {
              // Zoom über die Knöpfe des Editors geändert
              textFit = false;
              textFitWanted = false;
              updateTextFitButton();
            } else if (!state && !fling) {
              alignText();
            }
            return;
          }
        }
        if (z < fit - 0.3 || (widthChanged && fitMode)) fitWidth();
        else if (z <= fit + 0.3 && !state && !fling) keepAligned();
        else if (!widthChanged && fitMode && Math.abs(z - fit) > 0.3) fitMode = false; // Zoom-Knopf benutzt
      }, 500);
    }

    // Nach dem Zurückkehren in die App kann Android den Inhalt der Zeichenflächen verwerfen
    // (dann bleiben sie leer oder zeigen Reste) – deshalb in diesen Fällen neu zeichnen.
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible') {
        removeSnapshot();
        setTimeout(repaint, 50);
      }
    });
    ['contextrestored', 'webglcontextrestored'].forEach(function (type) {
      document.addEventListener(type, function () { setTimeout(repaint, 50); }, true);
    });

    window.__officedraxTouch = {
      scrollBy: scrollBy,
      setZoom: setZoom,
      getZoom: getZoom,
      scrollApis: scrollApis,
      repaint: function () {
        removeSnapshot();
        repaint();
      },
      snapshotActive: function () {
        return !!snapshot;
      },
      fitWidth: fitWidth,
      fitZoom: fitZoom,
      pageLeft: pageLeft,
      setTextFit: setTextFit,
      textFit: function () {
        return textFit;
      },
      textFitZoom: textFitZoom,
      textFitWanted: function () {
        return textFitWanted;
      },
      toolActive: toolActive,
    };
  }

