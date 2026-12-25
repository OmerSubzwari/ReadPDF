package com.personal.readpdf.reader

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.engine.OutlineEntry
import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.library.PageColours
import kotlinx.coroutines.launch

enum class PanelTab(@param:StringRes val title: Int) {
    CONTENTS(R.string.contents), THUMBNAILS(R.string.thumbnails), BOOKMARKS(R.string.bookmarks), NOTES(R.string.notes)
}

/** Four ways to find a page. Covers the reading screen until something is chosen. */
@Composable
fun ContentsPanel(session: ReadingSession, bookmarks: List<Bookmark>, colours: PageColours, tab: PanelTab, onTab: (PanelTab) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val snackbar = remember { SnackbarHostState() }
    fun open(page: Int, y: Float = 0f) {
        onClose()
        session.jumpTo(page, y)
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                    SecondaryScrollableTabRow(tab.ordinal, edgePadding = 0.dp) {
                        for (each in PanelTab.entries) Tab(each == tab, { onTab(each) }, text = { Text(stringResource(each.title), maxLines = 1) })
                    }
                }
                when (tab) {
                    PanelTab.CONTENTS -> Contents(session, ::open)
                    PanelTab.THUMBNAILS -> ThumbnailGrid(session, colours) { open(it) }
                    PanelTab.BOOKMARKS -> Bookmarks(session, bookmarks, snackbar) { open(it) }
                    PanelTab.NOTES -> NotesList(session, snackbar, ::open)
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Contents(session: ReadingSession, onOpen: (Int, Float) -> Unit) {
    val entries = produceState<List<OutlineEntry>?>(null) { value = session.outline() }.value ?: return
    if (entries.isEmpty()) return Empty(R.string.no_contents)
    val currentPage = entries.map { it.page }.filter { it in 0..session.viewer.currentPage }.maxOrNull()
    val current = entries.indexOfFirst { it.page == currentPage } // the chapter being read
    LazyColumn(Modifier.testTag("contents"), rememberLazyListState(current.coerceAtLeast(0))) {
        items(entries.size) { index ->
            val entry = entries[index]
            val exists = entry.page >= 0
            val colour = if (exists) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            Row(
                Modifier.fillMaxWidth()
                    .background(if (index == current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable(enabled = exists) { onOpen(entry.page, entry.y) }
                    .padding(start = (16 + 16 * entry.depth.coerceAtMost(6)).dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Text(entry.title, Modifier.weight(1f), color = colour)
                if (exists) Text("${entry.page + 1}", Modifier.padding(start = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ThumbnailGrid(session: ReadingSession, colours: PageColours, onOpen: (Int) -> Unit) {
    val current = session.viewer.currentPage
    val filter = remember(colours) { colourMatrix(colours)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } }
    LazyVerticalGrid(
        GridCells.Adaptive(100.dp),
        Modifier.testTag("thumbnails"),
        rememberLazyGridState(current),
        PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items((0 until session.viewer.sizes.size).toList()) { page ->
            val picture by produceState(session.thumbnails.get(page), page) { value = session.thumbnails.draw(page) }
            val description = stringResource(R.string.go_to_page_number, page + 1)
            Column(
                Modifier.clickable { onOpen(page) }.semantics(mergeDescendants = true) { contentDescription = description },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val edge = if (page == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                val frame = Modifier.fillMaxWidth().aspectRatio(0.707f).border(if (page == current) 3.dp else 1.dp, edge)
                picture?.let { Image(it.asImageBitmap(), null, frame, contentScale = ContentScale.Fit, colorFilter = filter) } ?: Box(frame)
                Text("${page + 1}", Modifier.padding(4.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun Bookmarks(session: ReadingSession, bookmarks: List<Bookmark>, snackbar: SnackbarHostState, onOpen: (Int) -> Unit) {
    var renaming by remember { mutableStateOf<Bookmark?>(null) }
    val scope = rememberCoroutineScope()
    val removed = stringResource(R.string.bookmark_removed)
    val undo = stringResource(R.string.undo)
    if (bookmarks.isEmpty()) Empty(R.string.no_bookmarks)
    LazyColumn {
        items(bookmarks) { bookmark ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(bookmark.page) }.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(bookmark.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${bookmark.page + 1}", Modifier.padding(horizontal = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton({ renaming = bookmark }) { Icon(Icons.Filled.Edit, stringResource(R.string.rename, bookmark.label)) }
                IconButton({
                    session.setBookmarks { it - bookmark }
                    scope.launch { if (snackbar.showSnackbar(removed, undo, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) session.setBookmarks { it + bookmark } }
                }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete, bookmark.label)) }
            }
        }
    }
    renaming?.let { bookmark ->
        InputDialog(R.string.rename_title, R.string.save, bookmark.label, null, KeyboardType.Text, isValid = { it.isNotBlank() }, onDismiss = { renaming = null }) { label ->
            session.setBookmarks { all -> all.map { if (it == bookmark) it.copy(label = label.trim()) else it } }
            renaming = null
        }
    }
}

@Composable
private fun Empty(@StringRes text: Int) = Text(stringResource(text), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)

@Composable
fun GoToPageDialog(pageCount: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) = InputDialog(
    R.string.go_to_page, R.string.go, "", stringResource(R.string.go_to_page_hint, pageCount), KeyboardType.Number,
    isValid = { it.toIntOrNull() in 1..pageCount }, onDismiss,
) { onGo(it.toInt()) }

/** One line of text with a button that only works while the text is valid. */
@Composable
private fun InputDialog(
    @StringRes title: Int, @StringRes button: Int, start: String, hint: String?, keyboard: KeyboardType,
    isValid: (String) -> Boolean, onDismiss: () -> Unit, onDone: (String) -> Unit,
) {
    var text by remember { mutableStateOf(start) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.focusRequester(focus), singleLine = true,
                placeholder = hint?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (isValid(text)) onDone(text) }),
            )
        },
        confirmButton = { TextButton({ onDone(text) }, enabled = isValid(text)) { Text(stringResource(button)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
