package com.personal.readpdf

import android.app.Application
import android.net.Uri
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.personal.readpdf.aloud.AndroidSpeaker
import com.personal.readpdf.aloud.NowReading
import com.personal.readpdf.aloud.Speaker
import com.personal.readpdf.engine.EngineClient
import com.personal.readpdf.files.FileOpener
import com.personal.readpdf.files.Outgoing
import com.personal.readpdf.files.SafeSaver
import com.personal.readpdf.files.UserFile
import com.personal.readpdf.files.WorkingCopies
import com.personal.readpdf.files.mayWrite
import com.personal.readpdf.home.Covers
import com.personal.readpdf.library.Library
import com.personal.readpdf.reader.SignatureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** What the whole app shares. Everything is created on first use, because the engine process has an App too. */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val engine by lazy { EngineClient(this) }
    val files by lazy { FileOpener(this) }
    val outgoing by lazy { Outgoing(this) }
    val covers by lazy { Covers(File(filesDir, "covers")) }
    val library by lazy { Library(filesDir, scope) }

    val copies by lazy { WorkingCopies(File(filesDir, "edits")) }
    /** Copies of PDFs whose pages are being moved. Nothing of them is needed after a restart. */
    val pages by lazy { File(filesDir, "pages") }
    val signature by lazy { SignatureStore(this) }
    val saver by lazy { SafeSaver(File(filesDir, "saves")) }

    /** Tests replace it, because Android gives an app no permission entry for its own storage app. */
    var mayWrite: (Uri) -> Boolean = { mayWrite(this, it) }

    /** Tests replace it, because nobody can hear what is said. */
    var newSpeaker: () -> Speaker = { AndroidSpeaker(this) }
    var nowReading by mutableStateOf<NowReading?>(null)

    /** Done when a save that was cut off has been repaired and old copies are gone. PDFs are opened after that. */
    lateinit var repairing: Job
        private set

    /** The PDF that was closed last, while its changes are still being written. */
    var closing: Job? = null

    override fun onCreate() {
        super.onCreate()
        if (Process.isIsolated()) return
        repairing = scope.launch(Dispatchers.IO) {
            runCatching { saver.recover { UserFile(contentResolver, Uri.parse(it)) } }.onFailure { Log.w("App", "A save can't be repaired", it) }
            copies.removeUnchanged()
            pages.deleteRecursively()
        }
        scope.launch(Dispatchers.IO) {
            signature.load()
            files.removeOldCopies(library.data.value.open)
            outgoing.removeOldShared()
            covers.keepOnly(library.data.value.pdfs.map { it.fingerprint }.toSet())
        }
    }
}
