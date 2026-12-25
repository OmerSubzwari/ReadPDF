package com.personal.readpdf.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.PageLink
import com.personal.readpdf.engine.Priority
import com.personal.readpdf.engine.orNull
import com.personal.readpdf.library.PageColours

sealed interface LinkAction {
    data class GoTo(val page: Int, val y: Float) : LinkAction
    data class OpenWeb(val address: String) : LinkAction
    /** An address of a kind that could start something unexpected on the phone. */
    data object Unsupported : LinkAction
    /** Leads to a page that doesn't exist. */
    data object Broken : LinkAction
}

private val leavesTheApp = setOf("http", "https", "mailto")

fun linkAction(link: PageLink): LinkAction {
    val address = link.address
    return when {
        address != null -> if (address.contains(':') && address.substringBefore(':').lowercase() in leavesTheApp) LinkAction.OpenWeb(address) else LinkAction.Unsupported
        link.page >= 0 -> LinkAction.GoTo(link.page, link.y)
        else -> LinkAction.Broken
    }
}

/** The links on the pages that have been on the screen. */
class Links(private val pdf: OpenPdf, private val queue: DrawQueue, private val viewer: ViewerState) {
    private val known = mutableMapOf<Int, List<PageLink>>()

    suspend fun load(page: Int): List<PageLink> = known.getOrPut(page) {
        orNull("Page $page has no links") { queue.run(Priority.TEXT) { pdf.call { it.links(page) } } }.orEmpty()
    }

    /** What the link at that place on the screen does; it counts up to [reach] pixels beside it. Null without a link. */
    suspend fun at(touch: Offset, reach: Float): LinkAction? {
        val page = viewer.toPage(touch)?.page ?: return null
        val nearest = load(page).minByOrNull { distance(page, it, touch) } ?: return null
        return if (distance(page, nearest, touch) <= reach) linkAction(nearest) else null
    }

    private fun distance(page: Int, link: PageLink, touch: Offset): Float {
        val start = viewer.toScreen(page, link.left, link.top)
        val end = viewer.toScreen(page, link.right, link.bottom)
        return Offset(touch.x - touch.x.coerceIn(start.x, end.x), touch.y - touch.y.coerceIn(start.y, end.y)).getDistance()
    }

    /** The page from [y] points down, as wide as [width] pixels and at most [height] high. */
    suspend fun preview(target: LinkAction.GoTo, width: Int, height: Int): Bitmap? = orNull("No preview of page ${target.page}") {
        val size = pdf.sizes[target.page]
        val scale = width / size.width
        val pageHeight = (size.height * scale).toInt().coerceAtLeast(1)
        val shown = height.coerceAtMost(pageHeight)
        val top = ((target.y - SPACE_ABOVE) * scale).toInt().coerceIn(0, pageHeight - shown)
        queue.run(Priority.VISIBLE) { pdf.drawPart(target.page, scale, 0, top, width, shown) }
    }

    companion object {
        /** Points above a link's target, so it isn't right at the edge. */
        const val SPACE_ABOVE = 16
    }
}

/** False if no app can open the address. */
fun openOutside(context: Context, address: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE))
    true
} catch (_: ActivityNotFoundException) {
    false
}

@Composable
fun OpenLinkDialog(address: String, onDismiss: () -> Unit, onOpen: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.link_title)) },
    text = { Text(address, Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton(onOpen) { Text(stringResource(R.string.link_open)) } },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/** A look at where a link leads, without going there. */
@Composable
fun Peek(links: Links, target: LinkAction.GoTo, colours: PageColours, onDismiss: () -> Unit, onGo: () -> Unit) {
    BackHandler(onBack = onDismiss)
    val filter = remember(colours) { colourMatrix(colours)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } }
    BoxWithConstraints(
        Modifier.fillMaxSize().testTag("peek outside").background(Color.Black.copy(alpha = 0.5f))
            .clickable(interactionSource = null, indication = null, onClickLabel = stringResource(R.string.close), onClick = onDismiss)
            .safeDrawingPadding().padding(16.dp),
        Alignment.Center,
    ) {
        val height = maxHeight * 0.4f
        val (widthPx, heightPx) = with(LocalDensity.current) { maxWidth.roundToPx() to height.roundToPx() }
        val picture by produceState<Bitmap?>(null, target, widthPx) { value = links.preview(target, widthPx, heightPx) }
        Surface(onGo, shape = MaterialTheme.shapes.large, shadowElevation = 8.dp) {
            Column {
                Text(stringResource(R.string.peek_title, target.page + 1), Modifier.padding(16.dp, 12.dp), style = MaterialTheme.typography.titleSmall)
                Box(Modifier.fillMaxWidth().height(height)) {
                    picture?.let {
                        Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().testTag("peek picture"), Alignment.TopCenter, ContentScale.FillWidth, colorFilter = filter)
                    }
                }
            }
        }
    }
}
