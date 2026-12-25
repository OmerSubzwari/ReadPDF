package com.personal.readpdf.home

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.personal.readpdf.R
import com.personal.readpdf.library.SavedPdf

/** Everything in one folder. */
@Composable
internal fun FolderScreen(model: HomeViewModel, folder: Uri, pdfs: List<SavedPdf>, onOpen: OpenPdfAt) {
    BackHandler(onBack = model::leave)
    LifecycleResumeEffect(folder) {
        model.load(folder) // something may have changed while the app was away
        onPauseOrDispose { }
    }
    val names by model.names.collectAsState()
    val listings by model.listings.collectAsState()
    val known = remember(pdfs) { pdfs.asReversed().associateBy { Uri.parse(it.uri).documentKey() } }
    Column {
        TitleBar(names[folder.toString()] ?: model.nameFromAddress(folder), model::leave)
        when (val now = listings[folder.toString()]) {
            Listing.Loading, null -> Unit
            Listing.Failed -> Message(R.string.folder_unavailable)
            is Listing.Loaded -> {
                if (now.items.isEmpty()) Message(R.string.folder_empty)
                LazyColumn(state = key(folder) { rememberLazyListState() }) {
                    items(now.items, key = { it.uri.toString() }) { item ->
                        if (item.isFolder) FolderRow(item.name) { model.enter(item.uri) }
                        else {
                            val pdf = known[item.uri.documentKey()]
                            val size = item.size?.let { Formatter.formatShortFileSize(LocalContext.current, it) }.orEmpty()
                            PdfRow(
                                item.name,
                                if (pdf != null) progress(pdf) else size,
                                Modifier.clickable { onOpen(item.uri, pdf, null) },
                                picture = { if (pdf != null) SavedPicture(model.covers, pdf) else NewPicture(model.pictures, item.uri) },
                            )
                        }
                    }
                }
            }
        }
    }
}
