/*
 * OfficeDrax – wird von der App in jede Seite/jeden Frame unter
 * https://appassets.androidplatform.net vor allen anderen Skripten geladen.
 */
(function () {
  'use strict';
  if (window.__officedraxInjected) return;
  window.__officedraxInjected = true;

  // 1) Kein Service Worker: Die Engine liegt bereits vollständig in der App.
  //    (Ein Offline-Cache würde nur hunderte MB doppelt speichern.)
  try {
    if (window.ServiceWorkerContainer && ServiceWorkerContainer.prototype) {
      ServiceWorkerContainer.prototype.register = function () {
        return new Promise(function () {});
      };
    }
  } catch (e) {}

  // 2) Desktop-Ansicht: Gerät als Maus-/Desktop-Gerät melden, damit der Editor
  //    seine vollständige Desktop-Oberfläche (Menüband, Seitenleisten) zeigt.
  var desktop = false;
  try {
    desktop = new URLSearchParams(window.top.location.search).get('mode') === 'desktop';
  } catch (e) {}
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

  // 3) "Speichern unter"-Dialog des Browsers durch den Android-Dialog ersetzen.
  //    Der Editor nutzt showSaveFilePicker für Downloads (z. B. "Herunterladen als PDF").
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
})();
