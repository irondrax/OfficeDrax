package de.irondrax.officedrax

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File

/**
 * Prüft, welche App Word-, Excel- und PowerPoint-Dateien öffnet, und baut die
 * Aufrufe, mit denen der Nutzer OfficeDrax zur Standard-App macht. (Android lässt
 * Apps das nicht selbst festlegen – das geht nur über den Auswahldialog „Immer“.)
 */
object DefaultApps {

    sealed class Status {
        /** OfficeDrax öffnet diese Dateien bereits. */
        object Ours : Status()

        /** Keine Standard-App: Android fragt jedes Mal nach. */
        object None : Status()

        /** Eine andere App ist als Standard festgelegt. */
        data class Other(val packageName: String, val label: String) : Status()
    }

    /** Beispieldatei der jeweiligen Art, über unseren FileProvider erreichbar. */
    private fun sampleUri(context: Context, kind: DocKind) = run {
        val dir = File(context.cacheDir, "defaults").apply { mkdirs() }
        val file = File(dir, "OfficeDrax-Standard.${kind.defaultExt}")
        if (!file.exists() || file.length() == 0L) {
            context.assets.open("officedrax/templates/blank.${kind.defaultExt}").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
        }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /** Derselbe Aufruf, den ein Dateimanager zum Öffnen einer solchen Datei verwendet. */
    fun viewIntent(context: Context, kind: DocKind): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(sampleUri(context, kind), Formats.mimeOfExt(kind.defaultExt))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun status(context: Context, kind: DocKind): Status {
        val pm = context.packageManager
        val info: ResolveInfo = try {
            val intent = viewIntent(context, kind)
            if (Build.VERSION.SDK_INT >= 33) {
                pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        } catch (_: Exception) {
            null
        } ?: return Status.None
        val activity = info.activityInfo ?: return Status.None
        if (activity.packageName == context.packageName) return Status.Ours
        // Der Auswahldialog des Systems bedeutet: keine Standard-App festgelegt.
        if (activity.packageName == "android" || activity.packageName.contains("intentresolver") ||
            activity.name.contains("Resolver") || activity.name.contains("Chooser")
        ) {
            return Status.None
        }
        val label = try {
            activity.applicationInfo.loadLabel(pm).toString()
        } catch (_: Exception) {
            activity.packageName
        }
        return Status.Other(activity.packageName, label)
    }

    fun allOurs(context: Context): Boolean = DocKind.values().all { status(context, it) is Status.Ours }
}
