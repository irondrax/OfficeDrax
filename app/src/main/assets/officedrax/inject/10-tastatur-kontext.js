  // ==== inject/10-tastatur-kontext.js: Tastatur-Kontext (Wortvorschläge, Autokorrektur der Tastatur).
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

