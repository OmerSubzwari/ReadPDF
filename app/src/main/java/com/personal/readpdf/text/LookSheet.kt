package com.personal.readpdf.text

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.readpdf.R
import com.personal.readpdf.library.LineSpace
import com.personal.readpdf.library.Settings
import com.personal.readpdf.reader.ColourChoice
import kotlin.math.roundToInt

private val SPACES = mapOf(LineSpace.CLOSE to R.string.space_close, LineSpace.NORMAL to R.string.space_normal, LineSpace.WIDE to R.string.space_wide)

/** Size, letters, line spacing and colours of text mode. The text above it stays bright, so every change can be seen at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookSheet(settings: Settings, onSettings: ((Settings) -> Settings) -> Unit, onDismiss: () -> Unit) = ModalBottomSheet(
    onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    scrimColor = Color.Transparent,
) {
    fun resize(to: Int) = onSettings { it.copy(textSize = to.coerceIn(TEXT_SIZES)) }
    val sizes = TEXT_SIZES.first.toFloat()..TEXT_SIZES.last.toFloat()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
        Text(stringResource(R.string.look_title), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            SizeButton(R.string.look_smaller, small = true, settings.textSize > TEXT_SIZES.first) { resize(settings.textSize - 1) }
            val name = stringResource(R.string.look_size)
            val slider = rememberSliderState(settings.textSize.toFloat(), steps = TEXT_SIZES.count() - 2, trackRange = sizes)
            LaunchedEffect(settings.textSize) { slider.value = settings.textSize.toFloat() }
            Slider(slider, onValueChange = { slider.value = it; resize(it.roundToInt()) }, modifier = Modifier.weight(1f).semantics { contentDescription = name })
            SizeButton(R.string.look_larger, small = false, settings.textSize < TEXT_SIZES.last) { resize(settings.textSize + 1) }
        }
        Title(R.string.look_letters)
        Choices(listOf(false to R.string.letters_plain, true to R.string.letters_book), settings.textSerif) { on -> onSettings { it.copy(textSerif = on) } }
        Title(R.string.look_space)
        Choices(SPACES.toList(), settings.textSpace) { space -> onSettings { it.copy(textSpace = space) } }
        Title(R.string.look_colours)
        ColourChoice(settings.colours) { colours -> onSettings { it.copy(colours = colours) } }
    }
}

@Composable
private fun Title(@StringRes words: Int) = Text(stringResource(words), Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)

@Composable
private fun SizeButton(@StringRes name: Int, small: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val words = stringResource(name)
    FilledTonalIconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = words }, enabled) { Text("A", fontSize = if (small) 15.sp else 23.sp) }
}

@Composable
private fun <T> Choices(all: List<Pair<T, Int>>, chosen: T, onChoose: (T) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    all.forEachIndexed { index, (value, name) ->
        SegmentedButton(chosen == value, { onChoose(value) }, SegmentedButtonDefaults.itemShape(index, all.size)) { Text(stringResource(name)) }
    }
}
