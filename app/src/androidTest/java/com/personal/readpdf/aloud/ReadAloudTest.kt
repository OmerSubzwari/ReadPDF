package com.personal.readpdf.aloud

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.MainActivity
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.Position
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.openMore
import com.personal.readpdf.pages
import com.personal.readpdf.pagesShown
import com.personal.readpdf.session
import com.personal.readpdf.shell
import com.personal.readpdf.showBars
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Says nothing until the test lets it finish. */
private class SilentSpeaker : Speaker {
    class Said(val text: String, val voice: String, val speed: Float) { val end = CompletableDeferred<Unit>() }

    val said = CopyOnWriteArrayList<Said>()
    @Volatile var now: Said? = null
    @Volatile var language: String? = "en"
    @Volatile var closed = false
    override val usual: String? = null
    override suspend fun connect() = true
    override suspend fun voices() = listOf("en-US-a" to "en-US", "en-US-b" to "en-US", "en-GB-a" to "en-GB", "de-DE-a" to "de-DE", "ar-EG-a" to "ar-EG").map { (name, tag) -> SpeakerVoice(name, Locale.forLanguageTag(tag), if (tag == "ar-EG") "Arab" else "Latn") }
    override suspend fun languageOf(text: String) = language
    override suspend fun say(text: String, voice: SpeakerVoice, speed: Float, onWord: (Int) -> Unit) {
        val saying = Said(text, voice.name, speed).also { said += it; now = it }
        try { saying.end.await() } finally { if (now === saying) now = null }
    }
    override fun close() { closed = true }
}

@RunWith(AndroidJUnit4::class)
class ReadAloudTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val speaker = SilentSpeaker()
    private val usual = app.newSpeaker

    @Before fun begin() {
        forgetEverything()
        app.newSpeaker = { speaker }
    }

    @After fun end() { app.newSpeaker = usual }

    private fun open(name: String = "aloud.pdf", of: Int = 3, test: (ActivityScenario<MainActivity>) -> Unit) = openAsOtherApp(name).use {
        rule.waitForPage(1, of)
        test(it)
    }

    private fun tapReadAloud() {
        if (rule.pagesShown()) rule.openMore() else {
            if (!isThere("More")) rule.onNodeWithTag("text").performTouchInput { down(Offset(width * 0.97f, height * 0.4f)); up() }
            rule.waitForText("More")
            rule.onNodeWithText("More").performClick()
        }
        rule.waitForText("Read aloud")
        rule.onNodeWithText("Read aloud").performClick()
    }

    private fun waitForVoice(start: String) = rule.waitUntil("saying $start", 10_000) { speaker.now?.text?.startsWith(start) == true }
    private fun button(name: String) = rule.onNodeWithContentDescription(name)
    private fun isThere(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun playerIsThere() = rule.onAllNodes(hasTestTag("player")).fetchSemanticsNodes().isNotEmpty()
    private fun number() = Regex("\\d+").find(speaker.now!!.text)!!.value.toInt()

    private fun readUntil(number: Int) {
        while (number() < number) {
            val now = speaker.now!!
            now.end.complete(Unit)
            rule.waitUntil("after ${now.text}", 5000) { speaker.now.let { it != null && it !== now } }
        }
    }

    private fun ActivityScenario<MainActivity>.markIsOnScreen(): Boolean {
        var isIt = false
        withSession { session ->
            val (page, lines) = session.aloud.place ?: return@withSession
            isIt = session.viewer.isOnScreen(page, lines[0], lines[1], lines[6], lines[7])
        }
        return isIt
    }

    @Test fun readsFromTheTopAndThePageMovesAlong() = open { scenario ->
        tapReadAloud()
        waitForVoice("Sentence 1 says one two three four and ends here.")
        rule.waitUntil("the player") { playerIsThere() }
        rule.waitUntil("bars gone", 5000) { !isThere("More") }
        rule.waitUntil("the lines") { scenario.session().aloud.lines != null }
        val lines = scenario.session().aloud.lines!!.all.single()
        assertEquals(0, lines.first)
        assertEquals("only the sentence, not the paragraph", 8, lines.second.size)
        assertEquals(60f, lines.second[0], 2f)
        readUntil(41)
        rule.waitUntil("over the end of the page", 5000) { scenario.session().aloud.lines!!.all.map { it.first } == listOf(0, 1) }
        readUntil(45)
        rule.waitForPage(2, of = 3)
        rule.waitUntil("marked on the screen", 5000) { scenario.markIsOnScreen() }
        assertFalse(isThere("Back to the voice"))
        button("Stop reading aloud").performClick()
        rule.waitUntil("silence", 5000) { speaker.now == null && !playerIsThere() }
    }

    @Test fun beginsWithWhatIsOnTheScreen() = open { scenario ->
        scenario.withSession { it.viewer.goTo(Position(1, 0.5f)) }
        tapReadAloud()
        rule.waitUntil(10_000) { speaker.now != null }
        assertTrue("${speaker.now!!.text}", number() in 55..65)
    }

    @Test fun scrollingAwayLeavesTheVoiceAlone() = open { scenario ->
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        rule.waitUntil("the lines", 5000) { scenario.session().aloud.place != null }
        rule.waitForIdle()
        scenario.withSession { it.viewer.goTo(Position(2, 0.2f)) }
        rule.waitForText("Back to the voice")
        readUntil(3)
        rule.waitForIdle()
        assertEquals("it stays where the user is", 2, scenario.session().viewer.currentPage)
        rule.onNodeWithText("Back to the voice").performClick()
        rule.waitUntil("back", 5000) { scenario.markIsOnScreen() }
        rule.waitUntil("no way back needed", 5000) { !isThere("Back to the voice") }
        scenario.withSession { it.viewer.goTo(Position(2, 0.2f)) }
        rule.waitForText("Back to the voice")
        scenario.withSession { it.viewer.goTo(Position(0, 0f)) }
        rule.waitUntil("scrolling back is enough", 5000) { !isThere("Back to the voice") }
    }

    @Test fun pauseBackAndOn() = open {
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        button("Next sentence").performClick()
        waitForVoice("Sentence 2 ")
        button("Pause").performClick()
        rule.waitUntil("silence", 5000) { speaker.now == null }
        assertTrue(playerIsThere())
        button("Sentence before").performClick()
        rule.waitForIdle()
        assertEquals(null, speaker.now)
        button("Go on").performClick()
        waitForVoice("Sentence 1 ")
    }

    @Test fun inTextMode() = open { scenario ->
        rule.showBars()
        rule.onNodeWithText("Text").performClick()
        rule.waitUntil("text mode", 10_000) { rule.onAllNodes(hasTestTag("text")).fetchSemanticsNodes().isNotEmpty() }
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        fun isMarked(): Boolean {
            var isIt = false
            scenario.withSession { session ->
                val piece = session.aloud.piece ?: return@withSession
                isIt = session.text.items.any { item -> item.rangeOf(piece)?.let { session.text.isOnScreen(item, it) } == true }
            }
            return isIt
        }
        rule.waitUntil("on the screen", 5000) { isMarked() }
        readUntil(65)
        rule.waitUntil("moved along", 5000) { isMarked() }
        rule.waitUntil("page 2", 5000) { scenario.session().viewer.currentPage == 1 }
        assertFalse(isThere("Back to the voice"))
        rule.onNodeWithTag("text").performTouchInput { repeat(4) { swipeUp(startY = height * 0.7f, endY = height * 0.1f, durationMillis = 100) } }
        rule.waitForText("Back to the voice")
        rule.onNodeWithText("Back to the voice").performClick()
        rule.waitUntil("back", 5000) { isMarked() && !isThere("Back to the voice") }
    }

    @Test fun fromHereOnThePage() = open { scenario ->
        rule.waitForIdle()
        var place = Offset.Zero
        scenario.withSession { place = it.viewer.toScreen(0, 300f, 80f + 9 * 18 - 4) }
        rule.pages().performTouchInput { longClick(place) }
        rule.waitUntil("the menu", 5000) { rule.onAllNodes(hasContentDescription("Read from here")).fetchSemanticsNodes().isNotEmpty() }
        val selected = scenario.session().selection.state.value!!
        button("Read from here").performClick()
        rule.waitUntil(10_000) { speaker.now != null }
        var lines = scenario.session().aloud.lines
        rule.waitUntil(5000) { scenario.session().aloud.lines.also { lines = it } != null }
        val x = (selected.quads[0] + selected.quads[6]) / 2
        val y = (selected.quads[1] + selected.quads[7]) / 2
        assertTrue("${speaker.now!!.text} doesn't have ${selected.text}", lines!!.all.any { (_, all) -> (all.indices step 8).any { x in all[it]..all[it + 6] && y in all[it + 1]..all[it + 7] } })
        assertTrue(speaker.now!!.text.contains(selected.text))
    }

    @Test fun fromHereInTextMode() = open { scenario ->
        rule.showBars()
        rule.onNodeWithText("Text").performClick()
        rule.waitUntil("text mode", 10_000) { rule.onAllNodes(hasTestTag("text")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        rule.onNode(hasText("Sentence 7 says", substring = true)).performTouchInput { longClick(Offset(width * 0.5f, height * 0.5f)) }
        rule.waitForIdle()
        val (key, at) = scenario.session().text.pressed!!
        val words = scenario.session().text.items.first { it.key == key }.words
        val wanted = sentencesIn(words).first { at in it }
        tapInMenu("Read from here")
        waitForVoice(words.substring(wanted).take(20))
    }

    @Test fun theMarkLeavesSelectedTextAlone() = open {
        rule.showBars()
        rule.onNodeWithText("Text").performClick()
        rule.waitUntil("text mode", 10_000) { rule.onAllNodes(hasTestTag("text")).fetchSemanticsNodes().isNotEmpty() }
        fun blue(): Int {
            val picture = rule.onNode(hasText("Sentence 7 says", substring = true)).captureToImage().toPixelMap()
            return (0 until picture.height step 3).sumOf { y -> (0 until picture.width step 3).count { x -> picture[x, y].let { it.blue - it.red in 0.1f..0.25f && it.red > 0.7f } } }
        }
        assertEquals("nothing is marked yet", 0, blue())
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        readUntil(7)
        rule.waitUntil("the mark", 5000) { blue() > 100 }
        rule.onNode(hasText("Sentence 7 says", substring = true)).performTouchInput { longClick(Offset(width * 0.5f, height * 0.5f)) }
        rule.waitUntil("the menu", 5000) { findInMenu("Copy") != null }
        readUntil(8)
        rule.waitForIdle()
        Thread.sleep(1000) // for the menu to go, if it does
        assertTrue(findInMenu("Copy") != null)
    }

    /** The menu over selected text belongs to Android, so Compose doesn't see it. */
    private fun findInMenu(name: String): AccessibilityNodeInfo? {
        val android = InstrumentationRegistry.getInstrumentation().uiAutomation
        android.serviceInfo = android.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        fun AccessibilityNodeInfo.all(): List<AccessibilityNodeInfo> = listOf(this) + (0 until childCount).mapNotNull { getChild(it) }.flatMap { it.all() }
        return android.windows.mapNotNull { it.root }.flatMap { it.all() }.find { it.text?.toString() == name || it.contentDescription?.toString() == name }
    }

    private fun tapInMenu(entry: String) {
        fun find(name: String) = findInMenu(name)
        fun tap(node: AccessibilityNodeInfo) = generateSequence(node) { it.parent }.first { it.isClickable }.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        rule.waitUntil("the menu", 5000) { find(entry) != null || find("More options") != null }
        if (find(entry) == null) tap(find("More options")!!)
        rule.waitUntil(entry, 5000) { find(entry) != null }
        tap(find(entry)!!)
    }

    @Test fun speedAndVoice() = open { scenario ->
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        assertEquals("en-US-a" to 1f, speaker.now!!.run { voice to speed })
        button("Speed and voice").performClick()
        rule.waitForText("Voice for English")
        rule.onNodeWithText("United Kingdom, voice 1").performClick()
        rule.waitUntil("the other voice", 5000) { speaker.now?.voice == "en-GB-a" }
        rule.onNode(hasContentDescription("Speed")).performSemanticsAction(SemanticsActions.SetProgress) { it(1.5f) }
        rule.waitUntil("faster", 5000) { speaker.now?.speed == 1.5f }
        rule.onNodeWithText("Another language").performScrollTo().performClick()
        rule.onNodeWithText("German").performClick()
        rule.waitUntil("another language", 5000) { speaker.now?.voice == "de-DE-a" }
        rule.waitForText("Voice for German")
        val data = app.library.data.value
        assertEquals("de", data.find(scenario.session().file.fingerprint)!!.language)
        assertEquals(1.5f, data.settings.voiceSpeed)
    }

    @Test fun chooseTheLanguageBeforeReading() = open {
        speaker.language = "nl"
        rule.openMore()
        rule.waitForText("Read aloud")
        button("Speed and voice").performClick()
        rule.waitForText("Voice for Dutch")
        rule.waitForText("No offline voice for Dutch")
        rule.onNodeWithText("Another language").performClick()
        rule.waitForText("More voices in Android's settings")
        rule.onNodeWithText("German").performClick()
        rule.waitForText("Voice for German")
        assertEquals("nothing is read yet", 0, speaker.said.size)
        shell("input keyevent 4")
        rule.waitUntil("the sheet is gone", 5000) { !isThere("Voice for German") }
        assertFalse(playerIsThere())
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        assertEquals("de-DE-a", speaker.now!!.voice)
    }

    @Test fun aVoiceThatCantReadTheLetters() = open("arabic.pdf", of = 1) {
        tapReadAloud()
        rule.waitForText("The English voice can't read this PDF")
        assertFalse(playerIsThere())
        rule.onNodeWithText("Use another language").performClick()
        rule.onNodeWithText("German").performClick()
        rule.waitForText("The German voice can't read this PDF")
        assertEquals(0, speaker.said.size)
        rule.onNodeWithText("Use another language").performClick()
        rule.onNodeWithText("Arabic").performClick()
        rule.waitUntil("reading", 5000) { speaker.now?.voice == "ar-EG-a" }
        button("Speed and voice").performClick()
        rule.waitForText("Voice for Arabic")
        assertFalse(isThere("The Arabic voice can't read this PDF"))
        rule.onNodeWithText("Another language").performClick()
        rule.onNodeWithText("English").performClick()
        rule.waitForText("The English voice can't read this PDF")
        rule.waitUntil("silence", 5000) { speaker.now == null }
    }

    @Test fun theVoiceSheetStaysWhenTheReadingEnds() = open {
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        button("Speed and voice").performClick()
        rule.waitForText("Voice for English")
        while (true) {
            val now = speaker.now ?: break
            now.end.complete(Unit)
            rule.waitUntil(5000) { speaker.now !== now && (speaker.now != null || !playerIsThere()) }
        }
        rule.waitUntil("the end", 5000) { !playerIsThere() }
        rule.onNodeWithText("Another language").performScrollTo().performClick()
        rule.onNodeWithText("German").performClick()
        rule.waitForText("Voice for German")
    }

    @Test fun noVoiceForTheLanguage() = open {
        speaker.language = "nl"
        tapReadAloud()
        rule.waitForText("No offline voice for Dutch")
        assertFalse(playerIsThere())
        rule.onNodeWithText("Use another language").performClick()
        rule.onNodeWithText("English").performClick()
        waitForVoice("Sentence 1 ")
    }

    @Test fun aScanHasNothingToRead() = open("smallscan.pdf", of = 5) {
        tapReadAloud()
        rule.waitForText("This PDF has no text to read aloud. It may be a scan.")
        assertFalse(playerIsThere())
    }

    @Test fun goingHomeStopsIt() {
        openAsOtherApp("aloud.pdf").use { scenario ->
            rule.waitForPage(1, of = 3)
            tapReadAloud()
            waitForVoice("Sentence 1 ")
            rule.waitUntil("the service", 10_000) { serviceRuns() }
            scenario.moveToState(Lifecycle.State.DESTROYED)
        }
        rule.waitUntil("silence", 5000) { speaker.now == null && speaker.closed }
        rule.waitUntil("no service left", 10_000) { !serviceRuns() }
    }

    private fun serviceRuns() = shell("dumpsys activity services com.personal.readpdf").let { it.contains("AloudService") && it.contains("isForeground=true") }

    /** Like leaving for another app or switching off the screen. */
    @Test fun goesOnInTheBackgroundWithMediaButtons() = open { scenario ->
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        rule.waitUntil("the service", 10_000) { serviceRuns() }
        scenario.moveToState(Lifecycle.State.CREATED)
        readUntil(60)
        val session = shell("dumpsys media_session")
        assertTrue(session, session.contains("aloud.pdf") && session.contains("Page 2 of 3"))
        shell("cmd media_session dispatch pause")
        rule.waitUntil("paused", 5000) { speaker.now == null }
        shell("cmd media_session dispatch play")
        waitForVoice("Sentence 60 ")
        shell("cmd media_session dispatch next")
        waitForVoice("Sentence 61 ")
        shell("cmd media_session dispatch previous")
        waitForVoice("Sentence 60 ")
        scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForPage(2, of = 3)
        rule.waitUntil("the page has moved along", 5000) { scenario.markIsOnScreen() }
    }

    

    @Test fun volumeKeysAreForTheVoice() = open { scenario ->
        fun canTurn(): Boolean {
            var can = false
            scenario.onActivity { can = androidx.lifecycle.ViewModelProvider(it)[com.personal.readpdf.reader.ReaderViewModel::class.java].turnPage != null }
            return can
        }
        rule.waitUntil("turning pages") { canTurn() }
        tapReadAloud()
        waitForVoice("Sentence 1 ")
        rule.waitForIdle()
        assertFalse(canTurn())
        button("Stop reading aloud").performClick()
        rule.waitUntil("again", 5000) { canTurn() }
    }

    @Test fun theLastSentenceIsntHidden() = open { scenario ->
        scenario.withSession { it.viewer.goTo(Position(2, 0.8f)) }
        tapReadAloud()
        rule.waitUntil(10_000) { speaker.now != null }
        readUntil(120)
        rule.waitUntil("above the player", 5000) { scenario.markIsOnScreen() }
        speaker.now!!.end.complete(Unit)
        rule.waitUntil("the end", 5000) { !playerIsThere() }
    }
}
