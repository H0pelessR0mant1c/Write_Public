package app.write.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.write.core.vault.VaultItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.zip.GZIPInputStream

/**
 * Logos for vault entries, matched to the entry's website on the device. The logos come with Write (Simple Icons,
 * CC0; the marks belong to their owners), so no website or logo service is ever contacted. A logo you choose yourself
 * for an entry ([VaultItem.logo]) always wins.
 */
object BrandIcons {
    class Brand(val slug: String, val title: String, val color: Color, val path: String)

    @Volatile private var byKey: Map<String, Brand>? = null
    @Volatile var source: String = ""; private set

    /** Some sites go by another name than their logo, or use a short domain. */
    private val aliases = mapOf(
        "hf" to "huggingface", "twitter" to "x", "t" to "telegram", "fb" to "facebook", "wa" to "whatsapp", "youtu" to "youtube",
        "live" to "microsoftoutlook", "outlook" to "microsoftoutlook", "hotmail" to "microsoftoutlook", "office" to "microsoftoffice",
        "icloud" to "icloud", "proton" to "proton", "protonmail" to "protonmail", "gmail" to "gmail", "googlemail" to "gmail",
        "steampowered" to "steam", "steamcommunity" to "steam", "ea" to "ea", "xbox" to "xbox", "playstation" to "playstation",
        "paypal" to "paypal", "ycombinator" to "ycombinator", "redd" to "reddit", "amzn" to "amazon",
    )

    /** Second-level parts that sit under a country code ("co.uk", "com.au"), so the name is the part before them. */
    private val secondLevel = setOf("co", "com", "net", "org", "gov", "ac", "edu", "ne", "or", "go")

    fun load(bytes: ByteArray?) {
        if (byKey != null || bytes == null) return
        runCatching {
            val text = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)
            val root = Json.parseToJsonElement(text).jsonObject
            source = root["source"]?.jsonPrimitive?.content.orEmpty()
            val map = HashMap<String, Brand>(8192)
            for (e in root["icons"]!!.jsonArray) {
                val a = e.jsonArray
                val hex = a[2].jsonPrimitive.content
                val b = Brand(a[0].jsonPrimitive.content, a[1].jsonPrimitive.content, Color(0xFF000000 or hex.toLong(16)), a[3].jsonPrimitive.content)
                map.putIfAbsent(b.slug, b)
                map.putIfAbsent(key(b.title), b)
                (a.getOrNull(4) as? JsonArray)?.forEach { n -> map.putIfAbsent(key(n.jsonPrimitive.content), b) }
            }
            byKey = map
        }
    }

    val loaded: Boolean get() = byKey != null

    private fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** The host of a saved website ("https://www.huggingface.co/login" -> "huggingface.co"). */
    fun host(url: String): String? {
        val h = url.trim().lowercase().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':').removePrefix("www.")
        return h.takeIf { it.contains('.') && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '-' } }
    }

    /** The name part of a host: "mail.google.com" -> "google", "bbc.co.uk" -> "bbc", "hf.co" -> "hf". */
    fun name(host: String): String {
        val parts = host.split('.').filter { it.isNotEmpty() }
        if (parts.size < 2) return parts.firstOrNull().orEmpty()
        val tld = parts.last(); val sld = parts[parts.size - 2]
        return if (tld.length == 2 && sld in secondLevel && parts.size >= 3) parts[parts.size - 3] else sld
    }

    /** The logo for a vault entry's websites, or null. */
    fun match(urls: List<String>): Brand? {
        val map = byKey ?: return null
        for (u in urls) {
            val h = host(u) ?: continue
            val n = name(h)
            val tries = listOfNotNull(aliases[n], n, key(h.substringBeforeLast('.')), key(h))
            tries.firstNotNullOfOrNull { map[it] }?.let { return it }
        }
        return null
    }

    private val paths = HashMap<String, Path>()
    fun path(b: Brand): Path = synchronized(paths) { paths.getOrPut(b.slug) { PathParser().parsePathString(b.path).toPath() } }
}

/**
 * The picture for a vault entry: your own logo if you chose one, else the logo of its website, else its initials.
 * Brand logos sit on a tile of their own colour, so dark logos stay visible on dark themes.
 */
@Composable
fun VaultLogo(i: VaultItem, size: Dp = 36.dp) {
    val platform = LocalPlatform.current
    val custom = remember(i.logo) {
        i.logo.takeIf { it.isNotBlank() }?.let { runCatching { platform.decodeImage(java.util.Base64.getDecoder().decode(it)) }.getOrNull() }
    }
    if (custom != null) {
        Image(custom, null, Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)), contentScale = ContentScale.Crop)
        return
    }
    val ready = remember(platform) { BrandIcons.load(runCatching { platform.bundled("brand-icons.json.gz") }.getOrNull()); BrandIcons.loaded }
    val brand = remember(i.urls, ready) { if (i.kind == app.write.core.vault.VaultKind.LOGIN) BrandIcons.match(i.urls) else null }
    if (brand != null) {
        val glyph = if (brand.color.luminance() > 0.55f) Color(0xFF111114) else Color.White
        val shape = RoundedCornerShape(size * 0.28f)
        val p = LocalPalette.current
        // Near-black (or near-white) tiles get a hairline so they don't melt into the page.
        val edge = if ((p.dark && brand.color.luminance() < 0.04f) || (!p.dark && brand.color.luminance() > 0.85f)) Modifier.border(1.dp, p.line, shape) else Modifier
        Box(Modifier.size(size).clip(shape).background(brand.color).then(edge), contentAlignment = Alignment.Center) {
            val path = remember(brand.slug) { BrandIcons.path(brand) }
            Canvas(Modifier.size(size * 0.58f)) { scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(path, glyph) } }
        }
        return
    }
    Monogram(i.title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.ifEmpty { "•" }, monogramColor(i.title), size)
}
