package app.write.ui

import androidx.compose.animation.core.animateFloat

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.write.core.TooManyAttemptsException
import app.write.core.keys.PassphrasePolicy
import app.write.core.keys.WrongPassphraseException
import app.write.core.store.StoreLockedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LockFrame(content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(p.bg), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).padding(horizontal = 24.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // The seal is pressed in as the screen appears.
            val press = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
            androidx.compose.runtime.LaunchedEffect(Unit) { press.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 260f)) }
            // OLED care: the seal drifts slowly instead of standing still.
            val drift = androidx.compose.animation.core.rememberInfiniteTransition(label = "seal")
            val dx by drift.animateFloat(-2f, 2f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(45_000), androidx.compose.animation.core.RepeatMode.Reverse), label = "dx")
            val dy by drift.animateFloat(-1.5f, 1.5f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(31_000), androidx.compose.animation.core.RepeatMode.Reverse), label = "dy")
            val moving = p.oled && !Motion.reduced
            WaxSeal(Modifier.size(84.dp).sealPress(press.value).graphicsLayer { if (moving) { translationX = dx.dp.toPx(); translationY = dy.dp.toPx() } })
            Wordmark(Type.wordmark.copy(fontSize = 44.sp()))
            Text("Private notes. On your devices only.", style = Type.small, color = p.muted)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/** The lock screen's seal: a red wax disc with a soft scalloped rim and the W pressed into it. */
@Composable
private fun WaxSeal(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val c = center; val r = size.minDimension / 2
            val path = androidx.compose.ui.graphics.Path()
            val n = 90
            for (i in 0..n) {
                val a = i * 2 * Math.PI / n
                val rr = r * (0.94f + 0.05f * kotlin.math.sin(a * 9).toFloat() + 0.015f * kotlin.math.sin(a * 23).toFloat())
                val x = c.x + (kotlin.math.cos(a) * rr).toFloat(); val y = c.y + (kotlin.math.sin(a) * rr).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0xFFC0392E), Color(0xFF8E1F18), Color(0xFF5E120E)), c.copy(x = c.x - r * 0.3f, y = c.y - r * 0.3f), r * 1.5f))
            drawCircle(Color.Black.copy(alpha = 0.22f), r * 0.66f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.05f))
            drawCircle(Color.White.copy(alpha = 0.10f), r * 0.60f, c.copy(x = c.x - r * 0.02f, y = c.y - r * 0.02f), style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.02f))
        }
        Text("W", style = Type.wordmark.copy(fontSize = 34.sp()), color = Color(0xFF4A0E0A).copy(alpha = 0.85f))
    }
}

private fun Int.sp() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)

@Composable
fun CheckBox(checked: Boolean, size: Int = 16, border: Color? = null) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier.size(size.dp).then(if (checked) Modifier.background(p.accent, shape) else Modifier.border(1.5.dp, border ?: p.muted, shape)),
        contentAlignment = Alignment.Center,
    ) { if (checked) Icon(Icons.check, p.onAccent, (size * 0.8f).dp) }
}

private fun Modifier.sealPress(t: Float) = this.graphicsLayer {
    val sc = 1.35f - 0.35f * t
    scaleX = sc; scaleY = sc
    alpha = t.coerceIn(0f, 1f)
    rotationZ = (1f - t) * -12f
}
