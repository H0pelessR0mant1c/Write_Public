package app.write.android

import android.content.res.Configuration
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.write.ui.IconButton
import app.write.ui.Icons
import app.write.ui.LocalPalette
import app.write.ui.Pill
import app.write.ui.Quad
import app.write.ui.Type

/**
 * The document camera screen: the preview with the page outline drawn over it, a shutter, the torch and the
 * auto-capture switch. With auto-capture on, the photo is taken once a page has stayed in the same place for a second.
 */
@Composable
internal fun DocCameraScreen(allowed: Boolean?, autoCapture: Boolean, onAutoCapture: (Boolean) -> Unit, onPhoto: (ByteArray) -> Unit, onCancel: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.close, "Close the camera", tint = Color.White) { onCancel() }
            Text("Photograph a page", style = Type.label, color = Color.White, modifier = Modifier.weight(1f).padding(start = 4.dp))
            Pill(if (autoCapture) "Auto: on" else "Auto: off", on = autoCapture, icon = Icons.sparkle) { onAutoCapture(!autoCapture) }
        }
        when (allowed) {
            null -> Spacer(Modifier.weight(1f))
            false -> Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Write needs the camera to photograph pages. Photos stay inside Write: they're never saved to the gallery. " +
                    "You can allow it in the phone's settings, or choose a picture instead.", style = Type.body, color = Color.White)
            }
            true -> CameraBody(autoCapture, onPhoto, onCancel)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.CameraBody(autoCapture: Boolean, onPhoto: (ByteArray) -> Unit, onCancel: () -> Unit) {
    val p = LocalPalette.current
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    var aspect by remember { mutableFloatStateOf(if (portrait) 3f / 4f else 4f / 3f) }
    var cam by remember { mutableStateOf<DocCamera?>(null) }
    var page by remember { mutableStateOf<Quad?>(null) }
    var failed by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    var steadySince by remember { mutableLongStateOf(0L) }
    var last by remember { mutableStateOf<Quad?>(null) }

    fun take() { if (!taking) { taking = true; cam?.capture() } }

    // Auto-capture: the same outline (within 2% of the picture) for a second.
    LaunchedEffect(page, autoCapture) {
        val q = page
        val prev = last
        last = q
        if (q == null) { steadySince = 0L; return@LaunchedEffect }
        val now = SystemClock.uptimeMillis()
        if (prev == null || q.distance(prev) > 0.02f) steadySince = now
        if (autoCapture && !taking && steadySince > 0 && now - steadySince >= 1000) take()
    }

    if (failed) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("The camera couldn't start. Close it and try again, or choose a picture instead.", style = Type.body, color = Color.White)
        }
        return
    }
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspect, matchHeightConstraintsFirst = !portrait).clip(RoundedCornerShape(12.dp))) {
            AndroidView(factory = { ctx ->
                TextureView(ctx).also { tv ->
                    cam = DocCamera(ctx, tv,
                        onPage = { q -> page = q; cam?.let { aspect = it.uprightAspect } },
                        onPhoto = { bytes -> taking = false; onPhoto(bytes) },
                        onError = { failed = true }).also { it.start() }
                }
            }, modifier = Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                val q = page ?: return@Canvas
                val path = Path().apply {
                    moveTo(q.tlx * size.width, q.tly * size.height); lineTo(q.trx * size.width, q.try_ * size.height)
                    lineTo(q.brx * size.width, q.bry * size.height); lineTo(q.blx * size.width, q.bly * size.height); close()
                }
                drawPath(path, p.accent.copy(alpha = 0.18f))
                drawPath(path, p.accent, style = Stroke(width = 3.dp.toPx()))
                for (i in 0..3) drawCircle(p.accent, 6.dp.toPx(), Offset(q.xs[i] * size.width, q.ys[i] * size.height))
            }
            val hint = when {
                taking -> "Taking the photo…"
                page == null -> "Fit the whole page in view, on a darker surface if you can."
                autoCapture -> "Hold steady…"
                else -> "Page found. Tap the shutter."
            }
            Text(hint, style = Type.small, color = Color.White, modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp)
                .clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp))
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.torch, if (torch) "Turn the torch off" else "Turn the torch on", on = torch, tint = Color.White, size = 48.dp,
            enabled = cam?.flashAvailable != false) { torch = !torch; cam?.setTorch(torch) }
        Box(Modifier.size(76.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(7.dp).clip(CircleShape)
            .background(if (taking) Color.White.copy(alpha = 0.4f) else Color.White)
            .clickable(enabled = !taking, role = Role.Button) { take() }
            .semantics { contentDescription = "Take the photo" })
        Spacer(Modifier.width(48.dp))
    }
    DisposableEffect(Unit) { onDispose { cam?.stop() } }
}
