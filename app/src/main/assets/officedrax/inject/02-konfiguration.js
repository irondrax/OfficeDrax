  // ==== inject/02-konfiguration.js: Editor-Konfiguration (DocsAPI) für die App anpassen.
  // ---------------------------------------------------------------- Editor-Konfiguration

  /**
   * Fängt "new DocsAPI.DocEditor(id, config)" ab und reduziert die Oberfläche
   * über die offiziellen OnlyOffice-Optionen (customization.layout …).
   */
  function installConfigHook() {
    var current;
    try {
      Object.defineProperty(window, 'DocsAPI', {
        configurable: true,
        get: function () {
          return current;
        },
        set: function (value) {
          current = value;
          hookDocEditor(value);
        },
      });
    } catch (e) {}
  }

  function hookDocEditor(api) {
    if (!api || typeof api !== 'object' || api.__officedraxHooked) return;
    api.__officedraxHooked = true;
    var original;
    Object.defineProperty(api, 'DocEditor', {
      configurable: true,
      get: function () {
        return original;
      },
      set: function (fn) {
        if (typeof fn !== 'function') {
          original = fn;
          return;
        }
        original = new Proxy(fn, {
          construct: function (target, args, newTarget) {
            args[1] = patchConfig(args[1]);
            return Reflect.construct(target, args, newTarget);
          },
          apply: function (target, self, args) {
            args[1] = patchConfig(args[1]);
            return Reflect.apply(target, self, args);
          },
        });
      },
    });
  }

  function assign(target, source) {
    target = target && typeof target === 'object' ? target : {};
    for (var k in source) target[k] = source[k];
    return target;
  }

  function patchConfig(config) {
    try {
      if (!config || !config.editorConfig) return config;
      var type = config.documentType;
      var c = (config.editorConfig.customization = config.editorConfig.customization || {});
      var layout = (c.layout = c.layout && typeof c.layout === 'object' ? c.layout : {});
      layout.leftMenu = false; // Suche sitzt oben im Kopf
      layout.rightMenu = false;
      c.features = assign(c.features, {
        featuresTips: false,
        // Rechtschreibung (Word, PowerPoint): Schalter in den Einstellungen der App
        spellcheck: { mode: design.spell && (type === 'word' || type === 'slide'), change: false },
      });
      c.compactHeader = true;
      c.compactToolbar = false; // true würde die Leiste ganz einklappen
      c.toolbarHideFileName = true;
      c.hideRulers = true;
      c.hideNotes = true;
      if (design.theme) c.uiTheme = design.theme;
      layout.header = { users: false, save: false, editMode: false, user: false };
      // Untere Leiste: nur in Tabellen bleibt sie (Blattregister), siehe CSS unten.
      layout.statusBar = type === 'cell' ? { textLang: false, docLang: false, actionStatus: false } : false;
      layout.toolbar = {
        file: false,
        home: { mailmerge: false },
        collaboration: false,
        protect: false,
        plugins: false,
        draw: type === 'pdf', // PDF: Stift & Textmarker
        references: true,
        save: false,
        view: type === 'word' ? { navigation: false } : true,
      };
    } catch (e) {
      console.warn('[OfficeDrax] Konfiguration nicht angepasst', e);
    }
    return config;
  }

