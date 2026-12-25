package com.personal.readpdf

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Copies a test PDF out of the test app. */
fun testFile(name: String): File {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val file = File(instrumentation.targetContext.cacheDir, "test-$name")
    instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
    return file
}

fun File.handle(): ParcelFileDescriptor = ParcelFileDescriptor.open(this, ParcelFileDescriptor.MODE_READ_ONLY)

fun shell(command: String): String {
    val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().readText()
}

fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

/** True if something is printed on the page: some pixels differ clearly from the corner. */
fun Bitmap.hasContent(): Boolean = pixels().let { all -> all.any { kotlin.math.abs(Color.green(it) - Color.green(all[0])) > 80 } }
