package com.personal.readpdf.engine

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.artifex.mupdf.fitz.SeekableInputOutputStream
import com.artifex.mupdf.fitz.SeekableStream

/** Lets MuPDF read and write a file through an open handle, since the isolated process can't open paths. */
internal class FdStream(private val file: ParcelFileDescriptor) : SeekableInputOutputStream, AutoCloseable {
    private val fd get() = file.fileDescriptor

    override fun read(buffer: ByteArray): Int {
        val count = Os.read(fd, buffer, 0, buffer.size)
        return if (count == 0) -1 else count // Os.read returns 0 at the end of the file, MuPDF expects -1
    }

    override fun seek(offset: Long, whence: Int): Long = Os.lseek(
        fd, offset,
        when (whence) {
            SeekableStream.SEEK_CUR -> OsConstants.SEEK_CUR
            SeekableStream.SEEK_END -> OsConstants.SEEK_END
            else -> OsConstants.SEEK_SET
        },
    )

    override fun position(): Long = Os.lseek(fd, 0, OsConstants.SEEK_CUR)

    override fun write(buffer: ByteArray, offset: Int, count: Int) {
        var done = 0
        while (done < count) done += Os.write(fd, buffer, offset + done, count - done)
    }

    override fun truncate() = Os.ftruncate(fd, position())

    override fun close() = file.close()
}
