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
    var hits = {}; // Absatz → [Wörter, die nur in der angegebenen, nur in der anderen Sprache stimmen]
    var total = [0, 0]; // dasselbe für das ganze Dokument – für Absätze ohne eindeutige Wörter
    var answered = {}; // Absatz → zuletzt verwendete Sprache
    var recheckTimer = 0;
    function useOther(id) {
      return id in verdict ? verdict[id] : total[1] > total[0];
    }

    /** Absätze, die noch nach der falschen Sprache beurteilt wurden, neu prüfen lassen. */
    function recheckLater() {
      clearTimeout(recheckTimer);
      recheckTimer = setTimeout(function () {
        try {
          var stale = Object.keys(answered).some(function (id) {
            return answered[id] !== useOther(id);
          });
          if (!stale) return;
          hits = {};
          answered = {};
          Asc.editor.asc_restartCheckSpelling();
        } catch (e) {}
      }, 1200);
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
      var h = hits[id] || (hits[id] = [0, 0]);
      for (var i = 0; i < n; i++) {
        // Wörter, die in beiden Sprachen gleich ausfallen (Zahlen, Namen, Tippfehler), sagen nichts aus
        if (a[i] === b[i]) continue;
        h[a[i] ? 0 : 1]++;
        total[a[i] ? 0 : 1]++;
      }
      if (h[0] !== h[1]) verdict[id] = h[1] > h[0];
      answered[id] = useOther(id);
      recheckLater();
      var out = Object.assign({}, m);
      out.usrCorrect = answered[id] ? b : a;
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

