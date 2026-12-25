package com.personal.readpdf.reader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.personal.readpdf.R
import com.personal.readpdf.files.SaveResult
import com.personal.readpdf.pages.PageEditor
import com.personal.readpdf.pages.PagesScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The Pages screen over the PDF that is being read. [onSave] belongs to [session], which changes when the pages were moved. */
@Composable
fun EditPages(model: ReaderViewModel, changes: PageChanges, session: ReadingSession, onSave: () -> Unit, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var busy by remember { mutableStateOf(false) }
    var toSave by remember { mutableStateOf<ReadingSession?>(null) }

    fun whileReading(then: () -> Unit) = scope.whileBusy({ busy = it }) {
        if (snackbar.showWhile(resources.getString(R.string.preparing)) { model.readPages() }) then()
    }

    LaunchedEffect(toSave, session) {
        if (toSave !== session) return@LaunchedEffect // it is on its way
        toSave = null
        onSave()
    }
    PagesScreen(
        changes.editor,
        session.file.name,
        startAt = remember { session.viewer.currentPage },
        busy,
        snackbar,
        onSave = { whileReading { toSave = changes.session } },
        onDone = { whileReading { model.closePages() } },
        saveOnly = { pages, to -> model.saveOnly(changes.editor, pages, to) },
        shareOnly = { pages, name -> model.shareOnly(changes.editor, pages, name) },
    )
}

/** The Pages screen for a PDF that doesn't exist yet. */
@Composable
fun NewPdf(model: ReaderViewModel, editor: PageEditor, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val name = stringResource(R.string.make_name)
    var busy by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { place ->
        if (place != null) scope.whileBusy({ busy = it }) {
            val result = snackbar.showWhile(resources.getString(R.string.saving)) { model.saveNew(editor, place) }
            if (result != SaveResult.SAVED) scope.launch { snackbar.showSnackbar(resources.getString(if (result == SaveResult.NO_SPACE) R.string.save_no_space else R.string.save_failed)) }
        }
    }
    PagesScreen(
        editor,
        name,
        startAt = 0,
        busy,
        snackbar,
        onSave = { picker.launch(name) },
        onDone = { if (editor.pages.isEmpty()) onClose() else asking = true },
        saveOnly = { pages, to -> model.saveOnly(editor, pages, to) },
        shareOnly = { pages, newName -> model.shareOnly(editor, pages, newName) },
    )
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.make_leave_title)) },
        text = { Text(stringResource(R.string.make_leave_text)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton({ asking = false; picker.launch(name) }) { Text(stringResource(R.string.save)) }
                TextButton({ asking = false; onClose() }) { Text(stringResource(R.string.make_discard)) }
                TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

private fun CoroutineScope.whileBusy(onBusy: (Boolean) -> Unit, work: suspend () -> Unit) = launch {
    onBusy(true)
    try {
        work()
    } finally {
        onBusy(false)
    }
}
