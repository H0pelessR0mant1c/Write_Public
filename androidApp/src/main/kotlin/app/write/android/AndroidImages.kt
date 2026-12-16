package app.write.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import app.write.ui.Compressed
import app.write.ui.ExifOrientation
import app.write.ui.ImageRejected
import app.write.ui.Pictures
import java.io.ByteArrayOutputStream

/**
 * Pictures on Android: size checked before decoding, decoded at reduced resolution where possible, turned upright,
 * scaled to at most 2560 px and re-encoded. Re-encoding drops all EXIF metadata, including GPS location.
 */
object AndroidImages {
    fun compress(input: ByteArray): Compressed {
        if (input.size > Pictures.MAX_FILE) throw ImageRejected("That file is over 60 MB.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(input, 0, input.size, bounds)
        val w0 = bounds.outWidth; val h0 = bounds.outHeight
        if (w0 <= 0 || h0 <= 0) throw ImageRejected("That doesn't look like a picture Write can open.")
        Pictures.checkDimensions(w0, h0)
        var sample = 1
        while (maxOf(w0, h0) / (sample * 2) >= Pictures.LONG_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(input, 0, input.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw ImageRejected("That picture couldn't be read.")
        val o = ExifOrientation.read(input)
        val m = Matrix()
        when (o) {
            2 -> m.setScale(-1f, 1f); 3 -> m.setRotate(180f); 4 -> m.setScale(1f, -1f)
            5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }; 6 -> m.setRotate(90f)
            7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }; 8 -> m.setRotate(-90f)
        }
        val upright = if (o == 1) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also { if (it !== decoded) decoded.recycle() }
        val (tw, th) = Pictures.target(upright.width, upright.height)
        val scaled = if (tw == upright.width && th == upright.height) upright else Bitmap.createScaledBitmap(upright, tw, th, true).also { if (it !== upright) upright.recycle() }
        val alpha = scaled.hasAlpha()
        val out = ByteArrayOutputStream()
        scaled.compress(if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, out)
        val result = Compressed(out.toByteArray(), scaled.width, scaled.height, if (alpha) "image/png" else "image/jpeg", input.size.toLong(), out.size().toLong())
        scaled.recycle()
        return result
    }
}
