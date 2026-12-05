package de.irondrax.officedrax

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Delta-Update anwenden (Format siehe scripts/make-delta.py): Bereiche aus der installierten APK
 * kopieren, neue Bytes aus dem Patch übernehmen; am Ende Größe und SHA-256 prüfen.
 *
 * Format (gzip-komprimiert, Zahlen big-endian):
 *   "ODP1"  u32 Länge  JSON {"from": alt, "to": neu, "size": Bytes, "sha256": hex}
 *   dann Befehle:  'C' u64 Offset u64 Länge  |  'L' u64 Länge + Bytes  |  'E'
 *
 * Bewusst ohne Android-Abhängigkeiten, damit es in Unit-Tests geprüft werden kann.
 */
object DeltaPatch {

    class CorruptPatchException(message: String) : Exception(message)

    /**
     * Baut aus [base] (der installierten APK) und [patch] die neue Datei [target].
     * [requireFrom] = Version, für die der Patch gebaut sein muss (null = nicht prüfen).
     * Liefert die SHA-256 der neuen Datei. Bei jedem Fehler wird [target] gelöscht.
     */
    fun apply(
        base: File,
        patch: InputStream,
        target: File,
        requireFrom: Int?,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): String {
        try {
            return applyInternal(base, patch, target, requireFrom, onProgress)
        } catch (e: CorruptPatchException) {
            target.delete()
            throw e
        } catch (e: EOFException) {
            target.delete()
            throw CorruptPatchException("Patch endet unerwartet")
        } catch (e: java.util.zip.ZipException) {
            target.delete()
            throw CorruptPatchException("Patch ist nicht gzip-komprimiert")
        } catch (e: org.json.JSONException) {
            target.delete()
            throw CorruptPatchException("Kopf des Patches ist ungültig")
        }
    }

    private fun applyInternal(
        base: File,
        patch: InputStream,
        target: File,
        requireFrom: Int?,
        onProgress: (Long, Long) -> Unit,
    ): String {
        DataInputStream(BufferedInputStream(GZIPInputStream(patch, 1 shl 16), 1 shl 16)).use { p ->
            val magic = ByteArray(4)
            p.readFully(magic)
            if (String(magic, Charsets.US_ASCII) != "ODP1") throw CorruptPatchException("Kein OfficeDrax-Patch")
            val headLen = p.readInt()
            if (headLen <= 0 || headLen > 64 * 1024) throw CorruptPatchException("Kopf hat ungültige Länge")
            val head = ByteArray(headLen)
            p.readFully(head)
            val meta = JSONObject(String(head, Charsets.UTF_8))
            if (requireFrom != null && meta.optInt("from") != requireFrom) {
                throw CorruptPatchException("Patch passt nicht zur installierten Version")
            }
            val size = meta.getLong("size")
            val sha = meta.getString("sha256")
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 20)
            var written = 0L
            var lastReport = 0L
            RandomAccessFile(base, "r").use { old ->
                BufferedOutputStream(FileOutputStream(target), 1 shl 20).use { out ->
                    loop@ while (true) {
                        when (p.readUnsignedByte()) {
                            'C'.code -> {
                                val offset = p.readLong()
                                var len = p.readLong()
                                if (offset < 0 || len < 0 || offset + len > old.length()) {
                                    throw CorruptPatchException("Kopierbereich außerhalb der alten Datei")
                                }
                                old.seek(offset)
                                while (len > 0) {
                                    val n = old.read(buf, 0, minOf(len, buf.size.toLong()).toInt())
                                    if (n < 0) throw CorruptPatchException("Alte Datei zu kurz")
                                    out.write(buf, 0, n)
                                    md.update(buf, 0, n)
                                    len -= n
                                    written += n
                                }
                            }
                            'L'.code -> {
                                var len = p.readLong()
                                if (len < 0) throw CorruptPatchException("Negative Länge")
                                while (len > 0) {
                                    val n = p.read(buf, 0, minOf(len, buf.size.toLong()).toInt())
                                    if (n < 0) throw CorruptPatchException("Patch endet unerwartet")
                                    out.write(buf, 0, n)
                                    md.update(buf, 0, n)
                                    len -= n
                                    written += n
                                }
                            }
                            'E'.code -> break@loop
                            else -> throw CorruptPatchException("Unbekannter Befehl")
                        }
                        if (written > size) throw CorruptPatchException("Patch ergibt eine zu große Datei")
                        if (written - lastReport > 4L * 1024 * 1024) {
                            lastReport = written
                            onProgress(written, size)
                        }
                    }
                }
            }
            onProgress(written, size)
            val got = md.digest().joinToString("") { "%02x".format(it) }
            if (written != size || got != sha) throw CorruptPatchException("Prüfsumme stimmt nicht")
            return got
        }
    }
}
