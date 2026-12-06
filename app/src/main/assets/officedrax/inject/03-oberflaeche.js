  // ==== inject/03-oberflaeche.js: Oberfläche der Engine: ausgeblendete Knöpfe/Reiter, CSS, Mobilansicht-Schalter.
  // ---------------------------------------------------------------- OnlyOffice-Oberfläche

  // Knöpfe, die es in der App-Leiste bzw. im Kontextmenü (lange drücken) gibt.
  // Rückgängig/Wiederholen sitzen in der Titelleiste der App.
  var HIDE_IDS = ['slot-btn-save', 'slot-btn-print', 'slot-btn-copy', 'slot-btn-paste', 'slot-btn-cut', 'slot-btn-copystyle',
    'slot-btn-hand-tool', 'slot-btn-select-tool', 'slot-btn-undo', 'slot-btn-redo'];
  // Schalter im Reiter „Ansicht“, die auf dem Handy nichts bringen oder die Oberfläche zerlegen würden.
  var HIDE_VIEW_IDS = [
    'slot-btn-interface-theme', 'slot-btn-dark-document', 'slot-chk-toolbar', 'slot-chk-rulers', 'slot-chk-statusbar',
    'slot-chk-leftmenu', 'slot-chk-rightmenu', 'slot-btn-macros', 'slot-btn-macro-start', 'slot-btn-macro-pause',
  ];
  // Reiter, die auf dem Handy nicht gebraucht werden.
  var HIDE_TABS = ['file', 'review', 'protect', 'plugins', 'forms', 'pivot'].concat(kind === 'pdf' ? [] : ['draw']);

  var CSS = [
    '#left-menu { display: none !important; }',
    '#slot-btn-save, #slot-btn-print, #slot-btn-copy, #slot-btn-paste, #slot-btn-cut, #slot-btn-copystyle,',
    '#slot-btn-select-all, #slot-btn-selectall, #slot-btn-hand-tool, #slot-btn-select-tool,',
    '#slot-btn-undo, #slot-btn-redo { display: none !important; }',
    // Hinweis „Strg+Klick folgt dem Link“: passt nicht zum Touch-Bedienkonzept (Antippen fragt
    // nach Öffnen/Bearbeiten) und bleibt ohne Maus stehen – er würde das nächste Antippen schlucken.
    '.tooltip.link-tooltip { display: none !important; }',
    // Suche im Dokument: Menü ⋮ der App statt Lupe in der Reiterleiste
    '#slot-btn-search { position: absolute !important; width: 1px !important; height: 1px !important; overflow: hidden !important; opacity: 0 !important; pointer-events: none !important; }',
    // Werkzeugleiste immer auf voller Breite und ohne abgerundete „Karte“ (moderne Themes wie
    // Nacht rücken sie sonst ein – dann ist sie links und rechts abgeschnitten).
    '#toolbar, #toolbar.layout-item { padding-left: 0 !important; padding-right: 0 !important; }',
    '.toolbar .box-controls, .toolbar .box-controls:before { border-radius: 0 !important; margin-left: 0 !important;',
    '  margin-right: 0 !important; }',
    // ---- Optik: kompakt, rund, ruhig --------------------------------------------------------
    // Reiter als Pillen statt Karteikarten
    '.toolbar .tabs li, .toolbar .tabs li.active, .toolbar.folded .tabs li { background: transparent !important; box-shadow: none !important; }',
    '.toolbar .tabs li > a { border-radius: 16px !important; }',
    '.toolbar .tabs li:before, .toolbar .tabs li:after, .toolbar .tabs li > a:before, .toolbar .tabs li > a:after { display: none !important; }',
    '.toolbar .tabs li.active > a, .toolbar .tabs li:hover { border-bottom: 0 !important; box-shadow: none !important; }',
    '.toolbar .tabs li.active > a { background: rgba(255,255,255,.24) !important; color: #fff !important; font-weight: 600 !important; }',
    // Werkzeugleiste: Unterkante rund (nicht bei Tabellen), ohne Schatten
    '#toolbar { z-index: 5 !important; background: transparent !important; }',
    '#viewport-vbox-layout > .layout-item.middle, .layout-item.middle { z-index: 1 !important; }',
    '.toolbar { background: transparent !important; }',
    '.toolbar .box-tabs, .toolbar .box-tabs .extra, .toolbar .tabs { background-color: ' + (design.header || 'var(--toolbar-header-document, #2B579A)') + ' !important; }',
    // Tabellen: eckig (keine runden Ecken)
    '.toolbar .box-controls { border-radius: ' + (kind === 'cell' ? '0' : '0 0 22px 22px') + ' !important; padding: 2px 0 !important; box-shadow: none !important; }',
    '.toolbar .box-controls:before { display: none !important; }',
    'html body.theme-type-light { --background-toolbar: #eef2fa !important; }',
    // eingeklappt: nur die Reiterleiste – sie bekommt die runde Unterkante
    // (über die ganze Breite: .box-tabs, nicht nur die Liste der Reiter)
    '.toolbar.folded:not(.expanded) .box-tabs { border-radius: ' + (kind === 'cell' ? '0' : '0 0 22px 22px') + ' !important; overflow: hidden !important;',
    '  box-shadow: none !important; }',
    '.toolbar .tabs { border-radius: 0 !important; }',
    // Reiter über die ganze Breite der Leiste verteilen (passen sie nicht, bleibt sie wischbar)
    '.toolbar .box-tabs .tabs { flex: 1 1 auto !important; min-width: 0 !important; }',
    '.toolbar .tabs > ul { display: flex !important; width: 100% !important; }',
    '.toolbar .tabs > ul > li { flex: 1 1 0 !important; min-width: max-content !important; text-align: center !important; justify-content: center !important; }',
    // Rechts neben den Reitern nichts Leeres stehen lassen: Dokumentname (versteckt) und Kopfknöpfe nehmen keinen Platz
    '.toolbar .box-tabs .extra.right { flex: 0 0 0 !important; width: 0 !important; min-width: 0 !important; overflow: visible !important; }',
    '.toolbar .box-tabs #box-doc-name { display: none !important; }',
    '.toolbar .tabs > ul > li > a { display: block !important; text-align: center !important; }',
    '.officedrax-compact .toolbar .box-controls { padding-top: 0 !important; }',
    // kein dunkler Streifen zwischen Werkzeugleiste und Dokument (Abstand der modernen Themes)
    '#viewport-vbox-layout > .layout-item.middle { padding-top: 0 !important; }',
    '.toolbar .box-controls .panel.static .separator { display: none !important; }',
    HIDE_VIEW_IDS.map(function (id) { return '#' + id; }).join(', ') + ' { display: none !important; }',
    // Werkzeugleiste mit dem Finger seitlich verschieben statt „Mehr“-Menü.
    '.toolbar .box-controls { overflow-x: auto !important; overflow-y: hidden !important; touch-action: pan-x;',
    '  scrollbar-width: none; -webkit-overflow-scrolling: touch; }',
    '.toolbar .box-controls::-webkit-scrollbar { display: none; }',
    '.toolbar .box-controls > .box-panels { overflow: visible !important; flex: 0 0 auto !important; }',
    '.toolbar .box-panels > .panel.active { width: max-content !important; flex-wrap: nowrap !important; }',
    '.toolbar .more-box, .toolbar .slot-btn-more, .toolbar .btn-slot.slot-btn-more { display: none !important; }',
    // Reiter wischbar, Pfeile weg.
    '.toolbar .box-tabs ul, .box-tabs > ul, .tabs > ul { overflow-x: auto !important; scrollbar-width: none; touch-action: pan-x; }',
    '.tabs > ul::-webkit-scrollbar { display: none; }',
    '.toolbar .box-tabs .scroll, .box-tabs .scroll { display: none !important; }',
    // Tabellen: von der unteren Leiste bleiben nur die Blattregister.
    '#status-zoom-box, #status-action, #status-number-of-sheet { display: none !important; }',
    // Gesten auf dem Dokument übernimmt OfficeDrax vollständig (inkl. Zoom).
    '#editor_sdk, #id_main_view, #ws-canvas-outer { touch-action: none !important; }',
    // Kopfzeile in der Farbe des gewählten Designs.
    design.header
      ? 'html body, html body[class*="theme-"] { --toolbar-header-document: ' + design.header +
        ' !important; --toolbar-header-spreadsheet: ' + design.header +
        ' !important; --toolbar-header-presentation: ' + design.header + ' !important; }'
      : '',
  ].join('\n');

  /** PDF: „PDF bearbeiten“ steht im festen linken Bereich jedes Reiters – nur auf der Startseite zeigen. */
  function pdfEditButtonOnce() {
    var btn = document.getElementById('slot-btn-tb-edit-mode');
    if (!btn) return;
    var active = document.querySelector('.toolbar .tabs li.active a[data-tab]');
    var tab = active ? active.getAttribute('data-tab') : 'home';
    var show = tab === 'home';
    var shown = btn.style.display !== 'none';
    if (show && !shown) btn.style.removeProperty('display');
    else if (!show && shown) btn.style.setProperty('display', 'none', 'important');
  }

  /**
   * Mobilansicht. Word: Lesemodus der Engine – der Text wird an die Bildschirmbreite umbrochen; das
   * Dokument selbst (Seitengröße, Ränder, Layout) bleibt unverändert. PDF: eigene Textansicht – der
   * Text der Seiten wird ausgelesen und als Absätze umbrochen (ohne Bilder und Layout).
   * Die Wahl (Knopf im Reiter Ansicht) wird je Dateiart gemerkt.
   */
  var MOBILE_KEY = 'officedrax-mobile-' + kind;
  var mobileWanted = (function () {
    try {
      var v = localStorage.getItem(MOBILE_KEY);
      if (v != null) return v === '1';
    } catch (e) {}
    return kind === 'word' && design.mobile; // frühere Einstellung der App
  })();
  function readerOn() {
    if (kind === 'pdf') return !!pdfReader;
    try {
      return !!(Asc.editor.WordControl && Asc.editor.WordControl.ReaderModeCurrent);
    } catch (e) {
      return false;
    }
  }
  function ensureMobileView() {
    try {
      var a = window.Asc && Asc.editor;
      if (!a || !a.isDocumentLoadComplete) return;
      if (kind === 'pdf') {
        if (mobileWanted && !pdfReader) openPdfReader();
        else if (!mobileWanted && pdfReader) closePdfReader();
        return;
      }
      if (typeof a.ChangeReaderMode !== 'function') return;
      if (mobileWanted !== readerOn()) {
        a.ChangeReaderMode();
        notifyMobileView();
      }
    } catch (e) {}
  }
  function notifyMobileView() {
    try {
      var n = window.top.OfficeDraxNative;
      if (n) n.onEvent('mobileview', JSON.stringify({ on: readerOn() }));
    } catch (e) {}
  }

