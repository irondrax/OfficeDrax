package de.irondrax.officedrax

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File

/** Dateien im Speicher des Nutzers überschreiben – mit Netz und Versionsablage. */
object DocWriter {
    /**
     * [source] nach [uri] schreiben. [requireBackup] = false für frisch angelegte Dateien. Die bisherige
     * Fassung kommt unter [name] zu den älteren Versionen (abschaltbar in den Einstellungen).
     */
    fun replace(context: Context, uri: Uri, name: String, source: File, tmpDir: File, requireBackup: Boolean): SafeWrite.Result {
        val keep = requireBackup && Prefs(context).keepVersions
        val result = SafeWrite.replace(
            source,
            File(tmpDir, "original-${System.nanoTime()}.bin"),
            requireBackup,
            { context.contentResolver.openInputStream(uri) },
            listOf("wt", "rwt", "w").map { mode -> { context.contentResolver.openOutputStream(uri, mode) } },
            if (keep) { old -> VersionStore.of(context).add(uri.toString(), name, old) } else null,
        )
        if (result != SafeWrite.Result.OK) Log.w("OfficeDrax", "Schreiben nicht möglich: $result")
        return result
    }
}
