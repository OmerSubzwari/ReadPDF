package com.personal.readpdf.engine

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** In points, as drawn. */
data class PageSize(val width: Float, val height: Float)

/** For things reading can go on without: null if the page is broken or the engine fails on it. */
suspend fun <T> orNull(problem: String, block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w("OpenPdf", problem, e)
    null
}

sealed interface OpenResult {
    class Opened(val pdf: OpenPdf) : OpenResult
    data object NeedsPassword : OpenResult
    data object Damaged : OpenResult
    data object EngineFailed : OpenResult
}

/** The app's side of one open PDF. If the engine fails, it is opened again and the call gets one more try. */
class OpenPdf private constructor(
    private val client: EngineClient,
    private var file: () -> ParcelFileDescriptor,
    private val password: String?,
    private var handle: Handle,
) {
    private class Handle(val process: EngineClient.Process, val document: IDocument, val sizes: List<PageSize>)

    private val reopening = Mutex()
    val sizes: List<PageSize> = handle.sizes

    suspend fun <T> call(block: (IDocument) -> T): T {
        val first = handle
        return try {
            client.limited(first.process) { block(first.document) }
        } catch (_: EngineFailure) {
            val second = reopen(first)
            client.limited(second.process) { block(second.document) }
        }
    }

    /** Called when the engine had to be started again. Changes that weren't saved to the file yet are gone then. */
    var onRestart: () -> Unit = {}

    /**
     * For changes: no second try, because it isn't known how far the first one got. Throws [EngineFailure].
     * Writing a PDF gets more time, a second for every megabyte of its [size].
     */
    suspend fun <T> edit(size: Long = 0, block: (IDocument) -> T): T {
        val now = handle
        return try {
            client.limited(now.process, extraMs = size / 1_000) { block(now.document) }
        } catch (e: EngineFailure) {
            reopen(now)
            throw e
        }
    }

    /** Goes on with another file that has the same contents. */
    suspend fun switchTo(file: () -> ParcelFileDescriptor) = reopening.withLock {
        val old = handle
        handle = (openOnce(client, file, password) as? Attempt.Success)?.handle ?: throw EngineCrashed()
        this.file = file
        background.launch { runCatching { old.document.close() } }
        Unit
    }

    /** Another PDF with the same password, or null if it can't be opened. The caller closes it. */
    suspend fun openAgain(file: () -> ParcelFileDescriptor): OpenPdf? = (open(client, file, password) as? OpenResult.Opened)?.pdf

    suspend fun draw(page: Int, widthPx: Int): Bitmap = drawing { request -> renderPage(request, page, widthPx) }

    /** A part of the page at [scale] pixels per point; [left] and [top] are in those pixels. */
    suspend fun drawPart(page: Int, scale: Float, left: Int, top: Int, width: Int, height: Int): Bitmap =
        drawing { request -> renderRegion(request, page, scale, left, top, width, height) }

    /** What is on a page. It is written to [file], which has to stay as long as the pictures are needed. */
    suspend fun read(page: Int, pictures: Boolean, file: File): PageContent = withContext(Dispatchers.IO) {
        val mode = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        call { document -> ParcelFileDescriptor.open(file, mode).use { document.readPage(page, pictures, it) } }
        readPageContent(file)
    }

    fun close() = tellEngine { it.close() }

    /** Cancelling the caller also stops the engine's work on it. */
    private suspend fun drawing(draw: IDocument.(Int) -> Bitmap): Bitmap {
        val request = requests.incrementAndGet()
        try {
            return call { it.draw(request) }
        } catch (e: CancellationException) {
            tellEngine { it.cancel(request) }
            throw e
        }
    }

    private fun tellEngine(message: (IDocument) -> Unit) {
        val document = handle.document
        background.launch { runCatching { message(document) } } // if the engine is gone, there is nothing left to tell
    }

    private suspend fun reopen(failed: Handle): Handle = reopening.withLock {
        if (handle === failed) {
            handle = (openOnce(client, file, password) as? Attempt.Success)?.handle ?: throw EngineCrashed()
            onRestart()
        }
        handle
    }

    private sealed interface Attempt {
        class Success(val handle: Handle) : Attempt
        class Refused(val status: Int) : Attempt
    }

    companion object {
        private val requests = AtomicInteger()
        private val background = CoroutineScope(Dispatchers.IO)

        /** Problems with getting the file itself, such as FileNotFoundException, are thrown. */
        suspend fun open(client: EngineClient, file: () -> ParcelFileDescriptor, password: String?): OpenResult = try {
            val attempt = try {
                openOnce(client, file, password)
            } catch (_: EngineFailure) {
                openOnce(client, file, password)
            }
            when (attempt) {
                is Attempt.Success -> OpenResult.Opened(OpenPdf(client, file, password, attempt.handle))
                is Attempt.Refused -> if (attempt.status == STATUS_PASSWORD) OpenResult.NeedsPassword else OpenResult.Damaged
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: EngineFailure) {
            failed(e)
        } catch (e: IllegalStateException) { // how the engine reports what it didn't expect
            failed(e)
        } catch (e: RemoteException) {
            failed(e)
        }

        private fun failed(e: Exception): OpenResult {
            Log.w("OpenPdf", "The engine can't open the file", e)
            return OpenResult.EngineFailed
        }

        private suspend fun openOnce(client: EngineClient, file: () -> ParcelFileDescriptor, password: String?): Attempt {
            val process = client.process()
            val engine = client.engine(process)
            return client.limited(process) {
                val status = IntArray(1)
                val document = file().use { engine.open(it, password, status) }
                    ?: return@limited Attempt.Refused(status[0])
                val numbers = document.pageSizes()
                Attempt.Success(Handle(process, document, List(numbers.size / 2) { PageSize(numbers[it * 2], numbers[it * 2 + 1]) }))
            }
        }
    }
}
