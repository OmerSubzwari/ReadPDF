package com.personal.readpdf.home

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.library.LibraryData

private const val MOST_SHOWN = 5

/** One line in the sidebar's folders. [key] is different for each, also if a file can be reached in two ways. */
internal sealed interface TreeRow {
    val depth: Int
    val key: String

    class Folder(val uri: Uri, val name: String?, override val depth: Int, val open: Boolean, val count: Int?) : TreeRow {
        override val key = "folder $uri"
    }
    class Pdf(val item: FolderItem, override val depth: Int) : TreeRow {
        override val key = "pdf ${item.uri}"
    }
    class All(val folder: Uri, val count: Int, override val depth: Int) : TreeRow {
        override val key = "all $folder"
    }
    class Note(val folder: Uri, val text: Int, override val depth: Int) : TreeRow {
        override val key = "note $folder"
    }
}

/** The picked folders, with the contents of the unfolded ones below them. */
internal fun treeRows(folders: List<Uri>, unfolded: Set<String>, listings: Map<String, Listing>): List<TreeRow> = buildList {
    fun add(folder: Uri, name: String?, depth: Int) {
        val listing = listings[folder.toString()]
        val items = (listing as? Listing.Loaded)?.items.orEmpty()
        val pdfs = items.filter { !it.isFolder }
        val open = folder.toString() in unfolded
        add(TreeRow.Folder(folder, name, depth, open, if (listing is Listing.Loaded) pdfs.size else null))
        if (!open) return
        for (item in items) if (item.isFolder) add(item.uri, item.name, depth + 1)
        val shown = if (pdfs.size > MOST_SHOWN) pdfs.take(MOST_SHOWN - 1) else pdfs
        for (item in shown) add(TreeRow.Pdf(item, depth + 1))
        if (shown.size < pdfs.size) add(TreeRow.All(folder, pdfs.size, depth + 1))
        if (listing == Listing.Failed) add(TreeRow.Note(folder, R.string.folder_unavailable, depth + 1))
        if (listing is Listing.Loaded && items.isEmpty()) add(TreeRow.Note(folder, R.string.folder_empty, depth + 1))
    }
    for (folder in folders) add(folder, null, 0)
}

/** [shown]: folders are only looked into while the sidebar can be seen. */
@Composable
internal fun Sidebar(model: HomeViewModel, library: LibraryData, shown: Boolean, onPlace: (Place) -> Unit, onMake: () -> Unit, onFolder: (Uri) -> Unit, onOpen: OpenPdfAt) = FolderPicker(model) { pickFolder -> // outside the list, or its answer can be lost when Android ends the app
    val unfolded by model.unfolded.collectAsState()
    val listings by model.listings.collectAsState()
    val names by model.names.collectAsState()
    var removing by remember { mutableStateOf<Uri?>(null) }
    val rows = remember(library.folders, unfolded, listings) { treeRows(library.folders.map(Uri::parse), unfolded.toSet(), listings) }
    val known = remember(library.pdfs) { library.pdfs.asReversed().associateBy { Uri.parse(it.uri).documentKey() } }
    val lastRead = remember(library.pdfs) { model.recents(library).firstOrNull()?.let { Uri.parse(it.uri).documentKey() } }
    val lastReadShown = rows.any { it is TreeRow.Pdf && it.item.uri.documentKey() == lastRead }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
            item { Text(stringResource(R.string.app_name), Modifier.padding(24.dp, 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge) }
            item { Entry(painterResource(R.drawable.ic_clock), stringResource(R.string.recent), chosen = !lastReadShown) { onPlace(Place.RECENT) } }
            item { Entry(painterResource(R.drawable.ic_bookmark), stringResource(R.string.bookmarks)) { onPlace(Place.BOOKMARKS) } }
            item { Entry(painterResource(R.drawable.ic_highlight), stringResource(R.string.highlights)) { onPlace(Place.HIGHLIGHTS) } }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { Entry(rememberVectorPainter(Icons.Filled.Add), stringResource(R.string.make), onClick = onMake) }
            item { HorizontalDivider(Modifier.padding(top = 8.dp)) }
            item { Text(stringResource(R.string.folders), Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp), muted, style = MaterialTheme.typography.bodyMedium) }
            items(rows, key = { it.key }) { row ->
                when (row) {
                    is TreeRow.Folder -> {
                        LaunchedEffect(row.uri, shown) { if (shown) model.load(row.uri) }
                        val state = stringResource(if (row.open) R.string.unfolded else R.string.folded)
                        val isPicked = row.depth == 0
                        Entry(
                            painterResource(R.drawable.ic_folder),
                            row.name ?: names[row.uri.toString()] ?: model.nameFromAddress(row.uri),
                            row.depth,
                            Modifier.semantics { stateDescription = state },
                            end = {
                                if (row.count != null) Text("${row.count}", color = muted, style = MaterialTheme.typography.bodySmall)
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp).rotate(if (row.open) 90f else 0f), muted)
                            },
                            onHold = if (isPicked) ({ removing = row.uri }) else null,
                        ) { model.fold(row.uri) }
                    }
                    is TreeRow.Pdf -> {
                        val key = row.item.uri.documentKey()
                        Entry(painterResource(R.drawable.ic_page), row.item.name, row.depth, chosen = key == lastRead) { onOpen(row.item.uri, known[key], null) }
                    }
                    is TreeRow.All -> Entry(null, stringResource(R.string.folder_all, row.count), row.depth, colour = MaterialTheme.colorScheme.primary) { onFolder(row.folder) }
                    is TreeRow.Note -> Text(
                        stringResource(row.text),
                        Modifier.treeLines(row.depth).padding(start = (24 + INDENT * row.depth).dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
                        muted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            item { Entry(rememberVectorPainter(Icons.Filled.Add), stringResource(R.string.folder_add), onClick = pickFolder) }
        }
        HorizontalDivider()
        Entry(rememberVectorPainter(Icons.Filled.Settings), stringResource(R.string.settings), modifier = Modifier.padding(vertical = 8.dp)) { onPlace(Place.SETTINGS) }
    }
    removing?.let { folder -> RemoveFolderDialog(onDismiss = { removing = null }) { model.removeFolder(folder) } }
}

private const val INDENT = 24

/** Lines that show which folder something is in. */
@Composable
private fun Modifier.treeLines(depth: Int): Modifier {
    val colour = MaterialTheme.colorScheme.outlineVariant
    return drawBehind {
        for (level in 0 until depth) {
            val x = (34 + INDENT * level).dp.toPx()
            drawLine(colour, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Entry(
    icon: Painter?,
    name: String,
    depth: Int = 0,
    modifier: Modifier = Modifier,
    chosen: Boolean = false,
    colour: Color = Color.Unspecified,
    end: @Composable () -> Unit = {},
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colours = MaterialTheme.colorScheme
    Row(
        Modifier.treeLines(depth).padding(start = (12 + INDENT * depth).dp, end = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (chosen) colours.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onHold, onLongClickLabel = if (onHold == null) null else stringResource(R.string.remove))
            .semantics { if (chosen) selected = true } // false would make TalkBack call it something to tick
            .then(modifier)
            .heightIn(min = if (depth == 0) 48.dp else 44.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        Arrangement.spacedBy(if (depth == 0) 16.dp else 12.dp),
        Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(if (depth == 0) 24.dp else 20.dp), if (chosen) colours.onPrimaryContainer else colours.onSurfaceVariant)
        val text = if (chosen) colours.onPrimaryContainer else colour
        Text(name, Modifier.weight(1f), text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.run { if (depth == 0) bodyLarge else bodyMedium })
        end()
    }
}
