package com.personal.readpdf.pages

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.App
import com.personal.readpdf.R
import com.personal.readpdf.files.SaveResult
import com.personal.readpdf.reader.share
import com.personal.readpdf.reader.showWhile
import kotlinx.coroutines.launch

/**
 * Moves, turns, deletes, adds and takes out pages. [name] is the PDF's name, for the ones made of its pages. While [busy],
 * nothing can be tapped. [saveOnly] and [shareOnly] make a PDF of some of the pages.
 */
@Composable
fun PagesScreen(
    editor: PageEditor,
    name: String,
    startAt: Int,
    busy: Boolean,
    snackbar: SnackbarHostState,
    onSave: () -> Unit,
    onDone: () -> Unit,
    saveOnly: suspend (List<PlacedPage>, Uri) -> SaveResult,
    shareOnly: suspend (List<PlacedPage>, String) -> Uri,
) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState(if (startAt < 6) 0 else startAt + 1) // the hint comes before the pages
    var adding by remember { mutableStateOf(false) }
    var addShown by remember { mutableStateOf(false) }
    var extractShown by remember { mutableStateOf(false) }
    val picked = editor.pages.filter { it.id in editor.picked }

    fun say(text: String, onUndo: (() -> Unit)? = null) {
        snackbar.currentSnackbarData?.dismiss()
        scope.launch {
            val result = snackbar.showSnackbar(text, if (onUndo != null) resources.getString(R.string.undo) else null, duration = if (onUndo != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) onUndo?.invoke()
        }
    }

    fun add(work: suspend () -> Boolean) {
        scope.launch {
            adding = true
            val before = editor.added
            val complete = try {
                snackbar.showWhile(resources.getString(R.string.preparing), work)
            } finally {
                adding = false
            }
            val new = editor.added
            if (new === before) return@launch
            if (complete) say(resources.getQuantityString(R.plurals.add_done, new.size, new.size)) // else the problems are being shown
            grid.animateScrollToItem(editor.settled.indexOfFirst { it.id == new.first().id } + 1)
        }
    }

    val pickers = rememberPagePickers({ add { editor.addPdfs(app, it) } }, { add { editor.addPhotos(app, it) } })
    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { place ->
        if (place != null) scope.launch {
            val result = snackbar.showWhile(resources.getString(R.string.saving)) { saveOnly(editor.settled.filter { it.id in editor.picked }, place) }
            say(resources.getString(when (result) {
                SaveResult.SAVED -> R.string.extract_saved
                SaveResult.NO_SPACE -> R.string.save_no_space
                SaveResult.FAILED -> R.string.save_failed
            }))
        }
    }
    LaunchedEffect(editor) { for (text in editor.messages) snackbar.showSnackbar(text) }
    BackHandler(onBack = onDone)
    BackHandler(enabled = picked.isNotEmpty(), onBack = editor::pickNone)
    BackHandler(enabled = busy || adding) { }

    val sides = WindowInsets.safeDrawing
    Surface(Modifier.fillMaxSize()) {
        Column(if (busy || adding) Modifier.withoutTouch() else Modifier) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    Modifier.fillMaxWidth().windowInsetsPadding(sides.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).heightIn(min = 56.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (picked.isNotEmpty()) {
                        IconButton(editor::pickNone) { Icon(Icons.Filled.Close, stringResource(R.string.pages_pick_none)) }
                        Text(stringResource(R.string.pages_picked, picked.size), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (editor.canUndo) IconButton(editor::undo) { Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo)) }
                        TextButton(editor::pickAll, enabled = picked.size < editor.pages.size) { Text(stringResource(R.string.pages_pick_all)) }
                    } else {
                        IconButton(editor::undo, enabled = editor.canUndo) { Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo)) }
                        IconButton(editor::redo, enabled = editor.canRedo) { Icon(painterResource(R.drawable.ic_redo), stringResource(R.string.redo)) }
                        Spacer(Modifier.weight(1f))
                        if (editor.unsaved && editor.pages.isNotEmpty()) TextButton(onSave) { Text(stringResource(R.string.save)) }
                        Button(onDone, Modifier.padding(start = 4.dp, end = 8.dp)) { Text(stringResource(R.string.done)) }
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                val count = editor.pages.size
                val hint = if (count == 0) stringResource(R.string.pages_none) else pluralStringResource(if (editor.isNew) R.plurals.pages_hint_new else R.plurals.pages_hint, count, count)
                PageGrid(editor, grid, hint, Modifier.fillMaxSize().windowInsetsPadding(sides.only(WindowInsetsSides.Horizontal)).padding(horizontal = 16.dp))
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().windowInsetsPadding(sides.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(4.dp)) {
                    val some = picked.isNotEmpty()
                    Tool(rememberVectorPainter(Icons.Filled.Add), R.string.pages_add, true, Modifier.weight(1f)) { addShown = true }
                    Tool(painterResource(R.drawable.ic_rotate), R.string.pages_rotate, some, Modifier.weight(1f)) { editor.turnPicked() }
                    Tool(painterResource(R.drawable.ic_extract), R.string.pages_extract, some, Modifier.weight(1f)) { extractShown = true }
                    Tool(rememberVectorPainter(Icons.Filled.Delete), R.string.pages_delete, some, Modifier.weight(1f)) {
                        val deleted = editor.deletePicked()
                        val after = editor.settled
                        if (deleted == 0) say(resources.getString(R.string.pages_keep_one))
                        else say(resources.getQuantityString(R.plurals.pages_deleted, deleted, deleted)) { if (editor.settled === after) editor.undo() }
                    }
                }
            }
        }
    }

    if (addShown) AddSheet(after = editor.pages.indexOfLast { it.id in editor.picked } + 1, pickers) { addShown = false }
    if (extractShown) {
        val newName = pluralStringResource(R.plurals.extract_name, picked.size, picked.size, name.dropLast(4))
        PagesSheet(pluralStringResource(R.plurals.extract_title, picked.size, picked.size), stringResource(R.string.extract_hint), { extractShown = false }) {
            PagesChoice(R.drawable.ic_save, stringResource(R.string.extract_save), stringResource(R.string.extract_save_hint)) { extractShown = false; savePicker.launch(newName) }
            PagesChoice(R.drawable.ic_share, stringResource(R.string.extract_share), stringResource(R.string.extract_share_hint)) {
                extractShown = false
                scope.launch { share(context, snackbar) { shareOnly(picked, newName) } }
            }
        }
    }
}

private fun Modifier.withoutTouch() = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

@Composable
private fun Tool(icon: Painter, name: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) = TextButton(onClick, modifier, enabled, contentPadding = PaddingValues(2.dp, 8.dp)) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null) // the label says it
        Text(stringResource(name), maxLines = 1, style = MaterialTheme.typography.labelMedium)
    }
}
