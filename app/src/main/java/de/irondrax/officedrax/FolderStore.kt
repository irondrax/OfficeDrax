package de.irondrax.officedrax

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject

/** Ordner, die der Nutzer freigegeben hat, und deren Inhalt. */
class FolderStore(private val context: Context) {
    data class Folder(val uri: String, val name: String)

    data class Item(val uri: Uri, val id: String, val name: String, val isFolder: Boolean, val modified: Long, val size: Long)

    private val sp = context.getSharedPreferences("folders", Context.MODE_PRIVATE)

    fun list(): List<Folder> = try {
        val a = JSONArray(sp.getString("folders", "[]"))
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Folder(it.getString("uri"), it.getString("name")) } }
    } catch (_: Exception) {
        emptyList()
    }

    fun add(tree: Uri): Folder {
        val name = query(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)))
            ?: DocumentsContract.getTreeDocumentId(tree).substringAfterLast('/').substringAfterLast(':').ifEmpty { tree.authority ?: "?" }
        val folder = Folder(tree.toString(), name)
        save((list().filterNot { it.uri == folder.uri } + folder).sortedBy { it.name.lowercase() })
        return folder
    }

    /** Nur aus der Liste nehmen: Die Berechtigung bleibt, sonst gingen Favoriten aus dem Ordner verloren. */
    fun remove(folder: Folder) = save(list().filterNot { it.uri == folder.uri })

    private fun save(l: List<Folder>) =
        sp.edit().putString("folders", JSONArray().apply { l.forEach { put(JSONObject().put("uri", it.uri).put("name", it.name)) } }.toString()).apply()

    private fun query(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    /** Unterordner und passende Dateien; null, wenn der Ordner nicht (mehr) lesbar ist. */
    fun children(tree: Uri, documentId: String?): List<Item>? {
        val id = documentId ?: DocumentsContract.getTreeDocumentId(tree)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        return try {
            context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)?.use { c ->
                val out = ArrayList<Item>()
                while (c.moveToNext()) {
                    val child = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val folder = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                    out.add(Item(DocumentsContract.buildDocumentUriUsingTree(tree, child), child, name, folder, c.getLong(3), c.getLong(4)))
                }
                visible(out)
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        /** Ordner zuerst, dann Dateien, beides nach Name; nur lesbare Formate, nichts Verstecktes. */
        internal fun visible(items: List<Item>): List<Item> =
            items.filter { !it.name.startsWith(".") && !it.name.startsWith("~$") && (it.isFolder || Formats.isSupported(it.name)) }
                .sortedWith(compareBy({ !it.isFolder }, { it.name.lowercase() }))
    }
}
