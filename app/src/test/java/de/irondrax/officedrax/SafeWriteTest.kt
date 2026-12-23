package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream

/** Überschreiben mit Netz: Das Original darf nie halb fertig zurückbleiben. */
class SafeWriteTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val old = "alter Inhalt, ziemlich lang".repeat(1000)
    private val new = "neu".repeat(5000)

    private fun file(name: String, text: String): File = tmp.newFile(name).apply { writeText(text) }

    /** Bricht nach [limit] Bytes ab, wie bei vollem Speicher. */
    private fun failing(target: File, limit: Int): OutputStream = object : FilterOutputStream(target.outputStream()) {
        var n = 0
        override fun write(b: ByteArray, off: Int, len: Int) {
            n += len
            if (n > limit) {
                out.write(b, off, len / 2)
                throw IOException("Speicher voll")
            }
            out.write(b, off, len)
        }
    }

    @Test
    fun ueberschreibt() {
        val target = file("t", old)
        val backup = File(tmp.root, "b")
        val r = SafeWrite.replace(file("s", new), backup, true, { target.inputStream() }, listOf({ target.outputStream() }))
        assertEquals(SafeWrite.Result.OK, r)
        assertEquals(new, target.readText())
        assertFalse(backup.exists())
    }

    @Test
    fun abbruchStelltOriginalWiederHer() {
        val target = file("t", old)
        var opened = 0
        val r = SafeWrite.replace(
            file("s", new), File(tmp.root, "b"), true, { target.inputStream() },
            listOf({ if (opened++ == 0) failing(target, 100) else target.outputStream() }),
        )
        assertEquals(SafeWrite.Result.RESTORED, r)
        assertEquals(old, target.readText())
    }

    @Test
    fun ohneRechteBleibtAllesWieEsIst() {
        val target = file("t", old)
        val r = SafeWrite.replace(
            file("s", new), File(tmp.root, "b"), true, { target.inputStream() }, listOf({ throw SecurityException() }),
        )
        assertEquals(SafeWrite.Result.UNTOUCHED, r)
        assertEquals(old, target.readText())
    }

    @Test
    fun ohneSicherungWirdNichtUeberschrieben() {
        val target = file("t", old)
        val r = SafeWrite.replace(
            file("s", new), File(tmp.root, "b"), true, { throw IOException() }, listOf({ target.outputStream() }),
        )
        assertEquals(SafeWrite.Result.UNTOUCHED, r)
        assertEquals(old, target.readText())
    }

    @Test
    fun neueDateiBrauchtKeineSicherung() {
        val target = File(tmp.root, "t")
        val r = SafeWrite.replace(
            file("s", new), File(tmp.root, "b"), false, { throw IOException() }, listOf({ target.outputStream() }),
        )
        assertEquals(SafeWrite.Result.OK, r)
        assertEquals(new, target.readText())
    }
}
