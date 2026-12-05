package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dateiformate: Erkennung, Speicherformat, MIME-Typen. */
class FormatsTest {

    @Test
    fun endungUndName() {
        assertEquals("docx", Formats.ext("Bericht.DOCX"))
        assertEquals("pdf", Formats.ext("a.b.c.pdf"))
        assertEquals("", Formats.ext("ohne-endung"))
        assertEquals("Geometriearbeit Nr1", Formats.baseName("Geometriearbeit Nr1.docx"))
        assertEquals("ohne-endung", Formats.baseName("ohne-endung"))
    }

    @Test
    fun artDerDatei() {
        assertEquals(DocKind.WORD, Formats.kindOf("x.docx"))
        assertEquals(DocKind.WORD, Formats.kindOf("x.DOC"))
        assertEquals(DocKind.WORD, Formats.kindOf("x.pages"))
        assertEquals(DocKind.CELL, Formats.kindOf("x.csv"))
        assertEquals(DocKind.CELL, Formats.kindOf("x.xltx"))
        assertEquals(DocKind.SLIDE, Formats.kindOf("x.ppsx"))
        assertEquals(DocKind.PDF, Formats.kindOf("x.pdf"))
        assertNull(Formats.kindOf("x.zip"))
        assertFalse(Formats.isSupported("bild.png"))
        assertTrue(Formats.isSupported("tabelle.ods"))
    }

    @Test
    fun alteFormateWerdenAlsOoxmlGespeichert() {
        assertEquals("docx", Formats.saveExtFor("doc"))
        assertEquals("xlsx", Formats.saveExtFor("XLS"))
        assertEquals("pptx", Formats.saveExtFor("ppt"))
        assertEquals("docx", Formats.saveExtFor("pages"))
        // Varianten → Grundformat
        assertEquals("docx", Formats.saveExtFor("docm"))
        assertEquals("pptx", Formats.saveExtFor("ppsx"))
        // Rest bleibt
        assertEquals("odt", Formats.saveExtFor("odt"))
        assertEquals("pdf", Formats.saveExtFor("pdf"))
    }

    @Test
    fun engineOeffnetVariantenAlsGrundformat() {
        assertEquals("xlsx", Formats.editorExt("xltx"))
        assertEquals("pptx", Formats.editorExt("potm"))
        assertEquals("docx", Formats.editorExt("docx"))
        assertEquals("doc", Formats.editorExt("doc"))
    }

    @Test
    fun nurAnsichtFuerPages() {
        assertTrue(Formats.isViewOnly("pages"))
        assertFalse(Formats.isViewOnly("docx"))
    }

    @Test
    fun mimeTypenHinUndZurueck() {
        assertEquals("application/pdf", Formats.mimeOfExt("PDF"))
        assertEquals("application/octet-stream", Formats.mimeOfExt("xyz"))
        assertEquals("docx", Formats.extOfMime("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals("csv", Formats.extOfMime("text/comma-separated-values; charset=utf-8"))
        assertEquals("pdf", Formats.extOfMime("application/x-pdf"))
        assertNull(Formats.extOfMime("image/png"))
        assertNull(Formats.extOfMime(null))
        // Jede unterstützte Endung hat einen eigenen MIME-Typ, der zurück zur Endung führt
        for (ext in listOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "pdf", "rtf", "csv", "pages")) {
            assertEquals(ext, Formats.extOfMime(Formats.mimeOfExt(ext)))
        }
        assertTrue(Formats.pickerMimeTypes.contains("application/octet-stream"))
    }

    @Test
    fun mimeTypenDesAppServers() {
        assertEquals("application/wasm", AppServer.mimeFor("sdkjs/common/wasm/x2t/x2t.wasm"))
        assertEquals("application/wasm", AppServer.mimeFor("x2t.wasm.br"))
        assertEquals("text/javascript", AppServer.mimeFor("/sdkjs/word/sdk-all.js"))
        assertEquals("text/html", AppServer.mimeFor("editor.HTML"))
        assertEquals("font/woff2", AppServer.mimeFor("ran-fonts/Geist-Variable.woff2"))
        assertEquals("application/pdf", AppServer.mimeFor("x.pdf"))
        // Schriftdateien der Engine haben keine Endung
        assertEquals("application/octet-stream", AppServer.mimeFor("fonts/103"))
    }
}
