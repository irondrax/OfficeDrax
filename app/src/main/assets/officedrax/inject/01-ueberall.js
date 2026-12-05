  // ==== inject/01-ueberall.js: Gilt in allen Frames: kein Service Worker, Speichern-Dialog des Browsers abfangen.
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


