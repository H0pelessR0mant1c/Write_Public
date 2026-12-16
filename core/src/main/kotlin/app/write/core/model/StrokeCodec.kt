package app.write.core.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** A point of a stroke in canvas units; [pressure] is 0–1 (1 for mouse and finger). */
data class InkPoint(val x: Float, val y: Float, val pressure: Float = 1f)

/** Packs stroke points as little-endian (int x×10, int y×10, short pressure×1000), then base64. */
object StrokeCodec {
    private const val MAX_POINTS = 20_000

    fun encode(points: List<InkPoint>): String {
        val n = minOf(points.size, MAX_POINTS)
        val buf = ByteBuffer.allocate(n * 10).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            val p = points[i]
            buf.putInt((p.x * 10).toInt()).putInt((p.y * 10).toInt()).putShort((p.pressure.coerceIn(0f, 1f) * 1000).toInt().toShort())
        }
        return Base64.getEncoder().encodeToString(buf.array())
    }

    /** Never throws: damaged data yields the points that could be read. */
    fun decode(s: String): List<InkPoint> {
        val bytes = try { Base64.getDecoder().decode(s) } catch (_: IllegalArgumentException) { return emptyList() }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val n = minOf(bytes.size / 10, MAX_POINTS)
        return List(n) { InkPoint(buf.int / 10f, buf.int / 10f, buf.short / 1000f) }
    }
}
