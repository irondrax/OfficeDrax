package de.irondrax.officedrax

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/** Die Dokumentarten – wie Word, Excel, PowerPoint und PDF. */
enum class DocKind(
    @ColorRes val color: Int,
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
    @StringRes val hint: Int,
    val defaultName: String,
    val defaultExt: String,
    /** Formate für „Speichern unter“ (das erste ist das Standardformat). */
    val exportFormats: List<String>,
) {
    WORD(
        R.color.kind_word, R.drawable.ic_kind_word, R.string.kind_word, R.string.kind_word_hint,
        "Dokument", "docx", listOf("docx", "odt", "rtf", "txt", "pdf"),
    ),
    CELL(
        R.color.kind_cell, R.drawable.ic_kind_cell, R.string.kind_cell, R.string.kind_cell_hint,
        "Tabelle", "xlsx", listOf("xlsx", "ods", "csv", "pdf"),
    ),
    SLIDE(
        R.color.kind_slide, R.drawable.ic_kind_slide, R.string.kind_slide, R.string.kind_slide_hint,
        "Präsentation", "pptx", listOf("pptx", "odp", "pdf"),
    ),
    PDF(
        R.color.kind_pdf, R.drawable.ic_kind_pdf, R.string.kind_pdf, R.string.kind_pdf_hint,
        "Dokument", "pdf", listOf("pdf"),
    ),
}

object Formats {
    private val kinds = mapOf(
        "docx" to DocKind.WORD, "doc" to DocKind.WORD, "odt" to DocKind.WORD,
        "rtf" to DocKind.WORD, "txt" to DocKind.WORD,
        "docm" to DocKind.WORD, "dotx" to DocKind.WORD, "dotm" to DocKind.WORD,
        "xlsx" to DocKind.CELL, "xls" to DocKind.CELL, "ods" to DocKind.CELL, "csv" to DocKind.CELL,
        "xlsm" to DocKind.CELL, "xltx" to DocKind.CELL, "xltm" to DocKind.CELL,
        "pptx" to DocKind.SLIDE, "ppt" to DocKind.SLIDE, "odp" to DocKind.SLIDE,
        "pptm" to DocKind.SLIDE, "ppsx" to DocKind.SLIDE, "ppsm" to DocKind.SLIDE,
        "potx" to DocKind.SLIDE, "potm" to DocKind.SLIDE,
        "pdf" to DocKind.PDF,
        // Apple Pages: nur Ansicht (wird beim Öffnen in Word/PDF übersetzt)
        "pages" to DocKind.WORD,
    )

    /**
     * Varianten der OOXML-Formate (Makro, Vorlage, Bildschirmpräsentation). Die Engine
     * liest sie wie das Grundformat, wenn sie unter dessen Endung übergeben werden.
     */
    private val variants = mapOf(
        "docm" to "docx", "dotx" to "docx", "dotm" to "docx",
        "xlsm" to "xlsx", "xltx" to "xlsx", "xltm" to "xlsx",
        "pptm" to "pptx", "ppsx" to "pptx", "ppsm" to "pptx", "potx" to "pptx", "potm" to "pptx",
    )

    private val mimes = mapOf(
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "doc" to "application/msword",
        "odt" to "application/vnd.oasis.opendocument.text",
        "rtf" to "application/rtf",
        "txt" to "text/plain",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "xls" to "application/vnd.ms-excel",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "csv" to "text/csv",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "ppt" to "application/vnd.ms-powerpoint",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "docm" to "application/vnd.ms-word.document.macroEnabled.12",
        "dotx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
        "dotm" to "application/vnd.ms-word.template.macroEnabled.12",
        "xlsm" to "application/vnd.ms-excel.sheet.macroEnabled.12",
        "xltx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
        "xltm" to "application/vnd.ms-excel.template.macroEnabled.12",
        "pptm" to "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
        "ppsx" to "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
        "ppsm" to "application/vnd.ms-powerpoint.slideshow.macroEnabled.12",
        "potx" to "application/vnd.openxmlformats-officedocument.presentationml.template",
        "potm" to "application/vnd.ms-powerpoint.template.macroEnabled.12",
        "pdf" to "application/pdf",
        "pages" to "application/vnd.apple.pages",
    )

    private val extraMimes = mapOf(
        "text/rtf" to "rtf",
        "application/x-rtf" to "rtf",
        "text/richtext" to "rtf",
        "text/comma-separated-values" to "csv",
        "text/x-comma-separated-values" to "csv",
        "text/x-csv" to "csv",
        "application/csv" to "csv",
        "application/x-csv" to "csv",
        "application/vnd.ms-word" to "doc",
        "application/x-msexcel" to "xls",
        "application/msexcel" to "xls",
        "application/x-excel" to "xls",
        "application/mspowerpoint" to "ppt",
        "application/x-mspowerpoint" to "ppt",
        "application/x-pdf" to "pdf",
        "application/acrobat" to "pdf",
        "text/pdf" to "pdf",
        "application/x-iwork-pages-sffpages" to "pages",
    )

    /** MIME-Typen für den System-Dateiauswahldialog. */
    val pickerMimeTypes: Array<String> =
        (mimes.values + extraMimes.keys + "application/octet-stream")
            .distinct().toTypedArray()

    fun ext(name: String): String =
        if (name.contains('.')) name.substringAfterLast('.').lowercase() else ""

    fun baseName(name: String): String =
        if (name.contains('.')) name.substringBeforeLast('.') else name

    fun kindOfExt(ext: String): DocKind? = kinds[ext.lowercase()]

    fun kindOf(name: String): DocKind? = kindOfExt(ext(name))

    fun isSupported(name: String): Boolean = kindOf(name) != null

    /** Nur anzeigen, nicht zurückschreiben (Apple Pages). */
    fun isViewOnly(ext: String): Boolean = ext.lowercase() == "pages"

    fun mimeOfExt(ext: String): String = mimes[ext.lowercase()] ?: "application/octet-stream"

    fun extOfMime(mime: String?): String? {
        if (mime == null) return null
        val m = mime.substringBefore(';').trim().lowercase()
        return mimes.entries.firstOrNull { it.value == m }?.key ?: extraMimes[m]
    }

    /**
     * Format, in dem die Engine eine Datei zurückschreiben kann. Die alten
     * Binärformate (DOC/XLS/PPT) kann x2t nur lesen – sie werden zu OOXML.
     */
    fun saveExtFor(ext: String): String = when (val e = ext.lowercase()) {
        "doc" -> "docx"
        "xls" -> "xlsx"
        "ppt" -> "pptx"
        "pages" -> "docx"
        else -> variants[e] ?: e
    }

    /** Endung, unter der die Engine die Datei öffnet (Varianten → Grundformat). */
    fun editorExt(ext: String): String = ext.lowercase().let { variants[it] ?: it }
}
