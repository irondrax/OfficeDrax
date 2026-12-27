package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VersionStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun content(text: String) = File(tmp.root, "c.tmp").apply { writeText(text) }

    @Test
    fun neuesteZuerstUndGetrenntJeDokument() {
        val s = VersionStore(File(tmp.root, "v"))
        assertTrue(s.add("content://a", "Brief.docx", content("eins"), 1000))
        assertTrue(s.add("content://a", "Brief.docx", content("zwei"), 2000))
        assertTrue(s.add("content://b", "Liste.xlsx", content("drei"), 1500))
        assertEquals(listOf("zwei", "eins"), s.list("content://a").map { it.file.readText() })
        assertEquals(listOf("drei"), s.list("content://b").map { it.file.readText() })
        assertFalse(s.has("content://c"))
        assertEquals(12L, s.totalBytes())
    }

    @Test
    fun gleicherInhaltNurEinmal() {
        val s = VersionStore(File(tmp.root, "v"))
        s.add("u", "a.docx", content("x"), 1)
        s.add("u", "a.docx", content("x"), 2)
        assertEquals(1, s.list("u").size)
        s.add("u", "a.docx", content("y"), 3)
        s.add("u", "a.docx", content("x"), 4)
        assertEquals(listOf("x", "y", "x"), s.list("u").map { it.file.readText() })
    }

    @Test
    fun gleicheZeitUeberschreibtNichts() {
        val s = VersionStore(File(tmp.root, "v"))
        s.add("u", "a.docx", content("eins"), 5)
        s.add("u", "a.docx", content("zwei"), 5)
        assertEquals(listOf("zwei", "eins"), s.list("u").map { it.file.readText() })
    }

    @Test
    fun aeltesteFallenWeg() {
        val s = VersionStore(File(tmp.root, "v"), perDocument = 3, maxBytes = 1000)
        for (i in 1..5) s.add("u", "a.docx", content("Fassung $i"), i.toLong())
        assertEquals(listOf("Fassung 5", "Fassung 4", "Fassung 3"), s.list("u").map { it.file.readText() })
        // Gesamtgrenze: das Älteste über alle Dokumente hinweg
        for (i in 1..5) s.add("x$i", "b.docx", content("$i".repeat(240)), 10L + i)
        assertTrue(s.totalBytes() <= 1000)
        assertTrue(s.has("x5"))
        assertFalse(s.has("u"))
        assertFalse("zu groß", s.add("g", "g.docx", content("z".repeat(300)), 99))
        s.clear()
        assertEquals(0L, s.totalBytes())
    }

    @Test
    fun sicherungBeimUeberschreiben() {
        val s = VersionStore(File(tmp.root, "v"))
        val target = File(tmp.root, "t").apply { writeText("alt") }
        val source = File(tmp.root, "s").apply { writeText("neu") }
        val r = SafeWrite.replace(source, File(tmp.root, "b"), true, { target.inputStream() }, listOf({ target.outputStream() })) {
            s.add("t", "t.docx", it, 1)
        }
        assertEquals(SafeWrite.Result.OK, r)
        assertEquals("neu", target.readText())
        assertEquals("alt", s.list("t").single().file.readText())
    }
}
