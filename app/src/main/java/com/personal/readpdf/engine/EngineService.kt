package com.personal.readpdf.engine

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process

const val STATUS_OK = 0
const val STATUS_DAMAGED = -1
const val STATUS_PASSWORD = -2

/** Runs MuPDF in a locked-down process. Each open PDF is a [PdfDocument] with its own thread. */
class EngineService : Service() {
    override fun onBind(intent: Intent): IBinder = object : IEngine.Stub() {
        override fun open(file: ParcelFileDescriptor, password: String?, status: IntArray): IDocument? =
            PdfDocument.open(file, password, status)

        override fun pid() = Process.myPid()

        override fun stop() = Process.killProcess(Process.myPid())
    }
}
