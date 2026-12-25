package com.personal.readpdf

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import com.personal.readpdf.reader.ReaderState
import com.personal.readpdf.reader.ReaderViewModel
import com.personal.readpdf.reader.ReadingSession

/** Opens a test PDF the way another app would. */
fun openAsOtherApp(name: String, action: String = Intent.ACTION_VIEW): ActivityScenario<MainActivity> {
    TestProvider.give(testFile(name), name = name)
    return openAsOtherApp(TestProvider.uri, action)
}

fun openAsOtherApp(uri: Uri, action: String = Intent.ACTION_VIEW): ActivityScenario<MainActivity> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val intent = Intent(action).setPackage(context.packageName).addCategory(Intent.CATEGORY_DEFAULT)
    if (action == Intent.ACTION_VIEW) intent.setDataAndType(uri, "application/pdf")
    else intent.setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
    val found = context.packageManager.queryIntentActivities(intent, 0).single().activityInfo
    return ActivityScenario.launch(intent.setClassName(found.packageName, found.name))
}

fun ComposeTestRule.waitForText(text: String, timeoutMs: Long = 10_000) =
    waitUntil("text \"$text\"", timeoutMs) { onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

/** Waits until [page] (counted from 1) is the current page. */
fun ComposeTestRule.waitForPage(page: Int, of: Int) =
    waitUntil("page $page of $of", 10_000) { onAllNodes(hasContentDescription("Page $page of $of")).fetchSemanticsNodes().isNotEmpty() }

fun ComposeTestRule.pages(): SemanticsNodeInteraction = onNodeWithTag("pages")

fun ComposeTestRule.pagesShown() = onAllNodesWithTag("pages").fetchSemanticsNodes().isNotEmpty()

fun ComposeTestRule.pagesPicture() = pages().captureToImage().asAndroidBitmap()

/** Waits until the visible pages have been drawn, not just laid out. */
fun ComposeTestRule.waitForDrawing() = waitUntil("drawn pages", 10_000) { pagesPicture().hasContent() }

/** Starts every test without anything remembered. */
fun forgetEverything() {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    kotlinx.coroutines.runBlocking { app.closing?.join() } // the last test's PDF may still be writing its changes
    app.filesDir.resolve("edits").deleteRecursively()
    app.library.update { com.personal.readpdf.library.LibraryData() }
    app.cacheDir.resolve("opened").deleteRecursively()
    app.covers.keepOnly(emptySet())
}

/** The open PDF behind the screen. */
fun ActivityScenario<MainActivity>.session(): ReadingSession {
    var session: ReadingSession? = null
    onActivity { session = (ViewModelProvider(it)[ReaderViewModel::class.java].state.value as? ReaderState.Reading)?.session }
    return checkNotNull(session) { "No PDF is open" }
}

fun ActivityScenario<MainActivity>.withSession(block: (ReadingSession) -> Unit) = session().let { session -> onActivity { block(session) } }

fun ComposeTestRule.showBars() {
    pages().performClick()
    waitForText("More")
}

fun ComposeTestRule.openMore() {
    showBars()
    onNodeWithText("More").performClick()
    waitForIdle()
}
