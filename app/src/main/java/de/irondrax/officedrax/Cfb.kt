package de.irondrax.officedrax

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * „Compound File“ (OLE2): der Behälter der alten Office-Formate und aller kennwortgeschützten
 * DOCX/XLSX/PPTX. Lesen beliebiger Dateien, Schreiben eines kleinen Verzeichnisbaums.
 */
class Cfb private constructor(private val data: ByteArray) {
    private val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    private val sectorSize: Int
    private val fat: IntArray
    private val miniFat: IntArray
    private val miniStream: ByteArray

    private class Entry(val name: String, val type: Int, val left: Int, val right: Int, val child: Int, val start: Int, val size: Long)

    private val entries: List<Entry>

    init {
        if (!isCfb(data) || data.size < 512) throw IOException("Kein Compound File")
        val shift = buf.getShort(30).toInt()
        if (shift != 9 && shift != 12) throw IOException("Ungültige Sektorgröße")
        sectorSize = 1 shl shift

        // Liste der FAT-Sektoren: 109 im Kopf, der Rest in DIFAT-Sektoren
        val fatSectors = ArrayList<Int>()
        for (i in 0 until 109) buf.getInt(76 + i * 4).let { if (it >= 0) fatSectors.add(it) }
        var difat = buf.getInt(68)
        val seen = HashSet<Int>()
        while (difat >= 0 && seen.add(difat)) {
            val at = offset(difat)
            val n = sectorSize / 4 - 1
            for (i in 0 until n) buf.getInt(at + i * 4).let { if (it >= 0) fatSectors.add(it) }
            difat = buf.getInt(at + n * 4)
        }
        fat = IntArray(fatSectors.size * (sectorSize / 4))
        fatSectors.forEachIndexed { s, sector ->
            val at = offset(sector)
            for (i in 0 until sectorSize / 4) fat[s * (sectorSize / 4) + i] = buf.getInt(at + i * 4)
        }

        val dir = chain(buf.getInt(48), Long.MAX_VALUE)
        val d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN)
        entries = (0 until dir.size / 128).map { i ->
            val o = i * 128
            val len = (d.getShort(o + 64).toInt() and 0xFFFF).coerceIn(0, 64)
            val name = if (len >= 2) String(dir, o, len - 2, Charsets.UTF_16LE) else ""
            // Bei 512-Byte-Sektoren ist die obere Hälfte der Größe bedeutungslos
            val size = if (sectorSize == 512) d.getInt(o + 120).toLong() and 0xFFFFFFFFL else d.getLong(o + 120)
            Entry(name, dir[o + 66].toInt(), d.getInt(o + 68), d.getInt(o + 72), d.getInt(o + 76), d.getInt(o + 116), size)
        }
        val root = entries.firstOrNull() ?: throw IOException("Leeres Verzeichnis")
        miniStream = if (root.start >= 0) chain(root.start, root.size) else ByteArray(0)
        val mini = buf.getInt(60).let { if (it >= 0) chain(it, Long.MAX_VALUE) else ByteArray(0) }
        val m = ByteBuffer.wrap(mini).order(ByteOrder.LITTLE_ENDIAN)
        miniFat = IntArray(mini.size / 4) { m.getInt(it * 4) }
    }

    private fun offset(sector: Int): Int {
        val at = (sector + 1L) * sectorSize
        if (sector < 0 || at + sectorSize > data.size + sectorSize - 1L || at >= data.size) throw IOException("Datei beschädigt")
        return at.toInt()
    }

    private fun chain(start: Int, size: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var s = start
        var steps = 0
        while (s >= 0 && out.size() < size) {
            if (steps++ > fat.size) throw IOException("Datei beschädigt")
            val at = offset(s)
            val want = minOf(sectorSize.toLong(), size - out.size()).toInt()
            out.write(data, at, minOf(want, data.size - at))
            s = if (s < fat.size) fat[s] else -2
        }
        return out.toByteArray()
    }

    /** Einträge der obersten Ebene (Suchbaum des Wurzelverzeichnisses). */
    private fun rootEntries(): List<Entry> {
        val out = ArrayList<Entry>()
        val seen = HashSet<Int>()
        val stack = ArrayDeque<Int>()
        stack.add(entries[0].child)
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            if (i !in entries.indices || !seen.add(i)) continue
            val e = entries[i]
            out.add(e)
            stack.add(e.left)
            stack.add(e.right)
        }
        return out
    }

    fun has(name: String): Boolean = rootEntries().any { it.type == STREAM && it.name.equals(name, ignoreCase = true) }

    /** Inhalt eines Datenstroms der obersten Ebene (höchstens [limit] Bytes) oder null. */
    fun read(name: String, limit: Long = Long.MAX_VALUE): ByteArray? {
        val e = rootEntries().firstOrNull { it.type == STREAM && it.name.equals(name, ignoreCase = true) } ?: return null
        val size = minOf(e.size, limit)
        if (e.size >= MINI_CUTOFF) return chain(e.start, size)
        val out = ByteArrayOutputStream()
        var s = e.start
        var steps = 0
        while (s >= 0 && out.size() < size) {
            val at = s * 64
            if (steps++ > miniFat.size || at >= miniStream.size) throw IOException("Datei beschädigt")
            out.write(miniStream, at, minOf(64L, size - out.size(), (miniStream.size - at).toLong()).toInt())
            s = if (s < miniFat.size) miniFat[s] else -2
        }
        return out.toByteArray()
    }

    /** Knoten zum Schreiben: Ordner ([children]) oder Datenstrom ([content]). */
    class Node(val name: String, val content: ByteArray? = null, val children: List<Node> = emptyList())

    companion object {
        private const val STREAM = 2
        private const val MINI_CUTOFF = 4096L
        private const val FREE = -1
        private const val END = -2
        private const val FAT_SECTOR = -3
        private const val DIFAT_SECTOR = -4
        private val MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())

        fun isCfb(head: ByteArray): Boolean = head.size >= 8 && MAGIC.indices.all { head[it] == MAGIC[it] }

        fun open(data: ByteArray): Cfb = try {
            Cfb(data)
        } catch (e: IndexOutOfBoundsException) {
            throw IOException("Datei beschädigt", e)
        }

        private class Dir(val node: Node, val type: Int) {
            var left = -1
            var right = -1
            var child = -1
            var start = 0
            var size = 0L
            var red = false
        }

        /** Baut eine Datei mit 512-Byte-Sektoren. */
        fun write(root: List<Node>): ByteArray {
            val dirs = ArrayList<Dir>()
            dirs.add(Dir(Node("Root Entry", children = root), 5))
            // Geschwister stehen als ausgewogener Suchbaum: erst nach Länge, dann nach Namen
            fun addChildren(parent: Dir) {
                val sorted = parent.node.children.sortedWith(compareBy({ it.name.length }, { it.name.uppercase() }))
                val ids = sorted.map { n ->
                    dirs.add(Dir(n, if (n.content != null) STREAM else 1))
                    dirs.size - 1
                }
                val height = 32 - Integer.numberOfLeadingZeros(ids.size)
                fun tree(lo: Int, hi: Int, depth: Int): Int {
                    if (lo > hi) return -1
                    val mid = (lo + hi) / 2
                    val d = dirs[ids[mid]]
                    d.left = tree(lo, mid - 1, depth + 1)
                    d.right = tree(mid + 1, hi, depth + 1)
                    // unterste, unvollständige Ebene rot: alle Wege haben gleich viele schwarze Knoten
                    d.red = depth == height && depth > 1 && ids.size != (1 shl height) - 1
                    return ids[mid]
                }
                parent.child = tree(0, ids.size - 1, 1)
                for (id in ids) if (dirs[id].type == 1) addChildren(dirs[id])
            }
            addChildren(dirs[0])

            // Kleine Datenströme in den Ministrom, große in eigene Sektoren
            val mini = ByteArrayOutputStream()
            val miniFat = ArrayList<Int>()
            val fat = ArrayList<Int>()
            val body = ByteArrayOutputStream()
            fun addSectors(bytes: ByteArray): Int {
                if (bytes.isEmpty()) return END
                val first = fat.size
                val n = (bytes.size + 511) / 512
                for (i in 0 until n) fat.add(if (i == n - 1) END else first + i + 1)
                body.write(bytes, 0, bytes.size)
                body.write(ByteArray(n * 512 - bytes.size), 0, n * 512 - bytes.size)
                return first
            }
            for (d in dirs) {
                val c = d.node.content ?: continue
                d.size = c.size.toLong()
                if (c.isEmpty()) {
                    d.start = END
                } else if (c.size < MINI_CUTOFF) {
                    d.start = miniFat.size
                    val n = (c.size + 63) / 64
                    for (i in 0 until n) miniFat.add(if (i == n - 1) END else d.start + i + 1)
                    mini.write(c, 0, c.size)
                    mini.write(ByteArray(n * 64 - c.size), 0, n * 64 - c.size)
                } else {
                    d.start = addSectors(c)
                }
            }
            dirs[0].start = addSectors(mini.toByteArray())
            dirs[0].size = mini.size().toLong()

            fun ints(values: List<Int>, padTo: Int): ByteArray {
                val n = (values.size + padTo - 1) / padTo * padTo
                val b = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) b.putInt(if (i < values.size) values[i] else FREE)
                return b.array()
            }
            val miniFatBytes = ints(miniFat, 128)
            val miniFatStart = addSectors(miniFatBytes)

            val dirCount = (dirs.size + 3) / 4 * 4
            val db = ByteBuffer.allocate(dirCount * 128).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until dirCount) {
                val o = i * 128
                val d = dirs.getOrNull(i)
                if (d == null) {
                    for (k in 0..2) db.putInt(o + 68 + k * 4, -1)
                    continue
                }
                val name = d.node.name.toByteArray(Charsets.UTF_16LE)
                require(name.size <= 62)
                name.forEachIndexed { k, b -> db.put(o + k, b) }
                db.putShort(o + 64, (name.size + 2).toShort())
                db.put(o + 66, d.type.toByte())
                db.put(o + 67, if (d.red) 0 else 1)
                db.putInt(o + 68, d.left)
                db.putInt(o + 72, d.right)
                db.putInt(o + 76, d.child)
                db.putInt(o + 116, d.start)
                db.putLong(o + 120, d.size)
            }
            val dirStart = addSectors(db.array())

            // FAT und DIFAT beschreiben auch sich selbst – Anzahl schrittweise bestimmen
            val payload = fat.size
            var fatCount = 0
            var difatCount = 0
            while (true) {
                val total = payload + fatCount + difatCount
                val f = (total + 127) / 128
                val x = if (f <= 109) 0 else (f - 109 + 126) / 127
                if (f == fatCount && x == difatCount) break
                fatCount = f
                difatCount = x
            }
            val fatStart = payload
            val difatStart = payload + fatCount
            repeat(fatCount) { fat.add(FAT_SECTOR) }
            repeat(difatCount) { fat.add(DIFAT_SECTOR) }
            val fatBytes = ints(fat, 128)
            body.write(fatBytes, 0, fatBytes.size)
            for (x in 0 until difatCount) {
                val b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until 127) {
                    val k = 109 + x * 127 + i
                    b.putInt(if (k < fatCount) fatStart + k else FREE)
                }
                b.putInt(if (x == difatCount - 1) END else difatStart + x + 1)
                body.write(b.array(), 0, 512)
            }

            val h = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
            h.put(MAGIC)
            h.putShort(24, 0x3E)
            h.putShort(26, 3)
            h.putShort(28, 0xFFFE.toShort())
            h.putShort(30, 9)
            h.putShort(32, 6)
            h.putInt(44, fatCount)
            h.putInt(48, dirStart)
            h.putInt(56, MINI_CUTOFF.toInt())
            h.putInt(60, miniFatStart)
            h.putInt(64, miniFatBytes.size / 512)
            h.putInt(68, if (difatCount == 0) END else difatStart)
            h.putInt(72, difatCount)
            for (i in 0 until 109) h.putInt(76 + i * 4, if (i < fatCount) fatStart + i else FREE)

            val out = ByteArrayOutputStream(512 + body.size())
            out.write(h.array(), 0, 512)
            body.writeTo(out)
            return out.toByteArray()
        }
    }
}
