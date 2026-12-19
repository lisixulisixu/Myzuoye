package com.example.myzuoye.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.myzuoye.R
import com.example.myzuoye.transfer.QrImage
import kotlin.math.abs
import kotlin.math.max

/**
 * 真正的相机扫码页。
 *
 * 用平台 Camera2 + TextureView 做预览，ImageReader 拿 YUV 帧，
 * 只取 Y（亮度）平面交给 [QrAnalyzer] 用 ZXing 识别；识别成功后把原文
 * 通过 `EXTRA_RESULT` 返回给 [com.example.myzuoye.pair.QrPairFlow] 去解析连接。
 *
 * 权限：进入时申请 CAMERA；被拒绝时中间显示说明，页面上始终保留
 * 「从相册选二维码」作为兜底，不因权限把用户堵死。
 */
class QrScanActivity : AppCompatActivity() {

    private lateinit var preview: TextureView
    private lateinit var permissionBox: LinearLayout
    private lateinit var btnGrant: Button

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var previewSize: Size? = null
    private var sensorOrientation = 90

    /** 已经识别成功并准备返回，后续帧/重复回调一律忽略 */
    @Volatile
    private var done = false

    /** 上一帧开始分析的时刻，用于节流 */
    private var lastAnalyzeAt = 0L

    /** 是否已经被拒绝过一次（用于区分「再请求一次」和「去设置」） */
    private var permissionDeniedOnce = false

    // ------------------------------------------------------------------ 权限与相册

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                permissionDeniedOnce = false
                permissionBox.visibility = View.GONE
                if (preview.isAvailable) openCamera()
            } else {
                permissionDeniedOnce = true
                showPermissionBox()
            }
        }

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri == null) return@registerForActivityResult
            Toast.makeText(this, R.string.qr_decoding, Toast.LENGTH_SHORT).show()
            Thread {
                val text = runCatching { QrImage.decodeFromUri(applicationContext, uri) }.getOrNull()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (text.isNullOrBlank()) {
                        Toast.makeText(this, R.string.qr_not_found, Toast.LENGTH_SHORT).show()
                    } else {
                        deliver(text)
                    }
                }
            }.start()
        }

    // ------------------------------------------------------------------ 生命周期

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_scan)

        preview = findViewById(R.id.preview)
        permissionBox = findViewById(R.id.permissionBox)
        btnGrant = findViewById(R.id.btnGrant)

        preview.surfaceTextureListener = surfaceListener

        findViewById<View>(R.id.btnClose).setOnClickListener { finish() }
        findViewById<View>(R.id.btnAlbum).setOnClickListener {
            pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        btnGrant.setOnClickListener {
            if (hasCameraPermission()) return@setOnClickListener
            if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) && permissionDeniedOnce) {
                openAppSettings()
            } else {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }

        if (!hasCameraPermission()) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        // 从系统设置授权后回来：直接打开相机
        if (hasCameraPermission() && preview.isAvailable && cameraDevice == null) {
            permissionBox.visibility = View.GONE
            openCamera()
        }
    }

    override fun onPause() {
        closeCamera()
        super.onPause()
    }

    // ------------------------------------------------------------------ 相机

    private val surfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
            if (hasCameraPermission()) {
                openCamera()
            } else {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }

        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
            configureTransform(width, height)
        }

        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            closeCamera()
            return true
        }

        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
    }

    private val stateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            if (isFinishing || isDestroyed || done) {
                camera.close()
                return
            }
            cameraDevice = camera
            startPreview(camera)
        }

        override fun onDisconnected(camera: CameraDevice) {
            camera.close()
            if (cameraDevice === camera) cameraDevice = null
        }

        override fun onError(camera: CameraDevice, error: Int) {
            camera.close()
            if (cameraDevice === camera) cameraDevice = null
            toast(R.string.scan_camera_failed)
        }
    }

    private fun openCamera() {
        if (isFinishing || isDestroyed || cameraDevice != null || done) return
        if (!hasCameraPermission()) return
        val mgr = getSystemService(CameraManager::class.java) ?: return
        val id = runCatching { pickBackCamera(mgr) }.getOrNull()
        if (id == null) {
            toast(R.string.scan_camera_unavailable)
            return
        }
        val chars = runCatching { mgr.getCameraCharacteristics(id) }.getOrNull() ?: return
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(SurfaceTexture::class.java)
            ?: emptyArray()
        val size = chooseSize(sizes)
        previewSize = size

        if (!preview.isAvailable) return

        startCameraThread()
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ onImageReady() }, cameraHandler)

        runCatching {
            // 回调不带 handler：在主线程回调，和 TextureView 的生命周期同一个线程，少一层竞态
            mgr.openCamera(id, stateCallback, null)
        }.onFailure {
            toast(R.string.scan_camera_failed)
        }
        configureTransform(preview.width, preview.height)
    }

    private fun startPreview(camera: CameraDevice) {
        val texture = preview.surfaceTexture ?: return
        val size = previewSize ?: return
        val reader = imageReader ?: return
        texture.setDefaultBufferSize(size.width, size.height)
        val previewSurface = Surface(texture)

        val request = runCatching {
            camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }.build()
        }.getOrNull() ?: return

        runCatching {
            camera.createCaptureSession(
                listOf(previewSurface, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cameraDevice == null) return
                        captureSession = session
                        runCatching {
                            session.setRepeatingRequest(request, null, cameraHandler)
                        }.onFailure { toast(R.string.scan_camera_failed) }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        toast(R.string.scan_camera_failed)
                    }
                },
                null
            )
        }.onFailure { toast(R.string.scan_camera_failed) }
    }

    private fun closeCamera() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    private fun startCameraThread() {
        if (cameraThread != null) return
        val thread = HandlerThread("qr-scan").apply { start() }
        cameraThread = thread
        cameraHandler = Handler(thread.looper)
    }

    private fun pickBackCamera(mgr: CameraManager): String? {
        val ids = mgr.cameraIdList
        return ids.firstOrNull { id ->
            mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
    }

    /** 预览尺寸不用最大：720p 左右就够扫码，帧更小、分析更快、发热更低 */
    private fun chooseSize(sizes: Array<Size>): Size {
        if (sizes.isEmpty()) return Size(1280, 720)
        val maxPixels = 1920L * 1080
        val target = 1280L * 720
        return sizes.filter { it.width.toLong() * it.height <= maxPixels }
            .minByOrNull { abs(it.width.toLong() * it.height - target) }
            ?: sizes.minByOrNull { it.width.toLong() * it.height }
            ?: Size(1280, 720)
    }

    /**
     * 把横向的相机缓冲摆正铺满竖向的 TextureView。
     * 后摄 sensor 方向通常是 90°，直接铺会横躺，必须按 sensor 与屏幕方向之差旋转。
     */
    private fun configureTransform(viewWidth: Int, viewHeight: Int) {
        val size = previewSize ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val displayRotation = preview.display?.rotation ?: Surface.ROTATION_0
        val degrees = when (displayRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val rotation = (sensorOrientation - degrees + 360) % 360
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        val bufferRect = if (rotation == 90 || rotation == 270) {
            RectF(0f, 0f, size.height.toFloat(), size.width.toFloat())
        } else {
            RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())
        }
        val centerX = viewRect.centerX()
        val centerY = viewRect.centerY()
        bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
        val scale = max(viewHeight.toFloat() / size.height, viewWidth.toFloat() / size.width)
        matrix.postScale(scale, scale, centerX, centerY)
        matrix.postRotate(rotation.toFloat(), centerX, centerY)
        preview.setTransform(matrix)
    }

    // ------------------------------------------------------------------ 帧分析

    /** 在 cameraHandler 线程被调用：拿最新一帧的 Y 平面解码 */
    private fun onImageReady() {
        val reader = imageReader ?: return
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (done) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalyzeAt < ANALYZE_INTERVAL_MS) return
            lastAnalyzeAt = now

            val plane = image.planes[0]
            val w = image.width
            val h = image.height
            if (w <= 0 || h <= 0) return
            val y = readLuminance(plane.buffer, plane.rowStride, w, h) ?: return
            val text = QrAnalyzer.decodeY(y, w, h)
            if (!text.isNullOrBlank()) deliver(text)
        } finally {
            runCatching { image.close() }
        }
    }

    /**
     * 把 Y 平面按行拷成连续的 width*height 数组。
     *
     * 相机有些机型每行带 padding（rowStride > width），直接整块读会把行错位；
     * 与 width 相等的常见情况就一次读完。
     */
    private fun readLuminance(buffer: java.nio.ByteBuffer, rowStride: Int, w: Int, h: Int): ByteArray? {
        return runCatching {
            buffer.rewind()
            val out = ByteArray(w * h)
            if (rowStride == w) {
                buffer.get(out)
            } else {
                val row = ByteArray(w)
                for (r in 0 until h) {
                    buffer.position(r * rowStride)
                    buffer.get(row, 0, w)
                    System.arraycopy(row, 0, out, r * w, w)
                }
            }
            out
        }.getOrNull()
    }

    // ------------------------------------------------------------------ 结果与工具

    private fun deliver(text: String) {
        runOnUiThread {
            if (done || isFinishing || isDestroyed) return@runOnUiThread
            done = true
            setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT, text))
            finish()
        }
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun showPermissionBox() {
        permissionBox.visibility = View.VISIBLE
        val canAsk = !permissionDeniedOnce ||
            shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        btnGrant.setText(if (canAsk) R.string.scan_grant_permission else R.string.scan_open_settings)
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        }
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    companion object {
        /** 返回给调用方的二维码原文 */
        const val EXTRA_RESULT = "qr_text"

        /** 分析帧的最小间隔：ZXing 解一帧约几十毫秒，太频繁只会让预览掉帧、发热 */
        private const val ANALYZE_INTERVAL_MS = 180L
    }
}
