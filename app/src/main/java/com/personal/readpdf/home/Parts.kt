package com.personal.readpdf.home

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.library.SavedPdf

/** The top of every place that isn't Home itself. */
@Composable
internal fun TitleBar(title: String, onBack: () -> Unit) = Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun Message(text: Int) = Text(
    stringResource(text),
    Modifier.fillMaxWidth().padding(32.dp),
    MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
)

@Composable
internal fun progress(pdf: SavedPdf) = stringResource(R.string.progress, pdf.position.page + 1, pdf.pageCount)

@Composable
internal fun PdfRow(name: String, details: String, modifier: Modifier, picture: @Composable () -> Unit, action: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().then(modifier).padding(horizontal = 16.dp, vertical = 8.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    Sheet(Modifier.size(48.dp, 62.dp), 4) { picture() }
    Column(Modifier.weight(1f)) {
        Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (details.isNotEmpty()) Text(details, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
    action()
}

@Composable
internal fun FolderRow(name: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.ic_folder), null, tint = MaterialTheme.colorScheme.primary)
    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The frame around the picture of a first page. */
@Composable
internal fun Sheet(modifier: Modifier, corner: Int, content: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(corner.dp)
    Box(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        Alignment.Center,
        content = content,
    )
}

@Composable
internal fun SavedPicture(covers: Covers, pdf: SavedPdf) {
    if (pdf.locked) return Locked()
    val picture by produceState<Bitmap?>(null, pdf.fingerprint, pdf.lastOpened) { value = covers.load(pdf.fingerprint) }
    FirstPage(picture)
}

@Composable
internal fun NewPicture(pictures: FolderPictures, uri: Uri) {
    val preview by produceState<Preview?>(null, uri) { value = pictures.draw(uri) }
    when (val now = preview) {
        is Preview.Picture -> FirstPage(now.firstPage)
        Preview.Locked -> Locked()
        null -> Unit
    }
}

@Composable
private fun Locked() = Icon(Icons.Filled.Lock, stringResource(R.string.locked), Modifier.testTag("locked"), MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun FirstPage(picture: Bitmap?) {
    if (picture != null) Image(picture.asImageBitmap(), null, Modifier.fillMaxSize().testTag("first page"), Alignment.TopCenter, ContentScale.Crop)
}

@Composable
internal fun RemoveFolderDialog(onDismiss: () -> Unit, onRemove: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.folder_remove_title)) },
    text = { Text(stringResource(R.string.folder_remove_text)) },
    confirmButton = { TextButton({ onDismiss(); onRemove() }) { Text(stringResource(R.string.remove)) } },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)
