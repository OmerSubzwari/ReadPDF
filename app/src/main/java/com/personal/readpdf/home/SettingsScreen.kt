package com.personal.readpdf.home

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.library.LibraryData
import com.personal.readpdf.reader.ColourChoice
import com.personal.readpdf.reader.Option

/** What counts for all PDFs. What belongs to one PDF is in the reader, under More. */
@Composable
internal fun SettingsScreen(model: HomeViewModel, library: LibraryData, onBack: () -> Unit) = Column {
    val settings = library.settings
    val context = LocalContext.current
    TitleBar(stringResource(R.string.settings), onBack)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Heading(R.string.settings_colours)
        ColourChoice(settings.colours) { colours -> model.change { it.copy(colours = colours) } }
        Heading(R.string.settings_reading)
        Option(R.string.volume_keys, settings.volumeKeys) { on -> model.change { it.copy(volumeKeys = on) } }
        Option(R.string.edge_brightness, settings.edgeBrightness) { on -> model.change { it.copy(edgeBrightness = on) } }
        Option(R.string.keep_screen_on, settings.keepScreenOn) { on -> model.change { it.copy(keepScreenOn = on) } }
        Option(R.string.rotation_lock, settings.rotationLock) { on -> model.change { it.copy(rotationLock = on) } }
        if (library.folders.isNotEmpty()) Heading(R.string.folders)
        for (address in library.folders) FolderSetting(model, Uri.parse(address))
        Heading(R.string.settings_about)
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
        Text(stringResource(R.string.about_version, stringResource(R.string.app_name), version), Modifier.padding(top = 8.dp))
        Text(stringResource(R.string.about_privacy), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Heading(text: Int) = Text(
    stringResource(text),
    Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
    MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.titleSmall,
)

@Composable
private fun FolderSetting(model: HomeViewModel, folder: Uri) = Row(verticalAlignment = Alignment.CenterVertically) {
    var asking by remember { mutableStateOf(false) }
    val names by model.names.collectAsState()
    val name = names[folder.toString()] ?: model.nameFromAddress(folder)
    Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    IconButton({ asking = true }) { Icon(Icons.Filled.Close, stringResource(R.string.folder_remove, name)) }
    if (asking) RemoveFolderDialog(onDismiss = { asking = false }) { model.removeFolder(folder) }
}
