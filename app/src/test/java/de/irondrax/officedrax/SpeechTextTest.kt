package de.irondrax.officedrax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    @Test
    fun sprache() {
        assertEquals("de", SpeechText.language("Das ist ein kurzer Text.", "en"))
        assertEquals("en", SpeechText.language("This is a short text.", "de"))
        assertEquals("de", SpeechText.language("Projekt Alpha", "de"))
        assertEquals("en", SpeechText.language("Projekt Alpha", "en"))
    }

    @Test
    fun saetzeOhneFalscheTrennung() {
        assertEquals(
            listOf("Wir treffen uns am 24. Dezember 2026.", "Kommst du?", "Ja!"),
            SpeechText.split(SpeechText.clean("Wir treffen uns am 24.12.2026. Kommst du? Ja!", "de")),
        )
        assertEquals(listOf("Das macht J. Meier."), SpeechText.split("Das macht J. Meier."))
        assertEquals(
            "Obst, zum Beispiel Äpfel, kostet 3 Euro und so weiter",
            SpeechText.clean("Obst, z. B. Äpfel, kostet 3 € usw.", "de"),
        )
    }

    @Test
    fun abkuerzungNichtMittenImWort() {
        assertEquals("Der Kasus.", SpeechText.clean("Der Kasus.", "de"))
        assertEquals("Amerika. Und", SpeechText.clean("Amerika. Und", "de"))
    }

    @Test
    fun langeSaetzeWerdenGeteilt() {
        val long = (1..80).joinToString(", ") { "Wort$it und noch mehr" }
        val parts = SpeechText.split(long)
        assertTrue(parts.all { it.length <= 260 })
        assertEquals(long.replace(" ", ""), parts.joinToString("").replace(" ", ""))
        assertEquals(700, SpeechText.split("x".repeat(700)).sumOf { it.length })
    }

    @Test
    fun stueckeMitAbsatznummer() {
        val c = SpeechText.chunks(listOf("Überschrift", "", "•", "Erster Satz. Zweiter Satz."), "de")
        assertEquals(listOf(0, 3, 3), c.map { it.index })
        assertEquals(listOf("Überschrift.", "Erster Satz.", "Zweiter Satz."), c.map { it.text })
        assertEquals(listOf(true, false, true), c.map { it.paragraphEnd })
    }

    @Test
    fun zahlenAufDeutsch() {
        fun c(t: String) = SpeechText.clean(t, "de")
        assertEquals("eintausendzweihundertfünfzig Euro fünfzig", c("1.250,50 €"))
        assertEquals("einhundertzwanzigtausend Euro", c("120.000 €"))
        assertEquals("neunzehn Komma neun neun Prozent", c("19,99 %"))
        assertEquals("Quartalsbericht 3, zweitausendsechsundzwanzig", c("Quartalsbericht 3/2026"))
        assertEquals("um 15 Uhr 30 in", c("um 15:30 Uhr in"))
        assertEquals("um 9 Uhr", c("um 09:00 Uhr"))
        assertEquals("Im Jahr 2026 gab es 40 Prozent.", c("Im Jahr 2026 gab es 40 %."))
        assertEquals("Version 1.0.81 und 192.168.0.1", c("Version 1.0.81 und 192.168.0.1"))
        assertEquals("eine Million zweihunderttausend", c("1.200.000"))
        assertEquals("einhunderteintausendeins", c("101.001"))
        assertEquals("einundzwanzig", SpeechText.germanWords(21))
    }
}
