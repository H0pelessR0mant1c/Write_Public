package app.write.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * OLED care for the parts of the screen that never move (sidebar, bottom bar, wordmark, toolbars): they drift by a
 * pixel or two in a slow loop every few minutes, too little to notice, and dim after a minute without input, coming
 * back on the next touch or key. Off on the light theme and when the person turns it off.
 */
class OledCare {
    var dx by mutableFloatStateOf(0f); private set
    var dy by mutableFloatStateOf(0f); private set
    var dim by mutableStateOf(false); private set
    private var lastInput by mutableLongStateOf(System.currentTimeMillis())

    fun touched() { lastInput = System.currentTimeMillis(); if (dim) dim = false }

    /** The drift loop: nine positions within ±1.5 dp, one step every three minutes. */
    private val path = listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f, -1f to 1f, -1f to 0f, -1f to -1f, 0f to -1f, 1f to -1f)

    suspend fun run() {
        var step = 0
        var lastStep = System.currentTimeMillis()
        while (true) {
            val now = System.currentTimeMillis()
            if (now - lastStep >= STEP_MS) { step = (step + 1) % path.size; dx = path[step].first * 1.5f; dy = path[step].second * 1.5f; lastStep = now }
            if (!dim && now - lastInput >= IDLE_MS) dim = true
            delay(1_000)
        }
    }

    companion object {
        const val STEP_MS = 180_000L
        const val IDLE_MS = 60_000L
    }
}

val LocalOled = staticCompositionLocalOf<OledCare?> { null }

/** Applies the drift and idle dimming to fixed chrome, when OLED care is on. */
@Composable
fun Modifier.oledChrome(): Modifier {
    val care = LocalOled.current ?: return this
    if (!LocalPalette.current.oled) return this
    return graphicsLayer {
        translationX = care.dx.dp.toPx(); translationY = care.dy.dp.toPx()
        alpha = if (care.dim) 0.55f else 1f
    }
}

/** Remembers the care loop and notices every touch, click and key (without taking them). */
@Composable
fun rememberOledCare(on: Boolean): OledCare? {
    if (!on) return null
    val care = remember { OledCare() }
    LaunchedEffect(care) { care.run() }
    return care
}

fun Modifier.noticeInput(care: OledCare?): Modifier = if (care == null) this else pointerInput(care) {
    awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); care.touched() } }
}
