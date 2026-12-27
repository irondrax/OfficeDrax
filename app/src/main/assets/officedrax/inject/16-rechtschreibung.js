  // ==== inject/16-rechtschreibung.js: Rechtschreibung: Sprache (Deutsch/Englisch) je Absatz erkennen.
  // ---------------------------------------------------------------- Rechtschreibung

  /**
   * Die Engine prüft jedes Wort in der Sprache, die im Dokument steht. Die stimmt oft nicht (viele
   * Programme schreiben immer „Englisch“ hinein) – dann wäre ein deutscher Text komplett rot. Darum
   * wird jedes Wort in beiden Sprachen geprüft; für den Absatz zählt die, in der mehr Wörter stimmen.
   * Bei Gleichstand gilt die Sprache des Dokuments.
   */
  function installSpelling() {
    if ((kind !== 'word' && kind !== 'slide') || !design.spell || !window.Worker) return;
    var GERMAN = { 1031: 1, 4103: 1, 3079: 1, 2055: 1, 5127: 1 };
    var ENGLISH = { 1033: 1, 4105: 1, 2057: 1, 3081: 1, 5129: 1, 6153: 1, 7177: 1 };
    // Deutsch bzw. Englisch des Geräts, sonst Deutschland/USA
    var german = 1031;
    var english = 1033;
    try {
      var lang = new URLSearchParams(window.top.location.search).get('lang') || '';
      german = { 'de-AT': 3079, 'de-CH': 2055, 'de-LI': 5127 }[lang] || german;
      english = /^en-(GB|IE|AU|NZ|ZA)$/.test(lang) ? 2057 : english;
    } catch (e) {}
    function other(id) {
      return GERMAN[id] ? english : ENGLISH[id] ? german : id;
    }

    var verdict = Object.create(null); // Absatz → true: andere Sprache als im Dokument angegeben
    var votes = {}; // Absatz → { Wort: 0/1 } – stimmt nur in der angegebenen (0) bzw. nur in der anderen Sprache (1)
    var counts = {}; // Absatz → [Anzahl 0, Anzahl 1] der Wörter, die noch im Absatz stehen
    var total = [0, 0]; // dasselbe für das ganze Dokument – für Absätze ohne eindeutige Wörter
    var answered = {}; // Absatz → zuletzt verwendete Sprache
    var mixed = {}; // Absätze, deren frühere Wörter noch nach der anderen Sprache beurteilt sind
    var ignored = {}; // Absatz → { Wort: true } – mit „Auslassen“ übergangen
    var recheckTimer = 0;
    function useOther(id) {
      return id in verdict ? verdict[id] : total[1] > total[0];
    }

    /** Absätze, die noch nach der falschen Sprache beurteilt wurden, neu prüfen lassen. */
    function recheckLater() {
      clearTimeout(recheckTimer);
      recheckTimer = setTimeout(function () {
        try {
          Object.keys(answered).forEach(function (id) {
            if (!mixed[id] && answered[id] === useOther(id)) return;
            delete mixed[id];
            delete answered[id];
            var para = AscCommon.g_oTableId.Get_ById(id);
            if (!para || !para.RestartSpellCheck) return;
            para.SpellChecker.Words = {}; // Zwischenspeicher der Engine: alte Ergebnisse verwerfen
            para.RestartSpellCheck();
          });
        } catch (e) {}
      }, 1200);
    }

    /** Wort ohne Satzzeichen am Rand (die Engine schickt Wörter auch mit Punkt oder Bindestrich). */
    function bare(word) {
      return String(word).replace(/^[^\p{L}\p{N}]+|[^\p{L}\p{N}]+$/gu, '');
    }

    /** Eindeutige Wörter eines Absatzes zählen – nur die, die jetzt noch darin stehen. */
    function count(id) {
      var own = votes[id];
      var para = AscCommon.g_oTableId.Get_ById(id);
      var h = [0, 0];
      var words = {};
      if (para && para.GetText) {
        para.GetText().split(/[^\p{L}\p{M}\p{N}'’\-]+/u).forEach(function (w) {
          words['_' + bare(w)] = true;
        });
      }
      for (var key in own) {
        if (words[key]) h[own[key]]++;
        else delete own[key];
      }
      var before = counts[id] || [0, 0];
      total[0] += h[0] - before[0];
      total[1] += h[1] - before[1];
      counts[id] = h;
      return h;
    }

    /** „Auslassen“ merken: Die Engine vergisst es, sobald der Absatz neu geprüft wird. */
    function watchIgnore() {
      var api = window.Asc && Asc.editor;
      if (!api || api.__officedraxIgnore || !api.asc_ignoreMisspelledWord) return;
      api.__officedraxIgnore = true;
      var original = api.asc_ignoreMisspelledWord;
      api.asc_ignoreMisspelledWord = function (item, all) {
        if (all === false && item) (ignored[item.ParaId] = ignored[item.ParaId] || {})['_' + bare(item.Word)] = true;
        return original.apply(this, arguments);
      };
    }

    /** Anfrage an den Prüfer: Wörter doppelt, einmal je Sprache. */
    function ask(m) {
      if (!m || !m.usrWords || !m.usrLang) return m;
      var out = Object.assign({}, m);
      if (m.type === 'spell') {
        out.odCount = m.usrWords.length;
        out.usrWords = m.usrWords.concat(m.usrWords);
        out.usrLang = m.usrLang.concat(m.usrLang.map(other));
      } else if (m.type === 'suggest' && useOther(m.ParagraphId)) {
        out.usrLang = m.usrLang.map(other);
      }
      return out;
    }

    /** Antwort: die bessere Sprache wählen und auf die ursprünglichen Wörter kürzen. */
    function answer(m) {
      if (!m || m.type !== 'spell' || !m.odCount || !m.usrCorrect) return m;
      var n = m.odCount;
      var a = m.usrCorrect.slice(0, n);
      var b = m.usrCorrect.slice(n);
      var id = m.ParagraphId;
      watchIgnore();
      var own = votes[id] || (votes[id] = {});
      for (var i = 0; i < n; i++) {
        // Wörter, die in beiden Sprachen gleich ausfallen (Zahlen, Namen, Tippfehler), sagen nichts aus
        if (a[i] !== b[i]) own['_' + bare(m.usrWords[i])] = a[i] ? 0 : 1;
      }
      var h = count(id);
      if (h[0] !== h[1]) verdict[id] = h[1] > h[0];
      else if (!h[0]) delete verdict[id];
      var use = useOther(id);
      if (id in answered && answered[id] !== use) mixed[id] = true;
      answered[id] = use;
      recheckLater();
      var out = Object.assign({}, m);
      var skip = ignored[id] || {};
      out.usrCorrect = (use ? b : a).map(function (ok, k) {
        return ok || !!skip['_' + bare(m.usrWords[k])];
      });
      out.usrWords = m.usrWords.slice(0, n);
      out.usrLang = m.usrLang.slice(0, n);
      return out;
    }

    var Original = window.Worker;
    var Wrapped = function (url, options) {
      var w = new Original(url, options);
      if (!/\/spell\/spell\.js/.test(String(url))) return w;
      var post = w.postMessage;
      w.postMessage = function (m) {
        return post.call(w, ask(m));
      };
      Object.defineProperty(w, 'onmessage', {
        configurable: true,
        set: function (fn) {
          w.addEventListener('message', function (e) {
            fn({ data: answer(e.data) });
          });
        },
      });
      return w;
    };
    Wrapped.prototype = Original.prototype;
    window.Worker = Wrapped;
  }

