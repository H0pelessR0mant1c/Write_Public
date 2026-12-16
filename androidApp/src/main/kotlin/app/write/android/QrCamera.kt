package app.write.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.graphics.ImageFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * A minimal QR scanner on Camera2: a preview, and frames decoded in memory by ZXing. No photos are saved,
 * nothing is sent anywhere, and the camera is closed as soon as a code is read or the scanner is closed.
 */
class QrCamera(private val context: Context, private val view: TextureView, private val onResult: (String) -> Unit, private val onError: () -> Unit) {
    private val thread = HandlerThread("write-qr").apply { start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    @Volatile private var done = false
    private val qr = QRCodeReader()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)

    fun start() {
        if (view.isAvailable) open() else view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = open()
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }
    }

    @SuppressLint("MissingPermission")   // checked by the caller before the scanner is shown
    private fun open() {
        try {
            val cm = context.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: cm.cameraIdList.firstOrNull() ?: return onError()
            val ch = cm.getCameraCharacteristics(id)
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return onError()
            val sizes = map.getOutputSizes(ImageFormat.YUV_420_888)
            val size = sizes.filter { it.width <= 1280 && it.height <= 960 }.maxByOrNull { it.width * it.height } ?: sizes.minBy { it.width * it.height }
            val sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            view.post { transform(size, sensor) }
            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader = r
            r.setOnImageAvailableListener({ ir -> decode(ir) }, handler)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (done) { d.close(); return }
                    device = d
                    val tex = view.surfaceTexture ?: return onError()
                    tex.setDefaultBufferSize(size.width, size.height)
                    val preview = Surface(tex)
                    @Suppress("DEPRECATION")
                    d.createCaptureSession(listOf(preview, r.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (done) return
                            session = s
                            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(preview); addTarget(r.surface)
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            }.build()
                            runCatching { s.setRepeatingRequest(req, null, handler) }.onFailure { onError() }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) = onError()
                    }, handler)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); device = null }
                override fun onError(d: CameraDevice, error: Int) { d.close(); device = null; this@QrCamera.onError() }
            }, handler)
        } catch (_: Exception) { onError() }
    }

    private fun decode(ir: ImageReader) {
        val img = ir.acquireLatestImage() ?: return
        if (done) { img.close(); return }
        val w = img.width; val h = img.height
        val plane = img.planes[0]
        val buf = plane.buffer; val stride = plane.rowStride
        val y = ByteArray(w * h)
        for (row in 0 until h) { (buf as java.nio.Buffer).position(row * stride); buf.get(y, row * w, w) }
        img.close()
        val text = try {
            qr.decode(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(y, w, h, 0, 0, w, h, false))), hints).text
        } catch (_: Exception) { null } finally { qr.reset() }
        if (text != null && !done) { done = true; view.post { onResult(text) } }
    }

    /**
     * The camera's buffer arrives turned to the device's natural orientation but stretched to the view. This
     * un-stretches it, turns it for the current screen rotation and scales it to fill the view (centre crop).
     * Works for phones (natural portrait) and tablets such as the MatePad (natural landscape).
     */
    private fun transform(size: Size, sensor: Int) {
        val vw = view.width.toFloat(); val vh = view.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val deg = when (view.display?.rotation) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
        val (cw, ch) = if (sensor % 180 == 90) size.height.toFloat() to size.width.toFloat() else size.width.toFloat() to size.height.toFloat()
        val cx = vw / 2; val cy = vh / 2
        val m = Matrix()
        m.setRectToRect(RectF(0f, 0f, vw, vh), RectF(cx - cw / 2, cy - ch / 2, cx + cw / 2, cy + ch / 2), Matrix.ScaleToFit.FILL)
        m.postRotate(-deg.toFloat(), cx, cy)
        val (dw, dh) = if (deg % 180 == 90) ch to cw else cw to ch
        val scale = maxOf(vw / dw, vh / dh)
        m.postScale(scale, scale, cx, cy)
        view.setTransform(m)
    }

    fun stop() {
        done = true
        runCatching { session?.close() }; session = null
        runCatching { device?.close() }; device = null
        runCatching { reader?.close() }; reader = null
        thread.quitSafely()
    }
}
