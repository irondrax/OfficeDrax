  // ==== inject/17-pdf-formulare.js: PDF: Formulare ausfüllen.
  /**
   * Die Engine setzt „Bearbeiten erlaubt“ mit „Formular gestalten“ gleich: Ein Tippen wählt das Feld
   * nur als Objekt aus. Hier gilt das nur, solange „PDF bearbeiten“ eingeschaltet ist – sonst werden
   * die Felder ausgefüllt.
   */
  function pdfDesigning() {
    try {
      return !!PDFE.getController('Main').appOptions.isPDFEdit;
    } catch (e) {
      return false;
    }
  }
  function pdfDoc() {
    var a = window.Asc && Asc.editor;
    return (a && a.getPDFDoc && a.getPDFDoc()) || null;
  }

  function installPdfForms() {
    var ready = false;
    var designing = false;
    /** Umschalten zwischen Ausfüllen und Gestalten: Rahmen und Griffe der Felder weg bzw. neu anlegen. */
    function apply(doc) {
      (doc.widgets || []).forEach(function (w) {
        w.SetEditMode(designing);
        w.AddToRedraw();
      });
    }
    var timer = setInterval(function () {
      try {
        var doc = pdfDoc();
        if (ready || !doc || !window.AscPDF || !window.Common || !Common.NotificationCenter) return;
        ready = true;
        clearInterval(timer);
        var api = Asc.editor;
        designing = pdfDesigning();
        AscPDF.CPDFDoc.prototype.IsEditFieldsMode = api.IsEditFieldsMode = function () {
          return designing && Asc.editor.canEdit();
        };
        // Tippen: Die Engine meldet beim ersten Nachfragen nach neuem Text kurz „Schrift nicht bereit“ und
        // verwirft dann die Eingabe – bei schnellem Schreiben das ganze Wort. Nachfragen genügt.
        var textController = AscPDF.CPDFDoc.prototype.getTextController;
        AscPDF.CPDFDoc.prototype.getTextController = function () {
          var c = textController.call(this);
          var f = this.activeForm;
          if (!c && f && f.IsCanEditText && f.IsCanEditText()) c = textController.call(this);
          return c;
        };
        apply(doc);
        Common.NotificationCenter.on('pdf:mode-changed', function () {
          var now = pdfDesigning();
          if (now === designing) return;
          var d = pdfDoc();
          if (!d) return;
          d.BlurActiveObject(); // Eingabe im alten Modus abschließen
          designing = now;
          apply(d);
        });
      } catch (e) {
        console.warn('PDF-Formulare: ' + e);
      }
    }, 100);
    // Öffnet sich die Tastatur, muss das Feld darüber sichtbar bleiben.
    window.addEventListener('resize', function () {
      setTimeout(showActiveField, 350);
    });
  }

  /** Angefangenes Wort der Tastatur ins bisherige Feld übernehmen, bevor ein anderes angetippt wird. */
  function finishPdfWord() {
    try {
      var ctx = AscCommon.g_inputContext;
      if (ctx.IsComposition) ctx.apiCompositeEnd();
    } catch (e) {}
  }

  /** Ausfüllbares Feld an dieser Stelle: {field, text: Tastatur nötig, list: Auswahlliste zeigen} oder null. */
  function pdfFieldAt(viewer, x, y) {
    var doc = pdfDoc();
    if (!doc || pdfDesigning() || !Asc.editor.canEdit()) return null;
    var p = viewer.getPageByCoords(x, y);
    var f = p && viewer.getPageFieldByCoords(p.x, p.y, p.index);
    if (!f || f.IsReadOnly()) return null;
    var T = AscPDF.FIELD_TYPES;
    var type = f.GetType();
    if (type === T.text) return { field: f, text: true, list: false };
    if (type !== T.combobox) return { field: f, text: false, list: false };
    // Auswahlliste: überall antippbar (der Pfeil ist für Finger zu klein). Darf man auch selbst
    // schreiben, öffnet nur der rechte Rand die Liste.
    var edge = viewer.getPageByCoords(x + 40, y);
    var list = !!(f.GetOptions() || []).length && (!f.IsEditable() || edge.x > f.GetRect()[2]);
    return { field: f, text: !list && f.IsEditable(), list: list };
  }

  /** Auswahlliste des Felds zeigen (falls die Engine sie nicht schon über den Pfeil geöffnet hat). */
  function showFieldList(field, x, y) {
    var doc = pdfDoc();
    if (!doc || doc.activeForm !== field) return;
    var open = [].some.call(document.querySelectorAll('.dropdown-menu'), function (m) {
      return m.offsetHeight > 0;
    });
    if (!open) Asc.editor.sendEvent('asc_onShowPDFFormsActions', field, x, y);
  }

  /** Aktives Textfeld in den sichtbaren Bereich holen. */
  function showActiveField() {
    try {
      var doc = pdfDoc();
      var f = doc && !pdfDesigning() && doc.activeForm;
      if (!f || !f.IsInForm()) return;
      var v = doc.Viewer;
      var pg = v.drawingPages[f.GetPage()];
      var r = f.GetRect();
      var k = (pg.H / doc.GetPageHeightMM(f.GetPage())) * (25.4 / 72); // Punkte → Pixel
      var top = pg.Y + r[1] * k - v.scrollY;
      var bottom = pg.Y + r[3] * k - v.scrollY;
      if (top >= 0 && bottom <= v.height) return;
      v.m_oScrollVerApi.scrollToY(Math.max(0, pg.Y + r[1] * k - v.height / 3));
    } catch (e) {}
  }

