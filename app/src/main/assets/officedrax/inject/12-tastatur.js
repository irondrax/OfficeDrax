  // ==== inject/12-tastatur.js: Bildschirmtastatur nur bei Bedarf.
  // ---------------------------------------------------------------- Tastatur

  /** Die Bildschirmtastatur nur zeigen, wenn ins Dokument getippt wurde. */
  function setKeyboard(enabled) {
    var area = document.getElementById('area_id');
    if (!area) return;
    var mode = enabled ? 'text' : 'none';
    if (area.getAttribute('inputmode') !== mode) area.setAttribute('inputmode', mode);
  }

  /**
   * Eingeklappte Werkzeugleiste („temporärer Reiter“): ist ein Reiter aufgeklappt, klappt eine
   * Berührung außerhalb ihn wieder zu – wie in Desktop-Programmen. Die feste Leiste bleibt.
   */
  function collapseTempToolbar() {
    try {
      var app = window.DE || window.PE || window.SSE || window.PDFE;
      var t = app && app.getController('Toolbar').toolbar;
      if (t && t.isFolded && typeof t.isExpanded === 'function' && t.isExpanded()) t.collapse();
    } catch (e) {}
  }

  /** Ist die Bildschirmtastatur gerade offen? (Die App verkleinert die Ansicht um die Tastatur.) */
  function keyboardOpen() {
    try {
      var top = window.top;
      return top.innerHeight < top.screen.height * 0.62;
    } catch (e) {
      return false;
    }
  }

