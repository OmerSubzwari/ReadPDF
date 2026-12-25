package com.personal.readpdf.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.personal.readpdf.App
import com.personal.readpdf.R
import com.personal.readpdf.library.LibraryData
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.pages.MakePdfSheet
import com.personal.readpdf.pages.PageEditor
import com.personal.readpdf.pages.addPdfs
import com.personal.readpdf.pages.addPhotos
import com.personal.readpdf.pages.rememberPagePickers
import com.personal.readpdf.tabs.OpenPdfs
import com.personal.readpdf.tabs.OpenPdfsButton
import com.personal.readpdf.tabs.OpenPdfsSheet
import kotlinx.coroutines.launch

/** Opens a PDF. The second value is what is known if it was opened before, the third a page to go to. */
typealias OpenPdfAt = (Uri, SavedPdf?, Int?) -> Unit

@Composable
fun HomeScreen(model: HomeViewModel, tabs: OpenPdfs, onNewPdf: (add: suspend (PageEditor) -> Unit) -> Unit, onOpen: OpenPdfAt) {
    val library by model.library.collectAsState()
    val path by model.path.collectAsState()
    val place by model.place.collectAsState()
    val query by model.query.collectAsState()
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) onOpen(it, null, null) }
    val pick = { filePicker.launch(arrayOf("application/pdf")) }
    val app = LocalContext.current.applicationContext as App
    val pagePickers = rememberPagePickers({ pdfs -> onNewPdf { it.addPdfs(app, pdfs) } }, { photos -> onNewPdf { it.addPhotos(app, photos) } })
    var making by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        model.checkRecents()
        onPauseOrDispose { }
    }

    val folder = path.lastOrNull()
    val home = { model.goTo(Place.RECENT) }
    when {
        folder != null -> Box(Modifier.safeDrawingPadding()) { FolderScreen(model, Uri.parse(folder), library.pdfs, onOpen) }
        query != null -> Finding(model, query.orEmpty(), onOpen)
        place != Place.RECENT -> Box(Modifier.safeDrawingPadding()) {
            BackHandler(onBack = home)
            when (place) {
                Place.BOOKMARKS -> BookmarksScreen(library.pdfs, home, onOpen)
                Place.HIGHLIGHTS -> HighlightsScreen(library.pdfs, home, onOpen)
                else -> SettingsScreen(model, library, home)
            }
        }
        library.pdfs.isEmpty() && library.folders.isEmpty() -> FirstLaunch(model, pick)
        else -> WithSidebar(model, library, { making = true }, onOpen) { openSidebar -> Home(model, tabs, library, openSidebar, pick, onOpen) }
    }
    OpenPdfsSheet(tabs, library, model.covers, current = null, onOther = pick)
    if (making) MakePdfSheet(pagePickers) { making = false }
}

@Composable
private fun WithSidebar(model: HomeViewModel, library: LibraryData, onMake: () -> Unit, onOpen: OpenPdfAt, content: @Composable (open: () -> Unit) -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { drawer.close() } }
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(Modifier.width(304.dp)) {
                Sidebar(
                    model,
                    library,
                    shown = drawer.targetValue == DrawerValue.Open,
                    onPlace = { if (it == Place.RECENT) close() else model.goTo(it) },
                    onMake = { close(); onMake() },
                    onFolder = model::enter,
                    onOpen = onOpen,
                )
            }
        },
    ) { content { scope.launch { drawer.open() } } }
    BackHandler(drawer.targetValue == DrawerValue.Open, close)
}

@Composable
private fun Home(model: HomeViewModel, tabs: OpenPdfs, library: LibraryData, onMenu: () -> Unit, onPick: () -> Unit, onOpen: OpenPdfAt) {
    val snackbar = remember { SnackbarHostState() }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = if (library.open.isEmpty()) 16.dp else 8.dp, top = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Surface(
                    { model.find("") },
                    Modifier.weight(1f),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onMenu) { Icon(Icons.Filled.Menu, stringResource(R.string.menu)) }
                        Text(stringResource(R.string.find_hint), Modifier.weight(1f).padding(start = 4.dp), maxLines = 1)
                        Icon(Icons.Filled.Search, null, Modifier.padding(horizontal = 12.dp))
                    }
                }
                if (library.open.isNotEmpty()) OpenPdfsButton(library.open.size, tabs::show)
            }
            Recents(model, library, snackbar, onPick, onOpen)
        }
        ExtendedFloatingActionButton(
            onPick,
            Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) { Text(stringResource(R.string.open_pdf)) }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
    }
}

/** Finds PDFs by name, in the ones opened before and in the folders. */
@Composable
private fun Finding(model: HomeViewModel, query: String, onOpen: OpenPdfAt) {
    val stop = { model.find(null) }
    BackHandler(onBack = stop)
    val found by model.found.collectAsState()
    val looking by model.looking.collectAsState()
    val list = rememberLazyListState()
    // The list would stay at the row it shows first, and hide better matches that come in above it
    DisposableEffect(query) {
        list.requestScrollToItem(0)
        onDispose { }
    }
    DisposableEffect(found) {
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        onDispose { }
    }
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    val type = { new: TextFieldValue -> text = new; model.find(new.text) }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        TextField(
            text,
            type,
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).focusRequester(focus),
            placeholder = { Text(stringResource(R.string.find_hint), maxLines = 1) },
            leadingIcon = { IconButton(stop) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ type(TextFieldValue()) }) { Icon(Icons.Filled.Close, stringResource(R.string.search_clear)) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            singleLine = true,
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        )
        if (query.isBlank()) Message(R.string.find_where)
        else if (found.isEmpty()) Message(if (looking) R.string.find_looking else R.string.find_nothing)
        LazyColumn(state = list) {
            items(found, key = { it.uri.toString() }) { file ->
                PdfRow(
                    file.name,
                    file.pdf?.let { progress(it) }.orEmpty(),
                    Modifier.clickable { onOpen(file.uri, file.pdf, null) },
                    picture = { if (file.pdf != null) SavedPicture(model.covers, file.pdf) else NewPicture(model.pictures, file.uri) },
                )
            }
        }
    }
}

/** Lets the user add a folder. [button] gets what it should do when tapped. */
@Composable
internal fun FolderPicker(model: HomeViewModel, button: @Composable (pick: () -> Unit) -> Unit) {
    var explaining by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) model.addFolder(folder)
        else if (!model.explainedFolders) {
            model.explainedFolders = true
            explaining = true
        }
    }
    button { picker.launch(null) }
    if (explaining) AlertDialog(
        onDismissRequest = { explaining = false },
        text = { Text(stringResource(R.string.folder_refused)) },
        confirmButton = { TextButton({ explaining = false }) { Text(stringResource(R.string.ok)) } },
    )
}
