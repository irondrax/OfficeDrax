package de.irondrax.officedrax

import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** „Ältere Versionen“ eines Dokuments: ansehen (als Kopie) oder die Datei zurücksetzen. */
class VersionDialog(
    private val activity: AppCompatActivity,
    private val uri: Uri,
    private val name: String,
    /** Im Editor stehen noch ungespeicherte Änderungen. */
    private val unsaved: Boolean = false,
    /** Datei wurde zurückgesetzt. */
    private val onRestored: () -> Unit,
) {
    fun show() {
        activity.lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { VersionStore.of(activity).list(uri.toString()) }
            if (activity.isFinishing) return@launch
            val builder = MaterialAlertDialogBuilder(activity).setTitle(R.string.versions_title)
            if (list.isEmpty()) {
                builder.setMessage(R.string.versions_empty).setPositiveButton(R.string.ok, null)
            } else {
                val items = list.map { v ->
                    activity.getString(R.string.versions_item, time(v.time), Formatter.formatShortFileSize(activity, v.size))
                }.toTypedArray()
                builder.setItems(items) { _, i -> choose(list[i]) }.setNegativeButton(R.string.cancel, null)
            }
            builder.show()
        }
    }

    private fun time(t: Long) =
        DateUtils.formatDateTime(activity, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

    private fun choose(v: VersionStore.Version) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.versions_from, time(v.time)))
            .setMessage(if (unsaved) R.string.versions_text_unsaved else R.string.versions_text)
            .setPositiveButton(R.string.versions_view) { _, _ -> view(v) }
            .setNegativeButton(R.string.recovery_restore) { _, _ -> restore(v) }
            .setNeutralButton(R.string.cancel, null)
            .show()
    }

    /** Als eigenes, noch nicht gespeichertes Dokument öffnen – das Original bleibt unberührt. */
    private fun view(v: VersionStore.Version) {
        activity.lifecycleScope.launch {
            val id = UUID.randomUUID().toString()
            val stamp = time(v.time).replace(Regex("[\\\\/:*?\"<>|]"), ".")
            val copyName = "${Formats.baseName(v.name)} ($stamp).${Formats.ext(v.name)}"
            RecoveryStore.live.add(id)
            val ok = withContext(Dispatchers.IO) {
                val tmp = File(activity.cacheDir, "version-$id.tmp")
                runCatching { v.file.copyTo(tmp, overwrite = true) }.isSuccess &&
                    RecoveryStore.of(activity).put(id, copyName, null, Formats.ext(v.name), tmp)
            }
            if (ok) activity.startActivity(EditorActivity.copyIntent(activity, id, EditorActivity.ORIGIN_VERSION)) else RecoveryStore.live.remove(id)
        }
    }

    private fun restore(v: VersionStore.Version) {
        activity.lifecycleScope.launch {
            // Die aktuelle Fassung landet dabei selbst bei den älteren Versionen
            val result = withContext(Dispatchers.IO) {
                val tmp = File(activity.cacheDir, "version-restore").apply { mkdirs() }
                val copy = File(tmp, "${UUID.randomUUID()}.bin")
                try {
                    v.file.copyTo(copy, overwrite = true)
                    DocWriter.replace(activity.applicationContext, uri, name, copy, tmp, requireBackup = true)
                } catch (_: Exception) {
                    SafeWrite.Result.UNTOUCHED
                } finally {
                    copy.delete()
                }
            }
            if (result == SafeWrite.Result.OK) {
                Toast.makeText(activity, R.string.versions_restored, Toast.LENGTH_LONG).show()
                onRestored()
            } else {
                Toast.makeText(
                    activity,
                    if (result == SafeWrite.Result.BROKEN) R.string.save_broken else R.string.versions_no_access,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}
