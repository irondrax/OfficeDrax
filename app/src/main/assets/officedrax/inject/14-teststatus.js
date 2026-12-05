  // ==== inject/14-teststatus.js: Zustand für den automatischen Emulator-Test.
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

