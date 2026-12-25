package com.personal.readpdf.reader

import androidx.compose.ui.graphics.Color
import com.personal.readpdf.library.PageColours

/** Changes the page's colours while it is drawn on the screen, so switching is instant. Null changes nothing. */
fun colourMatrix(colours: PageColours): FloatArray? = when (colours) {
    PageColours.LIGHT -> null
    PageColours.SEPIA -> floatArrayOf(
        244 / 255f, 0f, 0f, 0f, 0f,
        0f, 236 / 255f, 0f, 0f, 0f,
        0f, 0f, 216 / 255f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
    // colour + 1 - 2 x average: dark becomes light and the other way round, but red stays red.
    // Scaled so that white paper becomes 18 instead of a harsh pure black.
    PageColours.DARK -> {
        val scale = 237 / 255f
        val own = scale / 3
        val other = -2 * scale / 3
        floatArrayOf(
            own, other, other, 0f, 255f,
            other, own, other, 0f, 255f,
            other, other, own, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        )
    }
}

/** What shows between and beside the pages. Null for the app's own background. */
val PageColours.behindPages: Color?
    get() = when (this) {
        PageColours.LIGHT -> null
        PageColours.SEPIA -> Color(0xFFD8CDB0)
        PageColours.DARK -> Color.Black
    }
