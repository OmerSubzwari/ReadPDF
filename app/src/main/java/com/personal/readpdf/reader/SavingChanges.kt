package com.personal.readpdf.reader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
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
import com.personal.readpdf.files.Saving
import kotlinx.coroutines.launch

/** Why the changes can't go into the user's own file. */
enum class SaveProblem(@param:StringRes val text: Int) {
    READ_ONLY(R.string.save_read_only),
    SIGNED(R.string.save_signed),
    CHANGED_ELSEWHERE(R.string.save_changed_elsewhere),
    FAILED(R.string.save_failed_copy),
    INTERRUPTED(R.string.save_interrupted),
}

/**
 * What the Save button does. This also asks what to do with the changes when the user closes the PDF. It is always part
 * of the reading screen, so it is still there when the user comes back from picking a place.
 */
@Composable
fun rememberSaving(model: ReaderViewModel, session: ReadingSession, snackbar: SnackbarHostState): () -> Unit {
    val tabs = model.tabs
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var leaving by remember(session) { mutableStateOf(false) } // close the PDF once everything is saved
    var asking by remember(session) { mutableStateOf(false) }
    var problem by remember(session) { mutableStateOf<SaveProblem?>(null) }

    fun cancel() {
        asking = false
        problem = null
        leaving = false
        if (tabs.isAskedAbout(session)) tabs.cancel()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { place ->
        if (place == null) cancel()
        else scope.launch {
            val closeAfter = leaving
            leaving = false
            val result = snackbar.showWhile(resources.getString(R.string.saving)) { model.saveAsCopy(session, place, reopen = !closeAfter) }
            if (result == SaveResult.SAVED) {
                if (closeAfter) tabs.closed(session)
                return@launch
            }
            tabs.stopAsking()
            snackbar.showSnackbar(resources.getString(if (result == SaveResult.NO_SPACE) R.string.save_no_space else R.string.save_failed))
        }
    }

    fun save(thenClose: Boolean) {
        scope.launch {
            leaving = thenClose
            problem = model.whyNotSave(session)
            if (problem != null) return@launch
            val result = snackbar.showWhile(resources.getString(R.string.saving)) { model.save(session) }
            when (result) {
                Saving.SAVED -> if (thenClose) tabs.closed(session) else snackbar.showSnackbar(resources.getString(R.string.changes_saved))
                Saving.CHANGED_ELSEWHERE -> problem = SaveProblem.CHANGED_ELSEWHERE
                Saving.NO_SPACE -> {
                    leaving = false
                    tabs.stopAsking()
                    snackbar.showSnackbar(resources.getString(R.string.save_no_space))
                }
                Saving.FAILED -> problem = SaveProblem.FAILED
                Saving.INTERRUPTED -> problem = SaveProblem.INTERRUPTED
            }
        }
    }

    if (asking) AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text(stringResource(R.string.leave_title)) },
        text = { Text(stringResource(R.string.leave_text, session.file.name)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton({ asking = false; save(thenClose = true) }) { Text(stringResource(R.string.save)) }
                TextButton({ asking = false; leaving = true; picker.launch(session.file.name) }) { Text(stringResource(R.string.save_as_copy)) }
                TextButton({ asking = false; scope.launch { session.discard(); tabs.closed(session) } }) { Text(stringResource(R.string.discard)) }
                TextButton(::cancel) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
    problem?.let {
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(stringResource(R.string.save_copy_title)) },
            text = { Text(stringResource(it.text)) },
            confirmButton = { TextButton({ problem = null; picker.launch(session.file.name) }) { Text(stringResource(R.string.save_as_copy)) } },
            dismissButton = { TextButton(::cancel) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val isAskedAbout = tabs.isAskedAbout(session)
    LaunchedEffect(session, isAskedAbout) {
        if (isAskedAbout) if (session.changes.unsaved) asking = true else tabs.closed(session)
    }
    return { save(thenClose = false) }
}
