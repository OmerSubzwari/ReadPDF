package com.personal.readpdf.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.engine.FIELD_CHOICE
import com.personal.readpdf.engine.FormField
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.orNull

/** The fields of a form that can be filled in, for the pages on the screen. */
class Forms(private val pdf: OpenPdf) {
    private class Known(val version: Int, val fields: List<FormField>)
    private val pages = mutableStateMapOf<Int, Known>()
    private var mayFill: Boolean? = null

    fun on(page: Int): List<FormField> = pages[page]?.fields.orEmpty()

    /** [version] rises with every change to the PDF. */
    suspend fun load(page: Int, version: Int) {
        pages[page]?.let { if (it.version == version || it.fields.isEmpty()) return } // changes never add fields
        val allowed = mayFill ?: (orNull("Can't ask about filling in") { pdf.call { it.canFill() } } ?: false).also { mayFill = it }
        pages[page] = Known(version, if (allowed) orNull("Page $page has no fields") { pdf.call { it.fields(page) } }.orEmpty() else emptyList())
    }

    fun at(viewer: ViewerState, touch: Offset, reach: Float): FormField? {
        val page = viewer.toPage(touch)?.page ?: return null
        return on(page).filter { field ->
            val start = viewer.toScreen(page, field.left, field.top)
            val end = viewer.toScreen(page, field.right, field.bottom)
            touch.x in start.x - reach..end.x + reach && touch.y in start.y - reach..end.y + reach
        }.minByOrNull { // the nearest one, because ticks can be close together
            val middle = viewer.toScreen(page, (it.left + it.right) / 2, (it.top + it.bottom) / 2)
            val isInside = viewer.toPoints(page, touch).run { x in it.left..it.right && y in it.top..it.bottom }
            if (isInside) 0f else (middle - touch).getDistance()
        }
    }
}

/** A light tint, so people see where they can fill something in. */
fun DrawScope.drawFields(viewer: ViewerState, forms: Forms) {
    for (page in viewer.visiblePages) for (field in forms.on(page)) {
        val start = viewer.toScreen(page, field.left, field.top)
        val end = viewer.toScreen(page, field.right, field.bottom)
        drawRect(Color(0x262196F3), start, Size(end.x - start.x, end.y - start.y))
    }
}

/** For fields with text or a choice; ticks don't need it. */
@Composable
fun FieldDialog(field: FormField, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember(field) { mutableStateOf(TextFieldValue(field.value, TextRange(field.value.length))) }
    val focus = remember { FocusRequester() }
    val typing = field.type != FIELD_CHOICE || field.freeText
    AlertDialog(
        onDismiss,
        title = { Text(field.label.ifBlank { stringResource(R.string.field) }, maxLines = 3) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
                if (typing) OutlinedTextField(
                    text,
                    { if (field.maxLength == 0 || it.text.length <= field.maxLength) text = it },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = !field.multiline,
                    minLines = if (field.multiline) 3 else 1,
                    maxLines = if (field.multiline) 8 else 1,
                    supportingText = if (field.maxLength > 0) { { Text(stringResource(R.string.field_length, text.text.length, field.maxLength)) } } else null,
                    visualTransformation = if (field.password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (field.password) KeyboardType.Password else KeyboardType.Text,
                        imeAction = if (field.multiline) ImeAction.Default else ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onDone(text.text) }),
                )
                for (option in field.options) Row(
                    Modifier.fillMaxWidth().selectable(option == text.text, role = Role.RadioButton) { if (typing) text = TextFieldValue(option) else onDone(option) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(option == text.text, onClick = null)
                    Text(option, Modifier.padding(start = 12.dp))
                }
            }
        },
        confirmButton = { if (typing) TextButton({ onDone(text.text) }) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    LaunchedEffect(field) { if (typing) focus.requestFocus() }
}
