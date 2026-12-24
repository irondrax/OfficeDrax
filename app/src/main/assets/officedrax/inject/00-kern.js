/*
 * OfficeDrax – wird von der App in jede Seite/jeden Frame unter
 * https://appassets.androidplatform.net vor allen anderen Skripten geladen.
 *
 * Frames:  host.html (App-Brücke)
 *            └─ /editor?embed=1          (ranuts-Editorseite, lädt DocsAPI)
 *                 └─ iframe "frameEditor" (eigentliche OnlyOffice-Oberfläche)
 *
 * Aufbau: Das Skript besteht aus den Dateien in assets/officedrax/inject/, die in der Reihenfolge
 * ihrer Namen aneinandergehängt werden (App: InjectScript.kt, Simulation: tools/sim/lib.js).
 * Zusammen bilden sie eine einzige Funktion – alle Teile teilen sich deren Variablen
 * (kind, design, every …). Diese Datei öffnet sie, 99-start.js schließt sie.
 * Prüfen: node scripts/check-inject.mjs
 */
(function () {
  'use strict';
  if (window.__officedraxInjected) return;
  window.__officedraxInjected = true;

  var isVendorFrame = window.name === 'frameEditor';
  // Eingebetteter Editor im Editor (Diagrammdaten, OLE-Tabelle, Serienbrief): eigene, schlichte
  // Werkzeugleiste ohne Reiter – deren Höhe nicht anpassen.
  var isEmbeddedEditor = (function () {
    try {
      return isVendorFrame && window.parent !== window && window.parent.name === 'frameEditor';
    } catch (e) {
      return false;
    }
  })();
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
  // Für die automatische Sicherung: seit ms nicht bedient und keine Tabellenzelle in Bearbeitung?
  window.__officedraxQuiet = function (ms) {
    if (Date.now() - lastActivity < ms) return false;
    try {
      var a = window.Asc && Asc.editor;
      if (a && a.wb && a.wb.getCellEditMode && a.wb.getCellEditMode()) return false;
    } catch (e) {}
    return true;
  };

  // Design aus der App (host.html?hc=#RRGGBB&ui=theme-…): Kopfzeilenfarbe und Editor-Oberfläche.
  var design = (function () {
    var out = { header: null, theme: null, mobile: false, autoHide: false, compact: false, spell: true };
    try {
      var q = new URLSearchParams(window.top.location.search);
      var hc = q.get('hc');
      var ui = q.get('ui');
      if (hc && /^#[0-9a-fA-F]{6}$/.test(hc)) out.header = hc;
      if (ui && /^theme-[a-z-]+$/.test(ui)) out.theme = ui;
      out.mobile = q.get('mv') === '1';
      out.autoHide = q.get('ah') === '1';
      out.compact = q.get('cp') === '1';
      out.spell = q.get('sp') !== '0';
      if (q.get('dbg') === '1') window.__officedraxKbdDebug = true;
    } catch (e) {}
    return out;
  })();

