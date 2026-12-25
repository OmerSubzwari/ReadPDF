package com.personal.readpdf.home

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.files.Access
import com.personal.readpdf.library.LibraryData
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.reader.share
import kotlinx.coroutines.launch

/** The PDF being read on a card, and below it the others as a grid or a list. */
@Composable
internal fun Recents(model: HomeViewModel, library: LibraryData, snackbar: SnackbarHostState, onPick: () -> Unit, onOpen: OpenPdfAt) {
    val problems by model.problems.collectAsState()
    var held by remember { mutableStateOf<SavedPdf?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val asList = library.settings.recentsAsList
    val all = model.recents(library)
    val onCard = all.firstOrNull()?.takeIf { it.fingerprint !in problems }
    val others = all.filter { it !== onCard }
    val open = { pdf: SavedPdf -> if (pdf.fingerprint in problems) held = pdf else onOpen(Uri.parse(pdf.uri), pdf, null) }

    // Without this the grid stays at the title when the card comes in above it
    val grid = rememberLazyGridState()
    DisposableEffect(onCard == null) {
        if (grid.firstVisibleItemIndex == 0) grid.requestScrollToItem(0)
        onDispose { }
    }
    LazyVerticalGrid(
        if (asList) GridCells.Fixed(1) else GridCells.Adaptive(96.dp),
        Modifier.testTag("recents"),
        grid,
        contentPadding = PaddingValues(start = if (asList) 0.dp else 16.dp, end = if (asList) 0.dp else 16.dp, bottom = 96.dp), // room for the button
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(if (asList) 0.dp else 16.dp),
    ) {
        val wide: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
        val side = if (asList) 16.dp else 0.dp
        if (onCard != null) item("card", wide) {
            ContinueCard(model.covers, onCard, Modifier.padding(start = side, end = side, top = 16.dp).fileActions({ open(onCard) }) { held = onCard })
        }
        item("title", wide) {
            Row(Modifier.fillMaxWidth().padding(start = side), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.recent), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                if (others.isNotEmpty()) IconButton({ model.change { it.copy(recentsAsList = !it.recentsAsList) } }) {
                    if (asList) Icon(painterResource(R.drawable.ic_grid), stringResource(R.string.show_as_grid))
                    else Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.show_as_list))
                }
            }
        }
        if (others.isEmpty()) item("empty", wide) { Message(if (onCard == null) R.string.recent_none else R.string.recent_empty) }
        items(others, key = { it.fingerprint }) { pdf ->
            val problem = when (problems[pdf.fingerprint]) {
                Access.MOVED -> stringResource(R.string.file_moved)
                Access.ENDED -> stringResource(R.string.access_ended)
                Access.OK, null -> null
            }
            val actions = Modifier.fileActions({ open(pdf) }) { held = pdf }
            if (asList) PdfRow(pdf.name, problem ?: progress(pdf), actions, picture = { SavedPicture(model.covers, pdf) }) {
                if (problem != null) TextButton(onPick) { Text(stringResource(R.string.find_file)) }
            } else GridFile(model.covers, pdf, problem, actions)
        }
    }

    held?.let { pdf ->
        FileSheet(
            model.covers,
            pdf,
            onFind = onPick.takeIf { pdf.fingerprint in problems },
            onShare = { scope.launch { share(context, snackbar) { model.shareUri(pdf) } } },
            onRemove = { model.removeFromRecents(pdf) },
            onDismiss = { held = null },
        )
    }
}

/** Tapping opens a file; holding it shows what else can be done. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.fileActions(onClick: () -> Unit, onHold: () -> Unit) =
    combinedClickable(onClick = onClick, onLongClick = onHold, onLongClickLabel = stringResource(R.string.more))

@Composable
private fun ContinueCard(covers: Covers, pdf: SavedPdf, modifier: Modifier) {
    val colours = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().then(modifier).clip(RoundedCornerShape(24.dp)).background(colours.primaryContainer)) {
        Column(Modifier.padding(start = 18.dp, end = 158.dp, top = 18.dp, bottom = 18.dp).heightIn(min = 140.dp), Arrangement.SpaceBetween) {
            Column {
                Text(stringResource(R.string.continue_reading), color = colours.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
                Text(pdf.name, color = colours.onPrimaryContainer, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.padding(top = 8.dp)) {
                Text(progress(pdf), color = colours.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                ProgressBar(pdf, colours.onPrimaryContainer, colours.onPrimaryContainer.copy(alpha = 0.22f))
            }
        }
        Box(Modifier.matchParentSize().padding(top = 18.dp, end = 16.dp), Alignment.TopEnd) {
            Sheet(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).width(126.dp).aspectRatio(0.77f), 2) { SavedPicture(covers, pdf) }
        }
    }
}

@Composable
private fun GridFile(covers: Covers, pdf: SavedPdf, problem: String?, modifier: Modifier) {
    val place = progress(pdf)
    Column(Modifier.clip(RoundedCornerShape(6.dp)).then(modifier).semantics { stateDescription = problem ?: place }) {
        Sheet(Modifier.fillMaxWidth().aspectRatio(0.77f), 6) {
            SavedPicture(covers, pdf)
            if (pdf.pageCount > 1) ProgressBar(pdf, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceContainer, Modifier.align(Alignment.BottomCenter))
        }
        Text(pdf.name, Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

/** TalkBack hears the page number instead, which every use of this also has. */
@Composable
private fun ProgressBar(pdf: SavedPdf, colour: Color, track: Color, modifier: Modifier = Modifier) = LinearProgressIndicator(
    progress = { (pdf.position.page + 1f) / pdf.pageCount.coerceAtLeast(1) },
    modifier = modifier.fillMaxWidth().height(4.dp).clearAndSetSemantics { },
    color = colour,
    trackColor = track,
    strokeCap = StrokeCap.Butt,
    gapSize = 0.dp,
    drawStopIndicator = {},
)

/** What can be done with a recent file. [onFind] is null if it is where it was. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileSheet(covers: Covers, pdf: SavedPdf, onFind: (() -> Unit)?, onShare: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Sheet(Modifier.size(56.dp, 73.dp), 4) { SavedPicture(covers, pdf) }
                Column {
                    Text(pdf.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(progress(pdf), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            HorizontalDivider(Modifier.padding(bottom = 8.dp))
            if (onFind != null) Action(Icons.Filled.Search, R.string.find_file) { onDismiss(); onFind() }
            Action(Icons.Filled.Share, R.string.share) { onDismiss(); onShare() }
            Action(Icons.Filled.Close, R.string.recent_remove, R.string.recent_remove_text) { onDismiss(); onRemove() }
        }
    }

@Composable
private fun Action(icon: ImageVector, name: Int, details: Int? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(24.dp, 12.dp),
    Arrangement.spacedBy(20.dp),
    Alignment.CenterVertically,
) {
    Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column {
        Text(stringResource(name))
        if (details != null) Text(stringResource(details), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}
