  // ==== inject/06-verlauf.js: Rückgängig/Wiederholen für die Titelleiste der App.
  /** Rückgängig/Wiederholen aus der Titelleiste der App; deren Zustand wird an die App gemeldet. */
  function installHistory() {
    window.__officedraxHistory = function (dir) {
      var a = window.Asc && Asc.editor;
      if (!a) return;
      try {
        if (dir === 'redo') {
          if (typeof a.asc_Redo === 'function') a.asc_Redo();
          else a.Redo();
        } else if (typeof a.asc_Undo === 'function') a.asc_Undo();
        else a.Undo();
      } catch (e) {}
      setTimeout(report, 60);
    };
    var last = '';
    function report() {
      var a = window.Asc && Asc.editor;
      if (!a || !a.isDocumentLoadComplete) return;
      var u = false;
      var r = false;
      try {
        u = !!a.asc_getCanUndo();
        r = !!a.asc_getCanRedo();
      } catch (e) {}
      var key = u + ',' + r;
      if (key === last) return;
      last = key;
      historyState.undo = u;
      historyState.redo = r;
      try {
        var n = window.top.OfficeDraxNative;
        if (n) n.onEvent('history', JSON.stringify({ undo: u, redo: r }));
      } catch (e) {}
    }
    every(report, 350);
  }
  var historyState = { undo: false, redo: false };

