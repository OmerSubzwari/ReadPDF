package com.personal.readpdf.export

/** Every paragraph on a line of its own, and an empty line where the PDF has some space. */
fun plainText(laid: Laid): String = buildString {
    for (page in laid.sections.flatMap { it.pages }) {
        if (page.blocks.isEmpty()) continue
        if (isNotEmpty()) append('\n')
        var isFirst = true
        for (block in page.blocks) {
            val words = when (block) {
                is Paragraph -> (if (block.bullet > 0) "• " else "") + block.text
                is TableBlock -> block.rows.joinToString("\n") { row -> row.joinToString("\t") { cell -> cell.paragraphs.joinToString(" ") { it.text } }.trimEnd() }
                is PictureBlock -> continue
            }
            if (!isFirst && block.before > 4) append('\n')
            append(words).append('\n')
            isFirst = false
        }
    }
}
