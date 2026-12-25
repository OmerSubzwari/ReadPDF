package com.personal.readpdf.aloud

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import java.text.DecimalFormat
import kotlin.math.roundToInt

/** Marks the sentence that is being read. */
val VoiceColour = Color(0x4D5B7FD6)

private const val SPEED_STEPS = 19 // between the slowest and the fastest, so each one is 0.1

@Composable
private fun speedText(speed: Float) = stringResource(R.string.aloud_speed, DecimalFormat("0.#").format(speed))

/** Floats over the page as long as the voice is on. */
@Composable
fun AloudBar(aloud: Aloud, speed: Float, onVoice: () -> Unit, onPlay: () -> Unit, modifier: Modifier = Modifier) = Surface(
    modifier.padding(horizontal = 16.dp).widthIn(max = 480.dp).fillMaxWidth().height(68.dp).testTag("player"),
    shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 6.dp,
) {
    Row(Modifier.padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val voice = stringResource(R.string.aloud_voice)
        TextButton(onVoice, Modifier.size(56.dp, 52.dp).semantics { contentDescription = voice }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer), contentPadding = PaddingValues(0.dp)) {
            Text(speedText(speed), maxLines = 1, softWrap = false)
        }
        IconButton(aloud::back, Modifier.size(52.dp)) { Icon(painterResource(R.drawable.ic_previous), stringResource(R.string.aloud_before)) }
        FilledIconButton({ if (aloud.isPlaying) aloud.pause() else onPlay() }, Modifier.size(56.dp, 52.dp)) {
            if (aloud.isPlaying) Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.aloud_pause), Modifier.size(28.dp))
            else Icon(painterResource(R.drawable.ic_play), stringResource(R.string.aloud_play), Modifier.size(28.dp))
        }
        IconButton(aloud::next, Modifier.size(52.dp)) { Icon(painterResource(R.drawable.ic_next), stringResource(R.string.aloud_next)) }
        IconButton(aloud::stop, Modifier.size(52.dp)) { Icon(Icons.Filled.Close, stringResource(R.string.aloud_stop)) }
    }
}

/** For someone who has scrolled to another place. */
@Composable
fun BackToTheVoice(onClick: () -> Unit, modifier: Modifier = Modifier) = FilledTonalButton(
    onClick,
    modifier.height(44.dp),
    colors = ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface),
    elevation = ButtonDefaults.elevatedButtonElevation(),
) {
    Icon(painterResource(R.drawable.ic_target), null, Modifier.padding(end = 8.dp).size(20.dp))
    Text(stringResource(R.string.aloud_return))
}

/** Speed and voice. The text above it stays bright, because the voice goes on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSheet(aloud: Aloud, speed: Float, onSettings: () -> Unit, onDismiss: () -> Unit) = ModalBottomSheet(
    onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    scrimColor = Color.Transparent,
) {
    val inUse = LocalConfiguration.current.locales[0]
    var choosing by remember { mutableStateOf(false) }
    if (choosing) return@ModalBottomSheet Languages(aloud, onSettings) { choosing = false }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Text(stringResource(R.string.aloud_voice), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.padding(horizontal = 24.dp).padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val slider = rememberSliderState(speed, steps = SPEED_STEPS, trackRange = SPEEDS)
            val name = stringResource(R.string.aloud_speed_label)
            fun chosen() = (slider.value * 10).roundToInt() / 10f
            Text(speedText(chosen()), Modifier.widthIn(min = 52.dp), style = MaterialTheme.typography.titleLarge)
            Slider(slider, onValueChange = { slider.value = it }, modifier = Modifier.weight(1f).semantics { contentDescription = name }, onValueChangeFinished = { aloud.setSpeed(chosen()) })
        }
        Text(stringResource(R.string.aloud_voice_for, languageName(aloud.language, inUse)), Modifier.padding(horizontal = 24.dp).padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
        if (aloud.voice == null) Text(
            if (aloud.voices.isEmpty()) stringResource(R.string.aloud_no_speaker) else stringResource(R.string.aloud_no_voice, languageName(aloud.language, inUse)),
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!aloud.fits) Text(stringResource(R.string.aloud_wrong_voice, languageName(aloud.language, inUse)), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
        Column(Modifier.selectableGroup()) {
            for (named in remember(aloud.voices, aloud.language) { aloud.voices.of(aloud.language).named(inUse) }) {
                Choice(stringResource(R.string.aloud_voice_name, named.country, named.number), named.voice == aloud.voice) { aloud.setVoice(named.voice) }
            }
        }
        if (aloud.voices.isNotEmpty()) TextButton({ choosing = true }, Modifier.padding(horizontal = 12.dp)) { Text(stringResource(R.string.aloud_other_language)) }
        TextButton(onSettings, Modifier.padding(horizontal = 12.dp)) { Text(stringResource(R.string.aloud_more_voices)) }
    }
}

/** The PDF is in a language that no voice on the phone speaks, or that the chosen voice can't read, or there are no voices at all. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoVoiceSheet(aloud: Aloud, onSettings: () -> Unit, onDismiss: () -> Unit) = ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    var choosing by remember { mutableStateOf(false) }
    if (choosing) return@ModalBottomSheet Languages(aloud, onSettings) { if (aloud.voice != null && aloud.fits) onDismiss() else choosing = false }
    val language = languageName(aloud.language, LocalConfiguration.current.locales[0])
    val hasVoices = aloud.voices.isNotEmpty()
    val (title, about) = when {
        !hasVoices -> stringResource(R.string.aloud_no_speaker) to stringResource(R.string.aloud_no_speaker_about)
        aloud.voice == null -> stringResource(R.string.aloud_no_voice, language) to stringResource(R.string.aloud_no_voice_about, language)
        else -> stringResource(R.string.aloud_wrong_voice, language) to stringResource(R.string.aloud_wrong_voice_about)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(about, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onSettings, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.aloud_open_settings)) }
        if (hasVoices) FilledTonalButton({ choosing = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.aloud_use_other)) }
    }
}

@Composable
private fun Languages(aloud: Aloud, onSettings: () -> Unit, onDone: () -> Unit) {
    val inUse = LocalConfiguration.current.locales[0]
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Text(stringResource(R.string.aloud_languages), Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            for ((code, name) in remember(aloud.voices) { aloud.voices.languages(inUse) }) Choice(name, code == aloud.language) {
                aloud.useLanguage(code)
                onDone()
            }
        }
        TextButton(onSettings, Modifier.padding(horizontal = 12.dp)) { Text(stringResource(R.string.aloud_more_voices)) }
    }
}

@Composable
private fun Choice(name: String, isChosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(isChosen, role = Role.RadioButton, onClick = onChoose).padding(horizontal = 24.dp, vertical = 4.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    RadioButton(isChosen, onClick = null)
    Text(name)
}

/** False if this phone has no such screen. There is no official name for it. */
fun openVoiceSettings(context: Context): Boolean = try {
    context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
    true
} catch (_: ActivityNotFoundException) {
    false
}
