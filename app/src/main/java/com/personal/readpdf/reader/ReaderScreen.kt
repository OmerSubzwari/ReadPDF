package com.personal.readpdf.reader

import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.view.accessibility.AccessibilityManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.personal.readpdf.R
import com.personal.readpdf.aloud.Aloud
import com.personal.readpdf.aloud.AloudBar
import com.personal.readpdf.aloud.BackToTheVoice
import com.personal.readpdf.aloud.NoVoiceSheet
import com.personal.readpdf.aloud.VoiceColour
import com.personal.readpdf.aloud.VoiceSheet
import com.personal.readpdf.aloud.openVoiceSettings
import com.personal.readpdf.engine.FIELD_ONE_OF
import com.personal.readpdf.engine.FIELD_TICK
import com.personal.readpdf.engine.FormField
import com.personal.readpdf.engine.NOTE_STICKY
import com.personal.readpdf.engine.NOTE_TEXT
import com.personal.readpdf.engine.Note
import com.personal.readpdf.engine.TICKED
import com.personal.readpdf.export.Exporting
import com.personal.readpdf.home.Covers
import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.library.Settings
import com.personal.readpdf.tabs.OpenPdfsButton
import com.personal.readpdf.tabs.OpenPdfsSheet
import com.personal.readpdf.text.LargePicture
import com.personal.readpdf.text.LookSheet
import com.personal.readpdf.text.PlaceOnPage
import com.personal.readpdf.text.TextItem
import com.personal.readpdf.text.TextView
import com.personal.readpdf.text.textLook
import com.personal.readpdf.text.textPaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(model: ReaderViewModel, covers: Covers, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val state by model.state.collectAsState()
    when (val state = state) {
        ReaderState.Closed -> Unit
        is ReaderState.Opening -> Opening(state, onClose)
        is ReaderState.NeedsPassword -> PasswordDialog(state.wrong, model::tryPassword, onClose)
        is ReaderState.Failed -> Failed(state.problem, model::tryAgain, { model.open(it, fromOtherApp = false) }, onClose)
        is ReaderState.Reading -> Reading(model, state.session, onClose)
        is ReaderState.NewPdf -> NewPdf(model, state.editor, onClose)
    }
    // Not part of one PDF's screen, so it stays while the user closes some of them
    OpenPdfsSheet(model.tabs, model.library.collectAsState().value, covers, (state as? ReaderState.Reading)?.session?.file?.fingerprint, onOther = model::close)
}

/** Most files open at once, so this only appears after a second. */
@Composable
private fun Opening(state: ReaderState.Opening, onCancel: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(1000)
        visible = true
    }
    if (!visible) return
    Message {
        if (state.copied != null && state.total != null && state.total > 0) {
            LinearProgressIndicator({ (state.copied.toFloat() / state.total).coerceIn(0f, 1f) })
        } else {
            CircularProgressIndicator()
        }
        val copied = state.copied?.let { (it / 1_000_000).toInt() }
        val total = state.total?.let { (it / 1_000_000).toInt() }
        Text(
            when {
                copied == null -> stringResource(R.string.opening)
                total == null -> stringResource(R.string.copying, copied)
                else -> stringResource(R.string.copying_of, copied, total)
            }
        )
        TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun Failed(problem: Problem, onTryAgain: () -> Unit, onFound: (Uri) -> Unit, onClose: () -> Unit) = Message {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) onFound(it) }
    val text = when (problem) {
        Problem.DAMAGED -> R.string.problem_damaged
        Problem.UNAVAILABLE -> R.string.problem_unavailable
        Problem.NO_SPACE -> R.string.problem_no_space
        Problem.ENGINE -> R.string.problem_engine
    }
    Text(stringResource(text), textAlign = TextAlign.Center)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClose) { Text(stringResource(R.string.close)) }
        if (problem == Problem.UNAVAILABLE) TextButton({ picker.launch(arrayOf("application/pdf")) }) { Text(stringResource(R.string.find_file)) }
        if (problem != Problem.DAMAGED) Button(onTryAgain) { Text(stringResource(R.string.try_again)) }
    }
}

@Composable
private fun Message(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
    Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) { content() }

/** The password is deliberately not kept in the saved state, which Android writes to storage. */
@Composable
private fun PasswordDialog(wrong: Boolean, onOpen: (String) -> Unit, onCancel: () -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.password_title)) },
        text = {
            OutlinedTextField(
                password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.password_label)) },
                singleLine = true,
                isError = wrong,
                supportingText = if (wrong) { { Text(stringResource(R.string.password_wrong)) } } else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onOpen(password) }),
            )
        },
        confirmButton = { TextButton({ onOpen(password) }, enabled = password.isNotEmpty()) { Text(stringResource(R.string.password_open)) } },
        dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Reading(model: ReaderViewModel, session: ReadingSession, onClose: () -> Unit) {
    val viewer = session.viewer
    val library by model.library.collectAsState()
    val settings = library.settings
    val bookmarks = library.find(session.file.fingerprint)?.bookmarks.orEmpty()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var barsShown by remember(session) { mutableStateOf(false) }
    var shareShown by remember(session) { mutableStateOf(false) }
    var exportShown by remember(session) { mutableStateOf(false) }
    var moreShown by remember(session) { mutableStateOf(false) }
    var goToPageShown by remember(session) { mutableStateOf(false) }
    var searchShown by remember(session) { mutableStateOf(false) }
    val search by session.search.state.collectAsState()
    val selection by session.selection.state.collectAsState()
    val searching = search.matches.isNotEmpty() && !searchShown
    var askToOpen by remember(session) { mutableStateOf<String?>(null) }
    var peek by remember(session) { mutableStateOf<LinkAction.GoTo?>(null) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = LocalHapticFeedback.current
    val linkReach = with(LocalDensity.current) { 8.dp.toPx() }
    val unsupported = stringResource(R.string.link_unsupported)
    val noText = stringResource(R.string.selection_no_text)
    val noCopying = stringResource(R.string.copy_not_allowed)
    val copied = stringResource(R.string.copied)
    val noApp = stringResource(R.string.link_no_app)
    var panel by remember(session) { mutableStateOf<PanelTab?>(null) }
    val changes = session.changes
    val markup = session.markup
    var openNote by remember(session) { mutableStateOf<Note?>(null) }
    var openField by remember(session) { mutableStateOf<FormField?>(null) }
    var drawSignature by remember(session) { mutableStateOf(false) }
    val signatureFailed = stringResource(R.string.signature_failed)
    val pages by model.pages.collectAsState()
    var openingPages by remember(session) { mutableStateOf(false) }
    val preparing = stringResource(R.string.preparing)
    val text = session.text
    var lookShown by remember(session) { mutableStateOf(false) }
    var largePicture by remember(session) { mutableStateOf<TextItem?>(null) }
    var switching by remember(session) { mutableStateOf(false) }
    val nothingToRead = stringResource(R.string.text_none)
    val aloud = session.aloud
    var voiceShown by remember(session) { mutableStateOf(false) }
    var noVoice by remember(session) { mutableStateOf(false) }
    var startingVoice by remember(session) { mutableStateOf(false) }
    val readFrom = stringResource(R.string.aloud_here)
    fun <T> withVoice(work: suspend () -> T, then: suspend (T) -> Unit) {
        if (!startingVoice) scope.launch {
            startingVoice = true
            try {
                then(snackbar.showWhile(preparing, work))
            } finally {
                startingVoice = false
            }
        }
    }
    fun startVoice(begin: suspend () -> Aloud.Start) = withVoice(begin) { start ->
        when (start) {
            Aloud.Start.STARTED -> barsShown = false
            Aloud.Start.NO_VOICE, Aloud.Start.WRONG_VOICE -> noVoice = true
            Aloud.Start.NO_TEXT -> snackbar.showSnackbar(resources.getString(if (session.hasText()) R.string.aloud_nothing_here else R.string.aloud_no_text))
        }
    }
    val coverPx = with(LocalDensity.current) { 100.dp.roundToPx() }
    LaunchedEffect(aloud.isOn, coverPx) { viewer.cover(if (aloud.isOn) coverPx else 0) }
    LaunchedEffect(aloud) { for (message in aloud.messages) snackbar.showSnackbar(resources.getString(message)) }
    val save = rememberSaving(model, session, snackbar)
    val noteDeleted = stringResource(R.string.note_deleted)
    val undoLabel = stringResource(R.string.undo)
    BackHandler(enabled = markup.active) { if (markup.selected != null) markup.select(null) else markup.close() }
    LaunchedEffect(changes) { for (text in changes.messages) snackbar.showSnackbar(resources.getString(text)) }
    ReadingWindow(settings)
    HideBarsOnTheirOwn(barsShown, session) { barsShown = false }
    SystemBars(shown = barsShown || markup.active || pages != null)
    BackHandler(enabled = searching) { session.search.clear() }
    BackHandler(enabled = selection != null) { session.selection.clear() }

    val covered = moreShown || shareShown || exportShown || searchShown || panel != null || peek != null || openNote != null || openField != null || drawSignature || pages != null || lookShown || largePicture != null || voiceShown || noVoice || model.tabs.isShown
    DisposableEffect(session, settings.volumeKeys, covered, text.isOn, aloud.isOn) { // the voice needs the volume keys
        model.turnPage = if (!settings.volumeKeys || covered || aloud.isOn) null else if (text.isOn) text::turnPage else viewer::turnPage
        onDispose { model.turnPage = null }
    }
    val brightness = remember(session) { Brightness() }
    WindowBrightness(brightness)

    val current = viewer.currentPage + 1
    val count = viewer.sizes.size
    val description = stringResource(R.string.page_description, current, count)
    Box(Modifier.fillMaxSize().background(if (text.isOn) settings.colours.textPaper.paper else settings.colours.behindPages ?: MaterialTheme.colorScheme.surfaceContainerHighest)) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            if (text.isOn) TextView(
                text,
                settings.textLook(text.bodySize),
                search,
                description,
                onTap = { barsShown = !barsShown },
                onSize = { size -> model.change { it.copy(textSize = size) } },
                onEdgeDrag = if (settings.edgeBrightness) { by -> brightness.change(by, context) } else null,
                onCopyingForbidden = { scope.launch { if (snackbar.showSnackbar(noCopying, readFrom, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) startVoice { session.readAloudFromHere() } } },
                onPicture = { largePicture = it },
                spoken = aloud.sentence,
                onReadFrom = { startVoice { session.readAloudFromHere() } },
                modifier = Modifier.fillMaxSize(),
            ) else PageView(
                viewer,
                session.pictures,
                settings.colours,
                Modifier.fillMaxSize().testTag("pages").semantics {
                    contentDescription = description
                    onClick { barsShown = !barsShown; true } // for TalkBack
                },
                onTap = { touch ->
                    if (selection != null) session.selection.clear()
                    else if (markup.selected != null) markup.select(null)
                    else if (markup.active) {
                        val placing = markup.tool == Tool.TEXT || markup.tool == Tool.SIGNATURE // also on top of a highlight
                        val note = changes.noteAt(viewer, touch, linkReach) { !placing || it.isBox }
                        val place = viewer.toPage(touch)
                        val signature = model.signature.picture
                        if (note != null && note.isBox && note.id > 0) markup.select(note)
                        else if (note != null) scope.launch { openNote = changes.complete(note) }
                        else if (place == null) Unit
                        else if (markup.tool == Tool.NOTE) openNote = newSticky(place, Tool.NOTE.colour(settings), viewer)
                        else if (markup.tool == Tool.TEXT) openNote = newTextBox(place, "", Tool.TEXT.colour(settings), Tool.TEXT.size(settings), viewer.sizes[place.page])
                        else if (markup.tool == Tool.SIGNATURE && signature == null) drawSignature = true
                        else if (markup.tool == Tool.SIGNATURE && signature != null) scope.launch {
                            markup.select(changes.addPicture(newPicture(place, signature.height / signature.width.toFloat(), viewer.sizes[place.page]), signature))
                        }
                    } else scope.launch {
                        val field = session.forms.at(viewer, touch, linkReach)
                        if (field != null) {
                            when (field.type) {
                                FIELD_TICK -> changes.fill(field, if (field.value == TICKED) "" else TICKED)
                                FIELD_ONE_OF -> changes.fill(field, TICKED)
                                else -> openField = changes.complete(field)
                            }
                            return@launch
                        }
                        when (val link = session.links.at(touch, linkReach)) {
                            null -> {
                                val note = changes.noteAt(viewer, touch, linkReach / 2) { it.kind <= NOTE_STICKY } // the others show all they have
                                if (note == null) barsShown = !barsShown else openNote = changes.complete(note)
                            }
                            is LinkAction.GoTo -> session.jumpTo(link.page, link.y)
                            is LinkAction.OpenWeb -> askToOpen = link.address
                            LinkAction.Unsupported -> snackbar.showSnackbar(unsupported)
                            LinkAction.Broken -> Unit
                        }
                    }
                },
                onDoubleTap = { touch ->
                    val page = viewer.toPage(touch)?.page ?: viewer.currentPage
                    scope.launch { viewer.glideTo(viewer.toggledWidth(session.textWidth(page), touch)) }
                },
                onLongPress = { touch ->
                    scope.launch {
                        val link = session.links.at(touch, linkReach)
                        val result = if (link is LinkAction.GoTo) null else session.selection.selectWord(touch, reach = linkReach * 2)
                        if (link is LinkAction.GoTo) peek = link
                        if (link is LinkAction.GoTo || result == TextSelection.Result.SELECTED) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (result == TextSelection.Result.NO_TEXT) snackbar.showSnackbar(noText)
                    }
                },
                onEdgeDrag = if (settings.edgeBrightness) { by -> brightness.change(by, context) } else null,
                drawing = markup.drawing,
                overlay = {
                    drawFields(viewer, session.forms)
                    drawPreviews(viewer, markup.previews)
                    aloud.lines?.let { spoken -> for ((page, lines) in spoken.all) if (page in viewer.visiblePages) drawBoxes(viewer, page, lines, VoiceColour) }
                    drawMatches(viewer, search)
                    text.pageFlash?.let { drawFlash(viewer, it) }
                    selection?.let { if (it.page in viewer.visiblePages) drawBoxes(viewer, it.page, it.quads, SelectionColour) }
                },
            )
            selection?.let { selected ->
                if (selected.page in viewer.visiblePages) SelectionControls(viewer, session.selection, selected) { SelectionBar(
                    onMark = { tool ->
                        session.selection.clear()
                        val kind = if (tool == Tool.NOTE) Tool.HIGHLIGHT else tool
                        val note = newNote(kind.kind, selected.page, kind.colour(settings), selected.quads)
                        if (tool == Tool.NOTE) openNote = note.also { it.marked = selected.text } else scope.launch { changes.add(note) }
                    },
                    onReadFrom = { startVoice { session.readAloudFromHere() } },
                    onCopy = { scope.launch {
                        if (!session.selection.mayCopy()) {
                            snackbar.showSnackbar(noCopying)
                            return@launch
                        }
                        copyToClipboard(context, selected.text)
                        session.selection.clear()
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) snackbar.showSnackbar(copied) // newer versions show it themselves
                    } },
                ) }
            }
            markup.selected?.let { note ->
                if (note.page in viewer.visiblePages) BoxFrame(
                    viewer,
                    note,
                    onPlaced = { dx, dy, wider ->
                        changes.complete(note)?.let { before -> changes.edit(before, before.placed(dx, dy, wider, viewer.sizes[note.page])) }
                    },
                    onEdit = if (note.kind == NOTE_TEXT) { { scope.launch { openNote = changes.complete(note) } } } else null,
                    onDelete = { scope.launch { changes.remove(note) } },
                )
            }
            for (page in viewer.visiblePages) if (session.pictures.hasFailed(page)) {
                Text(
                    stringResource(R.string.page_failed, page + 1),
                    Modifier.offset { viewer.toScreen(page, 0f, 0f).run { IntOffset(x.roundToInt(), y.roundToInt()) } }.padding(32.dp),
                    color = Color.Gray,
                )
            }
        }
        AnimatedVisibility(barsShown && !markup.active, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            val label = stringResource(R.string.bookmark_label, current)
            val removed = stringResource(R.string.bookmark_removed)
            val undo = stringResource(R.string.undo)
            val here = bookmarks.filter { it.page == viewer.currentPage }
            TopBar(session.file.name, stringResource(R.string.page_number, current, count), here.isNotEmpty(), library.open.size, save.takeIf { changes.unsaved }, onClose, onList = { barsShown = false; model.tabs.show() }, onPage = { goToPageShown = true }) {
                if (here.isEmpty()) session.setBookmarks { it + Bookmark(current - 1, label) }
                else {
                    session.setBookmarks { it - here.toSet() }
                    scope.launch { if (snackbar.showSnackbar(removed, undo, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) session.setBookmarks { it + here } }
                }
            }
        }
        AnimatedVisibility(barsShown && !searching && !markup.active, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            BottomBar(text.isOn, onMarkup = { barsShown = false; session.search.clear(); markup.open() }, onLook = { barsShown = false; lookShown = true }, onText = {
                if (!switching) scope.launch {
                    switching = true
                    try {
                        val on = !text.isOn
                        if (!if (on) snackbar.showWhile(preparing) { session.readAsText(true) } else session.readAsText(false)) snackbar.showSnackbar(nothingToRead)
                    } finally {
                        switching = false
                    }
                }
            }, onSearch = { barsShown = false; searchShown = true }, onShare = { barsShown = false; shareShown = true }, onMore = { barsShown = false; moreShown = true })
        }
        if (markup.active) {
            Box(Modifier.align(Alignment.TopCenter)) {
                MarkupTopBar(changes, { scope.launch { changes.undo() } }, { scope.launch { changes.redo() } }, save) { markup.close() }
            }
            Box(Modifier.align(Alignment.BottomCenter)) {
                MarkupTools(
                    markup,
                    settings,
                    model.signature.picture,
                    onColour = { tool, colour -> model.change { it.copy(toolColours = it.toolColours + (tool.name to colour)) } },
                    onSize = { tool, size -> model.change { it.copy(toolSizes = it.toolSizes + (tool.name to size)) } },
                    onNewSignature = { drawSignature = true },
                    onDeleteSignature = { scope.launch(Dispatchers.IO) { model.signature.delete() } },
                )
            }
        }
        if (searching && !markup.active) Box(Modifier.align(Alignment.BottomCenter)) { SearchBar(session.search, search, onList = { searchShown = true }) }
        val overBar = if (markup.active) 124.dp else if (barsShown || searching) 80.dp else 20.dp
        if (aloud.isOn) {
            AloudBar(aloud, settings.voiceSpeed, onVoice = { voiceShown = true }, onPlay = { aloud.play(); session.follower.comeBack() }, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = overBar))
            if (session.follower.isAway) BackToTheVoice(session.follower::comeBack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = overBar + 80.dp))
        }
        val overPlayer = if (!aloud.isOn) 0.dp else overBar + if (session.follower.isAway) 60.dp else 8.dp
        val wayBack = session.jumps.lastPage.takeIf { !markup.active }
        wayBack?.let { page ->
            FilledTonalButton(
                session::jumpBack,
                Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, bottom = 80.dp + overPlayer),
                elevation = ButtonDefaults.elevatedButtonElevation(),
            ) { Text(stringResource(R.string.jump_back, page + 1)) }
        }
        BrightnessLabel(brightness, Modifier.align(Alignment.Center))
        if (pages == null) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = overPlayer + if (markup.active && !aloud.isOn) 112.dp else if (wayBack != null) 132.dp else 72.dp))
    }
    openNote?.let { note ->
        val isNew = note.id == 0 && note !in changes.notesOn(note.page)
        NoteSheet(
            note,
            isNew,
            onDone = { changed ->
                if (note.kind == NOTE_TEXT && (changed.text != note.text || changed.width != note.width)) changed.fitText(viewer.sizes[note.page], anew = true)
                scope.launch {
                    if (!isNew) changes.edit(note, changed)
                    else changes.add(changed)?.let { if (it.isBox) markup.select(it) }
                }
            },
            onDelete = {
                scope.launch {
                    val deleted = changes.remove(note) ?: return@launch
                    if (!markup.active && snackbar.showSnackbar(noteDeleted, undoLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) changes.undo(only = deleted)
                }
            },
            onDismiss = { openNote = null },
        )
    }
    openField?.let { field ->
        FieldDialog(field, onDone = { openField = null; scope.launch { changes.fill(field, it) } }, onDismiss = { openField = null })
    }
    if (drawSignature) SignatureDialog(onDismiss = { drawSignature = false }, onSave = { picture ->
        drawSignature = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { model.signature.save(picture) }
            } catch (_: IOException) {
                snackbar.showSnackbar(signatureFailed)
            }
        }
    })
    peek?.let { target ->
        Peek(session.links, target, settings.colours, onDismiss = { peek = null }) {
            peek = null
            session.jumpTo(target.page, target.y)
        }
    }
    askToOpen?.let { address ->
        OpenLinkDialog(address, onDismiss = { askToOpen = null }) {
            askToOpen = null
            if (!openOutside(context, address)) scope.launch { snackbar.showSnackbar(noApp) }
        }
    }
    val noVoiceSettings = stringResource(R.string.aloud_no_settings)
    val openSettings = { if (!openVoiceSettings(context)) scope.launch { snackbar.showSnackbar(noVoiceSettings) } }
    if (voiceShown) VoiceSheet(aloud, settings.voiceSpeed, onSettings = { voiceShown = false; openSettings() }) { voiceShown = false }
    if (noVoice) NoVoiceSheet(aloud, onSettings = { noVoice = false; openSettings() }) { noVoice = false }
    if (lookShown) LookSheet(settings, model::change) { lookShown = false }
    largePicture?.let { LargePicture(text, it) { largePicture = null } }
    if (moreShown) {
        val noMargins = stringResource(R.string.crop_nothing)
        MoreSheet(
            session,
            settings,
            onSettings = model::change,
            onCrop = { on -> scope.launch { if (!session.setCrop(on)) snackbar.showSnackbar(noMargins) } },
            onPanel = { moreShown = false; panel = it },
            onPages = {
                moreShown = false
                if (!openingPages) scope.launch {
                    openingPages = true
                    val problem = snackbar.showWhile(preparing) { model.editPages(session) }
                    openingPages = false
                    if (problem != null) snackbar.showSnackbar(resources.getString(problem))
                }
            },
            onReadAloud = { moreShown = false; startVoice { session.readAloud() } },
            onVoice = { moreShown = false; withVoice({ session.prepareVoice() }) { voiceShown = true } },
            onDismiss = { moreShown = false },
        )
    }
    Sharing(model, session, snackbar, shareShown, onExport = { exportShown = true }) { shareShown = false }
    Exporting(model, session, snackbar, exportShown) { exportShown = false }
    pages?.let { EditPages(model, it, session, save, snackbar) }
    if (goToPageShown) GoToPageDialog(count, onDismiss = { goToPageShown = false }) { page ->
        goToPageShown = false
        session.jumpTo(page - 1)
    }
    if (searchShown) SearchPanel(session.search, count) {
        searchShown = false
        if (search.matches.isEmpty()) session.search.clear() // there is nothing to go through
    }
    panel?.let { tab ->
        ContentsPanel(session, bookmarks, settings.colours, tab, onTab = { panel = it }, onClose = { panel = null })
    }
}

@Composable
private fun TopBar(name: String, page: String, bookmarked: Boolean, open: Int, onSave: (() -> Unit)?, onClose: () -> Unit, onList: () -> Unit, onPage: () -> Unit, onBookmark: () -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Row(Modifier.fillMaxWidth().statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (onSave != null) TextButton(onSave) { Text(stringResource(R.string.save)) }
        TextButton(onPage) { Text(page) }
        if (open > 1) OpenPdfsButton(open, onList)
        IconButton(onBookmark) {
            if (bookmarked) Icon(painterResource(R.drawable.ic_bookmark_filled), stringResource(R.string.bookmark_remove))
            else Icon(painterResource(R.drawable.ic_bookmark), stringResource(R.string.bookmark_add))
        }
    }
}

@Composable
private fun BottomBar(isText: Boolean, onMarkup: () -> Unit, onLook: () -> Unit, onText: () -> Unit, onSearch: () -> Unit, onShare: () -> Unit, onMore: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp)) {
        BarButton(rememberVectorPainter(Icons.Filled.Search), stringResource(R.string.search), onSearch)
        if (isText) BarButton(painterResource(R.drawable.ic_look), stringResource(R.string.text_look), onLook)
        else BarButton(painterResource(R.drawable.ic_pen), stringResource(R.string.markup), onMarkup)
        if (isText) BarButton(painterResource(R.drawable.ic_page), stringResource(R.string.text_page), onText, isOn = true)
        else BarButton(painterResource(R.drawable.ic_lines), stringResource(R.string.text_mode), onText)
        BarButton(rememberVectorPainter(Icons.Filled.Share), stringResource(R.string.share), onShare)
        BarButton(rememberVectorPainter(Icons.Filled.MoreVert), stringResource(R.string.more), onMore)
    }
}

@Composable
private fun RowScope.BarButton(icon: Painter, label: String, onClick: () -> Unit, isOn: Boolean = false) = TextButton(
    onClick,
    Modifier.weight(1f).padding(vertical = 4.dp),
    shape = RoundedCornerShape(14.dp),
    colors = if (isOn) ButtonDefaults.textButtonColors(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer) else ButtonDefaults.textButtonColors(),
    contentPadding = PaddingValues(vertical = 6.dp),
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null) // the label says it
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
    }
}

/** Shows for a moment where the text was that someone has just been reading in text mode. */
private fun DrawScope.drawFlash(viewer: ViewerState, place: PlaceOnPage) {
    val start = viewer.toScreen(place.page, place.area.left, place.area.top)
    val end = viewer.toScreen(place.page, place.area.right, place.area.bottom)
    drawRect(SelectionColour, start, Size(end.x - start.x, end.y - start.y))
}

/** A quarter of a second from here to [target], for a double-tap. */
private suspend fun ViewerState.glideTo(target: ViewerState.View) {
    val (fromZoom, fromScroll) = zoom to scroll
    animate(0f, 1f, animationSpec = tween(250)) { part, _ ->
        show(ViewerState.View(lerp(fromZoom, target.zoom, part), lerp(fromScroll, target.scroll, part)))
    }
}

/** Settings that belong to the window, only while reading. */
@Composable
private fun ReadingWindow(settings: Settings) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(settings.keepScreenOn) {
        if (settings.keepScreenOn) activity.window.addFlags(FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(settings.rotationLock) {
        if (settings.rotationLock) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}

/** After 3 seconds or as soon as the pages move. With TalkBack they stay, so there is time to reach the buttons. */
@Composable
private fun HideBarsOnTheirOwn(shown: Boolean, session: ReadingSession, hide: () -> Unit) {
    val context = LocalContext.current
    val isText = session.text.isOn
    LaunchedEffect(shown, isText) {
        val talkBack = context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        if (!shown || talkBack) return@LaunchedEffect
        delay(3000)
        hide()
    }
    LaunchedEffect(shown, isText) {
        if (!shown) return@LaunchedEffect
        if (isText) snapshotFlow { session.text.list.isScrollInProgress }.first { it } else snapshotFlow { session.viewer.scroll }.drop(1).first()
        hide()
    }
}

@Composable
private fun SystemBars(shown: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val controller = remember(window) { WindowCompat.getInsetsController(window, window.decorView) }
    LaunchedEffect(shown) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) controller.show(WindowInsetsCompat.Type.systemBars()) else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(window) { onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) } }
}
