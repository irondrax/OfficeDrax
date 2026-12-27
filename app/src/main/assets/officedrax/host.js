/*
 * OfficeDrax – Brücke zwischen der Android-App und dem eingebetteten Editor.
 *
 * Der Editor (OnlyOffice-Engine, serverlose Fassung von ranuts/document) läuft
 * im iframe unter /editor?embed=1 und spricht das dokumentierte postMessage-
 * Protokoll (document:open-url, document:save, ...). Diese Seite übersetzt
 * zwischen diesem Protokoll und der nativen Schnittstelle "OfficeDraxNative".
 */
(function () {
  'use strict';

  var native = window.OfficeDraxNative || null;
  var params = new URLSearchParams(location.search);
  var frame = document.getElementById('editor');
  var pending = new Map();
  var downloads = new Map();
  var seq = 0;
  var editorReady = false;

  function emit(type, data) {
    try {
      if (native) native.onEvent(type, JSON.stringify(data || {}));
    } catch (e) {
      console.error('[OfficeDrax] emit', type, e);
    }
  }

  function errText(e) {
    return String((e && e.message) || e || 'Unbekannter Fehler');
  }

  function send(type, payload, timeoutMs) {
    var id = 'od-' + ++seq;
    return new Promise(function (resolve, reject) {
      var timer = setTimeout(function () {
        pending.delete(id);
        reject(new Error('Zeitüberschreitung (' + type + ')'));
      }, timeoutMs || 300000);
      pending.set(id, {
        resolve: function (v) { clearTimeout(timer); resolve(v); },
        reject: function (e) { clearTimeout(timer); reject(e); },
      });
      try {
        frame.contentWindow.postMessage({ id: id, type: type, payload: payload || {} }, location.origin);
      } catch (e) {
        pending.delete(id);
        clearTimeout(timer);
        reject(e);
      }
    });
  }

  window.addEventListener('message', function (event) {
    if (event.origin !== location.origin || event.source !== frame.contentWindow) return;
    var d = event.data || {};
    if (typeof d.type !== 'string' || d.type.indexOf('document:') !== 0) return;
    var p = d.payload || {};

    if (d.type === 'document:ready' || d.type === 'document:state') {
      onEditorReady();
    } else if (d.type === 'document:dirty-changed') {
      emit('dirty', { dirty: !!p.dirty });
    } else if (d.type === 'document:readonly-changed') {
      emit('readonly', { readonly: !!p.readonly });
    }

    if (d.id && pending.has(d.id)) {
      var h = pending.get(d.id);
      pending.delete(d.id);
      if (d.type === 'document:error') h.reject(new Error(p.message || 'Unbekannter Fehler'));
      else h.resolve(p);
    } else if (d.type === 'document:error') {
      emit('error', { message: p.message || '' });
    }
  });

  function onEditorReady() {
    if (editorReady) return;
    editorReady = true;
    emit('editorReady', {});
    var doc = params.get('doc');
    if (doc) openDocument(doc, params.get('name') || 'Dokument.docx', params.get('ro') === '1');
  }

  // "document:ready" kommt oft nicht an (der Editor registriert sich erst nach dem
  // load-Ereignis). Deshalb in kurzen Abständen nachfragen, bis er antwortet.
  function probe(tries) {
    if (editorReady) return;
    send('document:get-state', {}, 400).then(onEditorReady, function () {});
    if (tries < 1500) setTimeout(function () { probe(tries + 1); }, 60);
    else emit('openFailed', { message: 'Der Editor konnte nicht gestartet werden.' });
  }

  function openDocument(url, name, readonly) {
    if (/\.pages$/i.test(name)) return openPages(url, name);
    emit('opening', { name: name });
    var absolute = new URL(url, location.href).href;
    send('document:open-url', { url: absolute, fileName: name, readonly: !!readonly }, 600000)
      .then(function (p) {
        // "document:opened" kommt, sobald der Editor eingehängt ist – der Inhalt lädt
        // dann noch. Erst melden, wenn das Dokument wirklich bedienbar ist.
        return waitForContent(180000).then(function (ready) {
          emit('opened', { readonly: !!p.readonly, ready: ready });
        });
      })
      .catch(function (e) { emit('openFailed', { message: errText(e) }); });
  }

  /**
   * Apple Pages: wird hier in PDF (Pages '09) oder DOCX übersetzt und schreibgeschützt angezeigt.
   * „Speichern unter“ der App kann das Ergebnis dann als Word/PDF ablegen.
   */
  function openPages(url, name) {
    emit('opening', { name: name });
    fetch(url)
      .then(function (r) {
        if (!r.ok) throw new Error('Datei konnte nicht gelesen werden (' + r.status + ').');
        return r.arrayBuffer();
      })
      .then(function (buf) {
        if (!window.OfficeDraxPages) throw new Error('Pages-Betrachter fehlt.');
        return window.OfficeDraxPages.convert(buf);
      })
      .then(function (res) {
        var mime = res.format === 'pdf' ? 'application/pdf' : 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
        var blobUrl = URL.createObjectURL(new Blob([res.bytes], { type: mime }));
        var base = name.replace(/\.pages$/i, '');
        emit('converted', { format: res.format, from: 'pages' });
        openDocument(blobUrl, base + '.' + res.format, true);
      })
      .catch(function (e) { emit('openFailed', { message: errText(e) }); });
  }

  function vendorWindow() {
    try {
      var inner = frame.contentDocument.querySelector('iframe[name="frameEditor"]');
      return inner && inner.contentWindow;
    } catch (e) {
      return null;
    }
  }

  function waitForContent(timeoutMs) {
    var start = Date.now();
    return new Promise(function (resolve) {
      (function check() {
        var ready = false;
        var w = null;
        try {
          w = vendorWindow();
          var api = w && w.Asc && w.Asc.editor;
          ready = !!(api && api.isDocumentLoadComplete && api.isLoadFullApi !== false &&
            !(api.isLongAction && api.isLongAction()));
        } catch (e) {}
        if (ready) {
          // Word/PowerPoint: auf volle Breite stellen, bevor das Dokument sichtbar wird.
          try {
            if (w.__officedraxTouch && w.__officedraxTouch.fitWidth && w.__officedraxTouch.fitWidth()) {
              return setTimeout(function () { resolve(true); }, 150);
            }
          } catch (e) {}
          return setTimeout(function () { resolve(true); }, 80);
        }
        if (Date.now() - start > timeoutMs) return resolve(false);
        setTimeout(check, 50);
      })();
    });
  }

  function toBase64(bytes) {
    var s = '';
    var step = 0x8000;
    for (var i = 0; i < bytes.length; i += step) {
      s += String.fromCharCode.apply(null, bytes.subarray(i, i + step));
    }
    return btoa(s);
  }

  // Überträgt eine Datei in Blöcken an die App (Base64, je 768 KiB Rohdaten).
  function transfer(id, blob, name, mime, purpose, extra) {
    return blob.arrayBuffer().then(function (buffer) {
      var bytes = new Uint8Array(buffer);
      native.beginTransfer(id, String(name || 'Dokument'), String(mime || ''), purpose, JSON.stringify(extra || {}));
      var chunk = 3 * 256 * 1024;
      for (var i = 0; i < bytes.length; i += chunk) {
        native.appendTransfer(id, toBase64(bytes.subarray(i, i + chunk)));
      }
      native.endTransfer(id);
    });
  }

  // Immer nur ein Speichervorgang: „Speichern“ wartet eine laufende automatische Sicherung ab.
  var saving = Promise.resolve();

  function save(cmd) {
    saving = saving.then(function () {
      // Automatische Sicherung nur in einer Bedienpause (sonst ruckelt das Tippen)
      if (cmd.purpose === 'recovery' && cmd.idle > 0 && !quiet(cmd.idle)) {
        emit('snapshotSkipped', { id: cmd.id });
        return;
      }
      return saveNow(cmd);
    });
  }

  function quiet(ms) {
    try {
      var w = vendorWindow();
      return !w || !w.__officedraxQuiet || w.__officedraxQuiet(ms);
    } catch (e) {
      return true;
    }
  }

  function saveNow(cmd) {
    var payload = cmd.ext ? { targetExt: String(cmd.ext).toUpperCase() } : {};
    return send('document:save', payload, 600000)
      .then(function (p) {
        var file = p.file;
        if (!file) throw new Error('Der Editor hat keine Datei geliefert.');
        return transfer(cmd.id, file, p.fileName || file.name, p.mimeType || file.type, cmd.purpose, { dirty: !!p.dirty });
      })
      .catch(function (e) {
        emit('saveFailed', { id: cmd.id, purpose: cmd.purpose, message: errText(e) });
      });
  }

  window.OfficeDrax = {
    /** Befehle von der App (JSON-String). */
    cmd: function (json) {
      var c = typeof json === 'string' ? JSON.parse(json) : json;
      try {
        var ww = vendorWindow();
        if (c.purpose !== 'recovery' && ww && ww.__officedraxWake) ww.__officedraxWake();
      } catch (e) {}
      switch (c.cmd) {
        case 'save':
          save(c);
          break;
        case 'readonly':
          send('document:set-readonly', { readonly: !!c.value }, 30000)
            .then(function (p) { emit('readonly', { readonly: !!p.readonly }); })
            .catch(function (e) { emit('error', { message: errText(e) }); });
          break;
        case 'mobileview':
          try {
            var mw = vendorWindow();
            var on = mw && mw.__officedraxMobileView ? mw.__officedraxMobileView(!!c.value) : false;
            emit('mobileview', { on: !!on });
          } catch (e) {}
          break;
        case 'find':
          try {
            var fw = vendorWindow();
            if (fw && fw.__officedraxFind) fw.__officedraxFind();
          } catch (e) {}
          break;
        case 'undo':
        case 'redo':
          try {
            var hw = vendorWindow();
            if (hw && hw.__officedraxHistory) hw.__officedraxHistory(c.cmd);
          } catch (e) {}
          break;
        case 'link':
          try {
            var lw = vendorWindow();
            if (lw && lw.__officedraxLink) lw.__officedraxLink(c.action);
          } catch (e) {}
          break;
        case 'speech':
          try {
            var sw = vendorWindow();
            if (sw && sw.__officedraxSpeech) sw.__officedraxSpeech(c.action, c.index);
          } catch (e) {}
          break;
        case 'repaint':
          try {
            var vw = vendorWindow();
            if (vw && vw.__officedraxTouch) vw.__officedraxTouch.repaint();
          } catch (e) {}
          break;
        case 'result':
          var dl = downloads.get(c.id);
          if (dl) {
            downloads.delete(c.id);
            if (c.ok) dl.resolve();
            else dl.reject(new DOMException(c.message || 'Abgebrochen', 'AbortError'));
          }
          break;
        default:
          console.warn('[OfficeDrax] unbekannter Befehl', c.cmd);
      }
    },

    /** Bild (z. B. Unterschrift, data:-URL) ins PDF einfügen. */
    insertImage: function (dataUrl) {
      try {
        var w = vendorWindow();
        var fn = w && w.__officedraxInsertImage;
        if (!fn) {
          emit('error', { message: 'Einfügen ist nur in PDF-Dateien möglich.' });
          return false;
        }
        fn(dataUrl, function (ok, message) {
          emit(ok ? 'imageInserted' : 'error', ok ? {} : { message: message || 'Bild konnte nicht eingefügt werden.' });
        });
        return true;
      } catch (e) {
        emit('error', { message: errText(e) });
        return false;
      }
    },

    /** Zustand der Editor-Oberfläche (für den automatischen Test). */
    state: function () {
      try {
        var w = vendorWindow();
        var fn = w && w.__officedraxState;
        return fn ? fn() : { error: 'no-vendor-frame' };
      } catch (e) {
        return { error: String(e) };
      }
    },

    /** Downloads aus dem Editor (Datei › Herunterladen als …) – siehe inject.js. */
    deliverDownload: function (blob, name) {
      var id = 'dl-' + ++seq;
      return new Promise(function (resolve, reject) {
        downloads.set(id, { resolve: resolve, reject: reject });
        transfer(id, blob, name, blob.type || '', 'download', {}).catch(function (e) {
          downloads.delete(id);
          reject(e);
        });
      });
    },
  };

  if (!native) console.warn('[OfficeDrax] keine native Schnittstelle – reiner Browser-Modus');

  var lang = params.get('lang') || 'de-DE';
  probe(0);
  frame.src =
    '/editor?embed=1&embedOrigin=' + encodeURIComponent(location.origin) + '&locale=' + encodeURIComponent(lang);
})();
