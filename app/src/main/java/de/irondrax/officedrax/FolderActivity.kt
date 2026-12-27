package de.irondrax.officedrax

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Freigegebene Ordner durchsehen und Dokumente daraus öffnen oder als Favorit merken. */
class FolderActivity : AppCompatActivity() {
    /** Eine Ebene: Ordnerfreigabe ([tree]) und Unterordner ([id], null = oberste Ebene). */
    private class Level(val tree: Uri, val id: String?, val name: String)

    private class Row(val name: String, val info: String, val icon: Int, val folder: Boolean, val item: FolderStore.Item?, val root: FolderStore.Folder?)

    private lateinit var store: FolderStore
    private lateinit var recents: RecentStore
    private lateinit var toolbar: MaterialToolbar
    private lateinit var empty: TextView
    private lateinit var add: ExtendedFloatingActionButton
    private val path = ArrayList<Level>()
    private val rows = ArrayList<Row>()
    private var loading: Job? = null

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { contentResolver.takePersistableUriPermission(uri, rw) }
                .onFailure { runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            val f = store.add(uri)
            path.clear()
            path.add(Level(uri, null, f.name))
            refresh()
        }
    }

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            path.removeLastOrNull()
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Design.applyTo(this, Prefs(this))
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_folder)
        store = FolderStore(this)
        recents = RecentStore(this)
        toolbar = findViewById(R.id.toolbar)
        empty = findViewById(R.id.emptyText)
        add = findViewById(R.id.fabAdd)
        Design.paintBar(findViewById(R.id.appBar), Design.barColor(this, null))
        toolbar.setBackgroundColor(Color.TRANSPARENT)
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        onBackPressedDispatcher.addCallback(this, back)
        add.setOnClickListener { chooseFolder() }
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        val margin = resources.getDimensionPixelSize(R.dimen.fab_margin)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            findViewById<View>(R.id.appBar).updatePadding(top = bars.top, left = bars.left, right = bars.right)
            list.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom + 6 * margin)
            add.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = margin + bars.bottom
                rightMargin = margin + bars.right
            }
            insets
        }

        savedInstanceState?.getStringArrayList("path")?.chunked(3)?.forEach { (tree, id, name) ->
            path.add(Level(Uri.parse(tree), id.ifEmpty { null }, name))
        }
        // Noch kein Ordner: gleich die Auswahl öffnen
        if (savedInstanceState == null && store.list().isEmpty()) chooseFolder()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("path", ArrayList(path.flatMap { listOf(it.tree.toString(), it.id ?: "", it.name) }))
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun chooseFolder() {
        try {
            pick.launch(null)
        } catch (_: android.content.ActivityNotFoundException) {
            Snackbar.make(findViewById(R.id.root), R.string.folders_no_picker, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun refresh() {
        back.isEnabled = path.isNotEmpty()
        val level = path.lastOrNull()
        toolbar.title = level?.name ?: getString(R.string.folders_title)
        add.visibility = if (level == null) View.VISIBLE else View.GONE
        loading?.cancel()
        if (level == null) {
            submit(store.list().map { Row(it.name, location(Uri.parse(it.uri)), R.drawable.ic_folder, true, null, it) }, R.string.folders_none)
            return
        }
        loading = lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { store.children(level.tree, level.id) }
            submit(
                items.orEmpty().map { i ->
                    val time = if (i.modified > 0) DateUtils.getRelativeTimeSpanString(i.modified, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() else ""
                    val info = if (i.isFolder) time else listOf(Formats.ext(i.name).uppercase(), time, Formatter.formatShortFileSize(this@FolderActivity, i.size))
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    Row(i.name, info, if (i.isFolder) R.drawable.ic_folder else Formats.kindOf(i.name)!!.icon, i.isFolder, i, null)
                },
                if (items == null) R.string.folders_unavailable else R.string.folders_empty,
            )
        }
    }

    private fun location(tree: Uri) = RecentStore.locationLabel(tree.authority ?: "")

    private fun submit(new: List<Row>, emptyText: Int) {
        rows.clear()
        rows.addAll(new)
        adapter.notifyDataSetChanged()
        empty.setText(emptyText)
        empty.visibility = if (new.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun open(row: Row) {
        val item = row.item
        when {
            row.root != null -> path.add(Level(Uri.parse(row.root.uri), null, row.name))
            item != null && item.isFolder -> path.add(Level(path.last().tree, item.id, row.name))
            item != null -> {
                startActivity(EditorActivity.openIntent(this, item.uri))
                return
            }
        }
        refresh()
        findViewById<RecyclerView>(R.id.list).scrollToPosition(0)
    }

    private fun removeRoot(folder: FolderStore.Folder) {
        store.remove(folder)
        refresh()
        Snackbar.make(findViewById(R.id.root), getString(R.string.recent_removed, folder.name), Snackbar.LENGTH_LONG)
            .setAction(R.string.action_undo) {
                store.add(Uri.parse(folder.uri))
                refresh()
            }.show()
    }

    private val adapter = object : RecyclerView.Adapter<Holder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_recent, parent, false))

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(h: Holder, position: Int) {
            val row = rows[position]
            h.name.text = row.name
            h.info.text = row.info
            h.info.visibility = if (row.info.isEmpty()) View.GONE else View.VISIBLE
            h.icon.setImageResource(row.icon)
            h.itemView.setOnClickListener { open(row) }
            h.star.visibility = if (row.folder) View.GONE else View.VISIBLE
            h.more.visibility = if (row.root != null) View.VISIBLE else View.GONE
            row.root?.let { root ->
                h.more.setImageResource(R.drawable.ic_close)
                h.more.contentDescription = getString(R.string.recent_remove)
                h.more.setOnClickListener { removeRoot(root) }
            }
            val item = row.item
            if (item != null && !row.folder) {
                fun paint(on: Boolean) = paintStar(h.star, on)
                paint(recents.isPinned(item.uri.toString()))
                h.star.setOnClickListener {
                    val on = !recents.isPinned(item.uri.toString())
                    recents.pin(RecentDoc(item.uri.toString(), item.name, System.currentTimeMillis(), item.uri.authority ?: ""), on)
                    paint(on)
                }
            }
        }
    }

    private class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.recentIcon)
        val name: TextView = v.findViewById(R.id.recentName)
        val info: TextView = v.findViewById(R.id.recentInfo)
        val star: ImageButton = v.findViewById(R.id.recentStar)
        val more: ImageButton = v.findViewById(R.id.recentMore)
    }

    companion object {
        /** Stern für Favoriten: gefüllt in Gold, sonst nur der Umriss. */
        fun paintStar(star: ImageButton, on: Boolean) {
            star.setImageResource(if (on) R.drawable.ic_star_filled else R.drawable.ic_star)
            star.imageTintList = android.content.res.ColorStateList.valueOf(
                if (on) 0xFFF2A600.toInt()
                else com.google.android.material.color.MaterialColors.getColor(star, com.google.android.material.R.attr.colorOnSurfaceVariant),
            )
            star.contentDescription = star.context.getString(if (on) R.string.favorite_remove else R.string.favorite_add)
        }
    }
}
