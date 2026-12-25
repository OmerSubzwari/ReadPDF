package com.personal.readpdf.engine

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/** The engine process is of no more use. Trying again gets a new one. */
sealed class EngineFailure(message: String) : Exception(message)
class EngineCrashed : EngineFailure("The PDF engine stopped")
class EngineStuck : EngineFailure("The PDF engine didn't start or answer in time")

/**
 * Starts the engine on the first call and keeps it running across files. No call waits longer than the
 * limits; after a crash or a missed limit, the next call gets a new process.
 */
class EngineClient(
    private val context: Context,
    private val service: Class<out Service> = EngineService::class.java,
    private val startLimitMs: Long = 5_000,
    private val callLimitMs: Long = 20_000,
) {
    /** One engine process. */
    class Process internal constructor() : ServiceConnection {
        internal val engine = CompletableDeferred<IEngine>()

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            engine.complete(IEngine.Stub.asInterface(binder))
        }

        override fun onServiceDisconnected(name: ComponentName) = Unit // the next call notices
    }

    private var current: Process? = null

    /** A call into another process can't be interrupted, so it runs here and the caller only waits so long. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun <T> call(block: (IEngine) -> T): T {
        val process = process()
        val engine = engine(process)
        return limited(process) { block(engine) }
    }

    internal fun process(): Process = synchronized(this) {
        current ?: Process().also {
            check(bind(it)) { "Engine service not found" }
            current = it
        }
    }

    internal suspend fun engine(process: Process): IEngine =
        withTimeoutOrNull(startLimitMs) { process.engine.await() } ?: run {
            replace(process)
            throw EngineStuck()
        }

    /** Runs [work], which calls into [process]. */
    internal suspend fun <T> limited(process: Process, extraMs: Long = 0, work: () -> T): T {
        val answer = background.async { work() }
        val result = try {
            withTimeoutOrNull(callLimitMs + extraMs) { Result.success(answer.await()) }
        } catch (_: DeadObjectException) {
            replace(process)
            throw EngineCrashed()
        }
        if (result == null) {
            replace(process)
            throw EngineStuck()
        }
        return result.getOrThrow()
    }

    fun disconnect() {
        synchronized(this) { current }?.let { drop(it) }
    }

    /**
     * Ends [old], even in the middle of a call that never finishes. Waits a moment until it is gone, because
     * before Android 10 the next call could otherwise connect to the process that is just ending.
     */
    private suspend fun replace(old: Process) {
        generation.incrementAndGet()
        drop(old)
        if (!old.engine.isCompleted) return
        val engine = old.engine.await()
        val gone = CompletableDeferred<Unit>()
        try {
            engine.asBinder().linkToDeath({ gone.complete(Unit) }, 0)
            engine.stop()
        } catch (_: RemoteException) {
            return // it is already gone
        }
        withTimeoutOrNull(1_000) { gone.await() }
    }

    private fun drop(old: Process) = synchronized(this) {
        if (current === old) {
            context.unbindService(old)
            current = null
        }
    }

    private fun bind(process: Process): Boolean {
        val intent = Intent(context, service)
        if (service != EngineService::class.java || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return context.bindService(intent, process, Context.BIND_AUTO_CREATE)
        }
        return context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, "engine${generation.get()}", context.mainExecutor, process)
    }

    private companion object {
        /**
         * Names the engine process. A process frozen inside a file read can't be ended until that read
         * returns, so a replaced engine gets a new name, and with it a new process.
         */
        val generation = AtomicInteger()
    }
}
