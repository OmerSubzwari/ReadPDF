package com.personal.readpdf.home

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.library.SavedPdf

/** The bookmarks of all PDFs, the one that was read last first. */
@Composable
internal fun BookmarksScreen(pdfs: List<SavedPdf>, onBack: () -> Unit, onOpen: OpenPdfAt) = Column {
    val marked = pdfs.filter { it.bookmarks.isNotEmpty() }
    TitleBar(stringResource(R.string.bookmarks), onBack)
    if (marked.isEmpty()) Message(R.string.no_bookmarks_anywhere)
    LazyColumn {
        for (pdf in marked) {
            item {
                Text(
                    pdf.name,
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            items(pdf.bookmarks) { bookmark ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(Uri.parse(pdf.uri), pdf, bookmark.page) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    Arrangement.spacedBy(16.dp),
                    Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_bookmark), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    val page = stringResource(R.string.bookmark_label, bookmark.page + 1)
                    Text(bookmark.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (bookmark.label != page) Text(page, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
