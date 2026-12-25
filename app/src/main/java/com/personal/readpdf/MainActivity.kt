package com.personal.readpdf

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import com.personal.readpdf.home.HomeScreen
import com.personal.readpdf.home.HomeViewModel
import com.personal.readpdf.reader.ReaderScreen
import com.personal.readpdf.reader.ReaderState
import com.personal.readpdf.reader.ReaderViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val reader: ReaderViewModel by viewModels()
    private val home: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openFrom(intent)
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    val state by reader.state.collectAsState()
                    if (state == ReaderState.Closed) HomeScreen(home, reader.tabs, reader::newPdf) { uri, known, page -> reader.open(uri, fromOtherApp = false, known, page) }
                    else ReaderScreen(reader, home.covers, onClose = ::closeReader)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val turnPage = reader.turnPage
        if (turnPage == null || !isVolumeKey(keyCode)) return super.onKeyDown(keyCode, event)
        turnPage(keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        reader.turnPage != null && isVolumeKey(keyCode) || super.onKeyUp(keyCode, event)

    private fun isVolumeKey(keyCode: Int) = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP

    override fun onStop() {
        super.onStop()
        reader.savePosition()
        reader.keepChanges()
        (application as App).run { scope.launch { library.flush() } }
    }

    private fun openFrom(intent: Intent) {
        val file = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (file != null) reader.open(file, fromOtherApp = true)
    }

    /** Goes back to where the PDF came from: the app that sent it, or Home. The PDF stays open. */
    private fun closeReader() {
        if (reader.tabs.isAsking) return reader.tabs.cancel() // it was only opened to ask about its changes
        val leave = reader.fromOtherApp
        reader.close()
        if (leave) finish()
    }
}
