package com.personal.readpdf.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max

private const val INK = 0xFF1F1F1F.toInt()

/** The user's signature: a see-through picture that only this app can read. */
class SignatureStore(context: Context) {
    private val file = File(context.filesDir, "signature.png")
    var picture by mutableStateOf<Bitmap?>(null)
        private set

    /** Reads the file, so not on the main thread. */
    fun load() { picture = if (file.exists()) BitmapFactory.decodeFile(file.path) else null }

    /** Throws IOException. */
    fun save(new: Bitmap) {
        val partial = File(file.path + ".partial")
        partial.outputStream().use { new.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        picture = new
    }

    fun delete() {
        file.delete()
        picture = null
    }
}

/** The strokes as a picture without empty borders. Null if nothing is drawn. */
fun pictureOf(strokes: List<List<Offset>>, lineWidth: Float): Bitmap? {
    val points = strokes.flatten()
    if (points.size < 2) return null
    val left = points.minOf { it.x } - lineWidth
    val top = points.minOf { it.y } - lineWidth
    val width = points.maxOf { it.x } + lineWidth - left
    val height = points.maxOf { it.y } + lineWidth - top
    val scale = 800 / max(width, height) // enough to print it sharply at the size of a signature
    val picture = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(picture).apply { scale(scale, scale); translate(-left, -top) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; strokeWidth = lineWidth; strokeCap = Paint.Cap.ROUND }
    for (stroke in strokes) {
        if (stroke.size == 1) canvas.drawPoint(stroke[0].x, stroke[0].y, paint)
        for ((from, to) in stroke.zipWithNext()) canvas.drawLine(from.x, from.y, to.x, to.y, paint)
    }
    return picture
}

@Composable
fun SignatureDialog(onSave: (Bitmap) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    val lineWidth = with(LocalDensity.current) { 4.dp.toPx() }
    val name = stringResource(R.string.signature_area)
    var width by remember { mutableStateOf(0) }
    AlertDialog(
        onDismissRequest = {}, // a stroke that ends outside must not close it
        title = { Text(stringResource(R.string.signature_title)) },
        text = {
            Column {
                Canvas(
                    Modifier.fillMaxWidth().aspectRatio(1.6f).onSizeChanged { width = it.width }
                        .background(Color.White, RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .clipToBounds().testTag("signature").semantics { contentDescription = name }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                strokes += listOf(down.position)
                                while (true) {
                                    val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                                    strokes[strokes.lastIndex] = strokes.last() + change.historical.map { it.position } + change.position
                                    change.consume()
                                    if (!change.pressed) break
                                }
                            }
                        },
                ) {
                    drawLine(Color(0xFFBDBDBD), Offset(size.width * 0.08f, size.height * 0.75f), Offset(size.width * 0.92f, size.height * 0.75f), 1.dp.toPx())
                    for (stroke in strokes) drawStroke(stroke, Color(INK), lineWidth)
                }
            }
        },
        confirmButton = { TextButton({ pictureOf(strokes, lineWidth)?.let(onSave) }, enabled = strokes.isNotEmpty()) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            TextButton({ strokes.clear() }, enabled = strokes.isNotEmpty()) { Text(stringResource(R.string.signature_clear)) }
            TextButton(onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
