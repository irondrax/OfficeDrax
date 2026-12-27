package de.irondrax.officedrax

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Überschreibt eine Datei mit Netz: Vorher wird der alte Inhalt gesichert. Bricht das Schreiben ab
 * (Speicher voll, Verbindung weg …), wird er zurückgeschrieben – das Original bleibt nie halb fertig.
 */
object SafeWrite {
    enum class Result {
        OK,

        /** Nichts verändert: keine Schreibrechte oder keine Sicherung möglich. */
        UNTOUCHED,

        /** Schreiben abgebrochen, alter Inhalt wiederhergestellt. */
        RESTORED,

        /** Schreiben abgebrochen, Wiederherstellen ging auch nicht. */
        BROKEN,
    }

    /**
     * [read] öffnet den alten Inhalt, [outputs] sind die Schreibwege in der Reihenfolge der Versuche.
     * [requireBackup] = false für frisch angelegte Dateien, in denen es nichts zu schützen gibt.
     * [onReplaced] bekommt nach Erfolg den alten Inhalt (für „Ältere Versionen“).
     */
    fun replace(
        source: File,
        backup: File,
        requireBackup: Boolean,
        read: () -> InputStream?,
        outputs: List<() -> OutputStream?>,
        onReplaced: ((File) -> Unit)? = null,
    ): Result {
        val saved = try {
            backup.parentFile?.mkdirs()
            val input = read() ?: throw IOException("Datei nicht lesbar")
            input.use { i -> backup.outputStream().use { i.copyTo(it) } }
            true
        } catch (_: Exception) {
            false
        }
        try {
            if (!saved && requireBackup) return Result.UNTOUCHED
            var touched = false
            if (write(source, outputs) { touched = true }) {
                if (saved) onReplaced?.invoke(backup)
                return Result.OK
            }
            if (!touched) return Result.UNTOUCHED
            return if (saved && write(backup, outputs) {}) Result.RESTORED else Result.BROKEN
        } finally {
            backup.delete()
        }
    }

    private fun write(source: File, outputs: List<() -> OutputStream?>, onOpened: () -> Unit): Boolean {
        for (open in outputs) {
            try {
                val out = open() ?: continue
                onOpened()
                out.use { o ->
                    source.inputStream().use { it.copyTo(o) }
                    o.flush()
                    // Manche Anbieter kürzen nicht: Reste einer längeren alten Fassung abschneiden
                    (o as? FileOutputStream)?.let { f -> runCatching { f.channel.truncate(source.length()) } }
                }
                return true
            } catch (_: SecurityException) {
                return false
            } catch (_: Exception) {
                // nächster Schreibweg
            }
        }
        return false
    }
}
