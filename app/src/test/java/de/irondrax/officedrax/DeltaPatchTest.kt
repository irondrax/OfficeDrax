package de.irondrax.officedrax

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/** Delta-Updates: Patch anwenden, Prüfungen, Zusammenspiel mit scripts/make-delta.py. */
class DeltaPatchTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun sha(b: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun resource(name: String): ByteArray =
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("delta/$name")) { "Testdatei $name fehlt" }
            .use { it.readBytes() }

    /** Baut einen Patch im ODP1-Format aus einer Befehlsliste. */
    private fun patch(
        from: Int,
        size: Long,
        sha256: String,
        magic: String = "ODP1",
        ops: DataOutputStream.() -> Unit,
    ): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(bytes)).use { out ->
            out.write(magic.toByteArray(Charsets.US_ASCII))
            val head = """{"from":$from,"to":${from + 1},"size":$size,"sha256":"$sha256"}""".toByteArray()
            out.writeInt(head.size)
            out.write(head)
            out.ops()
        }
        return bytes.toByteArray()
    }

    private fun DataOutputStream.copy(offset: Long, len: Long) {
        writeByte('C'.code); writeLong(offset); writeLong(len)
    }

    private fun DataOutputStream.literal(b: ByteArray) {
        writeByte('L'.code); writeLong(b.size.toLong()); write(b)
    }

    private fun DataOutputStream.end() = writeByte('E'.code)

    private fun base(content: ByteArray): File = tmp.newFile().apply { writeBytes(content) }

    @Test
    fun kopierenUndNeueBytesErgebenDieNeueDatei() {
        val old = "Hallo Welt, das ist die alte Datei.".toByteArray()
        val expected = "Hallo Welt, das ist NEU.".toByteArray()
        val p = patch(5, expected.size.toLong(), sha(expected)) {
            copy(0, 20) // "Hallo Welt, das ist "
            literal("NEU.".toByteArray())
            end()
        }
        val target = File(tmp.root, "neu.apk")
        var lastProgress = 0L
        val got = DeltaPatch.apply(base(old), ByteArrayInputStream(p), target, 5) { done, _ -> lastProgress = done }
        assertEquals(sha(expected), got)
        assertArrayEquals(expected, target.readBytes())
        assertEquals(expected.size.toLong(), lastProgress)
    }

    @Test
    fun patchVonMakeDeltaPyPasst() {
        // Erzeugt mit: scripts/make-delta.py old.zip new.zip 60 61 delta.odpatch
        val old = resource("old.zip")
        val new = resource("new.zip")
        val target = File(tmp.root, "neu.zip")
        val got = DeltaPatch.apply(base(old), ByteArrayInputStream(resource("delta.odpatch")), target, 60)
        assertEquals(sha(new), got)
        assertArrayEquals(new, target.readBytes())
    }

    @Test
    fun falscheAusgangsversionWirdAbgelehnt() {
        val target = File(tmp.root, "neu.zip")
        expectCorrupt(target) {
            DeltaPatch.apply(base(resource("old.zip")), ByteArrayInputStream(resource("delta.odpatch")), target, 59)
        }
    }

    @Test
    fun ohneVersionspruefungGehtJederPatch() {
        val target = File(tmp.root, "neu.zip")
        DeltaPatch.apply(base(resource("old.zip")), ByteArrayInputStream(resource("delta.odpatch")), target, null)
        assertArrayEquals(resource("new.zip"), target.readBytes())
    }

    @Test
    fun falschePruefsummeLoeschtDasErgebnis() {
        val old = "abcdef".toByteArray()
        val p = patch(1, 3, sha("xyz".toByteArray())) { copy(0, 3); end() }
        val target = File(tmp.root, "neu.apk")
        expectCorrupt(target) { DeltaPatch.apply(base(old), ByteArrayInputStream(p), target, 1) }
    }

    @Test
    fun falscheGroesseWirdErkannt() {
        val old = "abcdef".toByteArray()
        val p = patch(1, 4, sha("abc".toByteArray())) { copy(0, 3); end() }
        expectCorrupt(File(tmp.root, "x")) { DeltaPatch.apply(base(old), ByteArrayInputStream(p), File(tmp.root, "x"), 1) }
    }

    @Test
    fun kopierbereichAusserhalbDerAltenDatei() {
        val old = "abc".toByteArray()
        val p = patch(1, 10, sha(ByteArray(10))) { copy(0, 10); end() }
        expectCorrupt(File(tmp.root, "x")) { DeltaPatch.apply(base(old), ByteArrayInputStream(p), File(tmp.root, "x"), 1) }
    }

    @Test
    fun unbekannterBefehl() {
        val p = patch(1, 1, sha(byteArrayOf(1))) { writeByte('X'.code) }
        expectCorrupt(File(tmp.root, "x")) { DeltaPatch.apply(base(byteArrayOf(1)), ByteArrayInputStream(p), File(tmp.root, "x"), 1) }
    }

    @Test
    fun abgeschnittenerPatch() {
        val full = patch(1, 4, sha("abcd".toByteArray())) { literal("abcd".toByteArray()); end() }
        // Ohne Ende-Befehl und ohne Rest der Daten
        val raw = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(raw)).use { out ->
            out.write("ODP1".toByteArray())
            val head = """{"from":1,"size":4,"sha256":"${sha("abcd".toByteArray())}"}""".toByteArray()
            out.writeInt(head.size); out.write(head)
            out.writeByte('L'.code); out.writeLong(4); out.write("ab".toByteArray())
        }
        assertTrue(full.isNotEmpty())
        expectCorrupt(File(tmp.root, "x")) {
            DeltaPatch.apply(base(byteArrayOf()), ByteArrayInputStream(raw.toByteArray()), File(tmp.root, "x"), 1)
        }
    }

    @Test
    fun keinOfficeDraxPatch() {
        val p = patch(1, 0, sha(ByteArray(0)), magic = "ZIP!") { end() }
        expectCorrupt(File(tmp.root, "x")) { DeltaPatch.apply(base(byteArrayOf()), ByteArrayInputStream(p), File(tmp.root, "x"), 1) }
        // gar nicht gzip
        expectCorrupt(File(tmp.root, "y")) {
            DeltaPatch.apply(base(byteArrayOf()), ByteArrayInputStream("kein gzip".toByteArray()), File(tmp.root, "y"), 1)
        }
    }

    private fun expectCorrupt(target: File, block: () -> Unit) {
        try {
            block()
            fail("Patch hätte abgelehnt werden müssen")
        } catch (_: DeltaPatch.CorruptPatchException) {
            assertFalse("Unfertige Datei muss gelöscht werden", target.exists())
        }
    }
}
