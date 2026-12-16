package app.write.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.TextureView
import app.write.ui.DocumentScan
import app.write.ui.Quad

/**
 * Write's own document camera on Camera2. The preview is shown on [view]; small brightness frames are checked for a
 * page outline a few times a second ([onPage], in the preview's own orientation); [capture] takes a full photo and
 * hands its JPEG bytes to [onPhoto]. Nothing is written to storage or the gallery and nothing leaves the device; the
 * camera is closed by [stop].
 */
class DocCamera(
    private val context: Context,
    private val view: TextureView,
    private val onPage: (Quad?) -> Unit,
    private val onPhoto: (ByteArray) -> Unit,
    private val onError: () -> Unit,
) {
    private val thread = HandlerThread("write-doc-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var preview: ImageReader? = null
    private var still: ImageReader? = null
    private var previewSurface: Surface? = null
    private var sensor = 90
    private var hasFlash = false
    @Volatile private var closed = false
    @Volatile private var torch = false
    @Volatile private var capturing = false
    private var lastCheck = 0L

    /** Degrees the camera image is turned for the current screen orientation (back camera). */
    var rotation = 0
        private set
    /** Size of the analysed frames, before [rotation]. */
    var frameSize = Size(640, 480)
        private set
    val flashAvailable get() = hasFlash

    fun start() {
        if (view.isAvailable) open() else view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = open()
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }
    }

    @SuppressLint("MissingPermission")   // checked by the caller before the camera is shown
    private fun open() {
        try {
            val cm = context.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: cm.cameraIdList.firstOrNull() ?: return onError()
            val ch = cm.getCameraCharacteristics(id)
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return onError()
            sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val yuv = map.getOutputSizes(ImageFormat.YUV_420_888)
            // Preview and analysis in 4:3, about VGA; the photo is the largest 4:3 size up to 12 MP.
            fun four3(s: Size) = kotlin.math.abs(s.width * 3 - s.height * 4) < s.width / 20
            val small = yuv.filter { four3(it) && it.width <= 1280 }.maxByOrNull { it.width * it.height } ?: yuv.minBy { it.width * it.height }
            val jpegs = map.getOutputSizes(ImageFormat.JPEG)
            val big = jpegs.filter { four3(it) && it.width.toLong() * it.height <= 12_500_000 }.maxByOrNull { it.width * it.height }
                ?: jpegs.filter { it.width.toLong() * it.height <= 12_500_000 }.maxByOrNull { it.width * it.height } ?: jpegs.first()
            frameSize = small
            val deg = when (view.display?.rotation) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
            rotation = (sensor - deg + 360) % 360
            view.post { transform(small, deg) }
            val pr = ImageReader.newInstance(small.width, small.height, ImageFormat.YUV_420_888, 2).also { preview = it }
            pr.setOnImageAvailableListener({ analyse(it) }, handler)
            val sr = ImageReader.newInstance(big.width, big.height, ImageFormat.JPEG, 1).also { still = it }
            sr.setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                val buf = img.planes[0].buffer
                val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                img.close()
                capturing = false
                if (!closed) view.post { onPhoto(bytes) }
            }, handler)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (closed) { d.close(); return }
                    device = d
                    val tex = view.surfaceTexture ?: return onError()
                    tex.setDefaultBufferSize(small.width, small.height)
                    val ps = Surface(tex).also { previewSurface = it }
                    @Suppress("DEPRECATION")
                    d.createCaptureSession(listOf(ps, pr.surface, sr.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (closed) return
                            session = s
                            repeat()
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) = onError()
                    }, handler)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); device = null }
                override fun onError(d: CameraDevice, error: Int) { d.close(); device = null; this@DocCamera.onError() }
            }, handler)
        } catch (_: Exception) { onError() }
    }

    private fun repeat() {
        val d = device ?: return; val s = session ?: return
        val ps = previewSurface ?: return; val pr = preview ?: return
        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(ps); addTarget(pr.surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
        }.build()
        runCatching { s.setRepeatingRequest(req, null, handler) }.onFailure { onError() }
    }

    fun setTorch(on: Boolean) { torch = on && hasFlash; handler.post { repeat() } }

    /**
     * Takes the photo, once focus has settled: focus is locked (and exposure measured) first, then the still is taken
     * with the camera's high-quality noise reduction and sharpening. Screens and small print were often caught
     * mid-focus before. If focus can't lock within about a second, the photo is taken anyway. Ignored while one is
     * already being taken.
     */
    fun capture() {
        if (capturing || closed) return
        capturing = true
        handler.post {
            val d = device; val s = session; val ps = previewSurface; val pr = preview
            if (d == null || s == null || ps == null || pr == null) { capturing = false; return@post }
            var fired = false
            val shoot = Runnable { if (!fired) { fired = true; still() } }
            try {
                val lock = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(ps); addTarget(pr.surface)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                    set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START)
                    set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
                }.build()
                s.capture(lock, object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: android.hardware.camera2.TotalCaptureResult) {
                        // Watch the preview until focus reports locked (sharp, or as sharp as it gets).
                        watchFocus(shoot)
                    }
                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: android.hardware.camera2.CaptureFailure) { handler.post(shoot) }
                }, handler)
                handler.postDelayed(shoot, 1_100)
            } catch (_: Exception) { handler.post(shoot) }
        }
    }

    private fun watchFocus(done: Runnable) {
        val d = device ?: return done.run(); val s = session ?: return done.run()
        val ps = previewSurface ?: return done.run(); val pr = preview ?: return done.run()
        runCatching {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(ps); addTarget(pr.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            }.build()
            s.setRepeatingRequest(req, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: android.hardware.camera2.TotalCaptureResult) {
                    val af = result.get(android.hardware.camera2.CaptureResult.CONTROL_AF_STATE)
                    if (af == null || af == android.hardware.camera2.CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                        af == android.hardware.camera2.CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) handler.post(done)
                }
            }, handler)
        }.onFailure { done.run() }
    }

    private fun still() {
        val d = device; val s = session; val sr = still
        if (d == null || s == null || sr == null) { capturing = false; return }
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(sr.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
                set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                set(CaptureRequest.JPEG_ORIENTATION, rotation)
                set(CaptureRequest.JPEG_QUALITY, 95.toByte())
            }.build()
            s.capture(req, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: android.hardware.camera2.TotalCaptureResult) {
                    // Back to the live preview with continuous focus.
                    runCatching {
                        val unlock = device?.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)?.apply {
                            previewSurface?.let(::addTarget); preview?.surface?.let(::addTarget)
                            set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
                        }?.build()
                        if (unlock != null) session.capture(unlock, null, handler)
                    }
                    repeat()
                }
            }, handler)
        } catch (_: Exception) { capturing = false; onError() }
    }

    private fun analyse(r: ImageReader) {
        val img = r.acquireLatestImage() ?: return
        try {
            if (closed || capturing) return
            val now = SystemClock.uptimeMillis()
            if (now - lastCheck < 250) return
            lastCheck = now
            val plane = img.planes[0]
            val buf = plane.buffer
            val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
            val q = DocumentScan.detectLuma(bytes, img.width, img.height, plane.rowStride)?.let { turn(it, rotation) }
            view.post { if (!closed) onPage(q) }
        } catch (_: Exception) {
        } finally { img.close() }
    }

    /** Turns a page outline found in the sensor's frame into the upright frame shown on screen. */
    private fun turn(q: Quad, deg: Int): Quad {
        fun t(x: Float, y: Float): Pair<Float, Float> = when (deg) { 90 -> (1 - y) to x; 180 -> (1 - x) to (1 - y); 270 -> y to (1 - x); else -> x to y }
        val pts = (0..3).map { t(q.xs[it], q.ys[it]) }
        // Re-order so the corners are top-left, top-right, bottom-right, bottom-left again.
        val tl = pts.minBy { it.first + it.second }; val br = pts.maxBy { it.first + it.second }
        val tr = pts.maxBy { it.first - it.second }; val bl = pts.minBy { it.first - it.second }
        return Quad(tl.first, tl.second, tr.first, tr.second, br.first, br.second, bl.first, bl.second)
    }

    /** Fits the preview to the view the same way as the QR scanner: un-stretched, turned, centre-cropped. */
    private fun transform(size: Size, deg: Int) {
        val vw = view.width.toFloat(); val vh = view.height.toFloat()
        if (vw == 0f || vh == 0f) return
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

    /** Width ÷ height of the picture as shown upright. */
    val uprightAspect: Float get() = if (rotation % 180 == 90) frameSize.height.toFloat() / frameSize.width else frameSize.width.toFloat() / frameSize.height

    fun stop() {
        closed = true
        runCatching { session?.close() }; session = null
        runCatching { device?.close() }; device = null
        runCatching { preview?.close() }; preview = null
        runCatching { still?.close() }; still = null
        runCatching { previewSurface?.release() }; previewSurface = null
        thread.quitSafely()
    }
}
