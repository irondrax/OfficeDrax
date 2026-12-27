package de.irondrax.officedrax

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Kennwortschutz von Dokumenten: erkennen, entsperren und beim Speichern wieder anlegen. Die Engine
 * bekommt immer nur die entsperrte Fassung (im privaten Zwischenspeicher der App).
 */
object DocLock {
    enum class State {
        OPEN,

        /** Kennwort nötig – die App kann die Datei damit entsperren. */
        LOCKED,

        /** Kennwortschutz, den die App nicht öffnen kann (DOC/XLS/PPT, OpenDocument). */
        UNSUPPORTED,
    }

    private val OOXML = setOf("docx", "xlsx", "pptx", "docm", "dotx", "dotm", "xlsm", "xltx", "xltm", "pptm", "ppsx", "ppsm", "potx", "potm")

    /** Formate, die sich mit Kennwort speichern lassen. */
    fun canProtect(ext: String): Boolean = ext == "docx" || ext == "xlsx" || ext == "pptx" || ext == "pdf"

    /** Festes Passwort, mit dem Excel schreibgeschützte Mappen verschlüsselt (siehe [MS-OFFCRYPTO]). */
    const val EXCEL_DEFAULT = "VelvetSweatshop"

    /**
     * Schnelle Vorprüfung am Datenstrom: Nur wenn sie anschlägt, lohnt die genaue Prüfung mit [state]
     * (dafür muss die Datei erst kopiert werden).
     */
    fun suspicious(ext: String, open: () -> InputStream?): Boolean = when (ext) {
        "pdf" -> open()?.use { containsEncrypt(it) } ?: false
        "odt", "ods", "odp" -> true
        "doc", "xls", "ppt", in OOXML -> open()?.use { input ->
            val head = ByteArray(8)
            var n = 0
            while (n < 8) {
                val r = input.read(head, n, 8 - n)
                if (r < 0) break
                n += r
            }
            Cfb.isCfb(head)
        } ?: false
        else -> false
    }

    fun state(file: File, ext: String): State = try {
        when {
            ext == "pdf" -> pdfState(file)
            ext in setOf("odt", "ods", "odp") -> if (odfLocked(file)) State.UNSUPPORTED else State.OPEN
            ext in OOXML || ext in setOf("doc", "xls", "ppt") -> officeState(file)
            else -> State.OPEN
        }
    } catch (_: Exception) {
        State.OPEN // beschädigt o. Ä.: der Editor meldet es
    }

    private fun officeState(file: File): State {
        val head = ByteArray(8)
        file.inputStream().use { it.read(head) }
        if (!Cfb.isCfb(head)) return State.OPEN
        val cfb = Cfb.open(file.readBytes())
        return when {
            OfficeCrypto.isProtected(cfb) -> State.LOCKED
            legacyLocked(cfb) -> State.UNSUPPORTED
            else -> State.OPEN
        }
    }

    /** DOC/XLS/PPT mit Kennwort zum Öffnen. */
    private fun legacyLocked(cfb: Cfb): Boolean {
        cfb.read("WordDocument", 32)?.let { fib ->
            return fib.size > 11 && (fib[11].toInt() and 0x01) != 0
        }
        (cfb.read("Workbook", 4096) ?: cfb.read("Book", 4096))?.let { w ->
            var at = 0
            while (at + 4 <= w.size) {
                val id = (w[at].toInt() and 0xFF) or ((w[at + 1].toInt() and 0xFF) shl 8)
                if (id == 0x2F) return true
                if (id == 0x0A) return false
                at += 4 + ((w[at + 2].toInt() and 0xFF) or ((w[at + 3].toInt() and 0xFF) shl 8))
            }
            return false
        }
        cfb.read("Current User", 16)?.let { u ->
            return u.size >= 16 && u[12] == 0xDF.toByte() && u[13] == 0xC4.toByte() && u[14] == 0xD1.toByte() && u[15] == 0xF3.toByte()
        }
        return false
    }

    private fun odfLocked(file: File): Boolean = ZipFile(file).use { zip ->
        val m = zip.getEntry("META-INF/manifest.xml") ?: return false
        zip.getInputStream(m).use { it.readBytes() }.toString(Charsets.UTF_8).contains("encryption-data")
    }

    private fun pdfState(file: File): State {
        // Nur Dateien mit /Encrypt genauer ansehen – alle anderen öffnen ohne Umweg
        if (!file.inputStream().use { containsEncrypt(it) }) return State.OPEN
        return try {
            load(file, "").close()
            State.OPEN // nur Einschränkungen (Drucken o. Ä.), Öffnen ohne Kennwort
        } catch (_: InvalidPasswordException) {
            State.LOCKED
        }
    }

    private fun containsEncrypt(input: InputStream): Boolean {
        val needle = "/Encrypt".toByteArray(Charsets.ISO_8859_1)
        val buf = ByteArray(1 shl 16)
        var hit = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) return false
            for (i in 0 until n) {
                val c = buf[i]
                hit = if (c == needle[hit]) hit + 1 else if (c == needle[0]) 1 else 0
                if (hit == needle.size) return true
            }
        }
    }

    private fun load(file: File, password: String): PDDocument =
        PDDocument.load(file, password, MemoryUsageSetting.setupMixed(32L shl 20).setTempDir(file.absoluteFile.parentFile))

    /** Entsperrte Fassung nach [target] schreiben. false = falsches Kennwort. */
    fun unlock(source: File, target: File, ext: String, password: String): Boolean {
        if (ext == "pdf") {
            val doc = try {
                load(source, password)
            } catch (_: InvalidPasswordException) {
                return false
            }
            doc.use {
                it.isAllSecurityToBeRemoved = true
                it.save(target)
            }
            return true
        }
        target.writeBytes(OfficeCrypto.decrypt(source.readBytes(), password) ?: return false)
        return true
    }

    /** [file] mit Kennwort versehen (ersetzt den Inhalt). */
    fun protect(file: File, ext: String, password: String) {
        require(canProtect(ext))
        val out = File(file.absoluteFile.parentFile, file.name + ".lock")
        try {
            if (ext == "pdf") {
                load(file, "").use { doc ->
                    val policy = StandardProtectionPolicy(password, password, AccessPermission())
                    policy.encryptionKeyLength = 256
                    policy.isPreferAES = true
                    doc.protect(policy)
                    doc.save(out)
                }
            } else {
                out.writeBytes(OfficeCrypto.encrypt(file.readBytes(), password))
            }
            if (!out.renameTo(file)) {
                out.copyTo(file, overwrite = true)
            }
        } finally {
            out.delete()
        }
    }
}
