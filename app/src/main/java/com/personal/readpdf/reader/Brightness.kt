package com.personal.readpdf.reader

import android.content.Context
import android.provider.Settings
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The brightness of this app's window while reading; the phone's own setting isn't touched. */
class Brightness {
    /** From 0.01 to 1. Null leaves it to Android. */
    var value by mutableStateOf<Float?>(null)
        private set

    fun change(by: Float, context: Context) {
        value = ((value ?: phoneBrightness(context)) + by).coerceIn(0.01f, 1f)
    }

    /** Only a starting point, because every phone has its own scale. */
    private fun phoneBrightness(context: Context) =
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
}

@Composable
fun WindowBrightness(brightness: Brightness) {
    val window = LocalActivity.current?.window ?: return
    fun set(value: Float) { window.attributes = window.attributes.apply { screenBrightness = value } }
    val value = brightness.value
    LaunchedEffect(value) { if (value != null) set(value) }
    DisposableEffect(brightness) { onDispose { set(BRIGHTNESS_OVERRIDE_NONE) } }
}

/** Shows the percentage until a second after the last change. */
@Composable
fun BrightnessLabel(brightness: Brightness, modifier: Modifier) {
    val value = brightness.value ?: return
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(value) {
        visible = true
        delay(1000)
        visible = false
    }
    if (visible) Surface(modifier, MaterialTheme.shapes.large, MaterialTheme.colorScheme.inverseSurface) {
        Text(stringResource(R.string.brightness, (value * 100).roundToInt()), Modifier.padding(24.dp, 16.dp))
    }
}
