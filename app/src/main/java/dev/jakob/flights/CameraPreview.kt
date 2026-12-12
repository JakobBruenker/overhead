package dev.jakob.flights

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import kotlin.math.abs
import kotlin.math.max

/**
 * Back-camera preview on a TextureView, center-cropped to fill it. Reports the
 * lens focal length in screen pixels, which is what the overlay needs to place
 * an aircraft at the right spot on the picture.
 */
class CameraPreview(
    private val context: Context,
    private val view: TextureView,
    private val onFocalPx: (Float) -> Unit,
) {
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null

    private val listener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = open()
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
        override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    }

    fun start() {
        thread = HandlerThread("camera").also { it.start() }
        handler = Handler(thread!!.looper)
        view.surfaceTextureListener = listener
        if (view.isAvailable) open()
    }

    fun stop() {
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        session = null
        device = null
        thread?.quitSafely()
        thread = null
        handler = null
    }

    @SuppressLint("MissingPermission")
    private fun open() {
        if (handler == null || device != null) return
        val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = mgr.cameraIdList.firstOrNull {
            mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: mgr.cameraIdList.firstOrNull() ?: return
        val ch = mgr.getCameraCharacteristics(id)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        val sizes = map.getOutputSizes(SurfaceTexture::class.java)
        val size = choosePreviewSize(sizes)

        computeFocal(ch, size)

        mgr.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                device = d
                startSession(d, size)
            }
            override fun onDisconnected(d: CameraDevice) { d.close(); device = null }
            override fun onError(d: CameraDevice, error: Int) { d.close(); device = null }
        }, handler)
    }

    /** Prefer a 4:3 stream (the full sensor on almost every phone) around 1440 px wide. */
    private fun choosePreviewSize(sizes: Array<Size>): Size {
        val fourThree = sizes.filter { abs(it.width * 3 - it.height * 4) < 8 && it.width <= 1920 }
        val pool = fourThree.ifEmpty { sizes.filter { it.width <= 1920 } }.ifEmpty { sizes.toList() }
        return pool.minBy { abs(it.width - 1440) }
    }

    private fun computeFocal(ch: CameraCharacteristics, size: Size) {
        val phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val active = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        view.post {
            val vw = view.width.toFloat()
            val vh = view.height.toFloat()
            if (vw == 0f || vh == 0f) return@post
            // Sensor is landscape; in a portrait UI the stream's width runs down the screen.
            val pw = size.width.toFloat()
            val ph = size.height.toFloat()
            val scale = max(vw / ph, vh / pw)
            view.setTransform(Matrix().apply {
                setScale(scale * ph / vw, scale * pw / vh, vw / 2, vh / 2)
            })

            val fPreviewPx = if (phys != null && focal != null && active != null) {
                val sensorAspect = active.width().toFloat() / active.height()
                val streamAspect = pw / ph
                // Width of the sensor (mm) that this stream actually covers.
                val coveredMm = if (streamAspect >= sensorAspect) phys.width
                    else phys.height * streamAspect
                focal / (coveredMm / pw)
            } else {
                // Typical phone main camera: ~66° across the long side.
                (pw / 2) / Math.tan(Math.toRadians(33.0)).toFloat()
            }
            onFocalPx(fPreviewPx * scale)
        }
    }

    private fun startSession(d: CameraDevice, size: Size) {
        val st = view.surfaceTexture ?: return
        st.setDefaultBufferSize(size.width, size.height)
        val surface = Surface(st)
        @Suppress("DEPRECATION")
        d.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                session = s
                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(surface)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    // Stay at the widest zoom so the focal length we computed holds.
                    set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                }
                try { s.setRepeatingRequest(req.build(), null, handler) } catch (_: Exception) {}
            }
            override fun onConfigureFailed(s: CameraCaptureSession) {}
        }, handler)
    }
}
