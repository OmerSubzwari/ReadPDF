package com.personal.readpdf.export

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.personal.readpdf.R
import com.personal.readpdf.reader.ReaderViewModel
import com.personal.readpdf.reader.ReadingSession
import com.personal.readpdf.reader.openShareMenu
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** More than this doesn't fit into what one app can hand to another. */
private const val MAX_SHARED = 300

private enum class Which { ALL, HERE, SOME }

private class Words(@StringRes val name: Int, @StringRes val about: Int, @StringRes val making: Int, @DrawableRes val icon: Int)

private val WORDS = mapOf(
    ExportKind.WORD to Words(R.string.export_word, R.string.export_word_about, R.string.export_word_making, R.drawable.ic_word),
    ExportKind.IMAGES to Words(R.string.export_images, R.string.export_images_about, R.string.export_images_making, R.drawable.ic_photo),
    ExportKind.TEXT to Words(R.string.export_text, R.string.export_text_about, R.string.export_text_making, R.drawable.ic_text),
)

/** Always part of the reading screen, so it is still there when the user comes back from picking a place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Exporting(model: ReaderViewModel, session: ReadingSession, snackbar: SnackbarHostState, shown: Boolean, onDismiss: () -> Unit) {
    val exports = model.exports
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val count = session.viewer.sizes.size
    var kind by rememberSaveable { mutableStateOf(ExportKind.WORD) }
    var which by rememberSaveable { mutableStateOf(Which.ALL) }
    var typed by rememberSaveable { mutableStateOf("") }
    var png by rememberSaveable { mutableStateOf(false) }
    val pages = when (which) {
        Which.ALL -> (0 until count).toList()
        Which.HERE -> listOf(session.viewer.currentPage)
        Which.SOME -> pagesOf(typed, count)
    }
    val choice = pages?.let { ExportChoice(kind, it, png) }

    // Only while the app is in front: Android doesn't open the share menu for an app in the background
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(exports, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            for (outcome in exports.outcomes) {
                onDismiss()
                val unread = when (outcome) {
                    is Outcome.Ready -> outcome.unread
                    is Outcome.Saved -> outcome.unread
                    is Outcome.SavedPictures -> outcome.unread
                    is Outcome.Problem -> 0
                }
                if (outcome is Outcome.Ready) openShareMenu(context, outcome.uris, outcome.type)
                val message = when (outcome) {
                    is Outcome.Ready -> null
                    is Outcome.Saved -> resources.getString(R.string.export_saved, outcome.name)
                    is Outcome.SavedPictures -> resources.getQuantityString(R.plurals.export_saved_pictures, outcome.count, outcome.count)
                    Outcome.Problem.NO_TEXT -> resources.getString(R.string.export_no_text)
                    Outcome.Problem.NO_SPACE -> resources.getString(R.string.save_no_space)
                    Outcome.Problem.UNREADABLE -> resources.getString(R.string.export_unreadable)
                    Outcome.Problem.FAILED -> resources.getString(R.string.export_failed)
                }
                val left = if (unread > 0) resources.getQuantityString(R.plurals.export_unread, unread, unread) else null
                listOfNotNull(message, left).takeIf { it.isNotEmpty() }?.let { scope.launch { snackbar.showSnackbar(it.joinToString(". ")) } }
            }
        }
    }

    val places: Map<ExportKind, ManagedActivityResultLauncher<String, Uri?>> = listOf(ExportKind.WORD, ExportKind.TEXT).associateWith {
        // Not a reference to a local function: Compose takes those for equal and would keep the first choice
        rememberLauncherForActivityResult(CreateDocument(it.type)) { place -> if (place != null && choice != null) exports.save(session, choice, place) }
    }

    if (!shown) return
    val busy by rememberUpdatedState(exports.running != null)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !busy })
    ModalBottomSheet(onDismiss, sheetState = sheet, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !busy)) {
        // Short exports are over before anyone could read this
        var takesLong by remember { mutableStateOf(false) }
        LaunchedEffect(busy) {
            takesLong = false
            if (busy) delay(400)
            takesLong = busy
        }
        val running = exports.running
        if (running != null && takesLong) Progress(running, exports::cancel) else Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.export), style = MaterialTheme.typography.titleMedium)
            Text(session.file.name, Modifier.padding(top = 2.dp, bottom = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Choice(ExportKind.entries, kind, { stringResource(WORDS.getValue(it).name) }, { WORDS.getValue(it).icon }) { kind = it }
            val whyNot = whyNoText(session)
            if (whyNot != null && kind != ExportKind.IMAGES) Notice(whyNot) { kind = ExportKind.IMAGES } else {
                Text(stringResource(WORDS.getValue(kind).about), Modifier.padding(top = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                if (count > 1) {
                    Heading(R.string.export_pages)
                    Choice(Which.entries, which, { nameOf(it, count, session.viewer.currentPage + 1) }) { which = it }
                    if (which == Which.SOME) PagesField(typed, pages?.size, count) { typed = it }
                }
                if (kind == ExportKind.IMAGES) {
                    Heading(R.string.export_picture_kind)
                    Choice(listOf(false, true), png, { stringResource(if (it) R.string.export_png else R.string.export_jpeg) }) { png = it }
                }
                Row(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.spacedBy(12.dp)) {
                    if (kind != ExportKind.IMAGES || Gallery.isAvailable) {
                        FilledTonalButton({
                            if (choice != null) places[kind]?.launch(exports.nameOf(session, choice)) ?: exports.save(session, choice, null)
                        }, Modifier.weight(1f).testTag("export save"), enabled = choice != null && !busy) { Labelled(R.drawable.ic_save, R.string.export_save) }
                    }
                    Button({
                        if (choice == null) return@Button
                        if (kind == ExportKind.IMAGES && choice.pages.size > MAX_SHARED) {
                            onDismiss()
                            scope.launch { snackbar.showSnackbar(resources.getString(R.string.export_too_many, MAX_SHARED)) }
                        } else exports.share(session, choice)
                    }, Modifier.weight(1f).testTag("export share"), enabled = choice != null && !busy) { Labelled(R.drawable.ic_share, R.string.share) }
                }
            }
        }
    }
}

@Composable
private fun nameOf(which: Which, count: Int, page: Int) = when (which) {
    Which.ALL -> stringResource(R.string.export_all, count)
    Which.HERE -> stringResource(R.string.export_page, page)
    Which.SOME -> stringResource(R.string.export_some)
}

/** Why there can't be a Word or text file, or null. Looking for text in a long scan takes a moment. */
@Composable
private fun whyNoText(session: ReadingSession): Int? = produceState<Int?>(null, session) {
    value = when {
        !session.selection.mayCopy() -> R.string.export_not_allowed
        !session.hasText() -> R.string.export_scan
        else -> null
    }
}.value

@Composable
private fun Notice(@StringRes why: Int, onImages: () -> Unit) = Surface(Modifier.fillMaxWidth().padding(top = 16.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    Column(Modifier.padding(16.dp, 14.dp, 16.dp, 4.dp)) {
        Text(stringResource(why), style = MaterialTheme.typography.bodyMedium)
        TextButton(onImages) { Text(stringResource(R.string.export_as_images)) }
    }
}

@Composable
private fun Heading(@StringRes text: Int) = Text(stringResource(text), Modifier.padding(top = 18.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)

@Composable
private fun Labelled(@DrawableRes icon: Int, @StringRes text: Int) {
    Icon(painterResource(icon), null, Modifier.padding(end = 8.dp).size(20.dp))
    Text(stringResource(text), maxLines = 1)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(all: List<T>, chosen: T, name: @Composable (T) -> String, icon: ((T) -> Int)? = null, onChoose: (T) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    all.forEachIndexed { index, one ->
        SegmentedButton(
            chosen == one, { onChoose(one) }, SegmentedButtonDefaults.itemShape(index, all.size),
            icon = { if (icon != null) Icon(painterResource(icon(one)), null, Modifier.size(18.dp)) },
        ) { Text(name(one), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun PagesField(typed: String, picked: Int?, count: Int, onType: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (typed.isEmpty()) focus.requestFocus() }
    OutlinedTextField(
        typed, onType, Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus),
        label = { Text(stringResource(R.string.export_pages)) },
        supportingText = { Text(if (picked != null) pluralStringResource(R.plurals.export_picked, picked, picked) else stringResource(R.string.export_wrong_pages, count)) },
        isError = picked == null && typed.isNotBlank(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
        singleLine = true,
    )
}

@Composable
private fun Progress(running: Exports.Running, onCancel: () -> Unit) = Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
    Text(stringResource(WORDS.getValue(running.kind).making), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.export_progress, running.page, running.pages), Modifier.padding(top = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    LinearProgressIndicator({ running.page.toFloat() / running.pages }, Modifier.fillMaxWidth().padding(top = 20.dp))
    FilledTonalButton(onCancel, Modifier.fillMaxWidth().padding(top = 24.dp), enabled = !running.isSaving) { Text(stringResource(R.string.cancel), Modifier.align(Alignment.CenterVertically)) }
}
