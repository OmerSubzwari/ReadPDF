package com.personal.readpdf.engine

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock

/** Acts like a phone that never finishes starting the engine. */
class NeverStartsService : Service() {
    override fun onBind(intent: Intent): IBinder? = null
}

/** Starts normally, then hangs on every file. */
class NeverAnswersService : Service() {
    override fun onBind(intent: Intent): IBinder = object : IEngine.Stub() {
        override fun open(file: ParcelFileDescriptor, password: String?, status: IntArray): IDocument? {
            SystemClock.sleep(600_000)
            return null
        }

        override fun pid() = Process.myPid()

        override fun stop() = Process.killProcess(Process.myPid())
    }
}

/** Starts normally, then crashes on every file. */
class CrashesService : Service() {
    override fun onBind(intent: Intent): IBinder = object : IEngine.Stub() {
        override fun open(file: ParcelFileDescriptor, password: String?, status: IntArray): IDocument? {
            Process.killProcess(Process.myPid())
            return null
        }

        override fun pid() = Process.myPid()

        override fun stop() = Process.killProcess(Process.myPid())
    }
}

/** Starts normally, then answers every file with an error that nobody planned for. */
class FailsService : Service() {
    override fun onBind(intent: Intent): IBinder = object : IEngine.Stub() {
        override fun open(file: ParcelFileDescriptor, password: String?, status: IntArray): IDocument? = throw IllegalStateException("out of memory")

        override fun pid() = Process.myPid()

        override fun stop() = Process.killProcess(Process.myPid())
    }
}
