package app.write.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The look from the concept: pure black, dim or warm paper; hairlines instead of boxes ("Flat", the default) or
 * tinted rounded cards ("Material You"). One accent colour, chosen by the user.
 */
@Immutable
data class Palette(
    val bg: Color, val s1: Color, val s2: Color, val fg: Color, val muted: Color, val line: Color,
    val pill: Color, val onPill: Color, val accent: Color, val onAccent: Color,
    val warn: Color, val ok: Color, val danger: Color,
    /** The note page and its ruling (the editor sits on paper, even in the dark themes). */
    val paper: Color, val rule: Color, val margin: Color, val ink: Color,
    val dark: Boolean,
    /** Material You: tinted cards and an accent-filled main button. Flat: hairlines and the black/white pill. */
    val material: Boolean = false,
    /** The chosen colour as small touches (selected tab text, the wordmark's i, bells, switches, selection). */
    val touches: Boolean = true,
    /** The selected pills are filled with a soft tint of the chosen colour. */
    val pillTint: Boolean = false,
    /** OLED care: no large bright areas, static parts drift slowly and dim when idle. */
    val oled: Boolean = false,
    /** Accents and notebook colours adjusted to stand out ([UiPrefs.readableAccents]); off: exactly as picked. */
    val readableAccents: Boolean = true,
) {
    /** The chosen colour as text on the selected (white) pill: darkened just enough to read on it (or as picked). */
    val accentOnPill: Color get() = if (pillTint || !touches) onPill else if (!readableAccents) accent else PaperStyles.readable(lerp(accent, onPill, 0.35f), pill, PaperStyles.MIN_CONTRAST)

    /** [c] as shown on [on]: moved just enough to stand out, unless accents are kept exactly as picked. */
    fun standOut(c: Color, on: Color = bg, min: Float = 3f): Color = if (readableAccents) PaperStyles.readable(c, on, min) else c
}

/** "Colour on" choices in Settings › Appearance. */
enum class ColourOn(val label: String) { TOUCHES("Touches"), PILLS("Pills"), BOTH("Both") }

/**
 * Named colours for every colour picker (accent, covers, ribbons, devices), in families. Sunrise gold is the warm pale
 * gold of the Honor Magic 8 Pro's back, matched by eye to a photo.
 */
object NamedColours {
    val families: List<Pair<String, List<Pair<String, String>>>> = listOf(
        "Golds" to listOf("Sunrise gold" to "#D9B77E", "Champagne" to "#E6D2A8", "Antique brass" to "#B08D57"),
        "Reds" to listOf("Burgundy" to "#7A1F2B", "Oxblood" to "#5E1914", "Cherry" to "#B3202E", "Terracotta" to "#C2603F", "Coral" to "#F07F6A"),
        "Greens" to listOf("Emerald" to "#1F7A55", "Forest" to "#2E4A31", "Sage" to "#9CAF88", "Jade" to "#3FA37C", "Olive" to "#6B6B2E"),
        "Blues" to listOf("Sapphire" to "#1F4E9C", "Navy" to "#1B2A4A", "Cobalt" to "#2F5FD0", "Teal" to "#1E7F78", "Ice" to "#BFD9EA"),
        "Purples and pinks" to listOf("Plum" to "#5E2A5A", "Amethyst" to "#8E5BB5", "Lavender" to "#B7A6E0", "Dusty rose" to "#C48B93", "Blush" to "#EBB8BE"),
        "Neutrals" to listOf("Ivory" to "#F2EAD8", "Sand" to "#D6C3A0", "Taupe" to "#8B7B6B", "Graphite" to "#4A4A4F", "Slate" to "#5F6B78", "Jet black" to "#141414"),
    )
    val all: List<Pair<String, String>> = families.flatMap { it.second }
    fun name(hex: String?): String? = all.firstOrNull { it.second.equals(hex, ignoreCase = true) }?.first
}

/** Saved as text in ui.json, so old values keep working: MATERIAL (1.0–1.2) now means Black + Material You. */
enum class ThemeName(val label: String) { BLACK("Black"), DIM("Dim"), PAPER("Paper"), SYSTEM("System"), MATERIAL("Material You") }

enum class UiStyle(val label: String) { FLAT("Flat"), MATERIAL("Material You") }

/** Accent choices from the concept, as (dark-theme shade, light-theme shade). */
val Accents = listOf(
    "blue" to (Color(0xFF9DB8F2) to Color(0xFF2F5DA8)),
    "violet" to (Color(0xFFB7A6F5) to Color(0xFF6E56CF)),
    "teal" to (Color(0xFF6FD3C9) to Color(0xFF1E7F78)),
    "green" to (Color(0xFFA9CF8E) to Color(0xFF4E7A2E)),
    "amber" to (Color(0xFFF0C46A) to Color(0xFF9A6A0A)),
    "pink" to (Color(0xFFF29AB4) to Color(0xFFB23A68)),
)

private val BlackBase = Palette(
    bg = Color(0xFF000000), s1 = Color(0xFF121214), s2 = Color(0xFF1B1B1F), fg = Color(0xFFF2F2F2), muted = Color(0xFF8A8A8E),
    line = Color(0xFF2A2A30), pill = Color(0xFFF2F2F2), onPill = Color(0xFF000000), accent = Color(0xFF9DB8F2), onAccent = Color(0xFF08090C),
    warn = Color(0xFFF0B44C), ok = Color(0xFF7BD3A0), danger = Color(0xFFF2878B),
    paper = Color(0xFF141416), rule = Color(0x14FFFFFF), margin = Color(0x4DFF6E6E), ink = Color(0xFFECECEF), dark = true,
)

/** Grey rather than black, for panels that smear on pure black. */
private val DimBase = BlackBase.copy(
    bg = Color(0xFF1C1C20), s1 = Color(0xFF26262B), s2 = Color(0xFF303036), line = Color(0xFF3A3A42), paper = Color(0xFF232327),
    muted = Color(0xFF9A9AA0),
)

private val PaperBase = Palette(
    bg = Color(0xFFFAF8F3), s1 = Color(0xFFF2EEE6), s2 = Color(0xFFEAE5DB), fg = Color(0xFF151518), muted = Color(0xFF6C6B70),
    line = Color(0xFFDAD3C6), pill = Color(0xFF151518), onPill = Color(0xFFF2F2F2), accent = Color(0xFF2F5DA8), onAccent = Color(0xFFFFFFFF),
    warn = Color(0xFFA86A00), ok = Color(0xFF1F7A4D), danger = Color(0xFFA3302A),
    paper = Color(0xFFFFFDF7), rule = Color(0x262846C8), margin = Color(0x61C83C3C), ink = Color(0xFF1B1B20), dark = false,
)

/** Kept for code that names the two fixed themes. */
val Black = BlackBase
val Paper = PaperBase

val LocalPalette = staticCompositionLocalOf { Black }

/** Parses "#RRGGBB"; anything else gives null. */
fun hexColor(s: String?): Color? = s?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }

fun Color.hex(): String = "#%06X".format(((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt())

/** Builds the palette for a theme, style and accent. [dynamic] is the wallpaper palette on Android 12+, if any. */
fun palette(theme: ThemeName, style: UiStyle, accent: String, dark: Boolean, dynamic: Palette?, colourOn: ColourOn = ColourOn.TOUCHES, oled: Boolean = false, readable: Boolean = true): Palette =
    withColourOn(basePalette(theme, style, accent, dark, dynamic, readable), colourOn, oled && theme != ThemeName.PAPER && (theme != ThemeName.SYSTEM || dark))

/**
 * Applies "Colour on" and OLED care. Pills: the selected pill is a soft tint of the colour with its label in a shade
 * that keeps 4.5:1. OLED care on black: the white pill becomes an off-white, so no large pure-white shape burns in.
 */
private fun withColourOn(b: Palette, on: ColourOn, oled: Boolean): Palette {
    var p = b.copy(touches = on != ColourOn.PILLS, oled = oled)
    if (on != ColourOn.TOUCHES && !b.material) {
        // Readability off: the pill is the colour itself, exactly as picked, with black or white text on it.
        val tint = if (!b.readableAccents) b.accent else if (b.dark) lerp(b.s2, b.accent, 0.62f) else lerp(Color.White, b.accent, 0.30f)
        val label = if (!b.readableAccents) b.onAccent
            else PaperStyles.readable(if (b.dark) lerp(b.accent, Color.Black, 0.82f) else lerp(b.accent, Color.Black, 0.55f), tint, PaperStyles.MIN_CONTRAST)
        p = p.copy(pill = tint, onPill = label, pillTint = true)
    } else if (oled && b.dark && !b.material) p = p.copy(pill = Color(0xFFDCDCDC))
    return p
}

private fun basePalette(theme: ThemeName, style: UiStyle, accent: String, dark: Boolean, dynamic: Palette?, readable: Boolean = true): Palette {
    val base = when (theme) {
        ThemeName.DIM -> DimBase
        ThemeName.PAPER -> PaperBase
        ThemeName.SYSTEM -> if (dark) BlackBase else PaperBase
        else -> BlackBase
    }
    val acc = Accents.firstOrNull { it.first == accent }?.second?.let { if (base.dark) it.first else it.second }
        ?: hexColor(accent)?.let { c -> if (!readable) c else if (base.dark && c.luminance() < 0.25f) lerp(c, Color.White, 0.45f) else if (!base.dark && c.luminance() > 0.5f) lerp(c, Color.Black, 0.45f) else c }
        ?: base.accent
    // Off: exactly as picked (a named colour keeps its own shade for the theme, a custom one is used as it is).
    val accReadable = if (readable) PaperStyles.readable(acc, base.bg, 3f) else acc
    if (style == UiStyle.MATERIAL && accent == "wallpaper" && dynamic != null) {
        // Wallpaper colours, but keep the chosen brightness (black / dim / paper).
        return base.copy(accent = dynamic.accent, onAccent = dynamic.onAccent, s1 = lerp(base.s1, dynamic.accent, 0.10f),
            s2 = lerp(base.s2, dynamic.accent, 0.14f), material = true)
    }
    val onAcc = if (accReadable.luminance() > 0.45f) Color(0xFF08090C) else Color.White
    return if (style == UiStyle.MATERIAL) base.copy(accent = accReadable, onAccent = onAcc,
        s1 = lerp(base.s1, accReadable, if (base.dark) 0.10f else 0.08f), s2 = lerp(base.s2, accReadable, if (base.dark) 0.15f else 0.12f), material = true, readableAccents = readable)
    else base.copy(accent = accReadable, onAccent = onAcc, readableAccents = readable)
}

/** Font families. The real faces are installed by the platform at start-up (from the bundled files); until then system fonts stand in. */
object Fonts {
    var display: FontFamily = FontFamily.Serif; private set
    var ui: FontFamily = FontFamily.SansSerif; private set
    var hand: FontFamily = FontFamily.Cursive; private set
    var mono: FontFamily = FontFamily.Monospace; private set
    /** Faces offered for notes and notebooks, by key. */
    var note: Map<String, FontFamily> = emptyMap(); private set

    /** [load] turns a bundled file name ("figtree_400.ttf") into a Font for this platform. */
    fun install(load: (String, FontWeight) -> Font) {
        fun f(file: String, w: FontWeight = FontWeight.Normal) = runCatching { load(file, w) }.getOrNull()
        fun fam(vararg fs: Font?) = fs.filterNotNull().takeIf { it.isNotEmpty() }?.let { FontFamily(it) }
        fam(f("young_serif_400.ttf"))?.let { display = it }
        fam(f("figtree_400.ttf"), f("figtree_500.ttf", FontWeight.Medium), f("figtree_600.ttf", FontWeight.SemiBold),
            f("figtree_700.ttf", FontWeight.Bold), f("figtree_700.ttf", FontWeight.ExtraBold))?.let { ui = it }
        fam(f("caveat_500.ttf"), f("caveat_700.ttf", FontWeight.Bold))?.let { hand = it }
        fam(f("jetbrains_mono_400.ttf"), f("jetbrains_mono_500.ttf", FontWeight.Medium))?.let { mono = it }
        note = buildMap {
            put("figtree", ui)
            NoteFonts.all.filter { it.file != null }.forEach { nf -> fam(f(nf.file!!))?.let { put(nf.key, it) } }
        }
        Type.rebuild()
    }
}

/** A face you can pick for a note or notebook. [file] null means a system face. */
class NoteFont(val key: String, val label: String, val kind: String, val file: String?)

object NoteFonts {
    val all = listOf(
        NoteFont("figtree", "Figtree", "Everyday", null),
        NoteFont("roboto", "Roboto", "Everyday", null),
        NoteFont("mono", "Notepad mono", "Plain", "jetbrains_mono_400.ttf"),
        NoteFont("tinos", "Tinos", "Times-style serif", "tinos_400.ttf"),
        NoteFont("literata", "Literata", "Reading", "literata_400.ttf"),
        NoteFont("garamond", "EB Garamond", "Book", "eb_garamond_400.ttf"),
        NoteFont("atkinson", "Atkinson Hyperlegible", "Easy to read", "atkinson_400.ttf"),
        NoteFont("lexend", "Lexend", "Easy to read", "lexend_400.ttf"),
        NoteFont("pinyon", "Pinyon Script", "Copperplate", "pinyon_script_400.ttf"),
        NoteFont("fell", "IM Fell English", "Feather-pen print", "im_fell_400.ttf"),
        NoteFont("caveat", "Caveat", "Handwriting", "caveat_500.ttf"),
        NoteFont("kaishu", "马善政 楷书", "Chinese brush", "ma_shan_zheng_400.ttf"),
        NoteFont("young", "Young Serif", "Display", "young_serif_400.ttf"),
    )
    fun family(key: String?): FontFamily = when (key) {
        null, "", "figtree" -> Fonts.ui
        "roboto" -> FontFamily.SansSerif
        else -> Fonts.note[key] ?: Fonts.ui
    }
    fun label(key: String?) = all.firstOrNull { it.key == key }?.label ?: "Figtree"
}

object Type {
    var body = TextStyle(); private set
    var small = TextStyle(); private set
    var label = TextStyle(); private set
    /** Uppercase section labels ("THEME", "PAPER"). */
    var caps = TextStyle(); private set
    var title = TextStyle(); private set
    var screen = TextStyle(); private set
    var h1 = TextStyle(); private set
    var h2 = TextStyle(); private set
    var quote = TextStyle(); private set
    var wordmark = TextStyle(); private set
    var mono = TextStyle(); private set
    var hand = TextStyle(); private set
    var rowTitle = TextStyle(); private set

    init { rebuild() }

    internal fun rebuild() {
        val ui = Fonts.ui
        body = TextStyle(fontFamily = ui, fontSize = 15.sp, lineHeight = 22.sp)
        small = TextStyle(fontFamily = ui, fontSize = 12.5.sp, lineHeight = 17.sp)
        label = TextStyle(fontFamily = ui, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
        caps = TextStyle(fontFamily = ui, fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
        rowTitle = TextStyle(fontFamily = ui, fontSize = 15.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
        screen = TextStyle(fontFamily = ui, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
        title = TextStyle(fontFamily = Fonts.display, fontSize = 27.sp, lineHeight = 33.sp)
        h1 = TextStyle(fontFamily = Fonts.display, fontSize = 21.sp, lineHeight = 28.sp)
        h2 = TextStyle(fontFamily = ui, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold)
        quote = TextStyle(fontFamily = Fonts.display, fontSize = 15.5.sp, lineHeight = 23.sp, fontStyle = FontStyle.Italic)
        wordmark = TextStyle(fontFamily = Fonts.display, fontSize = 26.sp)
        mono = TextStyle(fontFamily = Fonts.mono, fontSize = 14.sp, lineHeight = 21.sp)
        hand = TextStyle(fontFamily = Fonts.hand, fontSize = 22.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun WriteTheme(prefs: UiPrefs, dynamic: Palette? = null, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val (theme, style) = prefs.effective()
    val pal = palette(theme, style, prefs.accent, dark, dynamic, prefs.colourOn, prefs.oledCare, prefs.readableAccents)
    // Selected text and the text handles in the chosen colour (one of the small touches).
    val sel = androidx.compose.foundation.text.selection.TextSelectionColors(handleColor = pal.accent, backgroundColor = pal.accent.copy(alpha = 0.32f))
    CompositionLocalProvider(LocalPalette provides pal, androidx.compose.foundation.text.selection.LocalTextSelectionColors provides sel, LocalPillMotion provides prefs.pillMotion, content = content)
}

/** Old one-argument form, used by screens outside the main window. */
@Composable
fun WriteTheme(theme: ThemeName, dynamic: Palette? = null, content: @Composable () -> Unit) = WriteTheme(UiPrefs(theme = theme), dynamic, content)
