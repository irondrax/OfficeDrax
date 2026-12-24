  // ==== inject/99-start.js: Start: alles installieren (muss zuletzt kommen).
  // Erst ganz am Ende starten – alle Konstanten oben müssen bereits definiert sein.
  if (isEditorPage) installConfigHook();
  if (isVendorFrame) {
    if (kind !== 'cell') removeScrollbars();
    installSpelling();
    installVendorTweaks();
  }
})();
