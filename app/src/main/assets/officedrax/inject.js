/*
 * OfficeDrax – wird von der App in jede Seite/jeden Frame unter
 * https://appassets.androidplatform.net vor allen anderen Skripten geladen.
 *
 * Frames:  host.html (App-Brücke)
 *            └─ /editor?embed=1          (ranuts-Editorseite, lädt DocsAPI)
 *                 └─ iframe "frameEditor" (eigentliche OnlyOffice-Oberfläche)
 */
(function () {
  'use strict';
  if (window.__officedraxInjected) return;
  window.__officedraxInjected = true;

  var isVendorFrame = window.name === 'frameEditor';
  var isEditorPage = !isVendorFrame && window.top !== window && /^\/editor/.test(location.pathname);
  // Art des Editors im OnlyOffice-Frame: word | cell | slide | pdf
  var kind = /spreadsheeteditor/.test(location.pathname)
    ? 'cell'
    : /presentationeditor/.test(location.pathname)
      ? 'slide'
      : /pdfeditor/.test(location.pathname)
        ? 'pdf'
        : 'word';

  // ---- Energiesparen ---------------------------------------------------------------------
  // Die Anpassungen an der Oberfläche laufen als wiederkehrende Prüfungen. Damit sie den Akku nicht
  // belasten, laufen sie nur im eingestellten Takt, solange das Dokument lädt oder bedient wird
  // (Berühren, Tippen, Drehen …). Nach IDLE_AFTER ms Ruhe höchstens alle IDLE_PERIOD ms; ist die App
  // im Hintergrund (Seite verborgen), ruhen sie praktisch ganz. Bei der ersten Berührung danach
  // laufen alle sofort wieder an.
  var IDLE_AFTER = 8000;
  var IDLE_PERIOD = 2000;
  var lastActivity = Date.now();
  var tickers = [];
  function loadedDoc() {
    var a = window.Asc && Asc.editor;
    return !!(a && a.isDocumentLoadComplete);
  }
  function isIdle() {
    if (isVendorFrame && !loadedDoc()) {
      lastActivity = Date.now();
      return false;
    }
    return Date.now() - lastActivity > IDLE_AFTER;
  }
  function markActive() {
    var wasIdle = Date.now() - lastActivity > IDLE_AFTER;
    lastActivity = Date.now();
    if (wasIdle) {
      for (var i = 0; i < tickers.length; i++) tickers[i].wake();
    }
  }
  /** Wie setInterval, aber mit Ruhetakt (siehe oben). */
  function every(fn, ms) {
    var t = { timer: 0 };
    function run() {
      t.timer = 0;
      if (!document.hidden) {
        try { fn(); } catch (e) {}
      }
      t.timer = setTimeout(run, document.hidden ? IDLE_PERIOD * 4 : isIdle() ? Math.max(ms, IDLE_PERIOD) : ms);
    }
    t.wake = function () {
      if (!t.timer) return;
      clearTimeout(t.timer);
      t.timer = setTimeout(run, 0);
    };
    tickers.push(t);
    t.timer = setTimeout(run, ms);
    return t;
  }
  ['touchstart', 'touchmove', 'pointerdown', 'keydown', 'input', 'compositionupdate', 'wheel', 'resize', 'focus']
    .forEach(function (ev) { window.addEventListener(ev, markActive, { capture: true, passive: true }); });
  document.addEventListener('visibilitychange', function () { if (!document.hidden) markActive(); });
  // Befehle der App (Rückgängig, Suchen, Speichern …) zählen ebenfalls als Bedienung
  window.__officedraxWake = markActive;

  // Design aus der App (host.html?hc=#RRGGBB&ui=theme-…): Kopfzeilenfarbe und Editor-Oberfläche.
  var design = (function () {
    var out = { header: null, theme: null, mobile: false, autoHide: false, compact: false };
    try {
      var q = new URLSearchParams(window.top.location.search);
      var hc = q.get('hc');
      var ui = q.get('ui');
      if (hc && /^#[0-9a-fA-F]{6}$/.test(hc)) out.header = hc;
      if (ui && /^theme-[a-z-]+$/.test(ui)) out.theme = ui;
      out.mobile = q.get('mv') === '1';
      out.autoHide = q.get('ah') === '1';
      out.compact = q.get('cp') === '1';
      if (q.get('dbg') === '1') window.__officedraxKbdDebug = true;
    } catch (e) {}
    return out;
  })();

  // ---------------------------------------------------------------- überall

  // Kein Service Worker: Die Engine liegt bereits vollständig in der App.
  // Die Schnittstelle wird ganz entfernt – sonst wartet der Editor bei jedem
  // Öffnen 15 Sekunden darauf, dass ein Service Worker die Seite übernimmt.
  try {
    delete Navigator.prototype.serviceWorker;
    if ('serviceWorker' in navigator) {
      Object.defineProperty(Navigator.prototype, 'serviceWorker', {
        configurable: true,
        get: function () {
          return undefined;
        },
      });
    }
  } catch (e) {}

  // Downloads des Editors (Datei › Herunterladen als …) an die App geben.
  window.showSaveFilePicker = function (options) {
    var name = (options && options.suggestedName) || 'Dokument';
    return Promise.resolve({
      kind: 'file',
      name: name,
      createWritable: function () {
        var parts = [];
        return Promise.resolve({
          write: function (data) {
            if (data && typeof data === 'object' && data.type === 'write' && 'data' in data) data = data.data;
            parts.push(data);
            return Promise.resolve();
          },
          close: function () {
            var host = window.top && window.top.OfficeDrax;
            if (!host) return Promise.reject(new Error('OfficeDrax nicht bereit'));
            return host.deliverDownload(new Blob(parts), name);
          },
          abort: function () {
            parts = [];
            return Promise.resolve();
          },
        });
      },
    });
  };


  // ---------------------------------------------------------------- Editor-Konfiguration

  /**
   * Fängt "new DocsAPI.DocEditor(id, config)" ab und reduziert die Oberfläche
   * über die offiziellen OnlyOffice-Optionen (customization.layout …).
   */
  function installConfigHook() {
    var current;
    try {
      Object.defineProperty(window, 'DocsAPI', {
        configurable: true,
        get: function () {
          return current;
        },
        set: function (value) {
          current = value;
          hookDocEditor(value);
        },
      });
    } catch (e) {}
  }

  function hookDocEditor(api) {
    if (!api || typeof api !== 'object' || api.__officedraxHooked) return;
    api.__officedraxHooked = true;
    var original;
    Object.defineProperty(api, 'DocEditor', {
      configurable: true,
      get: function () {
        return original;
      },
      set: function (fn) {
        if (typeof fn !== 'function') {
          original = fn;
          return;
        }
        original = new Proxy(fn, {
          construct: function (target, args, newTarget) {
            args[1] = patchConfig(args[1]);
            return Reflect.construct(target, args, newTarget);
          },
          apply: function (target, self, args) {
            args[1] = patchConfig(args[1]);
            return Reflect.apply(target, self, args);
          },
        });
      },
    });
  }

  function assign(target, source) {
    target = target && typeof target === 'object' ? target : {};
    for (var k in source) target[k] = source[k];
    return target;
  }

  function patchConfig(config) {
    try {
      if (!config || !config.editorConfig) return config;
      var type = config.documentType;
      var c = (config.editorConfig.customization = config.editorConfig.customization || {});
      var layout = (c.layout = c.layout && typeof c.layout === 'object' ? c.layout : {});
      layout.leftMenu = false; // Suche sitzt oben im Kopf
      layout.rightMenu = false;
      c.features = assign(c.features, { featuresTips: false });
      c.compactHeader = true;
      c.compactToolbar = false; // true würde die Leiste ganz einklappen
      c.toolbarHideFileName = true;
      c.hideRulers = true;
      c.hideNotes = true;
      if (design.theme) c.uiTheme = design.theme;
      layout.header = { users: false, save: false, editMode: false, user: false };
      // Untere Leiste: nur in Tabellen bleibt sie (Blattregister), siehe CSS unten.
      layout.statusBar = type === 'cell' ? { textLang: false, docLang: false, actionStatus: false } : false;
      layout.toolbar = {
        file: false,
        home: { mailmerge: false },
        collaboration: false,
        protect: false,
        plugins: false,
        draw: type === 'pdf', // PDF: Stift & Textmarker
        references: true,
        save: false,
        view: type === 'word' ? { navigation: false } : true,
      };
    } catch (e) {
      console.warn('[OfficeDrax] Konfiguration nicht angepasst', e);
    }
    return config;
  }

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
        var lines = [];
        try {
          f.selectWholePage(i);
          var html = f.copy();
          var doc = new DOMParser().parseFromString('<div>' + (html || '') + '</div>', 'text/html');
          doc.querySelectorAll('p').forEach(function (p) {
            lines.push(p.textContent || '');
          });
        } catch (e) {}
        var h = document.createElement('div');
        h.textContent = 'Seite ' + (i + 1);
        h.style.cssText = 'margin:22px 0 8px;font:600 12px -apple-system,Roboto,sans-serif;letter-spacing:.06em;text-transform:uppercase;color:#8a93a6;';
        body.appendChild(h);
        reflow(lines).forEach(function (t) {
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
    every(ensureStyle, 700);

    patchToolbarOverflow();
    installTouch();
    installTypingContext();
    if (kind === 'word' || kind === 'pdf') installPageInfo();
    installHistory();
    if (kind !== 'pdf') installReplace();
    window.__officedraxState = vendorState;
    if (kind === 'pdf') window.__officedraxInsertImage = insertPdfImage;
  }

  /** Rückgängig/Wiederholen aus der Titelleiste der App; deren Zustand wird an die App gemeldet. */
  function installHistory() {
    window.__officedraxHistory = function (dir) {
      var a = window.Asc && Asc.editor;
      if (!a) return;
      try {
        if (dir === 'redo') {
          if (typeof a.asc_Redo === 'function') a.asc_Redo();
          else a.Redo();
        } else if (typeof a.asc_Undo === 'function') a.asc_Undo();
        else a.Undo();
      } catch (e) {}
      setTimeout(report, 60);
    };
    var last = '';
    function report() {
      var a = window.Asc && Asc.editor;
      if (!a || !a.isDocumentLoadComplete) return;
      var u = false;
      var r = false;
      try {
        u = !!a.asc_getCanUndo();
        r = !!a.asc_getCanRedo();
      } catch (e) {}
      var key = u + ',' + r;
      if (key === last) return;
      last = key;
      historyState.undo = u;
      historyState.redo = r;
      try {
        var n = window.top.OfficeDraxNative;
        if (n) n.onEvent('history', JSON.stringify({ undo: u, redo: r }));
      } catch (e) {}
    }
    every(report, 350);
  }
  var historyState = { undo: false, redo: false };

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

  /**
   * PDF: Bild (Unterschrift) als Objekt auf der aktuellen Seite einfügen – mittig im sichtbaren
   * Ausschnitt, gut 1/3 der Seitenbreite. Es ist danach ausgewählt und lässt sich mit dem Finger
   * verschieben und an den Ecken skalieren. Beim Speichern wird es Teil der PDF-Seite.
   */
  function insertPdfImage(src, done) {
    done = done || function () {};
    try {
      var a = window.Asc && Asc.editor;
      var doc = a && a.getPDFDoc && a.getPDFDoc();
      if (!doc || !a.ImageLoader) return done(false, 'Dokument ist noch nicht bereit.');
      if (a.asc_StopInkDrawer) a.asc_StopInkDrawer();
      a.ImageLoader.LoadImagesWithCallback(
        [src],
        function () {
          try {
            var img = a.ImageLoader.LoadImage(src, 1);
            if (!img || !img.Image || !img.Image.width) return done(false, 'Bild konnte nicht gelesen werden.');
            var viewer = doc.Viewer;
            var page = viewer.currentPage || 0;
            var pageW = doc.GetPageWidthMM(page);
            var pageH = doc.GetPageHeightMM(page);
            var ratio = img.Image.height / img.Image.width;
            var w = pageW * 0.35;
            var h = w * ratio;
            if (h > pageH * 0.2) {
              h = pageH * 0.2;
              w = h / ratio;
            }
            var vr = viewer.getViewingRect(page) || { x: 0, y: 0, r: 1, b: 1 };
            var cx = ((vr.x + vr.r) / 2) * pageW;
            var cy = ((vr.y + vr.b) / 2) * pageH;
            var rot = viewer.getPageRotate ? viewer.getPageRotate(page) : 0;
            doc.DoAction(function () {
              doc.BlurActiveObject();
              var obj = new AscPDF.CPdfImage();
              AscFormat.fillImage(obj, img.src, 0, 0, w, h);
              var x = obj.getXfrm();
              x.setOffX(Math.max(0, Math.min(pageW - w, cx - w / 2)));
              x.setOffY(Math.max(0, Math.min(pageH - h, cy - h / 2)));
              if (rot) x.setRot((-rot * Math.PI) / 180);
              doc.AddDrawing(obj, page);
              doc.SetMouseDownObject(obj);
              obj.select(doc.GetController(), page);
            }, AscDFH.historydescription_Presentation_AddFlowImage);
            done(true);
          } catch (e) {
            done(false, String(e && e.message ? e.message : e));
          }
        },
        [],
      );
    } catch (e) {
      done(false, String(e && e.message ? e.message : e));
    }
  }

  // ---------------------------------------------------------------- Tastatur-Kontext

  /**
   * Word: Das unsichtbare Eingabefeld des Editors wird nach jedem Wort geleert. Tastaturen wie
   * SwiftKey sehen dann vor dem Cursor nichts, halten jedes Wort für einen Satzanfang und
   * schreiben es groß. Stattdessen steht im Feld jetzt der echte Text vor dem Cursor (bis zu
   * 40 Zeichen des Absatzes). Was die Tastatur in diesem Feld löscht oder ersetzt (Rücktaste,
   * Wortkorrektur, erneutes Bearbeiten eines Wortes), wird hier in Rücktasten und Texteingaben
   * für das Dokument übersetzt – dadurch bleiben Feld und Dokument immer gleich.
   */
  var CONTEXT_CHARS = 40;
  function installTypingContext() {
    if (kind !== 'word') return;
    var timer = setInterval(function () {
      var ctx = window.AscCommon && AscCommon.g_inputContext;
      var api = window.Asc && Asc.editor;
      if (!ctx || !api || !api.isDocumentLoadComplete) return;
      clearInterval(timer);
      if (ctx.__officedraxContext || typeof ctx.clear !== 'function' || typeof api.asc_correctEnterText !== 'function') return;
      ctx.__officedraxContext = true;
      var origClear = ctx.clear;
      var origInput = ctx.onInput;
      var busy = false;
      ctx.onInput = function (e) {
        var type = String((e && e.type) || '').toLowerCase();
        if (!busy && !this.IsComposition && (type === 'input' || type === 'compositionstart')) {
          var old = Array.from(this.Text || '');
          var now = Array.from(this.getAreaValue() || '');
          if (type === 'compositionstart') {
            // Tastatur bearbeitet ein vorhandenes Wort erneut (z. B. nach der Rücktaste):
            // das Wort aus dem Dokument nehmen, die Komposition fügt es neu ein.
            var word = Array.from((e && e.data) || '');
            var tail = old.slice(old.length - word.length).join('');
            if (word.length && word.length <= old.length && tail === word.join('')) {
              busy = true;
              try {
                this.removeText(word.length);
                this.Text = old.slice(0, old.length - word.length).join('');
              } finally {
                busy = false;
              }
            }
          } else {
            var same = 0;
            while (same < old.length && same < now.length && old[same] === now[same]) same++;
            var removed = old.length - same;
            if (removed > 0) {
              // Gelöscht oder ersetzt: als Rücktasten + Eingabe ins Dokument übertragen.
              var added = now.slice(same);
              busy = true;
              try {
                this.removeText(removed);
                if (added.length) {
                  this.addTextCodes(added.map(function (c) { return c.codePointAt(0); }));
                }
                this.Text = now.join('');
                if (this.getAreaValue() !== this.Text) this.setAreaValue(this.Text);
              } finally {
                busy = false;
              }
              var last = added.length ? added[added.length - 1] : '';
              if (last === ' ' || last === '.' || last === ',' || now.length > 2 * CONTEXT_CHARS) this.clear();
              return;
            }
          }
        }
        return origInput.apply(this, arguments);
      };
      ctx.clear = function () {
        var r = origClear.apply(this, arguments);
        if (!busy) {
          busy = true;
          try {
            seedTypingContext(this);
          } finally {
            busy = false;
          }
        }
        return r;
      };
      window.__officedraxSeedContext = function () {
        if (busy) return;
        busy = true;
        try {
          seedTypingContext(ctx);
        } finally {
          busy = false;
        }
      };
      seedTypingContext(ctx);
    }, 300);
  }

  function textBeforeCursor() {
    var api = Asc.editor;
    var d = api.WordControl && api.WordControl.m_oLogicDocument;
    if (!d || (d.IsSelectionUse && d.IsSelectionUse())) return null;
    var para = d.GetCurrentParagraph && d.GetCurrentParagraph();
    if (!para || !para.getCurrentPos || !para.Get_LeftPos || !para.SetSelectionContentPos) return null;
    var SearchPos = (window.AscWord && AscWord.CParagraphSearchPos) || window.CParagraphSearchPos;
    if (!SearchPos) return null;
    var cur = para.getCurrentPos();
    var sp = new SearchPos();
    var pos = cur;
    var n = 0;
    while (n < CONTEXT_CHARS) {
      sp.Reset();
      para.Get_LeftPos(sp, pos);
      if (!sp.IsFound()) break;
      pos = sp.GetPos().Copy();
      n++;
    }
    if (!n) return '';
    var state = d.SaveDocumentState();
    var text = null;
    try {
      d.StartSelectionFromCurPos();
      para.SetSelectionContentPos(cur, pos, false);
      text = para.GetSelectedText(true);
    } finally {
      // Auswahl vollständig zurücknehmen – sonst löscht die nächste Rücktaste den ganzen Bereich.
      if (para.RemoveSelection) para.RemoveSelection();
      d.LoadDocumentState(state);
      if (para.Selection && para.Selection.Use && !(d.IsSelectionUse && d.IsSelectionUse())) para.Selection.Use = false;
    }
    if (typeof text !== 'string') return null;
    // Nur der Absatz selbst (keine Umbrüche) – genau das, was die Korrektur nachprüfen kann.
    var cut = Math.max(text.lastIndexOf('\n'), text.lastIndexOf('\r'));
    return cut >= 0 ? text.slice(cut + 1) : text;
  }

  function seedTypingContext(ctx) {
    try {
      if (ctx.IsComposition) return;
      var text = textBeforeCursor();
      if (text == null) text = '';
      var area = ctx.HtmlArea;
      ctx.Text = text;
      ctx.TextBeforeComposition = '';
      if (ctx.getAreaValue() !== text) ctx.setAreaValue(text);
      if (area && area.setSelectionRange && document.activeElement === area) {
        area.setSelectionRange(area.value.length, area.value.length);
      }
    } catch (e) {}
  }

  /** Sichtbare Menüs (Aufklappmenüs, Kontextmenü). */
  function openMenus() {
    var all = document.querySelectorAll('.dropdown-menu');
    var out = [];
    for (var i = 0; i < all.length; i++) {
      var m = all[i];
      if (m.offsetHeight === 0) continue;
      // Untermenüs zählen zum Hauptmenü
      if (m.parentElement && m.parentElement.closest && m.parentElement.closest('.dropdown-menu')) continue;
      out.push(m);
    }
    return out;
  }

  /** Offene Menüs schließen – so, als hätte man daneben geklickt. */
  function closeOpenMenus() {
    try {
      document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, button: 0 }));
      document.body.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, button: 0 }));
      document.body.dispatchEvent(new MouseEvent('click', { bubbles: true, button: 0 }));
    } catch (err) {}
  }

  /**
   * Aufklappmenüs der Werkzeugleiste (Schriftart, Schriftgröße, Farben, Listen …): Die Leiste ist
   * seitlich wischbar und schneidet deshalb alles ab, was nach unten über sie hinausragt. Geöffnete
   * Menüs werden darum „schwebend“ (position: fixed) direkt unter ihren Knopf gelegt – über dem
   * Dokument, nie breiter oder höher als der Bildschirm. Beim Schließen wird das zurückgesetzt.
   */
  function installFloatingMenus() {
    var floated = [];
    var PROPS = ['position', 'top', 'left', 'right', 'bottom', 'max-height', 'max-width', 'overflow-y', 'z-index'];
    function restore(m) {
      for (var i = 0; i < PROPS.length; i++) m.style.removeProperty(PROPS[i]);
      m.__officedraxFloat = false;
    }
    function check() {
      // geschlossene zurücksetzen
      for (var i = floated.length - 1; i >= 0; i--) {
        if (floated[i].offsetHeight === 0 || !floated[i].isConnected) {
          restore(floated[i]);
          floated.splice(i, 1);
        }
      }
      var box = document.querySelector('.toolbar .box-controls');
      if (!box) return;
      var menus = box.querySelectorAll('.dropdown-menu');
      for (var j = 0; j < menus.length; j++) {
        var m = menus[j];
        if (m.offsetHeight === 0 || m.__officedraxFloat) continue;
        var anchor = m.parentElement;
        // Untermenüs bleiben am Hauptmenü
        if (!anchor || (anchor.closest && anchor.closest('.dropdown-menu'))) continue;
        var r = anchor.getBoundingClientRect();
        var vw = document.documentElement.clientWidth || window.innerWidth;
        var vh = window.innerHeight;
        var w = Math.min(m.offsetWidth, vw - 8);
        var top = Math.round(r.bottom + 2);
        var left = Math.round(Math.max(4, Math.min(r.left, vw - w - 4)));
        m.style.setProperty('position', 'fixed', 'important');
        m.style.setProperty('top', top + 'px', 'important');
        m.style.setProperty('left', left + 'px', 'important');
        m.style.setProperty('right', 'auto', 'important');
        m.style.setProperty('bottom', 'auto', 'important');
        m.style.setProperty('max-width', (vw - 8) + 'px', 'important');
        m.style.setProperty('z-index', '10001', 'important');
        var room = vh - top - 8;
        if (m.offsetHeight > room && room > 80) {
          m.style.setProperty('max-height', room + 'px', 'important');
          m.style.setProperty('overflow-y', 'auto', 'important');
        }
        m.__officedraxFloat = true;
        floated.push(m);
      }
    }
    function soon() {
      check();
      requestAnimationFrame(check);
      setTimeout(check, 60);
      setTimeout(check, 200);
      setTimeout(check, 500);
    }
    // Tippen außerhalb (z. B. ins Dokument) schließt ein offenes Menü – die Touch-Steuerung des
    // Dokuments erzeugt keine Klicks, auf die die Engine sonst reagieren würde.
    // Gilt für alle offenen Menüs, auch das Kontextmenü nach langem Drücken.
    window.addEventListener('touchstart', function (e) {
      var open = openMenus();
      if (!open.length) return;
      var t = e.target;
      for (var i = 0; i < open.length; i++) {
        var holder = open[i].parentElement;
        if (open[i].contains(t)) return;
        // Knopf, zu dem das Menü gehört: schließt/öffnet die Engine selbst
        if (holder && !/menu-container/.test(holder.id || '') && holder !== document.body && holder.contains(t)) return;
      }
      closeOpenMenus();
      soon();
    }, { capture: true, passive: true });
    document.addEventListener('click', soon, true);
    document.addEventListener('touchend', soon, true);
    document.addEventListener('keyup', soon, true);
    window.addEventListener('resize', function () {
      // Tastatur auf/zu, Drehen: neu ausrichten
      for (var i = 0; i < floated.length; i++) restore(floated[i]);
      floated = [];
      soon();
    });
    // Wischen der Werkzeugleiste: ein offenes Menü schließt die Engine ohnehin beim Antippen daneben
    every(check, 700);
  }

  /** Schaltet die „Mehr“-Logik von OnlyOffice ab, sobald die Oberfläche geladen ist. */
  function patchToolbarOverflow() {
    var tries = 0;
    var timer = setInterval(function () {
      tries++;
      try {
        var Mixtbar = window.Common && Common.UI && Common.UI.Mixtbar;
        if (Mixtbar && Mixtbar.prototype && !Mixtbar.prototype.__officedrax) {
          Mixtbar.prototype.__officedrax = true;
          Mixtbar.prototype.processPanelVisible = function () {
            try {
              var root = document.querySelector('.toolbar');
              if (root) {
                var items = root.querySelectorAll('.compactwidth');
                for (var i = 0; i < items.length; i++) items[i].classList.remove('compactwidth');
              }
            } catch (e) {}
          };
          clearInterval(timer);
        }
      } catch (e) {}
      if (tries > 600) clearInterval(timer);
    }, 50);
  }

  /**
   * Word/PowerPoint reservieren rechts und unten eine feste Breite für ihre Bildlaufleisten
   * (gesetzt im Konstruktor, bevor die Oberfläche aufgebaut wird). Gescrollt wird hier mit dem
   * Finger – die Breite wird daher schon beim Setzen auf 0 umgelenkt, sodass der Editor sein
   * Layout von Anfang an ohne Leisten berechnet.
   */
  function removeScrollbars() {
    ['ScrollsWidthPx', 'ScrollWidthPx', 'ScrollWidthMm'].forEach(function (name) {
      try {
        Object.defineProperty(Object.prototype, name, {
          configurable: true,
          get: function () {
            return undefined;
          },
          set: function () {
            Object.defineProperty(this, name, { value: 0, writable: true, configurable: true, enumerable: true });
          },
        });
      } catch (e) {}
    });
  }

  // ---------------------------------------------------------------- Tastatur

  /** Die Bildschirmtastatur nur zeigen, wenn ins Dokument getippt wurde. */
  function setKeyboard(enabled) {
    var area = document.getElementById('area_id');
    if (!area) return;
    var mode = enabled ? 'text' : 'none';
    if (area.getAttribute('inputmode') !== mode) area.setAttribute('inputmode', mode);
  }

  /**
   * Eingeklappte Werkzeugleiste („temporärer Reiter“): ist ein Reiter aufgeklappt, klappt eine
   * Berührung außerhalb ihn wieder zu – wie in Desktop-Programmen. Die feste Leiste bleibt.
   */
  function collapseTempToolbar() {
    try {
      var app = window.DE || window.PE || window.SSE || window.PDFE;
      var t = app && app.getController('Toolbar').toolbar;
      if (t && t.isFolded && typeof t.isExpanded === 'function' && t.isExpanded()) t.collapse();
    } catch (e) {}
  }

  /** Ist die Bildschirmtastatur gerade offen? (Die App verkleinert die Ansicht um die Tastatur.) */
  function keyboardOpen() {
    try {
      var top = window.top;
      return top.innerHeight < top.screen.height * 0.62;
    } catch (e) {
      return false;
    }
  }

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
        var l = m.left + pg.X - dr.scrollX + x.offX * k;
        var t = m.top + pg.Y - dr.scrollY + x.offY * k;
        var w = x.extX * k;
        var h = x.extY * k;
        var points = [
          [l, t], [l + w, t], [l, t + h], [l + w, t + h],
          [l + w / 2, t], [l + w / 2, t + h], [l, t + h / 2], [l + w, t + h / 2],
        ];
        var best = null;
        // Fingerradius in CSS-Pixeln; innerhalb des Objekts kleiner, damit Verschieben möglich bleibt.
        var inside = p.clientX > l && p.clientX < l + w && p.clientY > t && p.clientY < t + h;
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
          widest = Math.max(widest, (pg.W * 96) / (pg.Dpi || 72));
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
          var colInk = new Uint16Array(cw);
          for (var y = 0; y < ch; y++) {
            for (var x = 0; x < cw; x++) {
              var o = (y * cw + x) * 4;
              if (data[o] < 230 || data[o + 1] < 230 || data[o + 2] < 230) colInk[x]++;
            }
          }
          // einzelne Staubpunkte (Scans) ignorieren
          var need = Math.max(1, Math.round(ch * 0.004));
          var l = -1;
          var r = -1;
          for (x = 0; x < cw; x++) if (colInk[x] >= need) { l = x; break; }
          for (x = cw - 1; x >= 0; x--) if (colInk[x] >= need) { r = x; break; }
          if (l < 0 || r <= l) continue;
          minL = Math.min(minL, l / cw);
          maxR = Math.max(maxR, (r + 1) / cw);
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
          var pg = dr && dr.drawingPages && dr.drawingPages[dr.startVisiblePage || 0];
          if (!m || !pg || !apis.h) return;
          // linke Kante des Inhalts an den linken Bildrand
          var off = pg.X - (dr.scrollX || 0) + m.l * pg.W;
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
      canvas.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;will-change:transform;';
      box.appendChild(canvas);
      document.body.appendChild(box);
      snapshot = { box: box, canvas: canvas, timer: 0 };
      // Sicherheitsnetz: nie länger als 3 s stehen lassen.
      snapshot.timer = setTimeout(removeSnapshot, 3000);
      return snapshot;
    }

    function beginPinch(a, b) {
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
            var top = pg.Y - dr.scrollY;
            if (p.fy <= top + pg.H + dr.betweenPages / 2 || k === pages.length - 1) {
              return { page: k, rx: (p.fx - (pg.X - dr.scrollX)) / pg.W, ry: (p.fy - top) / pg.H, w: pg.W };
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
            var apis = scrollApis();
            var wantY = pg.Y + anchor.ry * pg.H - p.fy;
            if (apis.v) apis.v.scrollByY(wantY - dr.scrollY);
            if (apis.h && !fitMode) apis.h.scrollByX(pg.X + anchor.rx * pg.W - p.fx - dr.scrollX);
          };
          // Der Betrachter rechnet die Seitenmaße evtl. erst im nächsten Bild neu.
          if (dr.drawingPages[anchor.page] && Math.abs(dr.drawingPages[anchor.page].W - anchor.w * ratio) > 2) {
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
        if (tool || onSelectedObject(shifted(p, snap), e.target)) {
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
        // PDF: Text gibt es nur in Kommentaren/Textfeldern – Tastatur erst beim Doppeltippen.
        var wantKeyboard = (kind !== 'cell' && kind !== 'pdf') || isDouble;
        setKeyboard(wantKeyboard);
        fire('pointerdown', s.start, s.target, 0);
        fire('pointerup', s.start, s.target, 0);
        // Doppeltippen markiert das Wort. Die Engine erkennt den Doppelklick selbst nur, wenn beide
        // Klicks dicht beieinander liegen (öffnet sich dazwischen die Tastatur, klappt das nicht
        // immer) – dann das Wort am Cursor direkt markieren.
        if (isDouble && (kind === 'word' || kind === 'slide')) setTimeout(selectWordAtCursor, 40);
        // Der Editor scrollt beim Tippen evtl. seitlich zum Cursor – bei voller Breite zurück.
        setTimeout(keepAligned, 30);
        setTimeout(function () {
          if (window.__officedraxSeedContext) window.__officedraxSeedContext();
        }, 80);
        // Tastatur über die App öffnen (Android zeigt sie hier nicht von selbst)
        if (wantKeyboard && !keyboardOpen()) {
          setTimeout(function () {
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

  /** Zustand für den automatischen Test (Scrollposition, Leisten). */
  function vendorState() {
    var s = { y: null, zoom: null, kind: kind };
    try {
      var t = window.__officedraxTouch;
      var apis = t ? t.scrollApis() : {};
      if (apis.v) s.y = apis.v.scrollVCurrentY;
      s.zoom = t ? t.getZoom() : null;
    } catch (e) {}
    var visible = function (sel) {
      var el = document.querySelector(sel);
      return !!(el && el.offsetWidth > 0 && el.offsetHeight > 0);
    };
    s.snapshot = !!(window.__officedraxTouch && window.__officedraxTouch.snapshotActive());
    s.history = historyState.undo + ',' + historyState.redo;
    s.undoInToolbar = visible('#slot-btn-undo');
    try {
      var pn = document.querySelector('.toolbar .box-panels .panel.active');
      var bc = document.querySelector('.toolbar .box-controls');
      var tbr = document.getElementById('toolbar');
      s.headerClipped = !!(pn && bc && tbr && !document.querySelector('.toolbar.folded') &&
        pn.getBoundingClientRect().bottom > tbr.getBoundingClientRect().bottom + 1);
    } catch (e) {}
    var rb = document.querySelector('#slot-btn-replace button');
    s.replaceButton = !!(rb && rb.__officedraxReplace);
    try {
      s.toolbarPad = getComputedStyle(document.getElementById('toolbar')).paddingLeft;
    } catch (e) {}
    if (kind === 'word' || kind === 'pdf') {
      var tt = window.__officedraxTouch;
      s.textFit = !!(tt && tt.textFit && tt.textFit());
      s.textFitZoom = tt && tt.textFitZoom ? tt.textFitZoom() : null;
      s.textFitButton = !!document.getElementById('slot-btn-officedrax-textfit');
      s.pageInfo = pageInfo.shown ? pageInfo.current + '/' + pageInfo.count : null;
    }
    if (kind === 'word' || kind === 'pdf') {
      s.mobileView = readerOn();
      s.mobileButton = !!document.getElementById('slot-btn-officedrax-mobile');
    }
    if (kind === 'pdf') {
      var eb = document.getElementById('slot-btn-tb-edit-mode');
      s.pdfEditVisible = !!(eb && eb.offsetWidth > 0);
    }
    try {
      s.uiTheme = Common.UI.Themes.currentThemeId();
      var hdr = document.querySelector('.toolbar .tabs');
      s.header = hdr ? getComputedStyle(hdr).backgroundColor : null;
    } catch (e) {}
    s.fitZoom = window.__officedraxTouch && window.__officedraxTouch.fitZoom ? window.__officedraxTouch.fitZoom() : null;
    s.pageLeft = window.__officedraxTouch && window.__officedraxTouch.pageLeft ? window.__officedraxTouch.pageLeft() : null;
    s.scrollbar = (function () {
      if (kind === 'pdf') {
        try {
          return Asc.editor.getDocumentRenderer().scrollWidth;
        } catch (e) {
          return null;
        }
      }
      var el = document.getElementById('id_panel_right');
      return el ? el.offsetWidth : null;
    })();
    var surface = document.getElementById(kind === 'cell' ? 'ws-canvas-outer' : 'id_main_view');
    s.surfaceTransform = surface ? surface.style.transform || '' : null;
    s.leftMenu = visible('#left-menu');
    s.printButton = visible('#slot-btn-print');
    s.copyButton = visible('#slot-btn-copy');
    s.moreButton = visible('.toolbar .more-box') || visible('.toolbar .slot-btn-more');
    s.statusZoom = visible('#btn-zoom-up') || visible('#status-btn-zoomup') || visible('#label-zoom');
    s.sheetTabs = visible('#status-sheets-bar');
    var tabs = document.querySelectorAll('.tabs li.ribtab');
    s.tabs = [];
    for (var i = 0; i < tabs.length; i++) {
      var a = tabs[i].querySelector('a');
      if (a && tabs[i].offsetWidth > 0) s.tabs.push(a.getAttribute('data-tab'));
    }
    // Leerraum rechts neben dem letzten Reiter (Reiter sollen die Leiste ganz ausfüllen)
    var boxTabs = document.querySelector('.toolbar .box-tabs');
    var lastTab = null;
    for (var j = 0; j < tabs.length; j++) if (tabs[j].offsetWidth > 0) lastTab = tabs[j];
    s.tabsGap = boxTabs && lastTab ? Math.round(boxTabs.getBoundingClientRect().right - lastTab.getBoundingClientRect().right) : null;
    var area = document.getElementById('area_id');
    s.area = area ? area.getAttribute('inputmode') : null;
    return s;
  }

  // Erst ganz am Ende starten – alle Konstanten oben müssen bereits definiert sein.
  if (isEditorPage) installConfigHook();
  if (isVendorFrame) {
    if (kind !== 'cell') removeScrollbars();
    installVendorTweaks();
  }
})();
