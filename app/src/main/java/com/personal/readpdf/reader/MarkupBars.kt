package com.personal.readpdf.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.library.Settings

fun rgb(colour: Int) = Color(0xFF000000 or colour.toLong())

@Composable
fun MarkupTopBar(changes: Changes, onUndo: () -> Unit, onRedo: () -> Unit, onSave: () -> Unit, onDone: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onUndo, enabled = changes.canUndo) { Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo)) }
        IconButton(onRedo, enabled = changes.canRedo) { Icon(painterResource(R.drawable.ic_redo), stringResource(R.string.redo)) }
        Spacer(Modifier.weight(1f))
        if (changes.unsaved) TextButton(onSave) { Text(stringResource(R.string.save)) }
        Button(onDone, Modifier.padding(start = 4.dp, end = 8.dp)) { Text(stringResource(R.string.done)) }
    }
}

/** The tools, and above them the colours of the one that is on. */
@Composable
fun MarkupTools(
    markup: Markup,
    settings: Settings,
    signature: Bitmap?,
    onColour: (Tool, Int) -> Unit,
    onSize: (Tool, Int) -> Unit,
    onNewSignature: () -> Unit,
    onDeleteSignature: () -> Unit,
) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        markup.tool?.let { tool ->
            Row(Modifier.heightIn(min = 52.dp).horizontalScroll(rememberScrollState()).padding(top = 4.dp, start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                when (tool) {
                    Tool.ERASER -> Text(stringResource(R.string.eraser_hint), style = MaterialTheme.typography.bodyMedium)
                    Tool.SIGNATURE -> SignatureOptions(signature, onNewSignature, onDeleteSignature)
                    else -> {
                        ColourDots(tool.colours, tool.colour(settings)) { onColour(tool, it) }
                        if (tool.sizes.isNotEmpty()) SizeButtons(tool, tool.sizeIndex(settings)) { onSize(tool, it) }
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp)) {
            for (tool in Tool.entries) IconToggleButton(
                markup.tool == tool,
                { markup.choose(if (it) tool else null) },
                colors = IconButtonDefaults.iconToggleButtonColors(
                    checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            ) { Icon(painterResource(tool.icon), stringResource(tool.title)) }
        }
    }
}

@Composable
fun ColourDots(colours: List<NamedColour>, chosen: Int, modifier: Modifier = Modifier, onChoose: (Int) -> Unit) = Row(modifier) {
    for (colour in colours) {
        val name = stringResource(colour.name)
        val isChosen = colour.rgb == chosen
        Box(
            Modifier.size(48.dp).clip(CircleShape).selectable(isChosen, role = Role.RadioButton) { onChoose(colour.rgb) }.semantics { contentDescription = name },
            Alignment.Center,
        ) {
            if (isChosen) Box(Modifier.size(38.dp).border(2.dp, MaterialTheme.colorScheme.primary, CircleShape))
            Box(Modifier.size(28.dp).background(rgb(colour.rgb), CircleShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
}

/** Thin, medium and thick, shown as dots, or as letters for text. */
@Composable
fun SizeButtons(tool: Tool, chosen: Int, onChoose: (Int) -> Unit) = Row {
    for ((index, label) in listOf(R.string.size_small, R.string.size_medium, R.string.size_large).withIndex()) {
        val name = stringResource(label)
        val isChosen = index == chosen
        val colour = if (isChosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        Box(
            Modifier.size(48.dp).padding(5.dp).clip(CircleShape)
                .background(if (isChosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .selectable(isChosen, role = Role.RadioButton) { onChoose(index) }.semantics { contentDescription = name },
            Alignment.Center,
        ) {
            if (tool == Tool.TEXT) Text("A", Modifier.clearAndSetSemantics { }, colour, fontSize = with(LocalDensity.current) { (13 + 5 * index).dp.toSp() })
            else Box(Modifier.size((4 + 5 * index).dp).background(colour, CircleShape))
        }
    }
}

@Composable
private fun SignatureOptions(signature: Bitmap?, onNew: () -> Unit, onDelete: () -> Unit) {
    if (signature == null) return TextButton(onNew) { Text(stringResource(R.string.signature_draw)) }
    Image(
        signature.asImageBitmap(),
        stringResource(R.string.signature_yours),
        Modifier.height(40.dp).widthIn(max = 100.dp).background(Color.White, RoundedCornerShape(6.dp)).padding(4.dp),
    )
    Text(stringResource(R.string.signature_hint), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium)
    TextButton(onNew) { Text(stringResource(R.string.signature_new)) }
    TextButton(onDelete) { Text(stringResource(R.string.delete_note), color = MaterialTheme.colorScheme.error) }
}

/** What can be done with selected text. */
@Composable
fun SelectionBar(onCopy: () -> Unit, onReadFrom: () -> Unit, onMark: (Tool) -> Unit) =
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onCopy) { Text(stringResource(R.string.copy)) }
            for (tool in listOf(Tool.HIGHLIGHT, Tool.UNDERLINE, Tool.STRIKEOUT, Tool.NOTE)) IconButton({ onMark(tool) }) {
                Icon(painterResource(tool.icon), stringResource(tool.title))
            }
            IconButton(onReadFrom) { Icon(painterResource(R.drawable.ic_voice), stringResource(R.string.aloud_here)) }
        }
    }
