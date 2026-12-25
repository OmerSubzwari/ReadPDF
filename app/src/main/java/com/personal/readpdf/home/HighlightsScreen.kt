package com.personal.readpdf.home

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.reader.rgb

/** What was marked in all PDFs, the one that was read last first. */
@Composable
internal fun HighlightsScreen(pdfs: List<SavedPdf>, onBack: () -> Unit, onOpen: OpenPdfAt) = Column {
    val marked = pdfs.filter { it.highlights.isNotEmpty() }
    TitleBar(stringResource(R.string.highlights), onBack)
    if (marked.isEmpty()) Message(R.string.no_highlights_anywhere)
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
            items(pdf.highlights) { highlight ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(Uri.parse(pdf.uri), pdf, highlight.page) }
                        .padding(horizontal = 16.dp, vertical = 12.dp).height(IntrinsicSize.Min),
                    Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(rgb(highlight.colour), CircleShape))
                    Text(highlight.text, Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.bookmark_label, highlight.page + 1), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
