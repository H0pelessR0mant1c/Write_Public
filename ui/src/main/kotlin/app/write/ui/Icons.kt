package app.write.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Line icons drawn on a 24-unit grid with a 1.8 stroke, the same set the concept page uses. Generated from the
 * concept's SVG symbols (docs/index.html) so app and page match; no icon library is pulled in.
 */
object Icons {
    private val cache = HashMap<String, ImageVector>()
    private fun icon(name: String, d: String): ImageVector = cache.getOrPut(name) {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(d), fill = null, stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
    }

    /**
     * The planner: Material Symbols "calendar_month" (outlined, weight 400; Google, Apache-2.0), a filled shape on
     * Material's 960-unit grid, bundled here so nothing is fetched.
     */
    val planner: ImageVector get() = cache.getOrPut("planner") {
        ImageVector.Builder("planner", 24.dp, 24.dp, 960f, 960f)
            .addGroup(translationY = 960f)
            .addPath(addPathNodes("M180-80q-24 0-42-18t-18-42v-620q0-24 18-42t42-18h65v-60h65v60h340v-60h65v60h65q24 0 42 18t18 42v620q0 24-18 42t-42 18H180Zm0-60h600v-430H180v430Zm0-490h600v-130H180v130Zm0 0v-130 130Zm300 230q-17 0-28.5-11.5T440-440q0-17 11.5-28.5T480-480q17 0 28.5 11.5T520-440q0 17-11.5 28.5T480-400Zm-188.5-11.5Q280-423 280-440t11.5-28.5Q303-480 320-480t28.5 11.5Q360-457 360-440t-11.5 28.5Q337-400 320-400t-28.5-11.5ZM640-400q-17 0-28.5-11.5T600-440q0-17 11.5-28.5T640-480q17 0 28.5 11.5T680-440q0 17-11.5 28.5T640-400ZM480-240q-17 0-28.5-11.5T440-280q0-17 11.5-28.5T480-320q17 0 28.5 11.5T520-280q0 17-11.5 28.5T480-240Zm-188.5-11.5Q280-263 280-280t11.5-28.5Q303-320 320-320t28.5 11.5Q360-297 360-280t-11.5 28.5Q337-240 320-240t-28.5-11.5ZM640-240q-17 0-28.5-11.5T600-280q0-17 11.5-28.5T640-320q17 0 28.5 11.5T680-280q0 17-11.5 28.5T640-240Z"), fill = SolidColor(Color.Black))
            .clearGroup().build()
    }

    val search get() = icon("search", "M4.0 11.0a7.0 7.0 0 1 0 14.0 0a7.0 7.0 0 1 0 -14.0 0z M20 20l-3.5-3.5")
    val gear get() = icon("gear", "M9.0 12.0a3.0 3.0 0 1 0 6.0 0a3.0 3.0 0 1 0 -6.0 0z M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z")
    val back get() = icon("back", "M15 18l-6-6 6-6")
    val more get() = icon("more", "M11.0 5.0a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z M11.0 12.0a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z M11.0 19.0a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z")
    val undo get() = icon("undo", "M9 14 4 9l5-5 M4 9h10a6 6 0 0 1 0 12h-3")
    val share get() = icon("share", "M15.0 5.0a3.0 3.0 0 1 0 6.0 0a3.0 3.0 0 1 0 -6.0 0z M3.0 12.0a3.0 3.0 0 1 0 6.0 0a3.0 3.0 0 1 0 -6.0 0z M15.0 19.0a3.0 3.0 0 1 0 6.0 0a3.0 3.0 0 1 0 -6.0 0z M8.6 13.5l6.8 4M15.4 6.5l-6.8 4")
    val plus get() = icon("plus", "M12 5v14M5 12h14")
    val scan get() = icon("scan", "M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2M7 9h10M7 12h10M7 15h6")
    val lock get() = icon("lock", "M6.0 11.0h12.0a2.0 2.0 0 0 1 2.0 2.0v6.0a2.0 2.0 0 0 1 -2.0 2.0h-12.0a2.0 2.0 0 0 1 -2.0 -2.0v-6.0a2.0 2.0 0 0 1 2.0 -2.0z M8 11V7a4 4 0 0 1 8 0v4")
    val finger get() = icon("finger", "M12 11v4M8 8.5A5 5 0 0 1 17 11v2M7 13v-2a5 5 0 0 1 .5-2.2M17 16.5c-.3 1.6-1 3-2 4.2M9 21c-1-1.3-1.7-3-2-4.7M12 19.5c.3-.9.5-1.9.5-3M4.5 8A9 9 0 0 1 19.6 6.8M3 12.5V11a9 9 0 0 1 .4-2.6M21 11v2.5")
    val check get() = icon("check", "M20 6 9 17l-5-5")
    val bell get() = icon("bell", "M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9M10.3 21a1.9 1.9 0 0 0 3.4 0")
    val image get() = icon("image", "M5.0 3.0h14.0a2.0 2.0 0 0 1 2.0 2.0v14.0a2.0 2.0 0 0 1 -2.0 2.0h-14.0a2.0 2.0 0 0 1 -2.0 -2.0v-14.0a2.0 2.0 0 0 1 2.0 -2.0z M7.0 9.0a2.0 2.0 0 1 0 4.0 0a2.0 2.0 0 1 0 -4.0 0z M21 15l-3.1-3.1a2 2 0 0 0-2.8 0L6 21")
    val table get() = icon("table", "M5.0 3.0h14.0a2.0 2.0 0 0 1 2.0 2.0v14.0a2.0 2.0 0 0 1 -2.0 2.0h-14.0a2.0 2.0 0 0 1 -2.0 -2.0v-14.0a2.0 2.0 0 0 1 2.0 -2.0z M3 9h18M3 15h18M9 3v18")
    val pen get() = icon("pen", "M12 19l7-7 3 3-7 7-3-3z M18 13l-1.5-7.5L2 2l3.5 14.5L13 18l5-5z M2 2l7.6 7.6 M9.0 11.0a2.0 2.0 0 1 0 4.0 0a2.0 2.0 0 1 0 -4.0 0z")
    val checklist get() = icon("checklist", "m3 7 2 2 4-4M3 17l2 2 4-4M13 6h8M13 12h8M13 18h8")
    val bold get() = icon("bold", "M6 12h9a4 4 0 0 1 0 8H6V4h8a4 4 0 0 1 0 8")
    val marker get() = icon("marker", "m9 11-6 6v3h9l3-3M22 12l-4.6 4.6a2 2 0 0 1-2.8 0l-5.2-5.2a2 2 0 0 1 0-2.8L14 4")
    val wifi get() = icon("wifi", "M5 12.6a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0M2 9a15 15 0 0 1 20 0 M11.4 19.5a0.6 0.6 0 1 0 1.2 0a0.6 0.6 0 1 0 -1.2 0z")
    val bt get() = icon("bt", "m7 7 10 10-5 5V2l5 5L7 17")
    val laptop get() = icon("laptop", "M5.5 4.0h13.0a1.5 1.5 0 0 1 1.5 1.5v8.0a1.5 1.5 0 0 1 -1.5 1.5h-13.0a1.5 1.5 0 0 1 -1.5 -1.5v-8.0a1.5 1.5 0 0 1 1.5 -1.5z M2 19h20")
    val tablet get() = icon("tablet", "M6.0 2.0h12.0a2.0 2.0 0 0 1 2.0 2.0v16.0a2.0 2.0 0 0 1 -2.0 2.0h-12.0a2.0 2.0 0 0 1 -2.0 -2.0v-16.0a2.0 2.0 0 0 1 2.0 -2.0z M12 18h.01")
    val phone get() = icon("phone", "M8.0 2.0h8.0a2.0 2.0 0 0 1 2.0 2.0v16.0a2.0 2.0 0 0 1 -2.0 2.0h-8.0a2.0 2.0 0 0 1 -2.0 -2.0v-16.0a2.0 2.0 0 0 1 2.0 -2.0z M12 18h.01")
    val server get() = icon("server", "M4.5 3.0h15.0a1.5 1.5 0 0 1 1.5 1.5v4.0a1.5 1.5 0 0 1 -1.5 1.5h-15.0a1.5 1.5 0 0 1 -1.5 -1.5v-4.0a1.5 1.5 0 0 1 1.5 -1.5z M4.5 14.0h15.0a1.5 1.5 0 0 1 1.5 1.5v4.0a1.5 1.5 0 0 1 -1.5 1.5h-15.0a1.5 1.5 0 0 1 -1.5 -1.5v-4.0a1.5 1.5 0 0 1 1.5 -1.5z M7 6.5h.01M7 17.5h.01")
    val qr get() = icon("qr", "M3.0 3.0h7.0v7.0h-7.0z M14.0 3.0h7.0v7.0h-7.0z M3.0 14.0h7.0v7.0h-7.0z M14 14h3v3h-3zM20 14v.01M14 20h.01M17 20h4v-3")
    val key get() = icon("key", "M3.0 15.5a4.5 4.5 0 1 0 9.0 0a4.5 4.5 0 1 0 -9.0 0z M10.7 12.3l9.8-9.8M17 6l3 3M14 9l2 2")
    val shield get() = icon("shield", "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z M9 12l2 2 4-4")
    val eye get() = icon("eye", "M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z M9.0 12.0a3.0 3.0 0 1 0 6.0 0a3.0 3.0 0 1 0 -6.0 0z")
    val copy get() = icon("copy", "M11.0 9.0h8.0a2.0 2.0 0 0 1 2.0 2.0v8.0a2.0 2.0 0 0 1 -2.0 2.0h-8.0a2.0 2.0 0 0 1 -2.0 -2.0v-8.0a2.0 2.0 0 0 1 2.0 -2.0z M5 15H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v1")
    val sync get() = icon("sync", "M21 12a9 9 0 0 1-15.5 6.3L3 16M3 12a9 9 0 0 1 15.5-6.3L21 8 M21 3v5h-5M3 21v-5h5")
    val folder get() = icon("folder", "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
    val watch get() = icon("watch", "M6.0 12.0a6.0 6.0 0 1 0 12.0 0a6.0 6.0 0 1 0 -12.0 0z M12 10v2l1 1M9 2h6l1 4M9 22h6l1-4M8 6l1-4M8 18l1 4")
    val download get() = icon("download", "M12 3v12M7 10l5 5 5-5M5 21h14")
    val text get() = icon("text", "M4 7V5h16v2M9 19h6M12 5v14")
    val eraser get() = icon("eraser", "m7 21-4.3-4.3a1 1 0 0 1 0-1.4l10-10a1 1 0 0 1 1.4 0l5.6 5.6a1 1 0 0 1 0 1.4L11 21z M22 21H7M5 11l9 9")
    val lasso get() = icon("lasso", "M7 22a5 5 0 0 1-2-4 M3.3 14A6.8 6.8 0 0 1 2 10c0-4.4 4.5-8 10-8s10 3.6 10 8-4.5 8-10 8a12 12 0 0 1-5-1 M3.0 16.0a2.0 2.0 0 1 0 4.0 0a2.0 2.0 0 1 0 -4.0 0z")
    val ruler get() = icon("ruler", "M21.3 15.3a2.4 2.4 0 0 1 0 3.4l-2.6 2.6a2.4 2.4 0 0 1-3.4 0L2.7 8.7a2.4 2.4 0 0 1 0-3.4l2.6-2.6a2.4 2.4 0 0 1 3.4 0z M14.5 12.5l2-2M11.5 9.5l2-2M8.5 6.5l2-2M17.5 15.5l2-2")
    val shapes get() = icon("shapes", "M3.0 7.0a4.0 4.0 0 1 0 8.0 0a4.0 4.0 0 1 0 -8.0 0z M14.0 13.0h6.0a1.0 1.0 0 0 1 1.0 1.0v6.0a1.0 1.0 0 0 1 -1.0 1.0h-6.0a1.0 1.0 0 0 1 -1.0 -1.0v-6.0a1.0 1.0 0 0 1 1.0 -1.0z M17 3l4 7h-8z")
    val sparkle get() = icon("sparkle", "M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z")
    val torch get() = icon("torch", "M13 2L4 14h7l-1 8 9-12h-7z")
    val crop get() = icon("crop", "M6 2v14a2 2 0 0 0 2 2h14M2 6h14a2 2 0 0 1 2 2v14")
    val winMax get() = icon("winmax", "M5 5h14v14H5z")
    val winRestore get() = icon("winrestore", "M8 8h11v11H8zM5 16V5h11")
    val focus get() = icon("focus", "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5")
    val window get() = icon("window", "M3 5h18v14H3zM3 9h18")
    val file get() = icon("file", "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z M14 2v6h6")
    val palette get() = icon("palette", "M12 22a10 10 0 1 1 10-10c0 2.8-2.2 4-4 4h-2a2 2 0 0 0-1.4 3.4A1.7 1.7 0 0 1 12 22z M6.5 10.5a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z M10.5 6.5a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z M15.5 9.5a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z")
    val trash get() = icon("trash", "M3 6h18M8 6V4h8v2M6 6l1 15h10l1-15")
    val close get() = icon("close", "M18 6 6 18M6 6l12 12")
    val chevronRight get() = icon("chevronRight", "m9 18 6-6-6-6")
    val chevronDown get() = icon("chevronDown", "m6 9 6 6 6-6")
    val chevronUp get() = icon("chevronUp", "m6 15 6-6 6 6")
    val chevronLeft get() = icon("chevronLeft", "M15 18l-6-6 6-6")
    val book get() = icon("book", "M4 19.5A2.5 2.5 0 0 1 6.5 17H20V3H6.5A2.5 2.5 0 0 0 4 5.5zM4 19.5A2.5 2.5 0 0 0 6.5 22H20v-5")
    val bookOpen get() = icon("bookOpen", "M2 4h6a4 4 0 0 1 4 4v13a3 3 0 0 0-3-3H2zM22 4h-6a4 4 0 0 0-4 4v13a3 3 0 0 1 3-3h7z")
    val pin get() = icon("pin", "M12 17v5M9 10.8V4h6v6.8l3 3.2H6z")
    val clock get() = icon("clock", "M3.0 12.0a9.0 9.0 0 1 0 18.0 0a9.0 9.0 0 1 0 -18.0 0z M12 7v5l3 2")
    val calendar get() = icon("calendar", "M5.0 4.0h14.0a2.0 2.0 0 0 1 2.0 2.0v14.0a2.0 2.0 0 0 1 -2.0 2.0h-14.0a2.0 2.0 0 0 1 -2.0 -2.0v-14.0a2.0 2.0 0 0 1 2.0 -2.0z M16 2v4M8 2v4M3 10h18")
    val attach get() = icon("attach", "m21.4 11.1-9.2 9.2a6 6 0 0 1-8.5-8.5l9.2-9.2a4 4 0 0 1 5.7 5.7l-9.2 9.2a2 2 0 0 1-2.8-2.8l8.5-8.5")
    val redo get() = icon("redo", "M15 14l5-5-5-5M20 9H10a6 6 0 0 0 0 12h3")
    // Reminder icons.
    val pill get() = icon("pill", "M10.5 3.5a5 5 0 0 1 7 7l-7 7a5 5 0 0 1-7-7z M7 7l7 7")
    val glass get() = icon("glass", "M6 3h12l-1.5 17a1 1 0 0 1-1 1h-7a1 1 0 0 1-1-1z M6.6 9h10.8")
    val call get() = icon("call", "M22 16.9v3a2 2 0 0 1-2.2 2 19.8 19.8 0 0 1-8.6-3.1 19.5 19.5 0 0 1-6-6A19.8 19.8 0 0 1 2.1 4.2 2 2 0 0 1 4.1 2h3a2 2 0 0 1 2 1.7c.1.9.4 1.8.7 2.7a2 2 0 0 1-.5 2.1L8 9.8a16 16 0 0 0 6 6l1.3-1.3a2 2 0 0 1 2.1-.4c.9.3 1.8.6 2.7.7a2 2 0 0 1 1.7 2z")
    val cart get() = icon("cart", "M3 3h2l2.4 12.4a1 1 0 0 0 1 .8h9.7a1 1 0 0 0 1-.8L21 7H6 M9.0 20.5a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z M17.0 20.5a1.0 1.0 0 1 0 2.0 0a1.0 1.0 0 1 0 -2.0 0z")
    val cake get() = icon("cake", "M4 21v-8a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v8 M4 16c1.3 1 2.7 1 4 0s2.7-1 4 0 2.7 1 4 0 2.7-1 4 0 M2 21h20 M12 11V7 M12 2.5c-.8 1-1.2 1.8-1.2 2.4a1.2 1.2 0 0 0 2.4 0c0-.6-.4-1.4-1.2-2.4z")
    val briefcase get() = icon("briefcase", "M4.0 7.0h16.0a2.0 2.0 0 0 1 2.0 2.0v10.0a2.0 2.0 0 0 1 -2.0 2.0h-16.0a2.0 2.0 0 0 1 -2.0 -2.0v-10.0a2.0 2.0 0 0 1 2.0 -2.0z M16 7V5a2 2 0 0 0-2-2h-4a2 2 0 0 0-2 2v2 M2 13h20")
    val dumbbell get() = icon("dumbbell", "M6.5 6.5v11 M17.5 6.5v11 M3 9.5v5 M21 9.5v5 M6.5 12h11")
    val receipt get() = icon("receipt", "M5 2v20l2-1.5L9 22l2-1.5L13 22l2-1.5L17 22l2-1.5V2l-2 1.5L15 2l-2 1.5L11 2 9 3.5 7 2z M8 8h8M8 12h8M8 16h5")
    val paw get() = icon("paw", "M8.0 6.5a1.5 2.0 0 1 0 3.0 0a1.5 2.0 0 1 0 -3.0 0z M13.0 6.5a1.5 2.0 0 1 0 3.0 0a1.5 2.0 0 1 0 -3.0 0z M4.5 10.5a1.5 2.0 0 1 0 3.0 0a1.5 2.0 0 1 0 -3.0 0z M16.5 10.5a1.5 2.0 0 1 0 3.0 0a1.5 2.0 0 1 0 -3.0 0z M12 13c-3 0-5 3-5 5a2 2 0 0 0 2 2c1 0 2-.5 3-.5s2 .5 3 .5a2 2 0 0 0 2-2c0-2-2-5-5-5z")
    val leaf get() = icon("leaf", "M11 20A7 7 0 0 1 9.8 6.1C15.5 5 17 4.5 19 2c1 2 2 4.2 2 8 0 5.5-4.8 10-10 10z M2 21c0-3 1.9-5.4 5.1-6")
    val car get() = icon("car", "M3 13l2-6h14l2 6v5H3z M3 13h18 M6.5 15.5h.01 M17.5 15.5h.01")
    val heading get() = icon("heading", "M6 4v16M18 4v16M6 12h12")
    val quote get() = icon("quote", "M3 21c3 0 7-1 7-8V5H3v7h4M14 21c3 0 7-1 7-8V5h-7v7h4")
    val circle get() = icon("circle", "M3.0 12.0a9.0 9.0 0 1 0 18.0 0a9.0 9.0 0 1 0 -18.0 0z")
    val checkCircle get() = icon("checkCircle", "M3.0 12.0a9.0 9.0 0 1 0 18.0 0a9.0 9.0 0 1 0 -18.0 0z M8 12l3 3 5-6")
    val star get() = icon("star", "M12 2l3.1 6.3 6.9 1-5 4.9 1.2 6.8L12 17.8 5.8 21l1.2-6.8-5-4.9 6.9-1z")
    val brush get() = icon("brush", "M9.06 11.9 17.15 3.8a2.12 2.12 0 0 1 3 3l-8.1 8.1M7.07 14.94c-1.66 0-3 1.35-3 3.02 0 1.33-2.5 1.52-2 2.02 1.08 1.1 2.49 2.02 4 2.02 2.2 0 4-1.8 4-4.04a3.01 3.01 0 0 0-3-3.02z")
    val layout get() = icon("layout", "M5.0 3.0h14.0a2.0 2.0 0 0 1 2.0 2.0v14.0a2.0 2.0 0 0 1 -2.0 2.0h-14.0a2.0 2.0 0 0 1 -2.0 -2.0v-14.0a2.0 2.0 0 0 1 2.0 -2.0z M9 3v18")
    val columns get() = icon("columns", "M5.0 3.0h14.0a2.0 2.0 0 0 1 2.0 2.0v14.0a2.0 2.0 0 0 1 -2.0 2.0h-14.0a2.0 2.0 0 0 1 -2.0 -2.0v-14.0a2.0 2.0 0 0 1 2.0 -2.0z M12 3v18")
    val move get() = icon("move", "M5 9l-3 3 3 3M9 5l3-3 3 3M15 19l-3 3-3-3M19 9l3 3-3 3M2 12h20M12 2v20")
    val type get() = icon("type", "M4 7V4h16v3M9 20h6M12 4v16")
    val list get() = icon("list", "M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01")
    val send get() = icon("send", "M22 2 11 13M22 2l-7 20-4-9-9-4z")
    val grid get() = icon("grid", "M4.0 3.0h5.0a1.0 1.0 0 0 1 1.0 1.0v5.0a1.0 1.0 0 0 1 -1.0 1.0h-5.0a1.0 1.0 0 0 1 -1.0 -1.0v-5.0a1.0 1.0 0 0 1 1.0 -1.0z M15.0 3.0h5.0a1.0 1.0 0 0 1 1.0 1.0v5.0a1.0 1.0 0 0 1 -1.0 1.0h-5.0a1.0 1.0 0 0 1 -1.0 -1.0v-5.0a1.0 1.0 0 0 1 1.0 -1.0z M4.0 14.0h5.0a1.0 1.0 0 0 1 1.0 1.0v5.0a1.0 1.0 0 0 1 -1.0 1.0h-5.0a1.0 1.0 0 0 1 -1.0 -1.0v-5.0a1.0 1.0 0 0 1 1.0 -1.0z M15.0 14.0h5.0a1.0 1.0 0 0 1 1.0 1.0v5.0a1.0 1.0 0 0 1 -1.0 1.0h-5.0a1.0 1.0 0 0 1 -1.0 -1.0v-5.0a1.0 1.0 0 0 1 1.0 -1.0z")
    val user get() = icon("user", "M8.0 8.0a4.0 4.0 0 1 0 8.0 0a4.0 4.0 0 1 0 -8.0 0z M4 21a8 8 0 0 1 16 0")
    val archive get() = icon("archive", "M3.0 3.0h18.0a1.0 1.0 0 0 1 1.0 1.0v3.0a1.0 1.0 0 0 1 -1.0 1.0h-18.0a1.0 1.0 0 0 1 -1.0 -1.0v-3.0a1.0 1.0 0 0 1 1.0 -1.0z M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8M10 12h4")
    val camera get() = icon("camera", "M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3z M9.0 13.0a3.0 3.0 0 1 0 6.0 0a3.0 3.0 0 1 0 -6.0 0z")
    val pdf get() = icon("pdf", "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M9 15h6M9 18h4")
    val filter get() = icon("filter", "M22 3H2l8 9.5V19l4 2v-8.5z")
    val dot get() = icon("dot", "M10.0 12.0a2.0 2.0 0 1 0 4.0 0a2.0 2.0 0 1 0 -4.0 0z")
    val minus get() = icon("minus", "M5 12h14")
    val highlighter get() = icon("highlighter", "m9 11-6 6v3h9l3-3M22 12l-4.6 4.6a2 2 0 0 1-2.8 0l-5.2-5.2a2 2 0 0 1 0-2.8L14 4")
}

@Composable
fun Icon(v: ImageVector, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier, description: String? = null) {
    Image(rememberVectorPainter(v), description, modifier.size(size), colorFilter = ColorFilter.tint(tint))
}
