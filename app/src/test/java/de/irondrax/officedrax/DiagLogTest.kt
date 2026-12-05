package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fehlerbericht: keine Dateinamen/Pfade, begrenzte Länge. */
class DiagLogTest {

    @Test
    fun dateinamenUndPfadeWerdenEntfernt() {
        val s = DiagLog.sanitize(
            "Fehler beim Öffnen von Geometriearbeit Nr1.docx unter /storage/emulated/0/Download/Geometriearbeit Nr1.docx " +
                "und content://com.android.providers/document/42 (/__doc/0f1e2d3c-aaaa-bbbb)",
            listOf("Geometriearbeit Nr1.docx", "Geometriearbeit Nr1"),
        )
        assertFalse(s, s.contains("Geometriearbeit"))
        assertFalse(s, s.contains("Download"))
        assertFalse(s, s.contains("providers"))
        assertFalse(s, s.contains("0f1e2d3c"))
        assertTrue(s, s.contains("<Datei>"))
        assertTrue(s, s.startsWith("Fehler beim Öffnen von"))
    }

    @Test
    fun kurzeNamenWerdenNichtUeberallErsetzt() {
        // Ein Dateiname „a.b“ darf nicht jedes „a“ im Text ersetzen
        assertEquals("abc", DiagLog.sanitize("abc", listOf("a")))
    }

    @Test
    fun nurDieLetztenEreignisseOhneWiederholungen() {
        val lines = (1..100).map { "2026-01-01 00:00:${it % 60}  Ereignis $it" }
        val out = DiagLog.trimLines(lines, 60)
        assertEquals(60, out.size)
        assertTrue(out.last().endsWith("Ereignis 100"))
        val rep = listOf("t1  Skriptfehler: x", "t2  Skriptfehler: x", "t3  Skriptfehler: y", "t4  Skriptfehler: x")
        assertEquals(listOf("t1  Skriptfehler: x", "t3  Skriptfehler: y", "t4  Skriptfehler: x"), DiagLog.trimLines(rep, 10))
    }
}
