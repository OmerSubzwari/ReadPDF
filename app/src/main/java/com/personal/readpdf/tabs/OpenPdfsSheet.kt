package com.personal.readpdf.tabs

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.home.Covers
import com.personal.readpdf.home.SavedPicture
import com.personal.readpdf.home.Sheet
import com.personal.readpdf.home.progress
import com.personal.readpdf.library.LibraryData
import com.personal.readpdf.library.SavedPdf
import kotlinx.coroutines.withTimeoutOrNull

/** Shows how many PDFs are open. */
@Composable
fun OpenPdfsButton(count: Int, onClick: () -> Unit) {
    val description = pluralStringResource(R.plurals.open_count, count, count)
    IconButton(onClick, Modifier.semantics { contentDescription = description }) {
        Box(Modifier.sizeIn(22.dp, 22.dp).border(2.dp, LocalContentColor.current, RoundedCornerShape(6.dp)), Alignment.Center) {
            Text("$count", Modifier.padding(horizontal = 4.dp).clearAndSetSemantics { }, fontWeight = FontWeight.Bold, maxLines = 1, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** The list of open PDFs, for going to another one or closing some. [current] is the fingerprint of the one being read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenPdfsSheet(tabs: OpenPdfs, library: LibraryData, covers: Covers, current: String?, onOther: () -> Unit) {
    if (!tabs.isShown) return
    val open = library.openPdfs
    val here = remember { open.indexOfFirst { it.fingerprint == current }.coerceAtLeast(0) }
    val list = rememberLazyListState(here)
    LaunchedEffect(Unit) { // the list only gets its final height while the sheet comes up, and that could cut off the last row
        withTimeoutOrNull(1000) { snapshotFlow { list.layoutInfo.viewportSize }.collect { list.scrollToItem(here) } }
    }
    ModalBottomSheet(tabs::hide, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.open_pdfs), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            TextButton(tabs::closeAll) { Text(stringResource(R.string.close_all)) }
        }
        LazyColumn(Modifier.weight(1f, fill = false).testTag("open PDFs"), list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(open, key = { it.fingerprint }) { pdf ->
                OpenPdf(pdf, covers, isHere = pdf.fingerprint == current, isUnsaved = pdf.fingerprint in tabs.unsaved, onGo = { tabs.goTo(pdf) }) { tabs.close(listOf(pdf.fingerprint)) }
            }
        }
        Row(
            Modifier.fillMaxWidth().clickable { tabs.hide(); onOther() }.heightIn(min = 60.dp).padding(horizontal = 33.dp, vertical = 8.dp),
            Arrangement.spacedBy(29.dp),
            Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.open_other), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun OpenPdf(pdf: SavedPdf, covers: Covers, isHere: Boolean, isUnsaved: Boolean, onGo: () -> Unit, onClose: () -> Unit) = Surface(
    Modifier.padding(horizontal = 12.dp),
    shape = RoundedCornerShape(16.dp),
    color = if (isHere) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    contentColor = if (isHere) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clickable(onClick = onGo).semantics { selected = isHere }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
            Arrangement.spacedBy(14.dp),
            Alignment.CenterVertically,
        ) {
            Sheet(Modifier.size(42.dp, 55.dp), 4) { SavedPicture(covers, pdf) }
            Column {
                Text(pdf.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                val place = progress(pdf)
                Text(
                    if (isUnsaved) stringResource(R.string.open_unsaved, place) else place,
                    color = if (isHere) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        IconButton(onClose) { Icon(Icons.Filled.Close, stringResource(R.string.open_close, pdf.name), Modifier.size(20.dp)) }
    }
}
