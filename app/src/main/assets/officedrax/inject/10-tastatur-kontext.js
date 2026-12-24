  // ==== inject/10-tastatur-kontext.js: Tastatur-Kontext (Wortvorschläge, Autokorrektur der Tastatur).
  // ---------------------------------------------------------------- Tastatur-Kontext

  /**
   * Word: Das unsichtbare Eingabefeld des Editors wird nach jedem Wort geleert. Tastaturen wie
   * SwiftKey sehen dann vor dem Cursor nichts, halten jedes Wort für einen Satzanfang und
   * schreiben es groß. Stattdessen steht im Feld jetzt der echte Text vor dem Cursor (bis zu
   * CONTEXT_CHARS Zeichen). Was die Tastatur in diesem Feld löscht oder ersetzt (Rücktaste,
   * Wortkorrektur, erneutes Bearbeiten eines Wortes), wird hier in Rücktasten und Texteingaben
   * für das Dokument übersetzt – dadurch bleiben Feld und Dokument immer gleich.
   *
   * Cursor mit der Leertaste bewegen (SwiftKey, Gboard: Leertaste halten und wischen): Die Tastatur
   * verschiebt dabei den Cursor im Feld. Damit das auch nach rechts geht, steht hinter dem Cursor
   * zusätzlich der Text danach („areaTail“; für den Editor unsichtbar). Jede Verschiebung wird als
   * Pfeiltaste ans Dokument weitergegeben. Der Ausschnitt reicht über Absatzgrenzen hinweg und wird
   * während der Bewegung nicht ausgetauscht – sonst springt der Cursor, wenn der Finger kurz ruht.
   */
  var CONTEXT_CHARS = 400;
  var EDGE_CHARS = 25; // so nah am Rand des Ausschnitts wird er nach einer Pause neu gefüllt
  var areaTail = ''; // Text nach dem Cursor im Feld (nur für die Tastatur)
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
              // Über eine Absatzgrenze gelöscht: Feld aus dem Dokument neu füllen (bei Listen entfernt
              // die erste Rücktaste nur das Aufzählungszeichen)
              var crossed = old.slice(same).indexOf('\n') >= 0;
              if (crossed || last === ' ' || last === '.' || last === ',' || now.length > 2 * CONTEXT_CHARS) this.clear();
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
      // Der Editor sieht nur den Text vor dem Cursor – der Rest gehört der Tastatur.
      var origGet = ctx.getAreaValue;
      var origSet = ctx.setAreaValue;
      var origClearArea = ctx.clearAreaValue;
      ctx.getAreaValue = function () {
        var v = origGet.call(this);
        if (!areaTail) return v;
        if (v.length >= areaTail.length && v.slice(v.length - areaTail.length) === areaTail) {
          return v.slice(0, v.length - areaTail.length);
        }
        // Der Text hinter dem Cursor wurde verändert (sollte nicht vorkommen): nur bis zum Cursor
        // zählt, später neu füllen.
        var at = this.HtmlArea && typeof this.HtmlArea.selectionStart === 'number' ? this.HtmlArea.selectionStart : v.length;
        areaTail = v.slice(at);
        scheduleReseed(400);
        return v.slice(0, at);
      };
      ctx.setAreaValue = function (k) {
        origSet.call(this, k + areaTail);
        var area = this.HtmlArea;
        if (areaTail && area && area.setSelectionRange && document.activeElement === area) {
          area.setSelectionRange(k.length, k.length);
        }
      };
      ctx.clearAreaValue = function () {
        areaTail = '';
        return origClearArea.apply(this, arguments);
      };

      // Cursorbewegung der Tastatur → Pfeiltasten im Dokument
      var lastKey = 0;
      var reseedTimer = 0;
      /** Steht im Feld noch der Text rund um den Cursor – mit genug Platz in beide Richtungen? */
      function contextFits() {
        try {
          var head = textAroundCursor(false);
          var tail = textAroundCursor(true);
          if (head == null || tail == null) return false;
          var text = ctx.Text || '';
          var n = Math.min(head.length, text.length);
          var k = Math.min(tail.length, areaTail.length);
          if (head.slice(head.length - n) !== text.slice(text.length - n) || tail.slice(0, k) !== areaTail.slice(0, k)) return false;
          return (n >= EDGE_CHARS || n === head.length) && (k >= EDGE_CHARS || k === tail.length);
        } catch (e) {
          return false;
        }
      }
      function scheduleReseed(ms, onlyIfNeeded) {
        clearTimeout(reseedTimer);
        reseedTimer = setTimeout(function () {
          reseedTimer = 0;
          if (onlyIfNeeded && !ctx.IsComposition && contextFits()) return;
          if (window.__officedraxSeedContext && !ctx.IsComposition) window.__officedraxSeedContext();
        }, ms);
      }
      function onCaret() {
        var area = ctx.HtmlArea;
        if (busy || ctx.IsComposition || !area || document.activeElement !== area) return;
        var s0 = area.selectionStart;
        if (typeof s0 !== 'number' || s0 !== area.selectionEnd) return; // markieren: nicht übertragen
        var v = origGet.call(ctx);
        var expected = v.length - areaTail.length;
        if (s0 === expected || expected < 0) return;
        if (Date.now() - lastKey < 250) {
          // Pfeiltaste (z. B. von Gboard gesendet): die hat der Editor schon ausgeführt
          scheduleReseed(300);
          return;
        }
        var steps = Array.from(v.slice(Math.min(s0, expected), Math.max(s0, expected))).length;
        var code = s0 < expected ? 37 : 39;
        busy = true;
        try {
          // Mehrere Schritte auf einmal: nur beim letzten die Oberfläche auffrischen
          var d = Asc.editor.WordControl.m_oLogicDocument;
          for (var i = 1; i < steps; i++) {
            if (code === 37) d.MoveCursorLeft(false, false);
            else d.MoveCursorRight(false, false);
          }
          ctx.emulateKeyDownApi(code);
          // Feldinhalt bleibt gleich, nur die Grenze zwischen „davor“ und „danach“ wandert mit
          ctx.Text = v.slice(0, s0);
          ctx.TextBeforeComposition = '';
          areaTail = v.slice(s0);
        } catch (e) {
        } finally {
          busy = false;
        }
        // Nach einer Pause prüfen, ob Feld und Dokument noch zusammenpassen
        // (am Rand des Ausschnitts gleich, damit es ohne Halt weitergeht).
        scheduleReseed(s0 === 0 || s0 === v.length ? 120 : 700, true);
      }
      document.addEventListener('selectionchange', onCaret);
      var hooked = null;
      every(function () {
        var area = ctx.HtmlArea;
        if (area && area !== hooked) {
          hooked = area;
          area.addEventListener('selectionchange', onCaret);
          area.addEventListener('keydown', function (e) {
            if (e.keyCode >= 33 && e.keyCode <= 40) {
              lastKey = Date.now();
              scheduleReseed(400);
            }
          }, true);
          area.addEventListener('input', function () {
            clearTimeout(reseedTimer);
          });
        }
      }, 1000);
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
    return textAroundCursor(false);
  }

  /** Text eines Absatzes, wie ihn der Cursor durchläuft (ohne Aufzählungszeichen, ohne Absatzende). */
  function paragraphText(para) {
    var text = para.GetText({ Numbering: false });
    return typeof text === 'string' ? text.replace(/[\r\n]+$/, '') : null;
  }

  /**
   * Text vor (bzw. nach) dem Cursor, etwa CONTEXT_CHARS Zeichen. Reicht der Absatz nicht, folgen die
   * Nachbarabsätze (durch \n getrennt – der Schritt über die Absatzgrenze ist eine Pfeiltaste).
   */
  function textAroundCursor(after) {
    var api = Asc.editor;
    var d = api.WordControl && api.WordControl.m_oLogicDocument;
    if (!d || (d.IsSelectionUse && d.IsSelectionUse())) return null;
    var para = d.GetCurrentParagraph && d.GetCurrentParagraph();
    if (!para || !para.getCurrentPos || !para.Get_StartPos || !para.Get_EndPos || !para.SetSelectionContentPos) return null;
    var cur = para.getCurrentPos();
    var state = d.SaveDocumentState();
    var text = null;
    try {
      d.StartSelectionFromCurPos();
      if (after) para.SetSelectionContentPos(cur, para.Get_EndPos(false), false);
      else para.SetSelectionContentPos(para.Get_StartPos(), cur, false);
      text = para.GetSelectedText(true, { Numbering: false });
    } finally {
      // Auswahl vollständig zurücknehmen – sonst löscht die nächste Rücktaste den ganzen Bereich.
      if (para.RemoveSelection) para.RemoveSelection();
      d.LoadDocumentState(state);
      if (para.Selection && para.Selection.Use && !(d.IsSelectionUse && d.IsSelectionUse())) para.Selection.Use = false;
    }
    if (typeof text !== 'string') return null;
    // Umbrüche innerhalb des Absatzes: nur bis dorthin – genau das, was die Korrektur nachprüfen kann.
    var stop;
    if (after) {
      stop = text.search(/[\r\n]/);
      if (stop >= 0) return text.slice(0, stop);
    } else {
      stop = Math.max(text.lastIndexOf('\n'), text.lastIndexOf('\r'));
      if (stop >= 0) return text.slice(stop + 1).slice(-CONTEXT_CHARS);
    }
    try {
      var p = para;
      while (text.length < CONTEXT_CHARS) {
        p = after ? p.Get_DocumentNext && p.Get_DocumentNext() : p.Get_DocumentPrev && p.Get_DocumentPrev();
        var t = p && p.IsParagraph && p.IsParagraph() ? paragraphText(p) : null;
        if (t == null || /[\r\n]/.test(t)) {
          // Tabelle, Seitenumbruch o. Ä.: Hier endet der Ausschnitt. Ein \n lässt den Schritt dorthin
          // zu; danach wird neu gefüllt. Nur am Anfang/Ende des Dokuments geht es nicht weiter.
          if (p || para.Parent !== d) text = after ? text + '\n' : '\n' + text;
          break;
        }
        text = after ? text + '\n' + t : t + '\n' + text;
      }
    } catch (e) {}
    return after ? text.slice(0, CONTEXT_CHARS) : text.slice(-CONTEXT_CHARS);
  }

  function seedTypingContext(ctx) {
    try {
      if (ctx.IsComposition) return;
      var text = textBeforeCursor();
      // null: Markierung o. Ä. – dann auch kein Text dahinter
      var tail = text == null ? '' : textAroundCursor(true);
      if (text == null) text = '';
      if (tail == null) tail = '';
      var area = ctx.HtmlArea;
      ctx.Text = text;
      ctx.TextBeforeComposition = '';
      if (!area || area.value !== text + tail) {
        areaTail = tail;
        ctx.setAreaValue(text);
      }
      areaTail = tail;
      if (area && area.setSelectionRange && document.activeElement === area) {
        area.setSelectionRange(text.length, text.length);
      }
    } catch (e) {}
  }

