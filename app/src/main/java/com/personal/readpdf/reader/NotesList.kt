package com.personal.readpdf.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.App
import com.personal.readpdf.R
import com.personal.readpdf.engine.NOTE_OTHER
import com.personal.readpdf.engine.Note
import kotlinx.coroutines.launch

/** The notes of a whole PDF. [pagesRead] is how far looking for them has come. */
class AllNotes(val notes: List<Note>, val pagesRead: Int)

/** All notes in the PDF as text. Markdown shows marked text as quotes. */
fun notesAsText(title: String, notes: List<Note>, markdown: Boolean, page: (Int) -> String): String = buildString {
    append(if (markdown) "# $title\n" else "$title\n")
    for ((number, onPage) in notes.groupBy { it.page }) {
        append(if (markdown) "\n## ${page(number + 1)}\n" else "\n${page(number + 1)}\n")
        for (note in onPage) {
            append('\n')
            if (note.marked.isNotBlank()) append(if (markdown) "> ${note.marked}\n" else "\"${note.marked}\"\n")
            if (note.marked.isNotBlank() && note.text.isNotBlank() && markdown) append('\n')
            if (note.text.isNotBlank()) append(note.text.trim()).append('\n')
        }
    }
}

@Composable
fun NotesList(session: ReadingSession, snackbar: SnackbarHostState, onOpen: (Int, Float) -> Unit) = Column {
    val all by produceState(AllNotes(emptyList(), 0), session.changes.version) { session.changes.all(session.viewer.sizes.size) { value = it } }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pages = session.viewer.sizes.size
    if (all.pagesRead < pages) LinearProgressIndicator({ all.pagesRead / pages.toFloat() }, Modifier.fillMaxWidth())
    else if (all.notes.isEmpty()) Text(stringResource(R.string.no_notes), Modifier.fillMaxWidth().padding(32.dp))
    if (all.pagesRead == pages && all.notes.isNotEmpty()) Row(Modifier.padding(horizontal = 4.dp)) {
        for (markdown in listOf(false, true)) TextButton({
            scope.launch {
                share(context, snackbar, if (markdown) "text/markdown" else "text/plain") {
                    val text = notesAsText(session.file.name, session.changes.complete(all.notes), markdown) { context.getString(R.string.bookmark_label, it) }
                    (context.applicationContext as App).outgoing.shareText(session.file.name.removeSuffix(".pdf") + if (markdown) ".md" else ".txt", text)
                }
            }
        }) { Text(stringResource(if (markdown) R.string.notes_as_markdown else R.string.notes_as_text)) }
    }
    LazyColumn(Modifier.testTag("notes")) {
        items(all.notes) { note ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(note.page, note.top) }.padding(16.dp, 12.dp).height(IntrinsicSize.Min)) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(rgb(note.colour), CircleShape))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (note.marked.isNotBlank()) Text(note.marked, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (note.text.isNotBlank()) Text(note.text, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (note.marked.isBlank() && note.text.isBlank()) Text(stringResource(if (note.kind == NOTE_OTHER) R.string.note_other else R.string.note))
                }
                Text("${note.page + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
