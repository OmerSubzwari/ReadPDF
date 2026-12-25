package com.personal.readpdf.home

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.personal.readpdf.App
import com.personal.readpdf.files.Access
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.library.LibraryData
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.library.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_RECENTS = 50
private const val MAX_FOLDER_FILES = 5000
private const val LONGEST_WAIT = 20_000L // for a storage app

enum class Place { RECENT, BOOKMARKS, HIGHLIGHTS, SETTINGS }

/** What is known about a folder's contents. */
sealed interface Listing {
    data object Loading : Listing
    data object Failed : Listing
    class Loaded(val items: List<FolderItem>) : Listing
}

class HomeViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val app = app as App
    private val folders = FolderList(app)
    val pictures = FolderPictures(app, this.app.engine)
    val covers = this.app.covers
    val library: StateFlow<LibraryData> = this.app.library.data

    val place: StateFlow<Place> = saved.getStateFlow("place", Place.RECENT)

    /** The folder on the screen and the ones it is in; empty if no folder is open. */
    val path: StateFlow<List<String>> = saved.getStateFlow("path", emptyList())

    /** The folders that show their contents in the sidebar. */
    val unfolded: StateFlow<List<String>> = saved.getStateFlow("unfolded", emptyList())

    /** What the user looks for by name; null while they aren't. */
    val query: StateFlow<String?> = saved.getStateFlow("query", null)

    /** Recent PDFs that can't be opened any more, by fingerprint. */
    private val mutableProblems = MutableStateFlow<Map<String, Access>>(emptyMap())
    val problems: StateFlow<Map<String, Access>> = mutableProblems
    private var checking: Job? = null

    private val mutableListings = MutableStateFlow<Map<String, Listing>>(emptyMap())
    val listings: StateFlow<Map<String, Listing>> = mutableListings
    private val loading = mutableMapOf<String, Job>()

    private val mutableNames = MutableStateFlow<Map<String, String>>(emptyMap())
    val names: StateFlow<Map<String, String>> = mutableNames

    private val inFolders = MutableStateFlow<List<FolderItem>>(emptyList())
    private var lookingThrough: Job? = null
    private val mutableLooking = MutableStateFlow(false)

    /** True while there may be more to find. */
    val looking: StateFlow<Boolean> = mutableLooking
    val found: StateFlow<List<FoundPdf>> = combine(query, library, inFolders) { query, library, items -> findPdfs(query.orEmpty(), library.pdfs, items) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())

    /** Only explained once, because cancelling the folder picker is usually just that. */
    var explainedFolders: Boolean
        get() = saved["explained"] ?: false
        set(value) { saved["explained"] = value }

    init {
        if (query.value != null) lookThroughFolders() // the app was ended while the user was looking for something
    }

    fun goTo(place: Place) { saved["place"] = place }

    fun recents(library: LibraryData): List<SavedPdf> = library.pdfs.filter { it.inRecents }.take(MAX_RECENTS)

    /** Files can be moved while the app isn't looking, so this runs each time Home appears. */
    fun checkRecents() {
        checking?.cancel()
        checking = viewModelScope.launch {
            for (pdf in recents(library.value)) launch {
                val access = app.files.access(Uri.parse(pdf.uri), pdf.fingerprint)
                mutableProblems.update { if (access == Access.OK) it - pdf.fingerprint else it + (pdf.fingerprint to access) }
            }
        }
    }

    /** The PDF keeps its page and bookmarks, and is back in the list once it is opened again. */
    fun removeFromRecents(pdf: SavedPdf) = app.library.update { data -> data.change(pdf.fingerprint) { it.copy(inRecents = false) } }

    /** Throws [FileUnavailable] or NoSpace. */
    suspend fun shareUri(pdf: SavedPdf): Uri {
        val uri = Uri.parse(pdf.uri)
        val file = try {
            app.files.open(uri) { _, _ -> }
        } catch (e: FileUnavailable) {
            app.files.openCopy(uri, pdf.name, pdf.fingerprint) ?: throw e
        }
        return app.outgoing.shareUri(file)
    }

    fun change(change: (Settings) -> Settings) = app.library.update { it.copy(settings = change(it.settings)) }

    fun enter(folder: Uri) { saved["path"] = ArrayList(path.value + folder.toString()) }
    fun leave() { saved["path"] = ArrayList(path.value.dropLast(1)) }

    fun fold(folder: Uri) {
        val key = folder.toString()
        saved["unfolded"] = ArrayList(if (key in unfolded.value) unfolded.value - key else unfolded.value + key)
    }

    /** Looks into a folder again; until that is done, what was found before stays. */
    fun load(folder: Uri) {
        val key = folder.toString()
        if (loading[key]?.isActive == true) return
        if (key !in listings.value) mutableListings.update { it + (key to Listing.Loading) }
        loading[key] = viewModelScope.launch {
            launch { withTimeoutOrNull(LONGEST_WAIT) { folders.name(folder) }?.let { name -> mutableNames.update { it + (key to name) } } }
            val listing = try {
                withTimeoutOrNull(LONGEST_WAIT) { Listing.Loaded(folders.list(folder)) } ?: Listing.Failed
            } catch (_: FileUnavailable) {
                Listing.Failed
            }
            mutableListings.update { it + (key to listing) }
        }
    }

    /** [names] has the real name once the folder was loaded. */
    fun nameFromAddress(folder: Uri) = folders.nameFromAddress(folder)

    /** Null stops looking. */
    fun find(text: String?) {
        val started = query.value == null && text != null
        saved["query"] = text
        if (started) lookThroughFolders()
        if (text == null) lookingThrough?.cancel()
    }

    /** Each folder on its own, so one storage app that doesn't answer can't hold up the others. */
    private fun lookThroughFolders() {
        lookingThrough?.cancel()
        inFolders.value = emptyList()
        mutableLooking.value = true
        lookingThrough = viewModelScope.launch {
            coroutineScope { for (folder in library.value.folders) launch { lookThrough(Uri.parse(folder)) } }
            mutableLooking.value = false
        }
    }

    private suspend fun lookThrough(folder: Uri) {
        val waiting = ArrayDeque(listOf(folder))
        val seen = mutableSetOf<String>()
        while (waiting.isNotEmpty() && inFolders.value.size < MAX_FOLDER_FILES) {
            val next = waiting.removeFirst()
            if (!seen.add(next.documentKey())) continue
            val items = try {
                withTimeoutOrNull(LONGEST_WAIT) { folders.list(next) } ?: return
            } catch (_: FileUnavailable) {
                continue
            }
            waiting += items.filter { it.isFolder }.map { it.uri }
            inFolders.update { it + items.filter { item -> !item.isFolder } }
        }
    }

    fun addFolder(folder: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) // writing is for saving notes
        } catch (_: SecurityException) { // then it works until the app is closed
        }
        app.library.update { if (folder.toString() in it.folders) it else it.copy(folders = it.folders + folder.toString()) }
    }

    fun removeFolder(folder: Uri) {
        app.library.update { it.copy(folders = it.folders - folder.toString()) }
        try {
            app.contentResolver.releasePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) { // there was no lasting access
        }
    }
}
