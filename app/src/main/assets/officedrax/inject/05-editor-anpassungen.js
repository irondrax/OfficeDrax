  // ==== inject/05-editor-anpassungen.js: Autokorrektur, Kopfzeile (Höhe, runde Ecken), Farben, laufende Anpassungen.
  /**
   * Satzanfänge groß schreiben übernimmt der Editor selbst (wie Word). Die automatische
   * Großschreibung der Tastatur ist abgeschaltet (OfficeWebView), weil sie im leeren
   * Eingabefeld des Editors jedes Wort für einen Satzanfang hält.
   */
  var autoCorrectSet = false;
  function ensureAutoCorrect() {
    if (autoCorrectSet || (kind !== 'word' && kind !== 'slide')) return;
    try {
      var a = window.Asc && Asc.editor;
      if (!a || !a.isDocumentLoadComplete || typeof a.asc_SetAutoCorrectFirstLetterOfSentences !== 'function') return;
      a.asc_SetAutoCorrectFirstLetterOfSentences(true);
      autoCorrectSet = true;
    } catch (e) {}
  }

  /**
   * Werkzeugleiste der Engine kompakter: 56 statt 66 px für die Zeilen (Variable per CSS, Höhe des
   * Layout-Elements und Beginn der Dokumentfläche hier). Die Engine setzt die Höhe bei Größen-
   * änderungen zurück, deshalb wird sie regelmäßig neu gesetzt.
   */
  var headerFullH = 0;
  /** So weit läuft das Dokument unter die runde Unterkante der Leiste (= Radius). */
  var HEADER_OVERLAP = kind === 'cell' ? 0 : 22;
  /** Hintergrund zwischen den Seiten: hell (auch hinter den runden Ecken der Leiste). */
  var CANVAS_BG = '#E6E9EF';
  function applyCanvasColor() {
    try {
      var sk = window.AscCommon && AscCommon.GlobalSkin;
      if (!sk || sk.BackgroundColor === CANVAS_BG) return;
      sk.BackgroundColor = CANVAS_BG;
      var a = window.Asc && Asc.editor;
      if (a && a.WordControl && a.WordControl.OnResize) a.WordControl.OnResize(true);
      else window.dispatchEvent(new Event('resize'));
    } catch (e) {}
  }
  function applyHeaderHeight() {
    applyCanvasColor();
    if (isEmbeddedEditor) return;
    try {
      var t = document.getElementById('toolbar');
      var mid = document.querySelector('.layout-item.middle');
      var bar = document.querySelector('.toolbar');
      if (!t || !mid || !bar) return;
      if (bar.classList.contains('folded')) {
        // eingeklappt: nur die Reiterleiste – die Dokumentfläche beginnt direkt darunter
        var tb0 = document.querySelector('.toolbar .box-tabs');
        var fh = tb0 && tb0.offsetHeight ? tb0.offsetHeight : 32;
        if (t.style.height === fh + 'px' && mid.style.top === fh - HEADER_OVERLAP + 'px') return;
        var sb0 = document.getElementById('statusbar');
        var sh0 = sb0 && sb0.offsetHeight > 0 ? sb0.offsetHeight : 0;
        var total0 = t.parentElement.getBoundingClientRect().height;
        t.style.height = fh + 'px';
        mid.style.top = fh - HEADER_OVERLAP + 'px';
        mid.style.height = total0 - fh + HEADER_OVERLAP - sh0 + 'px';
        var a0 = window.Asc && Asc.editor;
        relayoutEditor(a0);
        return;
      }
      // Höhe der Zeilen: die der Engine (je nach Design 66 bzw. 84 px) um 10 px kürzen
      document.body.style.removeProperty('--toolbar-height-controls');
      var base = parseInt(getComputedStyle(document.body).getPropertyValue('--toolbar-height-controls'), 10) || 66;
      // nur so weit kürzen, wie die sichtbaren Knöpfe wirklich Platz brauchen (gemessen)
      var panel = document.querySelector('.toolbar .box-controls .panel.active');
      var box = document.querySelector('.toolbar .box-controls');
      var ctl = base;
      if (panel && box) {
        var bTop = box.getBoundingClientRect().top;
        var bottom = -1;
        panel.querySelectorAll('.btn-slot, .btn-toolbar, .input-group, .combobox').forEach(function (e) {
          var r = e.getBoundingClientRect();
          if (r.height > 0 && r.width > 0) bottom = Math.max(bottom, r.bottom);
        });
        // normal: Originalhöhe der Engine; Kompaktmodus: nur so hoch wie die Knöpfe
        if (design.compact && bottom > bTop + 20) ctl = Math.min(base, Math.ceil(bottom - bTop + 6));
      }
      document.body.style.setProperty('--toolbar-height-controls', ctl + 'px', 'important');
      var tabs = document.querySelector('.toolbar .box-tabs');
      var h = (tabs && tabs.offsetHeight ? tabs.offsetHeight : 32) + ctl;
      headerFullH = h;
      if (t.style.height === h + 'px' && mid.style.top === h - HEADER_OVERLAP + 'px') return;
      var sb = document.getElementById('statusbar');
      var sh = sb && sb.offsetHeight > 0 ? sb.offsetHeight : 0;
      var total = t.parentElement.getBoundingClientRect().height;
      t.style.height = h + 'px';
      mid.style.top = h - HEADER_OVERLAP + 'px';
      mid.style.height = total - h + HEADER_OVERLAP - sh + 'px';
      var a = window.Asc && Asc.editor;
      relayoutEditor(a);
    } catch (e) {}
  }

  /**
   * Editor nach geänderter Höhe neu einpassen – ohne „resize“ des Fensters (das setzt bei Tabellen
   * die Höhen des Layouts zurück).
   */
  function relayoutEditor(a) {
    try {
      if (a && a.WordControl && a.WordControl.OnResize) a.WordControl.OnResize(true);
      else if (a && typeof a.asc_Resize === 'function') a.asc_Resize();
    } catch (e) {}
  }

  // Oberfläche (hell/dunkel …) wie in der App gewählt – auch wenn der Editor dem System folgen will.
  function ensureTheme() {
    if (!design.theme) return;
    try {
      var themes = window.Common && Common.UI && Common.UI.Themes;
      if (!themes || typeof themes.currentThemeId !== 'function' || typeof themes.setTheme !== 'function') return;
      if (themes.currentThemeId() !== design.theme) themes.setTheme(design.theme);
    } catch (e) {}
  }

  function installVendorTweaks() {
    // Der Editor baut sein Dokument beim Start neu auf – das Stylesheet daher dauerhaft
    // sicherstellen und die wichtigsten Regeln zusätzlich direkt an den Elementen setzen.
    var sheet = null;
    try {
      sheet = new CSSStyleSheet();
      sheet.replaceSync(CSS);
    } catch (e) {
      sheet = null;
    }
    function hide(el) {
      if (el && el.style.display !== 'none') el.style.setProperty('display', 'none', 'important');
    }
    function ensureStyle() {
      try {
        if (sheet && document.adoptedStyleSheets && document.adoptedStyleSheets.indexOf(sheet) < 0) {
          document.adoptedStyleSheets = document.adoptedStyleSheets.concat([sheet]);
        }
      } catch (e) {}
      var root = document.head || document.documentElement;
      if (root && !document.getElementById('officedrax-style')) {
        var style = document.createElement('style');
        style.id = 'officedrax-style';
        style.textContent = CSS;
        root.appendChild(style);
      }
      var i;
      for (i = 0; i < HIDE_IDS.length; i++) hide(document.getElementById(HIDE_IDS[i]));
      for (i = 0; i < HIDE_VIEW_IDS.length; i++) hide(document.getElementById(HIDE_VIEW_IDS[i]));
      var arrows = document.querySelectorAll('.box-tabs .scroll, .tabs .scroll');
      for (i = 0; i < arrows.length; i++) hide(arrows[i]);
      var box = document.querySelector('.toolbar .box-controls');
      if (box && box.style.overflowX !== 'auto') {
        box.style.setProperty('overflow-x', 'auto', 'important');
        box.style.setProperty('overflow-y', 'hidden', 'important');
        box.style.setProperty('touch-action', 'pan-x');
      }
      // Gruppen, deren Knöpfe alle ausgeblendet sind, ganz entfernen (keine Lücke).
      var groups = document.querySelectorAll('.toolbar .box-controls .panel.static .group');
      for (i = 0; i < groups.length; i++) {
        var slots = groups[i].querySelectorAll('.btn-slot');
        var allHidden = slots.length > 0;
        for (var q = 0; q < slots.length && allHidden; q++) {
          if (HIDE_IDS.indexOf(slots[q].id) < 0) allHidden = false;
        }
        if (allHidden) hide(groups[i]);
      }
      var seps = document.querySelectorAll('.toolbar .box-controls .panel.static .separator');
      for (i = 0; i < seps.length; i++) hide(seps[i]);
      for (i = 0; i < HIDE_TABS.length; i++) {
        var tab = document.querySelector('a[data-tab="' + HIDE_TABS[i] + '"]');
        hide(tab && tab.closest('li'));
      }
      // Tastatur nur gezielt zeigen: nicht fürs Dokument (bis getippt wird) und nicht für die Schriftliste.
      var area = document.getElementById('area_id');
      if (area && !area.hasAttribute('inputmode')) area.setAttribute('inputmode', 'none');
      var fontName = document.querySelector('#slot-field-fontname input');
      if (fontName && fontName.getAttribute('inputmode') !== 'none') fontName.setAttribute('inputmode', 'none');
      var fontSize = document.querySelector('#slot-field-fontsize input');
      if (fontSize && fontSize.getAttribute('inputmode') !== 'decimal') fontSize.setAttribute('inputmode', 'decimal');
      ensureTheme();
      ensureAutoCorrect();
      applyHeaderHeight();
      if (kind === 'pdf') pdfEditButtonOnce();
      if (kind === 'word' || kind === 'pdf') ensureMobileView();
      if (design.compact && document.body && !document.body.classList.contains('officedrax-compact')) document.body.classList.add('officedrax-compact');
    }
    ensureStyle();
    document.addEventListener('DOMContentLoaded', ensureStyle);
    installFloatingMenus();
    installDialogFit();
    every(ensureStyle, 700);

    patchToolbarOverflow();
    installTouch();
    installTypingContext();
    if (kind === 'word' || kind === 'pdf') installPageInfo();
    installHistory();
    if (kind !== 'pdf') installReplace();
    window.__officedraxState = vendorState;
    if (kind === 'pdf') installPdfForms();
    installSpeech();
    if (kind === 'pdf') window.__officedraxInsertImage = insertPdfImage;
  }

