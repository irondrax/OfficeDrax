package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentStoreTest {
    private fun doc(name: String, time: Long, pinned: Boolean = false) = RecentDoc("content://x/$name", name, time, "x", pinned)

    @Test
    fun favoritenStehenOben() {
        val l = RecentStore.order(listOf(doc("b", 1), doc("z", 2, true), doc("c", 9), doc("A", 0, true)))
        assertEquals(listOf("A", "z", "c", "b"), l.map { it.name })
    }

    @Test
    fun favoritenFallenNieHeraus() {
        val many = (1..200).map { doc("d$it", it.toLong()) }
        val l = RecentStore.limit(many + doc("alt", 0, true))
        assertEquals(61, l.size)
        assertTrue(l.first().name == "alt" && l[1].name == "d200" && l.last().name == "d141")
    }
}
