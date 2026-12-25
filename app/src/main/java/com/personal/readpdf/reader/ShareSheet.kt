package com.personal.readpdf.reader

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.personal.readpdf.MainActivity
import com.personal.readpdf.R
import com.personal.readpdf.engine.EngineFailure
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace
import com.personal.readpdf.files.isNoSpace
import com.personal.readpdf.files.SaveResult
import com.personal.readpdf.files.shareIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Always part of the reading screen, so it is still there when the user comes back from picking a place. */
@Composable
fun Sharing(model: ReaderViewModel, session: ReadingSession, snackbar: SnackbarHostState, shown: Boolean, onExport: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { place ->
        if (place != null) scope.launch {
            val result = snackbar.showWhile(resources.getString(R.string.saving)) { model.saveCopy(session, place) }
            val message = when (result) {
                SaveResult.SAVED -> R.string.saved
                SaveResult.NO_SPACE -> R.string.save_no_space
                SaveResult.FAILED -> R.string.save_failed
            }
            snackbar.showSnackbar(resources.getString(message))
        }
    }
    if (shown) ShareSheet(onDismiss, onShare = { scope.launch { share(context, snackbar) { model.shareUri(session) } } }, onShareLocked = { scope.launch { share(context, snackbar) { model.shareLockedUri(session) } } }, onSave = { picker.launch(session.file.name) }, onExport = onExport)
}

/** Opens Android's share menu for the file that [prepare] makes ready. */
suspend fun share(context: Context, snackbar: SnackbarHostState, type: String = "application/pdf", prepare: suspend () -> Uri) {
    val problem = try {
        val uri = snackbar.showWhile(context.getString(R.string.preparing)) { prepare() }
        openShareMenu(context, listOf(uri), type)
        return
    } catch (_: NoSpace) {
        R.string.save_no_space
    } catch (_: FileUnavailable) {
        R.string.problem_unavailable
    } catch (_: NotAllowed) {
        R.string.notes_not_allowed
    } catch (_: EngineFailure) {
        R.string.problem_engine
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) { // storage apps, a damaged PDF and a full disk all fail in their own ways
        Log.w("Sharing", "Sharing failed", e)
        if (e.isNoSpace()) R.string.save_no_space else R.string.share_failed
    }
    snackbar.showSnackbar(context.getString(problem))
}

fun openShareMenu(context: Context, uris: List<Uri>, type: String) {
    val notHere = arrayOf(ComponentName(context, MainActivity::class.java)) // this app can open PDFs too
    context.startActivity(Intent.createChooser(shareIntent(uris, type), null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, notHere))
}

/** Says what is going on if it takes longer than a moment. */
suspend fun <T> SnackbarHostState.showWhile(message: String, work: suspend () -> T): T = coroutineScope {
    val notice = launch {
        delay(500)
        showSnackbar(message, duration = SnackbarDuration.Indefinite)
    }
    try {
        work()
    } finally {
        notice.cancel()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareSheet(onDismiss: () -> Unit, onShare: () -> Unit, onShareLocked: () -> Unit, onSave: () -> Unit, onExport: () -> Unit) = ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        ShareChoice(R.drawable.ic_share, R.string.share_pdf) { onDismiss(); onShare() }
        ShareChoice(R.drawable.ic_lock, R.string.share_locked, R.string.share_locked_hint) { onDismiss(); onShareLocked() }
        ShareChoice(R.drawable.ic_save, R.string.save_copy) { onDismiss(); onSave() }
        Surface({ onDismiss(); onExport() }, Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 0.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Row(Modifier.padding(16.dp, 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_word), null)
                Column {
                    Text(stringResource(R.string.export))
                    Text(stringResource(R.string.export_hint), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun ShareChoice(@DrawableRes icon: Int, @StringRes name: Int, @StringRes hint: Int? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(24.dp, 8.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column {
        Text(stringResource(name))
        if (hint != null) Text(stringResource(hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The PDF's author doesn't let others change it. */
class NotAllowed : Exception()
