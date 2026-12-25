package com.personal.readpdf.engine

import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.PDFWidget

const val FIELD_TEXT = 0
const val FIELD_TICK = 1
const val FIELD_CHOICE = 2
/** Of a group of these, one is on. */
const val FIELD_ONE_OF = 3
const val TICKED = "on"

private const val MAX_FIELDS_PER_PAGE = 500
private const val MAX_VALUE = 2_000 // in a list, because one answer can't be larger than 1 MB

/**
 * The parts of a form that can be filled in. MuPDF would also change read-only fields and accept text that is
 * too long or a choice that doesn't exist, so that is checked here. What a change replaced is kept here for undoing.
 */
internal class Forms(private val document: PDFDocument) {
    private sealed interface Filled
    private class Value(val page: Int, val id: Int, val before: String, val after: String) : Filled
    /** Ticks belong together, also on different pages: switching one on switches others off. */
    private class Ticks(val group: PDFObject, val before: State, val after: State) : Filled
    private class State(val value: PDFObject, val shown: List<Pair<PDFObject, PDFObject>>)

    private val changes = mutableListOf<Filled>()

    fun list(page: PDFPage, number: Int): List<FormField> = page.widgets.orEmpty().filter { it.type() != null }.take(MAX_FIELDS_PER_PAGE).map { widget ->
        FormField().apply {
            id = widget.`object`.asIndirect()
            this.page = number
            type = widget.type()!!
            val box = widget.bounds
            left = box.x0; top = box.y0; right = box.x1; bottom = box.y1
            label = widget.label.orEmpty()
            value = widget.current().take(MAX_VALUE)
            options = if (type == FIELD_CHOICE) widget.choices().map { it.name }.toTypedArray() else emptyArray()
            multiline = type == FIELD_TEXT && widget.isMultiline
            password = type == FIELD_TEXT && widget.has(PDFWidget.TX_FIELD_IS_PASSWORD)
            freeText = type == FIELD_CHOICE && widget.has(PDFWidget.CH_FIELD_IS_EDIT)
            maxLength = if (type == FIELD_TEXT) widget.maxLen.coerceAtLeast(0) else 0
        }
    }

    fun value(page: PDFPage, id: Int): String = find(page, id).current()

    /** Gives the number of the change, or 0 if the field already had that value. */
    fun set(page: PDFPage, number: Int, id: Int, value: String): Int {
        val widget = find(page, id)
        val type = checkNotNull(widget.type()) { "This field can't be filled in" }
        if (value == widget.current()) return 0
        if (type == FIELD_TICK || type == FIELD_ONE_OF) {
            val group = widget.`object`.head()
            val before = stateOf(group)
            widget.toggle()
            widget.update()
            page.update()
            changes += Ticks(group, before, stateOf(group))
        } else {
            val before = widget.value.orEmpty()
            val after = when {
                type == FIELD_CHOICE -> widget.choices().find { it.name == value }?.code
                    ?: value.also { check(value.isEmpty() || widget.has(PDFWidget.CH_FIELD_IS_EDIT)) { "Not one of the choices" } }
                widget.maxLen > 0 -> value.take(widget.maxLen)
                else -> value
            }
            write(page, widget, after)
            changes += Value(number, id, before, after)
        }
        return changes.size
    }

    /** [withPage] opens the page that a change was on. */
    fun undo(change: Int, withPage: (Int, (PDFPage) -> Unit) -> Unit) = restore(change, withPage, { it.before }, { it.before })
    fun redo(change: Int, withPage: (Int, (PDFPage) -> Unit) -> Unit) = restore(change, withPage, { it.after }, { it.after })

    private fun restore(change: Int, withPage: (Int, (PDFPage) -> Unit) -> Unit, value: (Value) -> String, state: (Ticks) -> State) {
        when (val filled = changes[change - 1]) {
            is Value -> withPage(filled.page) { page -> write(page, find(page, filled.id), value(filled)) }
            is Ticks -> state(filled).let { wanted ->
                if (wanted.value.isNull) filled.group.delete("V") else filled.group.put("V", wanted.value)
                for ((tick, shown) in wanted.shown) if (shown.isNull) tick.delete("AS") else tick.put("AS", shown)
            }
        }
    }

    private fun write(page: PDFPage, widget: PDFWidget, value: String) {
        if (widget.type() == FIELD_CHOICE) {
            // MuPDF draws what is stored, but some choices are stored as a code. So it draws the name first
            widget.setChoiceValue(widget.choices().find { it.code == value }?.name ?: value)
            widget.update()
            page.update()
            widget.`object`.head().put("V", document.newString(value))
        } else {
            widget.setTextValue(value)
            widget.update()
            page.update()
        }
    }

    private fun find(page: PDFPage, id: Int) =
        checkNotNull(page.widgets.orEmpty().find { it.`object`.asIndirect() == id && id > 0 }) { "Field $id isn't on the page" }

    private fun PDFWidget.has(flag: Int) = fieldFlags and flag != 0

    /** Null for what can't be filled in: read-only fields, lists with several choices, buttons and certificate signatures. */
    private fun PDFWidget.type(): Int? = when {
        isReadOnly -> null
        fieldType == PDFWidget.TYPE_TEXT -> FIELD_TEXT
        fieldType == PDFWidget.TYPE_CHECKBOX -> FIELD_TICK
        fieldType == PDFWidget.TYPE_RADIOBUTTON -> FIELD_ONE_OF
        (fieldType == PDFWidget.TYPE_COMBOBOX || fieldType == PDFWidget.TYPE_LISTBOX) && !has(PDFWidget.CH_FIELD_IS_MULTI_SELECT) -> FIELD_CHOICE
        else -> null
    }

    private fun PDFWidget.current(): String = when (type()) {
        FIELD_TICK, FIELD_ONE_OF -> if (`object`.get("AS").let { it.isNull || it.asName() == "Off" }) "" else TICKED
        FIELD_CHOICE -> value.orEmpty().let { stored -> choices().find { it.code == stored }?.name ?: stored }
        else -> value.orEmpty()
    }

    private class Choice(val code: String, val name: String)

    private fun PDFWidget.choices(): List<Choice> {
        val all = `object`.getInheritable("Opt")
        if (!all.isArray) return emptyList()
        return List(all.size()) { all.get(it) }.map { if (it.isArray) Choice(it.get(0).asString(), it.get(1).asString()) else Choice(it.asString(), it.asString()) }
    }

    /** The object that holds the value: the highest one that the name belongs to. */
    private fun PDFObject.head(): PDFObject {
        var at = this
        while (at.get("T").isNull && at.get("Parent").isDictionary) at = at.get("Parent")
        return at
    }

    private fun stateOf(group: PDFObject) = State(group.get("V"), ticksOf(group).map { it to it.get("AS") })

    private fun ticksOf(group: PDFObject): List<PDFObject> {
        val kids = group.get("Kids")
        return if (kids.isArray) List(kids.size()) { kids.get(it) }.flatMap { ticksOf(it) } else listOf(group)
    }
}
