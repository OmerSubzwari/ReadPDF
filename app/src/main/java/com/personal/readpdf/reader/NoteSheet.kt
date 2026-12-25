package com.personal.readpdf.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.engine.NOTE_OTHER
import com.personal.readpdf.engine.NOTE_TEXT
import com.personal.readpdf.engine.Note

/** Notes with number 0 can't be changed, unless they are new. */
val Note.canChange get() = id > 0 && kind != NOTE_OTHER

/**
 * Shows a note and lets the user change it. Closing the sheet keeps what was typed. [onDone] gets a
 * changed copy if anything is different. A new note without text isn't kept.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteSheet(note: Note, isNew: Boolean, onDone: (Note) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var text by remember(note) { mutableStateOf(note.text) }
    var colour by remember(note) { mutableIntStateOf(note.colour) }
    var size by remember(note) { mutableFloatStateOf(note.width) }
    val focus = remember { FocusRequester() }
    val editable = isNew || note.canChange
    val close = {
        if (editable && (text != note.text || !isNew && (colour != note.colour || size != note.width)) && (text.isNotBlank() || note.kind != NOTE_TEXT)) onDone(note.copy(text, colour, size))
        onDismiss()
    }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            if (note.marked.isNotBlank()) Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(rgb(colour), CircleShape))
                Text(note.marked, Modifier.padding(start = 12.dp), maxLines = 4, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (editable) {
                OutlinedTextField(
                    text,
                    { text = it },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text(stringResource(if (note.kind == NOTE_TEXT) R.string.text_box else R.string.note)) },
                    minLines = 3,
                    maxLines = 10,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                ColourDots(coloursOf(note), colour) { colour = it }
            } else Text(text.ifBlank { stringResource(R.string.note_other) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (note.kind == NOTE_TEXT) SizeButtons(Tool.TEXT, Tool.TEXT.sizes.indexOf(size)) { size = Tool.TEXT.sizes[it] } // deleting is beside its frame
                else if (!isNew && note.id > 0) TextButton({ onDismiss(); onDelete() }) { Text(stringResource(R.string.delete_note), color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.weight(1f))
                Button(close) { Text(stringResource(R.string.done)) }
            }
        }
        LaunchedEffect(Unit) { if (isNew) focus.requestFocus() }
    }
}
