package com.personal.readpdf.reader

import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.Priority
import com.personal.readpdf.engine.SearchMatch
import com.personal.readpdf.engine.orNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MAX_MATCHES = 500

data class SearchState(
    val query: String = "",
    val matches: List<SearchMatch> = emptyList(),
    /** The match being looked at; -1 for none yet. */
    val current: Int = -1,
    val searchedPages: Int = 0,
    val finished: Boolean = false,
    /** No page has any text, as in a scan. */
    val noText: Boolean = false,
    val limitReached: Boolean = false,
)

/** Searches page by page, whenever nothing on the screen is waiting to be drawn. */
class Search(
    private val pdf: OpenPdf,
    private val queue: DrawQueue,
    private val scope: CoroutineScope,
    private val currentPage: () -> Int,
    private val show: (SearchMatch, search: Any) -> Unit,
) {
    private val mutableState = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = mutableState
    private var job: Job? = null

    fun start(words: String) {
        clear()
        val query = words.trim()
        if (query.isEmpty()) return
        mutableState.value = SearchState(query)
        job = scope.launch { search(query) }
    }

    /** Goes on with a search from before the PDF was closed. */
    fun goOn(from: SearchState) {
        if (!from.finished) return start(from.query)
        mutableState.value = from
        job = scope.launch { } // stands for this search
    }

    fun clear() {
        job?.cancel()
        mutableState.value = SearchState()
    }

    fun next() = go(1)
    fun previous() = go(-1)

    fun select(index: Int) {
        val match = state.value.matches.getOrNull(index) ?: return
        mutableState.update { it.copy(current = index) }
        show(match, job ?: return)
    }

    /** After the last match comes the first one again. Without a current match, starts at the page being read. */
    private fun go(step: Int) {
        val (_, matches, current) = state.value
        if (matches.isEmpty()) return
        val here = matches.indexOfFirst { it.page >= currentPage() }.coerceAtLeast(0)
        select(if (current >= 0) (current + step).mod(matches.size) else if (step > 0) here else (here - 1).mod(matches.size))
    }

    private suspend fun search(query: String) {
        var anyText = false
        for (page in pdf.sizes.indices) {
            val found = orNull("Page $page can't be searched") {
                queue.run(Priority.TEXT) {
                    pdf.call { engine ->
                        if (!anyText) anyText = engine.hasText(page)
                        if (anyText) engine.search(page, query) else emptyList()
                    }
                }
            }.orEmpty()
            val room = MAX_MATCHES - state.value.matches.size
            mutableState.update { it.copy(matches = it.matches + found.take(room), searchedPages = page + 1, limitReached = found.size > room) }
            if (found.size > room) break
        }
        mutableState.update { it.copy(finished = true, noText = !anyText) }
    }
}
