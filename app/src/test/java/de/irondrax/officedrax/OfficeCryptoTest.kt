package de.irondrax.officedrax

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.Random

/** Kennwortschutz von DOCX/XLSX/PPTX: lesen, schreiben, falsches Kennwort. */
class OfficeCryptoTest {
    private fun res(name: String) = javaClass.getResourceAsStream("/lock/$name")!!.readBytes()

    @Test
    fun liestFremdeDatei() {
        val data = res("agile.xlsx")
        assertTrue(OfficeCrypto.isProtected(Cfb.open(data)))
        assertArrayEquals(res("plain.xlsx"), OfficeCrypto.decrypt(data, "test123"))
        assertNull(OfficeCrypto.decrypt(data, "falsch"))
    }

    @Test
    fun hinUndZurueckInAllenGroessen() {
        // Grenzen: Ministrom (4096), Blockgröße, viele FAT-Sektoren, DIFAT (> 7 MB)
        for (n in listOf(1, 15, 16, 4080, 4088, 4095, 4096, 4097, 70_000, 9_000_000)) {
            val plain = ByteArray(n).also { Random(n.toLong()).nextBytes(it) }
            val locked = OfficeCrypto.encrypt(plain, "Pässwort €1")
            assertTrue(Cfb.isCfb(locked))
            assertArrayEquals("Größe $n", plain, OfficeCrypto.decrypt(locked, "Pässwort €1"))
        }
        assertNull(OfficeCrypto.decrypt(OfficeCrypto.encrypt(ByteArray(100), "a"), "b"))
    }

    @Test
    fun beschaedigteDateienBrechenSauberAb() {
        val data = res("agile.xlsx")
        assertFalse(Cfb.isCfb(res("plain.xlsx")))
        for (n in listOf(8, 400, 600, 1500, data.size / 2)) {
            try {
                OfficeCrypto.decrypt(data.copyOf(n), "test123")
            } catch (_: IOException) {
            }
        }
    }

    /** Für die Gegenprobe mit einem fremden Programm (nur lokal, -Dout=…). */
    @Test
    fun schreibtGegenprobe() {
        val out = System.getProperty("out") ?: return
        File(out, "eigen.xlsx").writeBytes(OfficeCrypto.encrypt(res("plain.xlsx"), "Geheim ä1"))
        File(out, "eigen-gross.bin").writeBytes(OfficeCrypto.encrypt(ByteArray(9_000_000) { (it % 251).toByte() }, "Geheim ä1"))
        assertEquals(true, File(out, "eigen.xlsx").exists())
    }
}
