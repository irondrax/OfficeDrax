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

  var params = (function () {
    try {
      return new URLSearchParams(window.top.location.search);
    } catch (e) {
      return new URLSearchParams('');
    }
  })();
  var desktop = params.get('mode') === 'desktop';
  var isVendorFrame = window.name === 'frameEditor';
  var isEditorPage = !isVendorFrame && window.top !== window && /^\/editor/.test(location.pathname);

  // ---------------------------------------------------------------- überall

  // Kein Service Worker: Die Engine liegt bereits vollständig in der App.
  try {
    if (window.ServiceWorkerContainer && ServiceWorkerContainer.prototype) {
      ServiceWorkerContainer.prototype.register = function () {
        return new Promise(function () {});
      };
    }
  } catch (e) {}

  // Desktop-Ansicht: als Maus-/Desktop-Gerät melden (volle Oberfläche).
  if (desktop && typeof window.matchMedia === 'function') {
    var nativeMatchMedia = window.matchMedia.bind(window);
    window.matchMedia = function (query) {
      var q = String(query);
      if (/\(\s*(any-)?pointer\s*:\s*coarse\s*\)/i.test(q) || /\(\s*(any-)?hover\s*:\s*none\s*\)/i.test(q)) {
        return nativeMatchMedia('(min-width: 100000px)');
      }
      if (/\(\s*(any-)?pointer\s*:\s*fine\s*\)/i.test(q) || /\(\s*(any-)?hover\s*:\s*hover\s*\)/i.test(q)) {
        return nativeMatchMedia('(min-width: 0px)');
      }
      return nativeMatchMedia(query);
    };
  }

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
      // Linke Seitenleiste wird nie gebraucht (Suche sitzt oben im Kopf).
      layout.leftMenu = false;
      layout.rightMenu = desktop ? layout.rightMenu : false;
      c.features = assign(c.features, { featuresTips: false });
      if (!desktop) {
        c.compactHeader = true;
        c.compactToolbar = false; // true würde die Leiste ganz einklappen
        c.toolbarHideFileName = true;
        c.hideRulers = true;
        c.hideNotes = true;
        layout.header = { users: false, save: false, editMode: false, user: false };
        layout.statusBar = { textLang: false, docLang: false, actionStatus: false };
        layout.toolbar = {
          file: false,
          home: { mailmerge: false },
          collaboration: false,
          protect: false,
          plugins: false,
          draw: false,
          references: false,
          save: false,
          view: type === 'cell' ? true : false,
        };
      }
    } catch (e) {
      console.warn('[OfficeDrax] Konfiguration nicht angepasst', e);
    }
    return config;
  }

  // ---------------------------------------------------------------- OnlyOffice-Oberfläche

  function installVendorTweaks() {
    var css = COMMON_CSS + '\n' + (desktop ? DESKTOP_CSS : MOBILE_CSS);
    // Der Editor baut sein Dokument beim Start neu auf – das Stylesheet daher
    // dauerhaft sicherstellen und unwichtige Reiter zusätzlich per Skript ausblenden.
    var sheet = null;
    try {
      sheet = new CSSStyleSheet();
      sheet.replaceSync(css);
    } catch (e) {
      sheet = null;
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
        style.textContent = css;
        root.appendChild(style);
      }
      if (!desktop) {
        // Zusätzlich direkt an den Elementen setzen (unabhängig vom Stylesheet).
        for (var h = 0; h < HIDE_IDS.length; h++) {
          var el = document.getElementById(HIDE_IDS[h]);
          if (el && el.style.display !== 'none') el.style.setProperty('display', 'none', 'important');
        }
        var arrows = document.querySelectorAll('.box-tabs .scroll, .tabs .scroll');
        for (var j = 0; j < arrows.length; j++) arrows[j].style.setProperty('display', 'none', 'important');
        var box = document.querySelector('.toolbar .box-controls');
        if (box && box.style.overflowX !== 'auto') {
          box.style.setProperty('overflow-x', 'auto', 'important');
          box.style.setProperty('overflow-y', 'hidden', 'important');
          box.style.setProperty('touch-action', 'pan-x');
        }
        // Gruppen, deren Knöpfe alle ausgeblendet sind, ganz entfernen (keine Lücke).
        var groups = document.querySelectorAll('.toolbar .box-controls .panel.static .group');
        for (var g = 0; g < groups.length; g++) {
          var slots = groups[g].querySelectorAll('.btn-slot');
          var allHidden = slots.length > 0;
          for (var q = 0; q < slots.length && allHidden; q++) {
            if (HIDE_IDS.indexOf(slots[q].id) < 0) allHidden = false;
          }
          if (allHidden && groups[g].style.display !== 'none') groups[g].style.setProperty('display', 'none', 'important');
        }
        var seps = document.querySelectorAll('.toolbar .box-controls .panel.static .separator');
        for (var k = 0; k < seps.length; k++) seps[k].style.setProperty('display', 'none', 'important');
        var hide =['review', 'draw', 'protect', 'plugins', 'links', 'forms', 'transit', 'animate', 'pivot', 'file'];
        for (var i = 0; i < hide.length; i++) {
          var tab = document.querySelector('a[data-tab="' + hide[i] + '"]');
          var li = tab && tab.closest('li');
          if (li && li.style.display !== 'none') li.style.setProperty('display', 'none', 'important');
        }
      }
      var area = document.getElementById('area_id');
      if (area && !area.hasAttribute('inputmode')) area.setAttribute('inputmode', 'none');
    }
    ensureStyle();
    document.addEventListener('DOMContentLoaded', ensureStyle);
    setInterval(ensureStyle, 700);

    if (!desktop) patchToolbarOverflow();
    installTouch();
    window.__officedraxState = vendorState;
  }

  var HIDE_IDS = ['slot-btn-save', 'slot-btn-print', 'slot-btn-copy', 'slot-btn-paste', 'slot-btn-cut', 'slot-btn-copystyle'];

  // Gilt in beiden Ansichten.
  var COMMON_CSS = '#left-menu { display: none !important; }';

  // Nur Desktop-Ansicht.
  var DESKTOP_CSS = [
    // Ein Finger auf dem Dokument = unser Scrollen; Zwei-Finger-Zoom der Seite bleibt erlaubt.
    '#editor_sdk, #id_main_view, #ws-canvas-outer { touch-action: pinch-zoom !important; }',
  ].join('\n');

  // Nur mobile Ansicht: schlanke, wischbare Werkzeugleiste ohne „Mehr“-Menü.
  var MOBILE_CSS = [
    // Selten gebrauchte Knöpfe der festen Gruppe (Speichern/Drucken/Kopieren … gibt es in der App-Leiste
    // bzw. im Kontextmenü per langem Drücken).
    '#slot-btn-save, #slot-btn-print, #slot-btn-copy, #slot-btn-paste, #slot-btn-cut, #slot-btn-copystyle,',
    '#slot-btn-select-all, #slot-btn-selectall { display: none !important; }',
    '.toolbar .box-controls .panel.static .separator { display: none !important; }',
    // Werkzeugleiste mit dem Finger seitlich verschieben statt „Mehr“-Menü.
    '.toolbar .box-controls { overflow-x: auto !important; overflow-y: hidden !important; touch-action: pan-x;',
    '  scrollbar-width: none; -webkit-overflow-scrolling: touch; }',
    '.toolbar .box-controls::-webkit-scrollbar { display: none; }',
    '.toolbar .box-controls > .box-panels { overflow: visible !important; flex: 0 0 auto !important; }',
    '.toolbar .box-panels > .panel.active { width: max-content !important; flex-wrap: nowrap !important; }',
    '.toolbar .more-box, .toolbar .slot-btn-more, .toolbar .btn-slot.slot-btn-more { display: none !important; }',
    // Reiter wischbar, Pfeile weg.
    '.toolbar .box-tabs ul, .box-tabs > ul { overflow-x: auto !important; scrollbar-width: none; touch-action: pan-x; }',
    '.toolbar .box-tabs .scroll, .box-tabs .scroll { display: none !important; }',
    // Unwichtige Reiter ausblenden.
    'li:has(> a[data-tab="review"]), li:has(> a[data-tab="draw"]), li:has(> a[data-tab="protect"]),',
    'li:has(> a[data-tab="plugins"]), li:has(> a[data-tab="links"]), li:has(> a[data-tab="forms"]),',
    'li:has(> a[data-tab="transit"]), li:has(> a[data-tab="animate"]), li:has(> a[data-tab="pivot"]),',
    'li:has(> a[data-tab="file"]) { display: none !important; }',
    // Bildlaufleisten schmaler (Scrollen geht per Finger).
    '#id_vertical_scroll, #id_horizontal_scroll { opacity: 0.6; }',
    // Gesten auf dem Dokument übernimmt OfficeDrax vollständig (inkl. Zoom).
    '#editor_sdk, #id_main_view, #ws-canvas-outer { touch-action: none !important; }',
  ].join('\n');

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

  // ---------------------------------------------------------------- Tastatur

  /** Die Bildschirmtastatur nur zeigen, wenn ins Dokument getippt wurde. */
  function setKeyboard(enabled) {
    var area = document.getElementById('area_id');
    if (!area) return;
    var mode = enabled ? 'text' : 'none';
    if (area.getAttribute('inputmode') !== mode) area.setAttribute('inputmode', mode);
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
    var state = null;
    var pinch = null;
    var touches = {};
    var fling = 0;
    var lastTap = { t: 0, x: 0, y: 0 };
    var owned = {}; // Zeiger-IDs, die zu einer OfficeDrax-Geste gehören

    function editor() {
      return window.Asc && window.Asc.editor;
    }

    function inDocument(target) {
      if (!target || !target.closest) return false;
      if (target.closest('[id*="scroll"], #id_panel_thumbnails, #id_vert_ruler, #id_hor_ruler, .asc-window, .dropdown-menu')) {
        return false;
      }
      return !!target.closest('#id_main_view, #id_viewer, #ws-canvas-outer, #editor_sdk');
    }

    function scrollBy(dx, dy) {
      var a = editor();
      if (!a) return;
      try {
        var ctrl = a.wb && (a.controller || a.wb.controller);
        if (ctrl && ctrl.vsbApi) {
          if (dy) ctrl.vsbApi.scrollByY(dy);
          if (dx && ctrl.hsbApi) ctrl.hsbApi.scrollByX(dx);
          return;
        }
        var w = a.WordControl;
        if (w) {
          if (dy && w.m_oScrollVerApi) w.m_oScrollVerApi.scrollByY(dy);
          if (dx && w.m_oScrollHorApi) w.m_oScrollHorApi.scrollByX(dx);
        }
      } catch (e) {}
    }

    function getZoom() {
      var a = editor();
      try {
        if (a.wb && a.asc_getZoom) return a.asc_getZoom() * 100;
        return a.WordControl.m_nZoomValue;
      } catch (e) {
        return 100;
      }
    }

    function setZoom(percent) {
      var a = editor();
      if (!a) return;
      var p = Math.max(25, Math.min(400, Math.round(percent)));
      try {
        if (a.wb && a.asc_setZoom) a.asc_setZoom(p / 100);
        else if (a.zoom) a.zoom(p);
      } catch (e) {}
    }

    function fire(type, src, target, button) {
      var down = type === 'pointerdown' || type === 'pointermove';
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
          return;
        }
        scrollBy(vx * dt, vy * dt);
        fling = requestAnimationFrame(step);
      }
      fling = requestAnimationFrame(step);
    }

    function swallow(e) {
      e.preventDefault();
      e.stopImmediatePropagation();
    }

    window.addEventListener(
      'pointerdown',
      function (e) {
        if (e.__officedrax || e.pointerType !== 'touch') return;
        if (!inDocument(e.target)) {
          // Werkzeugleiste & Co.: keine Tastatur aufklappen lassen.
          setKeyboard(false);
          return;
        }
        stopFling();
        touches[e.pointerId] = point(e);
        owned[e.pointerId] = true;
        var ids = Object.keys(touches);
        if (ids.length === 2) {
          // Zweiter Finger: in der mobilen Ansicht zoomen, in der Desktop-Ansicht dem Browser überlassen.
          if (state && state.timer) clearTimeout(state.timer);
          if (state && state.mode === 'select') fire('pointerup', state.last, state.target, 0);
          state = null;
          if (!desktop) {
            var a = touches[ids[0]], b = touches[ids[1]];
            pinch = { dist: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) || 1, zoom: getZoom(), applied: 0 };
            swallow(e);
          }
          return;
        }
        if (ids.length > 2) return;
        swallow(e);
        var p = point(e);
        state = {
          id: e.pointerId,
          target: e.target,
          start: p,
          last: p,
          mode: 'pending',
          t: performance.now(),
          vx: 0,
          vy: 0,
        };
        state.timer = setTimeout(function () {
          if (state && state.mode === 'pending') state.mode = 'hold';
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
          var ids = Object.keys(touches);
          if (ids.length >= 2) {
            var a = touches[ids[0]], b = touches[ids[1]];
            var ratio = Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) / pinch.dist;
            var now = performance.now();
            if (now - pinch.applied > 120) {
              pinch.applied = now;
              setZoom(pinch.zoom * ratio);
            }
          }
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
        } else if (state.mode === 'hold' && Math.hypot(dx, dy) > MOVE_SLOP) {
          state.mode = 'select';
          setKeyboard(false);
          fire('pointerdown', state.start, state.target, 0);
        }
        if (state.mode === 'scroll') {
          var now2 = performance.now();
          var mx = state.last.clientX - p.clientX;
          var my = state.last.clientY - p.clientY;
          var dt = Math.max(1, now2 - state.t);
          state.vx = 0.7 * (mx / dt) + 0.3 * state.vx;
          state.vy = 0.7 * (my / dt) + 0.3 * state.vy;
          state.t = now2;
          scrollBy(mx, my);
        } else if (state.mode === 'select') {
          fire('pointermove', p, state.target, 0);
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
        if (Object.keys(touches).length < 2) pinch = null;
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
        if (s.mode === 'select') fire('pointerup', s.last, s.target, 0);
        return;
      }
      if (s.mode === 'scroll') {
        if (performance.now() - s.t < 80 && (Math.abs(s.vx) > 0.15 || Math.abs(s.vy) > 0.15)) startFling(s.vx, s.vy);
      } else if (s.mode === 'select') {
        fire('pointerup', s.last, s.target, 0);
      } else if (s.mode === 'hold') {
        // Langes Drücken: Kontextmenü (Ausschneiden, Kopieren, Einfügen …)
        setKeyboard(false);
        fire('pointerdown', s.start, s.target, 2);
        fire('pointerup', s.start, s.target, 2);
        var ctx = new MouseEvent('contextmenu', {
          bubbles: true,
          cancelable: true,
          view: window,
          clientX: s.start.clientX,
          clientY: s.start.clientY,
          button: 2,
        });
        ctx.__officedrax = true;
        s.target.dispatchEvent(ctx);
      } else {
        // Tippen: Cursor setzen. In Tabellen erst beim Doppeltippen (Zelle bearbeiten)
        // die Tastatur zeigen – wie in den Office-Apps.
        var now = performance.now();
        var isDouble =
          now - lastTap.t < 400 && Math.hypot(s.start.clientX - lastTap.x, s.start.clientY - lastTap.y) < 30;
        lastTap = { t: isDouble ? 0 : now, x: s.start.clientX, y: s.start.clientY };
        var a = editor();
        var isSheet = !!(a && a.wb);
        setKeyboard(!isSheet || isDouble);
        fire('pointerdown', s.start, s.target, 0);
        fire('pointerup', s.start, s.target, 0);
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
          if (e.cancelable && (!desktop || e.touches.length < 2)) e.preventDefault();
        },
        { capture: true, passive: false },
      );
    });
    // Vom Browser aus der Berührung abgeleitete Kontextmenüs/Klicks nicht doppelt auswerten.
    window.addEventListener(
      'contextmenu',
      function (e) {
        if (!e.__officedrax && inDocument(e.target) && e.sourceCapabilities && e.sourceCapabilities.firesTouchEvents) {
          swallow(e);
        }
      },
      true,
    );

    // Tastatur standardmäßig nicht automatisch öffnen.
    var guard = setInterval(function () {
      if (document.getElementById('area_id')) {
        setKeyboard(false);
        clearInterval(guard);
      }
    }, 200);
    setTimeout(function () {
      clearInterval(guard);
    }, 60000);

    window.__officedraxTouch = { scrollBy: scrollBy, setZoom: setZoom, getZoom: getZoom };
  }

  /** Zustand für den automatischen Test (Scrollposition, Leisten). */
  function vendorState() {
    var a = window.Asc && window.Asc.editor;
    var s = { y: null, zoom: null };
    try {
      var ctrl = a && a.wb && (a.controller || a.wb.controller);
      if (ctrl && ctrl.vsbApi) s.y = ctrl.vsbApi.scrollVCurrentY;
      else if (a && a.WordControl && a.WordControl.m_oScrollVerApi) s.y = a.WordControl.m_oScrollVerApi.scrollVCurrentY;
      s.zoom = window.__officedraxTouch ? window.__officedraxTouch.getZoom() : null;
    } catch (e) {}
    var visible = function (sel) {
      var el = document.querySelector(sel);
      return !!(el && el.offsetWidth > 0 && el.offsetHeight > 0);
    };
    s.leftMenu = visible('#left-menu');
    s.printButton = visible('#slot-btn-print');
    s.copyButton = visible('#slot-btn-copy');
    s.tabArrows = visible('.box-tabs .scroll.right') || visible('.tabs .scroll.right');
    s.moreButton = visible('.toolbar .more-box') || visible('.toolbar .slot-btn-more');
    var box = document.querySelector('.toolbar .box-controls');
    s.toolbarScroll = box ? box.scrollWidth + '/' + box.clientWidth : null;
    s.area = (document.getElementById('area_id') || {}).getAttribute
      ? document.getElementById('area_id').getAttribute('inputmode')
      : null;
    return s;
  }

  // Erst ganz am Ende starten – alle Konstanten oben müssen bereits definiert sein.
  if (isEditorPage) installConfigHook();
  if (isVendorFrame) installVendorTweaks();
})();
