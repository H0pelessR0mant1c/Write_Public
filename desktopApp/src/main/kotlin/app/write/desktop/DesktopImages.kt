package app.write.desktop

import app.write.ui.Compressed
import app.write.ui.ExifOrientation
import app.write.ui.ImageRejected
import app.write.ui.Pictures
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream

/**
 * Pictures on Windows: scaled to at most 2560 px, turned upright from the EXIF orientation, and re-encoded, which
 * drops all metadata (location, camera serial). Dimensions are checked before decoding (no decompression bombs).
 */
object DesktopImages {
    fun compress(input: ByteArray): Compressed {
        if (input.size > Pictures.MAX_FILE) throw ImageRejected("That file is over 60 MB.")
        val (w0, h0) = dimensions(input) ?: throw ImageRejected("That doesn't look like a picture Write can open.")
        Pictures.checkDimensions(w0, h0)
        val src = try { ImageIO.read(ByteArrayInputStream(input)) } catch (e: Exception) { null }
            ?: throw ImageRejected("That picture couldn't be read.")
        val orientation = ExifOrientation.read(input)
        val swap = orientation in 5..8
        val (tw, th) = Pictures.target(if (swap) src.height else src.width, if (swap) src.width else src.height)
        val alpha = src.colorModel.hasAlpha()
        val out = BufferedImage(tw, th, if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        if (!alpha) { g.color = java.awt.Color.WHITE; g.fillRect(0, 0, tw, th) }
        g.transform(orient(orientation, tw.toDouble(), th.toDouble()))
        // After orientation, draw the source scaled into the (possibly swapped) box.
        if (swap) g.drawImage(src, 0, 0, th, tw, null) else g.drawImage(src, 0, 0, tw, th, null)
        g.dispose()
        val encoded = if (alpha) png(out) else jpeg(out, 0.85f)
        return Compressed(encoded, tw, th, if (alpha) "image/png" else "image/jpeg", input.size.toLong(), encoded.size.toLong())
    }

    /** Maps the stored image onto an upright [w]×[h] canvas for each EXIF orientation value. */
    internal fun orient(o: Int, w: Double, h: Double): AffineTransform = when (o) {
        2 -> AffineTransform(-1.0, 0.0, 0.0, 1.0, w, 0.0)
        3 -> AffineTransform(-1.0, 0.0, 0.0, -1.0, w, h)
        4 -> AffineTransform(1.0, 0.0, 0.0, -1.0, 0.0, h)
        5 -> AffineTransform(0.0, 1.0, 1.0, 0.0, 0.0, 0.0)
        6 -> AffineTransform(0.0, 1.0, -1.0, 0.0, w, 0.0)
        7 -> AffineTransform(0.0, -1.0, -1.0, 0.0, w, h)
        8 -> AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, h)
        else -> AffineTransform()
    }

    private fun dimensions(bytes: ByteArray): Pair<Int, Int>? {
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
            if (stream == null) return null
            val readers = ImageIO.getImageReaders(stream)
            if (!readers.hasNext()) return null
            val r = readers.next()
            try { r.input = stream; return r.getWidth(0) to r.getHeight(0) } catch (e: Exception) { return null } finally { r.dispose() }
        }
    }

    private fun jpeg(img: BufferedImage, q: Float): ByteArray {
        val w = ImageIO.getImageWritersByFormatName("jpeg").next()
        val bos = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(bos).use { ios ->
            w.output = ios
            val p = w.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = q }
            w.write(null, IIOImage(img, null, null), p)
        }
        w.dispose()
        return bos.toByteArray()
    }

    private fun png(img: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
}
