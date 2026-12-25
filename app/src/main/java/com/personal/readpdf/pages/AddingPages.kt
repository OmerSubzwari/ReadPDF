package com.personal.readpdf.pages

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.personal.readpdf.App
import com.personal.readpdf.R
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace

/** Puts all pages of these PDFs behind the picked pages. If some can't be added, the user is told and the result is false. */
suspend fun PageEditor.addPdfs(app: App, files: List<Uri>): Boolean {
    var complete = true
    val new = mutableListOf<PlacedPage>()
    for (uri in files) {
        var name = "PDF"
        val problem = try {
            val file = app.files.open(uri) { _, _ -> }
            name = file.name
            new += load(file)
            continue
        } catch (e: CantAdd) {
            e.text
        } catch (_: NoSpace) {
            R.string.save_no_space
        } catch (_: FileUnavailable) {
            R.string.add_unreadable
        }
        complete = false
        messages.trySend(app.getString(R.string.add_problem, name, app.getString(problem)))
    }
    put(new)
    return complete
}

/** The same with a page for each photo. */
suspend fun PageEditor.addPhotos(app: App, photos: List<Uri>): Boolean {
    var failed = 0
    try {
        put(load { to -> failed = writePhotos(photos, app.contentResolver, to) })
        if (failed > 0) messages.trySend(app.resources.getQuantityString(R.plurals.add_photos_failed, failed, failed))
    } catch (e: CantAdd) {
        messages.trySend(app.getString(e.text))
        return false
    }
    return failed == 0
}

/** What opens Android's pickers. Use it where it is always there, or the answer gets lost. */
class PagePickers(val pdfs: () -> Unit, val photos: () -> Unit)

@Composable
fun rememberPagePickers(onPdfs: (List<Uri>) -> Unit, onPhotos: (List<Uri>) -> Unit): PagePickers {
    val pdfs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) onPdfs(it) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { if (it.isNotEmpty()) onPhotos(it) }
    return PagePickers({ pdfs.launch(arrayOf("application/pdf")) }, { photos.launch(PickVisualMediaRequest(ImageOnly, isOrderedSelection = true)) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PagesSheet(title: String, hint: String, onDismiss: () -> Unit, choices: @Composable () -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(title, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleMedium)
            Text(hint, Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            choices()
        }
    }

@Composable
internal fun PagesChoice(icon: Int, name: String, hint: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 24.dp, vertical = 8.dp),
    Arrangement.spacedBy(20.dp),
    Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column {
        Text(name)
        Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun AddSheet(after: Int, pickers: PagePickers, onDismiss: () -> Unit) = PagesSheet(
    stringResource(R.string.add_title),
    if (after > 0) stringResource(R.string.add_after, after) else stringResource(R.string.add_at_end),
    onDismiss,
) {
    PagesChoice(R.drawable.ic_page, stringResource(R.string.add_pdf), stringResource(R.string.add_pdf_hint)) { onDismiss(); pickers.pdfs() }
    PagesChoice(R.drawable.ic_photo, stringResource(R.string.add_photos), stringResource(R.string.add_photos_hint)) { onDismiss(); pickers.photos() }
}

/** For Home. */
@Composable
fun MakePdfSheet(pickers: PagePickers, onDismiss: () -> Unit) = PagesSheet(stringResource(R.string.make), stringResource(R.string.make_hint), onDismiss) {
    PagesChoice(R.drawable.ic_photo, stringResource(R.string.make_photos), stringResource(R.string.add_photos_hint)) { onDismiss(); pickers.photos() }
    PagesChoice(R.drawable.ic_page, stringResource(R.string.make_combine), stringResource(R.string.make_combine_hint)) { onDismiss(); pickers.pdfs() }
}
