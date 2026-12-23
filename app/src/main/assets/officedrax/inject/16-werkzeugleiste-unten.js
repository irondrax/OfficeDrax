  // ==== inject/16-werkzeugleiste-unten.js: Werkzeugleiste am unteren Rand (Einstellung „Werkzeugleiste unten“).
  // Der Editor legt Titel, Werkzeugleiste, Dokumentfläche und Statusleiste mit absoluten top/height-Werten
  // an. Diese Werte werden hier nach jedem Neuzeichnen so umgesetzt, dass die Leiste über der Statusleiste sitzt.
  if (design.bottom) (function () {
    function px(v) { return Math.max(0, Math.round(v)) + 'px'; }
    function place() {
      var vbox = document.getElementById('viewport-vbox-layout');
      var tb = document.getElementById('toolbar');
      var mid = document.querySelector('#viewport-vbox-layout > .layout-item.middle');
      var sb = document.getElementById('statusbar');
      if (!vbox || !tb || !mid || !vbox.offsetHeight) return;
      var H = vbox.offsetHeight;
      var sbH = sb && getComputedStyle(sb).display !== 'none' ? sb.offsetHeight : 0;
      var tbH = getComputedStyle(tb).display !== 'none' ? tb.offsetHeight : 0;
      var tbTop = H - sbH - tbH;
      if (sb && sbH && sb.style.top !== px(H - sbH)) sb.style.top = px(H - sbH);
      if (tb.style.top !== px(tbTop)) tb.style.top = px(tbTop);
      if (mid.style.top !== '0px') mid.style.top = '0px';
      if (mid.style.height !== px(tbTop)) mid.style.height = px(tbTop);
    }
    var scheduled = false;
    function schedule() {
      if (scheduled) return;
      scheduled = true;
      requestAnimationFrame(function () {
        scheduled = false;
        try { place(); } catch (e) {}
      });
    }
    function observe() {
      var vbox = document.getElementById('viewport-vbox-layout');
      if (!vbox) return setTimeout(observe, 300);
      new MutationObserver(schedule).observe(vbox, { attributes: true, attributeFilter: ['style', 'class'], subtree: true, childList: true });
      window.addEventListener('resize', schedule);
      schedule();
    }
    observe();
    every(place, 400);
  })();

