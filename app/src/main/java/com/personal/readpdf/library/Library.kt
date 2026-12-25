package com.personal.readpdf.library

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Keeps [data] in library.json. Changes within a second are written together. */
class Library(folder: File, scope: CoroutineScope) {
    private val file = File(folder, "library.json")
    private val newFile = File(folder, "library.json.new")
    private val writing = Mutex()
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private val state = MutableStateFlow(load())
    private var written: LibraryData? = null
    val data: StateFlow<LibraryData> = state

    init {
        scope.launch {
            for (change in changed) {
                delay(1000)
                flush()
            }
        }
    }

    fun update(change: (LibraryData) -> LibraryData) {
        state.update(change)
        changed.trySend(Unit)
    }

    /** Writes now. False if it failed; the old file is then still there, and the next change tries again. */
    suspend fun flush(): Boolean = writing.withLock {
        val now = state.value
        if (now === written) return true
        withContext(Dispatchers.IO) {
            try {
                newFile.outputStream().use {
                    it.write(now.toJson().toByteArray())
                    it.fd.sync()
                }
                Files.move(newFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                written = now
                true
            } catch (_: IOException) {
                false
            }
        }
    }

    private fun load(): LibraryData {
        if (!file.exists()) return LibraryData()
        return try {
            libraryFromJson(file.readText())
        } catch (_: JSONException) {
            runCatching { file.copyTo(File(file.path + ".damaged"), overwrite = true) } // in case it can be repaired by hand
            LibraryData()
        } catch (_: IOException) {
            LibraryData()
        }
    }
}
