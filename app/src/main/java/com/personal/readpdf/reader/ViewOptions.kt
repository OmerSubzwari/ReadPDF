package com.personal.readpdf.reader

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.library.PageColours
import com.personal.readpdf.library.Settings

private val COLOUR_NAMES = mapOf(
    PageColours.LIGHT to R.string.colours_light,
    PageColours.SEPIA to R.string.colours_sepia,
    PageColours.DARK to R.string.colours_dark,
)

/** Everything that isn't on the main bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreSheet(
    session: ReadingSession,
    settings: Settings,
    onSettings: ((Settings) -> Settings) -> Unit,
    onCrop: (Boolean) -> Unit,
    onPanel: (PanelTab) -> Unit,
    onPages: () -> Unit,
    onReadAloud: () -> Unit,
    onVoice: () -> Unit,
    onDismiss: () -> Unit,
) = ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    val viewer = session.viewer
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
        Text(session.file.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.file_details, viewer.sizes.size, Formatter.formatShortFileSize(LocalContext.current, session.file.size)),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
            for (tab in PanelTab.entries) {
                FilledTonalButton({ onPanel(tab) }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                    Text(stringResource(tab.title), maxLines = 1)
                }
            }
        }
        Surface(onPages, Modifier.fillMaxWidth().padding(top = 16.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Row(Modifier.padding(16.dp, 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_grid), null)
                Column {
                    Text(stringResource(R.string.pages_edit))
                    Text(stringResource(R.string.pages_edit_hint), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        ColourChoice(settings.colours, Modifier.padding(vertical = 16.dp)) { colours -> onSettings { it.copy(colours = colours) } }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(role = Role.Button, onClick = onReadAloud).padding(vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_voice), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    Text(stringResource(R.string.aloud))
                    Text(stringResource(R.string.aloud_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            val voice = stringResource(R.string.aloud_voice)
            FilledTonalButton(onVoice, Modifier.semantics { contentDescription = voice }) { Text(stringResource(R.string.aloud_voice_short)) }
        }
        if (!session.text.isOn) {
            Option(R.string.crop, viewer.crop != null, onCrop)
            Option(R.string.zoom_lock, viewer.zoomLocked, session::setZoomLock)
        }
        Option(R.string.rotation_lock, settings.rotationLock) { on -> onSettings { it.copy(rotationLock = on) } }
        Option(R.string.keep_screen_on, settings.keepScreenOn) { on -> onSettings { it.copy(keepScreenOn = on) } }
        Option(R.string.volume_keys, settings.volumeKeys) { on -> onSettings { it.copy(volumeKeys = on) } }
        Option(R.string.edge_brightness, settings.edgeBrightness) { on -> onSettings { it.copy(edgeBrightness = on) } }
    }
}

@Composable
fun ColourChoice(chosen: PageColours, modifier: Modifier = Modifier, onChoose: (PageColours) -> Unit) = SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
    PageColours.entries.forEachIndexed { index, colours ->
        SegmentedButton(chosen == colours, { onChoose(colours) }, SegmentedButtonDefaults.itemShape(index, PageColours.entries.size)) {
            Text(stringResource(COLOUR_NAMES.getValue(colours)))
        }
    }
}

@Composable
fun Option(@StringRes name: Int, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(name), Modifier.weight(1f))
    Switch(on, onCheckedChange = null)
}
