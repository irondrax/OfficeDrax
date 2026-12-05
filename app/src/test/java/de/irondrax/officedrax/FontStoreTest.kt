package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Liste der nachladbaren Schriften (fonts-ondemand.json aus scripts/postprocess-engine.mjs). */
class FontStoreTest {

    @Test
    fun manifestWirdGelesen() {
        val (tag, files) = FontStore.parseManifest(
            """{"tag":"fonts-f7814a1294a9","files":[
              {"file":"103","size":17200000,"sha256":"AC69CD","fonts":["AR PL UKai CN"]},
              {"file":"266","size":16800000,"sha256":"beef","fonts":["WenQuanYi Zen Hei"]}]}""",
        )
        assertEquals("fonts-f7814a1294a9", tag)
        assertEquals(setOf("103", "266"), files.keys)
        assertEquals(17_200_000L, files.getValue("103").size)
        assertEquals("ac69cd", files.getValue("103").sha256)
    }

    @Test
    fun unsichereDateinamenWerdenIgnoriert() {
        val (_, files) = FontStore.parseManifest(
            """{"tag":"fonts-1","files":[{"file":"../../shared_prefs/x","size":1,"sha256":"a"},
              {"file":"ok_1","size":1,"sha256":"b"}]}""",
        )
        assertFalse(files.containsKey("../../shared_prefs/x"))
        assertTrue(files.containsKey("ok_1"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsichererReleaseName() {
        FontStore.parseManifest("""{"tag":"../evil","files":[]}""")
    }
}
