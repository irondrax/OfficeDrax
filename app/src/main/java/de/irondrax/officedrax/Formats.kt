package de.irondrax.officedrax

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/** Die drei Dokumentarten – wie Word, Excel und PowerPoint. */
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
}

object Formats {
    private val kinds = mapOf(
        "docx" to DocKind.WORD, "doc" to DocKind.WORD, "odt" to DocKind.WORD,
        "rtf" to DocKind.WORD, "txt" to DocKind.WORD,
        "xlsx" to DocKind.CELL, "xls" to DocKind.CELL, "ods" to DocKind.CELL, "csv" to DocKind.CELL,
        "pptx" to DocKind.SLIDE, "ppt" to DocKind.SLIDE, "odp" to DocKind.SLIDE,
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
        "pdf" to "application/pdf",
    )

    private val extraMimes = mapOf(
        "text/rtf" to "rtf",
        "text/comma-separated-values" to "csv",
        "application/csv" to "csv",
    )

    /** MIME-Typen für den System-Dateiauswahldialog. */
    val pickerMimeTypes: Array<String> =
        (mimes.filterKeys { it != "pdf" }.values + extraMimes.keys + "application/octet-stream")
            .distinct().toTypedArray()

    fun ext(name: String): String =
        if (name.contains('.')) name.substringAfterLast('.').lowercase() else ""

    fun baseName(name: String): String =
        if (name.contains('.')) name.substringBeforeLast('.') else name

    fun kindOfExt(ext: String): DocKind? = kinds[ext.lowercase()]

    fun kindOf(name: String): DocKind? = kindOfExt(ext(name))

    fun isSupported(name: String): Boolean = kindOf(name) != null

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
    fun saveExtFor(ext: String): String = when (ext.lowercase()) {
        "doc" -> "docx"
        "xls" -> "xlsx"
        "ppt" -> "pptx"
        else -> ext.lowercase()
    }
}
