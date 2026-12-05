  // ==== inject/11-menues.js: Aufklapp- und Kontextmenüs: schwebend anzeigen, Tippen daneben schließt.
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

