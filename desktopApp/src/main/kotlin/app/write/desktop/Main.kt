package app.write.desktop

import androidx.compose.foundation.layout.fillMaxSize

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.write.ui.App
import app.write.ui.AppState
import app.write.ui.NoteWindow
import app.write.ui.WindowPlace
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** The window and taskbar icon for this run. */
private var windowIcon = "icon.png"

fun main(args: Array<String>) {
    // A write: link from a reminder (Windows), e.g. write:open?note=…; and only one Write at a time: a second launch
    // hands its request to the one already running and quits.
    val action = WindowsToasts.action(args.firstOrNull())
    val dataDir = DesktopPlatform.dataDir()
    if (!WindowsToasts.claim(dataDir, action)) return
    WindowsToasts.setProcessAppId()
    // Bundled typefaces (SIL OFL), loaded from the app itself: no font is ever fetched from the network.
    app.write.ui.Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) }
    val platform = DesktopPlatform()
    // Reminders: Write shows them itself while open; Windows holds them only while Write is closed.
    platform.takeBackReminders()
    Runtime.getRuntime().addShutdownHook(Thread({ platform.handOverReminders() }, "write-reminders-handover"))
    val state = AppState(dataDir, platformName = platform.name)
    state.pendingAction = action
    // The app icon chosen in Settings applies from the next start (as on Android).
    windowIcon = state.uiPrefs.appIcon.takeIf { it != "parchment" && object {}.javaClass.getResource("/icon-$it.png") != null }?.let { "icon-$it.png" } ?: "icon.png"

    application {
        MainWindow(state, platform)
        for (id in state.noteWindows.toList()) key(id) { NoteWindowFor(state, platform, id, jot = false) }
        state.jotWindow?.let { id -> key("jot-$id") { NoteWindowFor(state, platform, id, jot = true) } }
    }
}

/** Shortcuts every Write window shares: Ctrl+L locks, Ctrl +/-/0 zoom. */
private fun shared(state: AppState, e: KeyEvent): Boolean {
    state.touch()
    if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return false
    fun zoom(z: Float) { state.setUi { it.copy(zoom = (Math.round(z * 10) / 10f).coerceIn(0.6f, 2f)) } }
    return when (e.key) {
        Key.L -> { state.lock(); true }
        Key.Equals, Key.Plus, Key.NumPadAdd -> { zoom(state.uiPrefs.zoom + 0.1f); true }
        Key.Minus, Key.NumPadSubtract -> { zoom(state.uiPrefs.zoom - 0.1f); true }
        Key.Zero, Key.NumPad0 -> { zoom(1f); true }
        else -> false
    }
}

@Composable
private fun ApplicationScope.MainWindow(state: AppState, platform: DesktopPlatform) {
    // Opens where it was last time, if that's still on a screen.
    val place = remember { state.uiPrefs.window?.takeIf { WindowPlaces.visible(it, WindowPlaces.screens()) } }
    val ws = rememberWindowState(
        placement = if (place?.maximized == true) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = place?.let { WindowPosition(it.x.dp, it.y.dp) } ?: WindowPosition(Alignment.Center),
        size = place?.let { DpSize(it.width.dp, it.height.dp) } ?: DpSize(1180.dp, 760.dp),
    )
    fun close() { state.lock(); exitApplication() }
    Window(
        onCloseRequest = ::close,
        title = "Write",
        icon = androidx.compose.ui.res.painterResource(windowIcon),
        state = ws,
        onPreviewKeyEvent = { e ->
            when {
                shared(state, e) -> true
                e.type == KeyEventType.KeyDown && e.key == Key.F11 -> { platform.toggleFullScreen(); true }
                e.type == KeyEventType.KeyDown && e.key == Key.Escape && platform.isFullScreen -> { platform.toggleFullScreen(); true }
                else -> false
            }
        },
    ) {
        window.minimumSize = java.awt.Dimension(420, 560)
        LaunchedEffect(window) { platform.window = window; platform.windowState = ws; platform.register(window); state.applyCaptureProtection() }
        // Remember where the window is (its size and position while not maximised or full screen).
        LaunchedEffect(ws) {
            snapshotFlow { Triple(ws.placement, ws.position, ws.size) }.collectLatest { (placement, pos, size) ->
                delay(500)
                if (placement == WindowPlacement.Fullscreen) return@collectLatest
                val last = state.uiPrefs.window
                val next = if (placement == WindowPlacement.Floating && pos is WindowPosition.Absolute)
                    WindowPlace(pos.x.value.toInt(), pos.y.value.toInt(), size.width.value.toInt(), size.height.value.toInt(), false)
                else last?.copy(maximized = placement == WindowPlacement.Maximized)
                if (next != null && next != last) state.setUi { it.copy(window = next) }
            }
        }
        // A second launch (a reminder clicked, the Start menu again) brings this window forward and passes its request.
        LaunchedEffect(window) {
            while (true) {
                WindowsToasts.takeRequest(DesktopPlatform.dataDir())?.let { r ->
                    if (ws.isMinimized) ws.isMinimized = false
                    window.toFront(); window.requestFocus()
                    if (r != "front") state.pendingAction = r
                }
                delay(800)
            }
        }
        // Write's own title bar, when chosen (Windows); the standard frame otherwise or if it can't be set up.
        var frame by remember { mutableStateOf<Borderless?>(null) }
        val wantBorderless = state.uiPrefs.borderless && platform.supportsBorderless
        LaunchedEffect(window, wantBorderless) {
            if (wantBorderless && frame == null) frame = Borderless.install(window)
            if (!wantBorderless && frame != null) { frame?.remove(); frame = null }
        }
        val f = frame
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            App(state, platform, titleBar = if (f != null && ws.placement != WindowPlacement.Fullscreen) ({
                TitleBar(ws, f, onMinimise = { ws.isMinimized = true }, onClose = ::close)
            }) else null)
            // Resizing from every edge and corner of Write's own frame.
            if (f != null && ws.placement == WindowPlacement.Floating) ResizeEdges(window)
        }
    }
}

/** A note in a window of its own, or the always-on-top Quick jot window. */
@Composable
private fun NoteWindowFor(state: AppState, platform: DesktopPlatform, id: String, jot: Boolean) {
    fun close() { if (jot) state.jotWindow = null else state.noteWindows.remove(id) }
    val title = state.session?.notes?.notes?.collectAsState()?.value?.get(id)?.title?.takeIf { it.isNotBlank() }
    val ws = rememberWindowState(size = if (jot) DpSize(380.dp, 480.dp) else DpSize(760.dp, 880.dp),
        position = WindowPosition(Alignment.Center))
    Window(
        onCloseRequest = ::close,
        title = if (jot) "Quick jot · Write" else "${title ?: "Note"} · Write",
        icon = androidx.compose.ui.res.painterResource(windowIcon),
        state = ws,
        alwaysOnTop = jot,
        onPreviewKeyEvent = { e -> shared(state, e) },
    ) {
        window.minimumSize = java.awt.Dimension(320, 360)
        LaunchedEffect(window) { platform.register(window) }
        DisposableEffect(window) { onDispose { platform.unregister(window) } }
        LaunchedEffect(state.windowToFront) { if (state.windowToFront == id) { window.toFront(); window.requestFocus(); state.windowToFront = null } }
        NoteWindow(state, platform, id, jot, onClose = ::close)
    }
}
