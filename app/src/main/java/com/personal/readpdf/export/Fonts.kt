package com.personal.readpdf.export

import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.MONO
import com.personal.readpdf.engine.SERIF

/** Fonts that come with Word or Windows. PDFs write their names without spaces. */
private val KNOWN = listOf(
    "Aptos Display", "Aptos Narrow", "Aptos", "Arial Black", "Arial Narrow", "Arial", "Bahnschrift", "Book Antiqua", "Bookman Old Style", "Calibri Light", "Calibri",
    "Cambria Math", "Cambria", "Candara", "Century Gothic", "Century Schoolbook", "Century", "Comic Sans MS", "Consolas", "Constantia", "Corbel", "Courier New",
    "Franklin Gothic Book", "Franklin Gothic Medium", "Garamond", "Georgia", "Gill Sans MT", "Impact", "Lucida Console", "Lucida Sans Unicode", "Palatino Linotype",
    "Rockwell", "Segoe Print", "Segoe Script", "Segoe UI", "Sylfaen", "Tahoma", "Times New Roman", "Trebuchet MS", "Verdana",
    "MS Gothic", "MS Mincho", "Yu Gothic", "Yu Mincho", "SimSun", "SimHei", "Microsoft YaHei", "Malgun Gothic", "Batang", "Sakkal Majalla", "Traditional Arabic", "Simplified Arabic",
).associateBy { it.replace(" ", "").lowercase() }

/** Free and older fonts that look nearly the same as one that Word has. */
private val SIMILAR = listOf(
    "helvetica" to "Arial", "nimbussan" to "Arial", "liberationsans" to "Arial", "arimo" to "Arial",
    "nimbusrom" to "Times New Roman", "liberationserif" to "Times New Roman", "tinos" to "Times New Roman", "times" to "Times New Roman",
    "nimbusmon" to "Courier New", "liberationmono" to "Courier New", "cousine" to "Courier New", "courier" to "Courier New", "cmtt" to "Courier New", "sftt" to "Courier New", "lmmono" to "Courier New",
    "cmss" to "Arial", "sfss" to "Arial", "lmsans" to "Arial",
    "cm" to "Times New Roman", "sfrm" to "Times New Roman", "lmroman" to "Times New Roman", "carlito" to "Calibri", "caladea" to "Cambria", "palatino" to "Palatino Linotype", "garamond" to "Garamond",
)

/** The name for Word of the font that a PDF uses, or of one like it. */
internal fun wordFont(look: Look): String {
    val name = look.font.lowercase().replace(" ", "")
    val family = name.substringBefore(',').substringBefore('-')
    return KNOWN[family] ?: KNOWN[family.removeSuffix("mt").removeSuffix("ps")]
        ?: SIMILAR.firstOrNull { (start, _) -> name.startsWith(start) }?.second
        ?: when {
            look.has(MONO) -> "Courier New"
            look.has(SERIF) -> "Times New Roman"
            else -> "Arial"
        }
}
