package app.write.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Icons a reminder can have, with words that suggest them ("take vitamin D" -> medicine). */
object ReminderIcons {
    class Kind(val key: String, val label: String, val icon: () -> ImageVector, val words: List<String>)
    val all = listOf(
        Kind("medicine", "Medicine", { Icons.pill }, listOf("pill", "pills", "tablet", "tablets", "medicine", "meds", "medication", "vitamin", "vitamins", "dose", "capsule", "inhaler", "antibiotic", "prescription", "insulin")),
        Kind("plant", "Plants", { Icons.leaf }, listOf("plant", "plants", "garden", "seeds")),
        Kind("water", "Water", { Icons.glass }, listOf("water", "drink", "hydrate", "glass of", "bottle")),
        Kind("call", "Call", { Icons.call }, listOf("call", "phone", "ring", "facetime", "ring back")),
        Kind("shop", "Shopping", { Icons.cart }, listOf("buy", "shop", "shopping", "groceries", "grocery", "pick up", "order", "supermarket")),
        Kind("birthday", "Birthday", { Icons.cake }, listOf("birthday", "bday", "anniversary", "party")),
        Kind("bill", "Bill", { Icons.receipt }, listOf("pay", "bill", "rent", "invoice", "fee", "fees", "subscription", "renew", "renewal", "tax")),
        Kind("work", "Work", { Icons.briefcase }, listOf("meeting", "report", "deck", "email", "client", "deadline", "presentation", "interview")),
        Kind("sport", "Exercise", { Icons.dumbbell }, listOf("gym", "run", "walk", "workout", "exercise", "yoga", "swim", "training", "stretch")),
        Kind("pet", "Pet", { Icons.paw }, listOf("dog", "cat", "vet", "pet", "walk the dog", "feed the")),
        Kind("study", "Study", { Icons.book }, listOf("study", "exam", "homework", "assignment", "lecture", "revise", "revision", "read", "class")),
        Kind("car", "Car", { Icons.car }, listOf("car", "fuel", "petrol", "tyre", "tyres", "tire", "mot", "oil change", "parking")),
    )
    fun of(key: String): Kind? = all.firstOrNull { it.key == key }

    /** The icon the words suggest, or "" (the first match wins; "water the plants" is plants, not water). */
    fun guess(text: String): String {
        val t = " " + text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ") + " "
        return all.firstOrNull { k -> k.words.any { w -> t.contains(" $w ") } }?.key ?: ""
    }
}

/**
 * A reminder's icon. Water is drawn as a glass whose water gently moves (still when the system asks for reduced
 * motion); the rest are the plain icons.
 */
@Composable
fun ReminderIcon(key: String, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val k = ReminderIcons.of(key) ?: return
    if (key != "water") { Icon(k.icon(), tint, size, modifier = modifier); return }
    val phase by if (Motion.reduced) androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0.25f) }
        else rememberInfiniteTransition(label = "water").animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart), label = "wave")
    Canvas(modifier.size(size)) {
        val s = this.size.width / 24f
        val glass = Path().apply { moveTo(6f * s, 3f * s); lineTo(18f * s, 3f * s); lineTo(16.5f * s, 20f * s); quadraticTo(16.4f * s, 21f * s, 15.5f * s, 21f * s)
            lineTo(8.5f * s, 21f * s); quadraticTo(7.6f * s, 21f * s, 7.5f * s, 20f * s); close() }
        clipPath(glass) {
            val level = 10.5f * s
            val wave = Path().apply {
                moveTo(0f, level)
                var x = 0f
                while (x <= this@Canvas.size.width) {
                    val y = level + kotlin.math.sin((x / this@Canvas.size.width * 2 * Math.PI + phase * 2 * Math.PI).toFloat()) * 1.1f * s
                    lineTo(x, y); x += s / 2
                }
                lineTo(this@Canvas.size.width, this@Canvas.size.height); lineTo(0f, this@Canvas.size.height); close()
            }
            drawPath(wave, tint.copy(alpha = 0.55f))
        }
        drawPath(glass, tint, style = Stroke(width = 1.8f * s, cap = StrokeCap.Round))
        drawLine(tint.copy(alpha = 0.35f), Offset(8.2f * s, 6f * s), Offset(9f * s, 17f * s), strokeWidth = 1.2f * s)
    }
}
