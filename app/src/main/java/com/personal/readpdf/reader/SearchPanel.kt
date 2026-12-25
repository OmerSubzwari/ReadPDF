package com.personal.readpdf.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R

internal val MarkColour = Color(0x66FFD600)
internal val CurrentMarkColour = Color(0x99FF6D00)

/** The words to search for and the list of matches. Covers the reading screen until a match is chosen. */
@Composable
fun SearchPanel(search: Search, pageCount: Int, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val state by search.state.collectAsState()
    var words by remember { mutableStateOf(state.query) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (words.isEmpty()) focus.requestFocus() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                TextField(
                    words, { words = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    trailingIcon = {
                        if (words.isNotEmpty()) IconButton({ words = ""; search.clear(); focus.requestFocus() }) {
                            Icon(Icons.Filled.Clear, stringResource(R.string.search_clear))
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); search.start(words) }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
            }
            HorizontalDivider()
            if (state.query.isNotEmpty()) Status(state, pageCount)
            Matches(state) { index -> onClose(); search.select(index) }
        }
    }
}

@Composable
private fun Status(state: SearchState, pageCount: Int) {
    val found = state.matches.size
    val empty = state.finished && found == 0
    Text(
        when {
            state.noText -> stringResource(R.string.search_no_text)
            empty -> stringResource(R.string.search_no_matches, state.query)
            state.limitReached -> stringResource(R.string.search_limit, found)
            state.finished -> pluralStringResource(R.plurals.search_matches, found, found)
            else -> stringResource(R.string.search_running, state.searchedPages, pageCount)
        },
        Modifier.fillMaxWidth().padding(if (empty) 32.dp else 16.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = if (empty) TextAlign.Center else TextAlign.Start,
    )
}

@Composable
private fun Matches(state: SearchState, onSelect: (Int) -> Unit) {
    LazyColumn(Modifier.testTag("matches"), rememberLazyListState(state.current.coerceAtLeast(0))) {
        itemsIndexed(state.matches) { index, match ->
            Row(Modifier.fillMaxWidth().clickable { onSelect(index) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    buildAnnotatedString {
                        append(match.before)
                        withStyle(SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)) { append(match.match) }
                        append(match.after)
                    },
                    Modifier.weight(1f),
                )
                Text("${match.page + 1}", Modifier.padding(start = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Goes from match to match while reading. */
@Composable
fun SearchBar(search: Search, state: SearchState, onList: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(search::clear) { Icon(Icons.Filled.Close, stringResource(R.string.search_end)) }
        val count = state.matches.size
        Text(
            if (state.current < 0) pluralStringResource(R.plurals.search_matches, count, count)
            else stringResource(R.string.search_position, state.current + 1, count),
            Modifier.weight(1f), textAlign = TextAlign.Center,
        )
        IconButton(onList) { Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.search_list)) }
        IconButton(search::previous) { Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.search_previous)) }
        IconButton(search::next) { Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.search_next)) }
    }
}

fun DrawScope.drawMatches(viewer: ViewerState, state: SearchState) {
    val pages = viewer.visiblePages
    state.matches.forEachIndexed { index, match ->
        if (match.page in pages) drawBoxes(viewer, match.page, match.quads, if (index == state.current) CurrentMarkColour else MarkColour)
    }
}

/** Boxes from the engine, which can be turned like the page's text. */
fun DrawScope.drawBoxes(viewer: ViewerState, page: Int, quads: FloatArray, colour: Color) {
    for (at in quads.indices step 8) {
        fun corner(index: Int): Offset = viewer.toScreen(page, quads[at + index * 2], quads[at + index * 2 + 1])
        val box = Path().apply {
            corner(0).let { moveTo(it.x, it.y) }
            for (index in intArrayOf(1, 3, 2)) corner(index).let { lineTo(it.x, it.y) }
            close()
        }
        drawPath(box, colour)
    }
}
