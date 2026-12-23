  // ==== inject/09-pdf-bild.js: PDF: Bild (Unterschrift) einfügen.
  /**
   * Mitte des sichtbaren Ausschnitts als Anteile (0…1) der ungedrehten Seite. Der Ausschnitt wird auf
   * dem Bildschirm bestimmt und dann zurückgedreht (getViewingRect der Engine tut das nicht immer).
   */
  function visibleMiddle(viewer, page, rot) {
    var pg = viewer.drawingPages && viewer.drawingPages[page];
    if (!pg || !(pg.W > 0) || !(pg.H > 0)) return { x: 0.5, y: 0.5 };
    var side = rot === 90 || rot === 270;
    function middle(start, size, view) {
      var a = Math.max(0, -start);
      var b = Math.min(size, view - start);
      return b > a ? (a + b) / 2 / size : 0.5;
    }
    var x = middle(pg.X - (viewer.scrollX || 0), side ? pg.H : pg.W, viewer.width);
    var y = middle(pg.Y - (viewer.scrollY || 0), side ? pg.W : pg.H, viewer.height);
    if (rot === 90) return { x: y, y: 1 - x };
    if (rot === 180) return { x: 1 - x, y: 1 - y };
    if (rot === 270) return { x: 1 - y, y: x };
    return { x: x, y: y };
  }

  /**
   * PDF: Bild (Unterschrift) als Objekt auf der aktuellen Seite einfügen – mittig im sichtbaren
   * Ausschnitt, gut 1/3 der Seitenbreite. Es ist danach ausgewählt und lässt sich mit dem Finger
   * verschieben und an den Ecken skalieren. Beim Speichern wird es Teil der PDF-Seite.
   */
  function insertPdfImage(src, done) {
    done = done || function () {};
    try {
      var a = window.Asc && Asc.editor;
      var doc = a && a.getPDFDoc && a.getPDFDoc();
      if (!doc || !a.ImageLoader) return done(false, 'Dokument ist noch nicht bereit.');
      if (a.asc_StopInkDrawer) a.asc_StopInkDrawer();
      a.ImageLoader.LoadImagesWithCallback(
        [src],
        function () {
          try {
            var img = a.ImageLoader.LoadImage(src, 1);
            if (!img || !img.Image || !img.Image.width) return done(false, 'Bild konnte nicht gelesen werden.');
            var viewer = doc.Viewer;
            var page = viewer.currentPage || 0;
            var pageW = doc.GetPageWidthMM(page);
            var pageH = doc.GetPageHeightMM(page);
            var ratio = img.Image.height / img.Image.width;
            var w = pageW * 0.35;
            var h = w * ratio;
            if (h > pageH * 0.2) {
              h = pageH * 0.2;
              w = h / ratio;
            }
            var rot = (((viewer.getPageRotate ? viewer.getPageRotate(page) : 0) % 360) + 360) % 360;
            var mid = visibleMiddle(viewer, page, rot);
            var cx = mid.x * pageW;
            var cy = mid.y * pageH;
            doc.DoAction(function () {
              doc.BlurActiveObject();
              var obj = new AscPDF.CPdfImage();
              AscFormat.fillImage(obj, img.src, 0, 0, w, h);
              var x = obj.getXfrm();
              x.setOffX(Math.max(0, Math.min(pageW - w, cx - w / 2)));
              x.setOffY(Math.max(0, Math.min(pageH - h, cy - h / 2)));
              if (rot) x.setRot((-rot * Math.PI) / 180);
              doc.AddDrawing(obj, page);
              doc.SetMouseDownObject(obj);
              obj.select(doc.GetController(), page);
            }, AscDFH.historydescription_Presentation_AddFlowImage);
            done(true);
          } catch (e) {
            done(false, String(e && e.message ? e.message : e));
          }
        },
        [],
      );
    } catch (e) {
      done(false, String(e && e.message ? e.message : e));
    }
  }

