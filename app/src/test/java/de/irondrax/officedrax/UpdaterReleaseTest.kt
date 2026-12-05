package de.irondrax.officedrax

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Auswahl des Updates aus der GitHub-Releaseliste. */
class UpdaterReleaseTest {

    private fun release(
        tag: String,
        vararg assets: Pair<String, Long>,
        prerelease: Boolean = false,
        draft: Boolean = false,
    ) = """{"tag_name":"$tag","name":"","body":"Hinweise $tag","html_url":"https://example.invalid/$tag",
        "prerelease":$prerelease,"draft":$draft,
        "assets":[${assets.joinToString(",") { (n, s) -> """{"name":"$n","size":$s,"url":"https://api.invalid/$tag/$n"}""" }}]}"""

    private fun list(vararg r: String) = JSONArray("[" + r.joinToString(",") + "]")

    @Test
    fun neuestesReleaseMitApk() {
        val r = Updater.pickRelease(
            list(
                release("v1.0.61", "OfficeDrax.apk" to 100),
                release("v1.0.63", "OfficeDrax.apk" to 120, "OfficeDrax-1.0.63.apk" to 120),
                release("v1.0.62", "OfficeDrax.apk" to 110),
            ),
            currentCode = 60,
        )!!
        assertEquals(63, r.versionCode)
        assertEquals("1.0.63", r.versionName)
        assertEquals("OfficeDrax 1.0.63", r.title)
        assertEquals("https://api.invalid/v1.0.63/OfficeDrax.apk", r.apiAssetUrl)
        assertNull(r.patchUrl)
        assertEquals(120L, r.downloadSize)
    }

    @Test
    fun schriftenReleaseUndVorabversionenWerdenIgnoriert() {
        val r = Updater.pickRelease(
            list(
                release("fonts-f7814a1294a9", "103" to 17_000_000, prerelease = true),
                release("v1.0.70", "OfficeDrax.apk" to 1, prerelease = true),
                release("v1.0.71", "OfficeDrax.apk" to 1, draft = true),
                release("v1.0.60", "OfficeDrax.apk" to 115),
            ),
            currentCode = 59,
        )!!
        assertEquals(60, r.versionCode)
    }

    @Test
    fun deltaPatchNurFuerDieInstallierteVersion() {
        val rel = release(
            "v1.0.63",
            "OfficeDrax.apk" to 115_000_000,
            "OfficeDrax-delta-from-61.odpatch" to 3_900_000,
            "OfficeDrax-delta-from-62.odpatch" to 3_800_000,
        )
        val from62 = Updater.pickRelease(list(rel), currentCode = 62)!!
        assertEquals("https://api.invalid/v1.0.63/OfficeDrax-delta-from-62.odpatch", from62.patchUrl)
        assertEquals(3_800_000L, from62.downloadSize)
        val from50 = Updater.pickRelease(list(rel), currentCode = 50)!!
        assertNull(from50.patchUrl)
        assertEquals(115_000_000L, from50.downloadSize)
    }

    @Test
    fun ohneApkKeinUpdate() {
        assertNull(Updater.pickRelease(list(release("v1.0.64", "notes.txt" to 1)), currentCode = 1))
        assertNull(Updater.pickRelease(list(), currentCode = 1))
    }

    @Test
    fun ersatzApkWennOfficeDraxApkFehlt() {
        val r = Updater.pickRelease(list(release("v1.0.64", "OfficeDrax-1.0.64.apk" to 5)), currentCode = 1)!!
        assertEquals("https://api.invalid/v1.0.64/OfficeDrax-1.0.64.apk", r.apiAssetUrl)
    }

    @Test
    fun alteTagSchreibweise() {
        val r = Updater.pickRelease(list(release("officedrax-v1.0.20", "OfficeDrax.apk" to 5)), currentCode = 1)!!
        assertEquals(20, r.versionCode)
    }
}
