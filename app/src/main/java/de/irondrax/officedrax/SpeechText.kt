package de.irondrax.officedrax

/**
 * Bereitet Dokumenttext fürs Vorlesen auf: in gut sprechbare Stücke teilen, die Sprache je Absatz
 * schätzen und Zeichen glätten, die man nicht ausspricht.
 */
object SpeechText {
    /** Ein Stück am Block; [index] = Absatz im Dokument (zum Mitlaufen der Ansicht). */
    data class Chunk(val index: Int, val text: String, val lang: String, val paragraphEnd: Boolean)

    private const val MAX = 260

    private val GERMAN = setOf(
        "der", "die", "das", "und", "ist", "nicht", "ein", "eine", "einen", "zu", "den", "dem", "mit", "von", "für", "auf",
        "sich", "auch", "es", "wir", "ich", "sie", "im", "am", "zum", "zur", "wird", "werden", "sind", "bei", "aus", "oder", "wie",
    )
    private val ENGLISH = setOf(
        "the", "and", "is", "not", "of", "to", "in", "for", "on", "with", "that", "this", "are", "be", "you", "we", "it", "was",
        "as", "by", "or", "from", "at", "have", "has", "will", "your", "our", "an",
    )

    /** „de“ oder „en“; bei unklaren Stellen (Überschrift, Name) gilt [fallback]. */
    fun language(text: String, fallback: String): String {
        var de = 0
        var en = 0
        for (w in text.lowercase().split(Regex("[^\\p{L}]+"))) {
            if (w in GERMAN) de++
            if (w in ENGLISH) en++
        }
        if (text.any { it in "äöüßÄÖÜ" }) de += 2
        return if (de > en) "de" else if (en > de) "en" else fallback
    }

    private val ABBREVIATIONS = listOf(
        "z. B." to "zum Beispiel", "z.B." to "zum Beispiel", "d. h." to "das heißt", "d.h." to "das heißt",
        "u. a." to "unter anderem", "u.a." to "unter anderem", "usw." to "und so weiter", "bzw." to "beziehungsweise",
        "ca." to "circa", "inkl." to "inklusive", "ggf." to "gegebenenfalls", "evtl." to "eventuell", "Nr." to "Nummer",
        "Str." to "Straße", "Tel." to "Telefon", "Abs." to "Absatz", "vgl." to "vergleiche", "Mio." to "Millionen",
        "Mrd." to "Milliarden", "Dr." to "Doktor", "sog." to "sogenannt", "o. Ä." to "oder Ähnliches",
    )
    private val MONTHS = listOf(
        "Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember",
    )

    fun clean(text: String, lang: String): String {
        var t = text.replace('\u00A0', ' ').replace('\u202F', ' ').replace(Regex("[\u00AD\u200B-\u200F\uFEFF]"), "")
        t = t.replace(Regex("https?://(?:www\\.)?([^\\s/]+)\\S*"), "$1")
        if (lang == "de") {
            for ((short, long) in ABBREVIATIONS) {
                t = t.replace(Regex("(?<![\\p{L}\\d])" + Regex.escape(short)), long)
            }
            // 24.12.2026 → 24. Dezember 2026
            t = t.replace(Regex("(?<!\\d)(\\d{1,2})\\.\\s?(\\d{1,2})\\.\\s?(\\d{4})(?!\\d)")) { m ->
                val month = MONTHS.getOrNull(m.groupValues[2].toInt() - 1) ?: return@replace m.value
                "${m.groupValues[1].toInt()}. $month ${m.groupValues[3]}"
            }
            t = t.replace(Regex("(?<![\\d:])(\\d{1,2}):(\\d{2})(?: Uhr)?(?![\\d:])")) { m ->
                val min = m.groupValues[2].toInt()
                "${m.groupValues[1].toInt()} Uhr" + if (min == 0) "" else " $min"
            }
            t = t.replace(Regex("(?<![\\d/])(\\d{1,4})/(\\d{4}|\\d{2})(?![\\d/])")) { m ->
                // „3/2026“: das Jahr nach einem Schrägstrich ausschreiben, sonst liest die Stimme Ziffern
                "${m.groupValues[1]}, " + germanWords(m.groupValues[2].toInt())
            }
            t = t.replace(Regex("(\\d)\\s?%"), "$1 Prozent")
            t = germanNumbers(t)
            t = t.replace(Regex("(\\d)\\s?€"), "$1 Euro").replace("§§", "Paragrafen").replace("§", "Paragraf")
                .replace(" & ", " und ")
        } else {
            t = t.replace(Regex("(\\d)\\s?%"), "$1 percent").replace(" & ", " and ")
        }
        // Aufzählungszeichen, Linien, Füllpunkte (Inhaltsverzeichnis)
        t = t.replace(Regex("[•▪●■◆►➢✓✔○\uF000-\uF0FF]"), " ").replace(Regex("[._\\-–—=*]{4,}"), ", ")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private val ONES = listOf(
        "null", "eins", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun", "zehn", "elf", "zwölf",
        "dreizehn", "vierzehn", "fünfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn",
    )
    private val TENS = listOf("", "", "zwanzig", "dreißig", "vierzig", "fünfzig", "sechzig", "siebzig", "achtzig", "neunzig")

    /** Zahl in Worten (bis unter eine Milliarde). */
    internal fun germanWords(n: Int): String {
        fun joined(x: Int): String = when { // „eins“ wird vor hundert/tausend zu „ein“
            x == 1 -> "ein"
            else -> germanWords(x)
        }
        return when {
            n < 20 -> ONES[n]
            n < 100 -> (if (n % 10 == 0) "" else joined(n % 10) + "und") + TENS[n / 10]
            n < 1000 -> joined(n / 100) + "hundert" + (if (n % 100 == 0) "" else germanWords(n % 100))
            n < 1_000_000 -> (n / 1000).let { if (it % 100 == 1 && it > 1) germanWords(it).removeSuffix("s") else joined(it) } +
                "tausend" + (if (n % 1000 == 0) "" else germanWords(n % 1000))
            else -> (if (n / 1_000_000 == 1) "eine Million" else germanWords(n / 1_000_000) + " Millionen") +
                (if (n % 1_000_000 == 0) "" else " " + germanWords(n % 1_000_000))
        }
    }

    private val NUMBER = Regex("(?<![\\d.,])(\\d{1,3}(?:\\.\\d{3}){1,2}|\\d{1,9})(?:,(\\d{1,6}))?(\\s?(?:€|Euro\\b|EUR\\b))?(?![\\d]|[.,]\\d)")

    /** Zahlen mit Tausenderpunkt oder Komma ausschreiben – sonst verhaspelt sich die Stimme. */
    private fun germanNumbers(text: String): String = text.replace(NUMBER) { m ->
        val (whole, decimals, euro) = m.destructured
        if (decimals.isEmpty() && '.' !in whole) return@replace m.value
        val n = germanWords(whole.replace(".", "").toInt())
        when {
            euro.isNotEmpty() && decimals.length == 2 -> {
                val cent = decimals.toInt()
                (if (n == "eins") "ein" else n) + " Euro" + if (cent == 0) "" else " " + germanWords(cent)
            }
            euro.isNotEmpty() && decimals.isEmpty() -> "$n Euro"
            decimals.isEmpty() -> n
            else -> n + " Komma " + decimals.map { ONES[it - '0'] }.joinToString(" ") + if (euro.isEmpty()) "" else " Euro"
        }
    }

    private val SENTENCE_END = Regex(
        "(?:(?<=[!?…][\"“”»)]{0,2})|(?<=(?<!(?<!\\d)\\d{1,2})(?<!\\b\\p{L})\\.[\"“”»)]{0,2}))\\s+(?=[\\p{Lu}\\d\"„«(])",
    )

    /** Text an Satzenden teilen; sehr lange Sätze an Kommas oder Leerzeichen. */
    fun split(text: String): List<String> {
        val out = ArrayList<String>()
        // Kein Satzende nach ein-/zweistelliger Zahl („24. Dezember“) oder einzelnem Buchstaben („J. Meier“)
        val sentences = text.split(SENTENCE_END)
        for (s in sentences) {
            var rest = s.trim()
            while (rest.length > MAX) {
                val window = rest.substring(0, MAX)
                val cut = listOf(window.lastIndexOf("; "), window.lastIndexOf(", "), window.lastIndexOf(": ")).max()
                    .takeIf { it > MAX / 3 } ?: window.lastIndexOf(' ').takeIf { it > 0 } ?: (MAX - 1)
                out.add(rest.substring(0, cut + 1).trim())
                rest = rest.substring(cut + 1).trim()
            }
            if (rest.isNotEmpty()) out.add(rest)
        }
        return out
    }

    fun chunks(paragraphs: List<String>, defaultLang: String): List<Chunk> {
        val whole = language(paragraphs.joinToString(" ").take(20_000), defaultLang)
        val out = ArrayList<Chunk>()
        paragraphs.forEachIndexed { i, p ->
            val lang = language(p, whole)
            val parts = split(clean(p, lang)).filter { s -> s.any { it.isLetterOrDigit() } }
            parts.forEachIndexed { k, s ->
                // Überschriften und Listenpunkte ohne Satzzeichen: mit Punkt klingt das Ende natürlich
                val text = if (s.last() in ".!?…:;,\"“”»)") s else "$s."
                out.add(Chunk(i, text, lang, k == parts.lastIndex))
            }
        }
        return out
    }
}
