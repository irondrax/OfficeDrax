package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Automatische Sicherungen: ablegen, ersetzen, auflisten, löschen. */
class RecoveryStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun content(text: String): File = tmp.newFile().apply { writeText(text) }

    @Test
    fun ablegenUndErsetzen() {
        val store = RecoveryStore(File(tmp.root, "r"))
        assertTrue(store.put("a", "Brief.doc", "content://x/1", "docx", content("eins"), 1))
        assertTrue(store.put("a", "Brief.doc", "content://x/1", "docx", content("zwei"), 2))
        val e = store.get("a")!!
        assertEquals("zwei", e.file.readText())
        assertEquals("Brief.doc", e.name)
        assertEquals("content://x/1", e.uri)
        assertEquals("docx", e.ext)
        assertEquals(1, store.pending(emptySet()).size)
    }

    @Test
    fun auflistenOhneOffeneDokumente() {
        val store = RecoveryStore(File(tmp.root, "r"))
        store.put("a", "A.docx", null, "docx", content("a"), 1)
        store.put("b", "B.pdf", null, "pdf", content("b"), 3)
        store.put("c", "C.xlsx", null, "xlsx", content("c"), 2)
        assertEquals(listOf("b", "a"), store.pending(setOf("c")).map { it.id })
        assertNull(store.get("a")!!.uri)
        store.remove("a")
        assertNull(store.get("a"))
        assertEquals(listOf("b", "c"), store.pending(emptySet()).map { it.id })
    }

    @Test
    fun ungueltigesWirdAbgelehnt() {
        val store = RecoveryStore(File(tmp.root, "r"))
        assertFalse(store.put("../x", "A.docx", null, "docx", content("a")))
        assertFalse(store.put("leer", "A.docx", null, "docx", content("")))
        assertNull(store.get("../x"))
        assertTrue(store.pending(emptySet()).isEmpty())
    }
}
