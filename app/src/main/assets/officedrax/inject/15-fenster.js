  // ==== inject/15-fenster.js: Dialogfenster der Engine an den Handybildschirm anpassen.
  // ---------------------------------------------------------------- Dialogfenster

  /**
   * Die Engine öffnet Dialoge in Desktop-Größe (Diagrammdaten 730 px, Tabellen-Editor 1030 px,
   * Erweiterte Einstellungen 400–700 px) – auf dem Handy ragen sie über den Rand, Knöpfe und
   * Felder sind nicht erreichbar.
   *   - Die eingebetteten Editoren (Diagrammdaten, OLE-Tabelle, Serienbrief) füllen den ganzen
   *     Bildschirm; sie passen ihre Oberfläche selbst an die Größe an.
   *   - Alle anderen zu großen Dialoge werden verkleinert (skaliert) und mittig gesetzt.
   */
  var fullDialogOpen = false; // Seitenzahl & Schnellscroll-Griff dann ausblenden
  var FULL_DIALOGS = ['id-external-diagram-editor', 'id-external-ole-editor', 'id-external-merge-editor'];
  function installDialogFit() {
    function setStyle(el, prop, value, important) {
      if (el.style.getPropertyValue(prop) !== value) el.style.setProperty(prop, value, important ? 'important' : '');
    }
    function fullScreen(win, vw, vh) {
      setStyle(win, 'min-width', '0px');
      setStyle(win, 'min-height', '0px');
      setStyle(win, 'left', '0px');
      setStyle(win, 'top', '0px');
      setStyle(win, 'width', vw + 'px');
      setStyle(win, 'height', vh + 'px');
      var header = win.querySelector(':scope > .header');
      var body = win.querySelector(':scope > .body');
      var box = body && body.querySelector(':scope > .box');
      var hh = header ? header.offsetHeight : 0;
      if (body) setStyle(body, 'height', vh - hh + 'px');
      if (box) {
        var cs = getComputedStyle(body);
        var pad = (parseFloat(cs.paddingTop) || 0) + (parseFloat(cs.paddingBottom) || 0);
        var footer = body.querySelector(':scope > .footer');
        var sep = body.querySelector(':scope > .separator');
        var rest = (footer ? footer.offsetHeight : 0) + (sep ? sep.offsetHeight : 0);
        setStyle(box, 'height', Math.max(120, vh - hh - pad - rest) + 'px');
      }
    }
    function scaled(win, vw, vh) {
      // Eigene Skalierung zurücknehmen, um die echte Größe zu messen (transform ändert sie nicht)
      var w = win.offsetWidth;
      var h = win.offsetHeight;
      var margin = 8;
      var k = Math.min(1, (vw - 2 * margin) / w, (vh - 2 * margin) / h);
      if (k >= 0.999) {
        if (win.__officedraxScaled) {
          win.style.removeProperty('transform');
          win.style.removeProperty('transform-origin');
          win.__officedraxScaled = false;
        }
        // passt in der Breite, steht aber evtl. halb außerhalb (Engine zentriert für Desktop)
        var r = win.getBoundingClientRect();
        if (r.right > vw || r.left < 0) setStyle(win, 'left', Math.max(0, Math.round((vw - w) / 2)) + 'px');
        if (r.bottom > vh || r.top < 0) setStyle(win, 'top', Math.max(0, Math.round((vh - h) / 2)) + 'px');
        return;
      }
      k = Math.floor(k * 1000) / 1000;
      win.__officedraxScaled = true;
      // .notransform der Engine verbietet transform mit !important – inline mit !important gewinnt
      setStyle(win, 'transform-origin', '0 0', true);
      setStyle(win, 'transform', 'scale(' + k + ')', true);
      setStyle(win, 'left', Math.round((vw - w * k) / 2) + 'px');
      setStyle(win, 'top', Math.max(margin, Math.round((vh - h * k) / 2)) + 'px');
    }
    function fit() {
      var wins = document.querySelectorAll('.asc-window');
      fullDialogOpen = false;
      if (!wins.length) return;
      var vw = window.innerWidth;
      var vh = window.innerHeight;
      for (var i = 0; i < wins.length; i++) {
        var win = wins[i];
        if (!win.offsetWidth || !win.offsetHeight) continue;
        if (FULL_DIALOGS.indexOf(win.id) >= 0) {
          fullDialogOpen = true;
          if (vw < 760) fullScreen(win, vw, vh);
        } else {
          scaled(win, vw, vh);
        }
      }
    }
    // Neue Fenster sofort anpassen (kein sichtbares Springen), danach im Takt nachführen –
    // die Engine setzt Größe/Lage z. B. beim Drehen oder Öffnen der Tastatur neu.
    var pending = false;
    var observer = new MutationObserver(function (list) {
      if (pending) return;
      for (var i = 0; i < list.length; i++) {
        var added = list[i].addedNodes;
        for (var j = 0; j < added.length; j++) {
          var n = added[j];
          if (n.nodeType === 1 && n.classList.contains('asc-window')) {
            pending = true;
            requestAnimationFrame(function () {
              pending = false;
              fit();
            });
            return;
          }
        }
      }
    });
    // Das Skript läuft vor dem Aufbau der Seite – evtl. gibt es documentElement noch nicht
    function observe() {
      try {
        observer.observe(document.documentElement || document, { childList: true, subtree: true });
      } catch (e) {}
    }
    if (document.documentElement) observe();
    else document.addEventListener('readystatechange', observe, { once: true });
    window.addEventListener('resize', function () {
      setTimeout(fit, 50);
    });
    every(fit, 500);
  }

