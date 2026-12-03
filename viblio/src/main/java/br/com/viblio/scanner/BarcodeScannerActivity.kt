@file:Suppress("DEPRECATION")
package br.com.viblio.scanner

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Camera
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import br.com.centralcasa.ui.DisplayUi
import br.com.viblio.account.AvatarImagePrep
import br.com.viblio.ui.GalleryPicker
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Internal ISBN reader tuned for low-quality and fixed-focus cameras:
 * high-res preview, hardware zoom (chips + pinch), tap-to-focus with metering,
 * multi-pass deblurring, high-res in-memory still capture, and gallery fallback.
 * Camera lifetime is strictly limited to this foreground screen; no images are saved.
 */
class BarcodeScannerActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var ui: DisplayUi
    private lateinit var preview: SurfaceView
    private lateinit var stage: FrameLayout
    private lateinit var overlay: ScannerOverlayView
    private lateinit var status: TextView
    private lateinit var light: TextView
    private lateinit var zoomBar: LinearLayout
    private lateinit var captureBtn: TextView
    private var camera: Camera? = null
    private var displayOrientation = 90
    private var previewSize: Camera.Size? = null
    private var previewBounds = RectF()
    private var resumed = false
    private var ready = false
    private var epoch = 0
    private var galleryEpoch = 0
    private var lastFrame = 0L
    private var torch = false
    private var selectedZoomFactor = 1.0f
    private var currentZoomIndex = 0
    private var maxZoomIndex = 0
    private var zoomRatios: List<Int> = emptyList()
    private var continuousFocusMode: String? = null
    private val busy = AtomicBoolean(false)
    private val capturing = AtomicBoolean(false)
    private val frameCounter = AtomicInteger(0)
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val decoder = BarcodeDecoder()

    private val scaleDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (zoomRatios.size < 2 || capturing.get()) return false
                val maxRatio = (zoomRatios.maxOrNull() ?: 100) / 100f
                val next = (selectedZoomFactor * detector.scaleFactor).coerceIn(1.0f, maxRatio.coerceAtMost(4.0f))
                if (abs(next - selectedZoomFactor) >= 0.04f) {
                    applyZoomFactor(next, updateChips = true)
                }
                return true
            }
        })
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = DisplayUi(this)

        val root = ui.column().apply {
            setBackgroundColor(ui.background)
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
        }

        val header = ui.row().apply { gravity = Gravity.CENTER_VERTICAL }
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) })
        ui.icon(header, "back", "Voltar à busca", 44) { finish() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = -ui.dp(8)
        }
        header.addView(
            TextView(this).apply {
                text = "Ler ISBN"
                textSize = 23f
                setTextColor(ui.text)
                typeface = Typeface.create("serif", Typeface.NORMAL)
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(4) },
        )
        light = TextView(this).apply {
            text = "Lanterna"
            textSize = 12.5f
            setTextColor(ui.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
            background = ui.pillRipple(ui.tint(ui.accent, 28), 18, ui.tint(ui.accent, 110))
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { toggleTorch() }
        }
        header.addView(light, LinearLayout.LayoutParams(-2, -2))

        stage = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            background = ui.pillShape(Color.BLACK, 14)
            clipToOutline = true
        }
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        preview = SurfaceView(this)
        stage.addView(preview, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        preview.holder.addCallback(this)

        overlay = ScannerOverlayView(this, ui.accent, ui.dp(138).toFloat(), ui.dp(22).toFloat())
        stage.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        zoomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6))
        }
        stage.addView(
            zoomBar,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = ui.dp(12)
            },
        )

        var downX = 0f
        var downY = 0f
        var downMs = 0L
        var pinched = false
        stage.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (scaleDetector.isInProgress) pinched = true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downMs = SystemClock.elapsedRealtime()
                    pinched = false
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.x - downX) + abs(event.y - downY)
                    val elapsed = SystemClock.elapsedRealtime() - downMs
                    if (!pinched && moved < ui.dp(18) && elapsed < 350) {
                        tapToFocus(event.x, event.y)
                    }
                }
            }
            true
        }

        status = TextView(this).apply {
            text = "Aponte para o código de barras. Toque na tela para focar."
            textSize = 12.5f
            setTextColor(ui.muted)
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(12), 0, ui.dp(10))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(actions, LinearLayout.LayoutParams(-1, -2))

        fun addBottomAction(label: String, primary: Boolean, marginEndDp: Int, onClick: () -> Unit): TextView {
            val btn = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(if (primary) ui.background else ui.text)
                typeface = Typeface.create(if (primary) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
                background = if (primary) {
                    ui.pillRipple(ui.accent, 22, darkRipple = true)
                } else {
                    ui.pillRipple(ui.surface, 22, ui.galleryHairline(145))
                }
                isFocusable = true
                setOnClickListener { onClick() }
            }
            actions.addView(
                btn,
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (marginEndDp > 0) marginEnd = ui.dp(marginEndDp)
                },
            )
            return btn
        }

        captureBtn = addBottomAction("Ler foto", primary = true, marginEndDp = 8) { captureHighResAndDecode() }
        addBottomAction("Galeria", primary = false, marginEndDp = 8) { pickFromGallery() }
        addBottomAction("Digitar", primary = false, marginEndDp = 0) { finish() }

        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, i ->
            v.setPadding(
                ui.dp(16) + i.systemWindowInsetLeft,
                ui.dp(12) + i.systemWindowInsetTop,
                ui.dp(16) + i.systemWindowInsetRight,
                ui.dp(14) + i.systemWindowInsetBottom,
            )
            i.consumeSystemWindowInsets()
        }
        root.requestApplyInsets()

        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        open()
    }

    override fun onPause() {
        resumed = false
        release()
        super.onPause()
    }

    override fun onDestroy() {
        release()
        worker.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == REQ_CAMERA) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) open()
            else status.text = "Permita a câmera, escolha da galeria ou digite o ISBN."
        }
    }

    @Deprecated("Gallery result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_GALLERY) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        decodeFromGalleryUri(uri)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        ready = true
        open()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        ready = false
        release()
    }

    private fun open() {
        if (!resumed || !ready || camera != null) return
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        try {
            val id = (0 until Camera.getNumberOfCameras()).firstOrNull {
                Camera.CameraInfo().let { info ->
                    Camera.getCameraInfo(it, info)
                    info.facing == Camera.CameraInfo.CAMERA_FACING_BACK
                }
            } ?: 0
            val info = Camera.CameraInfo().also { Camera.getCameraInfo(id, it) }
            val device = Camera.open(id)
            camera = device
            val params = device.parameters

            // Target 1280x720..1920x1080 so low-end lenses get 2.5-4x more pixels per barcode bar.
            val size = pickBestPreviewSize(params.supportedPreviewSizes)
                ?: error("Preview unavailable")
            previewSize = size
            params.setPreviewSize(size.width, size.height)
            params.previewFormat = ImageFormat.NV21

            // Configure high-res JPEG picture size for the "Ler foto" rescue button.
            val picSize = params.supportedPictureSizes
                ?.filter { it.width.toLong() * it.height <= 2560L * 1920L }
                ?.maxByOrNull { it.width.toLong() * it.height }
                ?: params.supportedPictureSizes?.minByOrNull { it.width.toLong() * it.height }
            if (picSize != null) {
                params.setPictureSize(picSize.width, picSize.height)
                params.pictureFormat = ImageFormat.JPEG
                params.jpegQuality = 92
            }

            val focusModes = params.supportedFocusModes.orEmpty()
            continuousFocusMode = when {
                Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in focusModes -> Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO in focusModes -> Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO
                else -> null
            }
            val chosenFocus = continuousFocusMode
                ?: if (Camera.Parameters.FOCUS_MODE_MACRO in focusModes) Camera.Parameters.FOCUS_MODE_MACRO
                else if (Camera.Parameters.FOCUS_MODE_AUTO in focusModes) Camera.Parameters.FOCUS_MODE_AUTO
                else null
            if (chosenFocus != null) params.focusMode = chosenFocus

            // Center focus & exposure metering on the barcode guide window.
            applyCenterAreas(params)

            // Setup hardware zoom if supported.
            if (params.isZoomSupported && !params.zoomRatios.isNullOrEmpty()) {
                zoomRatios = params.zoomRatios
                maxZoomIndex = params.maxZoom
                currentZoomIndex = zoomIndexForFactor(selectedZoomFactor)
                params.zoom = currentZoomIndex
            } else {
                zoomRatios = emptyList()
                maxZoomIndex = 0
                currentZoomIndex = 0
            }

            val degrees = when (windowManager.defaultDisplay.rotation) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
            displayOrientation = if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
                (360 - (info.orientation + degrees) % 360) % 360
            } else {
                (info.orientation - degrees + 360) % 360
            }
            runCatching { params.setRotation(displayOrientation) }

            if (torch && params.supportedFlashModes?.contains(Camera.Parameters.FLASH_MODE_TORCH) == true) {
                params.flashMode = Camera.Parameters.FLASH_MODE_TORCH
            }

            device.parameters = params
            device.setDisplayOrientation(displayOrientation)
            setupZoomChips()

            stage.post {
                if (camera === device && stage.width > 0 && stage.height > 0) {
                    val w = if (displayOrientation % 180 == 0) size.width else size.height
                    val h = if (displayOrientation % 180 == 0) size.height else size.width
                    val scale = maxOf(stage.width.toFloat() / w, stage.height.toFloat() / h)
                    val pw = (w * scale).roundToInt()
                    val ph = (h * scale).roundToInt()
                    val left = (stage.width - pw) / 2f
                    val top = (stage.height - ph) / 2f
                    previewBounds.set(left, top, left + pw, top + ph)
                    preview.layoutParams = FrameLayout.LayoutParams(pw, ph, Gravity.CENTER)
                }
            }

            val supportsTorch = params.supportedFlashModes?.contains(Camera.Parameters.FLASH_MODE_TORCH) == true
            light.visibility = if (supportsTorch) View.VISIBLE else View.GONE
            light.text = if (torch) "Apagar" else "Lanterna"

            device.setPreviewDisplay(preview.holder)
            val generation = ++epoch
            val frameLen = size.width * size.height
            device.setPreviewCallbackWithBuffer { data, owner ->
                val now = SystemClock.elapsedRealtime()
                if (data != null &&
                    resumed &&
                    !capturing.get() &&
                    !worker.isShutdown &&
                    camera === owner &&
                    now - lastFrame >= FRAME_INTERVAL_MS &&
                    data.size >= frameLen &&
                    busy.compareAndSet(false, true)
                ) {
                    lastFrame = now
                    val frame = data.copyOf(frameLen)
                    val heavy = (frameCounter.incrementAndGet() % 2 == 0)
                    val submitted = runCatching {
                        worker.execute {
                            val isbn = runCatching { decoder.decode(frame, size.width, size.height, heavy = heavy) }.getOrNull()
                            busy.set(false)
                            if (isbn != null) {
                                handler.post { deliverIsbn(isbn, generation) }
                            }
                        }
                    }.isSuccess
                    if (!submitted) busy.set(false)
                }
                if (camera === owner) runCatching { owner.addCallbackBuffer(data) }
            }
            repeat(2) { device.addCallbackBuffer(ByteArray(size.width * size.height * 3 / 2)) }
            device.startPreview()

            // Trigger periodic gentle refocus so stuck cameras recover automatically.
            handler.removeCallbacks(periodicRefocus)
            handler.postDelayed(periodicRefocus, if (continuousFocusMode == null) 1400L else 3500L)
        } catch (_: Exception) {
            release()
            status.text = "Não foi possível abrir a câmera. Use Galeria ou digite o ISBN."
        }
    }

    private fun pickBestPreviewSize(sizes: List<Camera.Size>?): Camera.Size? {
        if (sizes.isNullOrEmpty()) return null
        val bounded = sizes.filter {
            it.width in 320..1920 && it.height in 240..1920 && it.width.toLong() * it.height <= 1920L * 1080L
        }
        val pool = if (bounded.isNotEmpty()) bounded else sizes
        // Prefer HD/FullHD (~1280x720 to 1920x1080) for sharp 1D barcode bars.
        val hd = pool.filter { it.width.toLong() * it.height >= 1280L * 720L }
        if (hd.isNotEmpty()) {
            return hd.minByOrNull { abs(it.width.toLong() * it.height - 1280L * 720L) }
        }
        return pool.maxByOrNull { it.width.toLong() * it.height }
    }

    private fun applyCenterAreas(params: Camera.Parameters) {
        val rect = Rect(-450, -240, 450, 240)
        runCatching {
            if (params.maxNumFocusAreas > 0) params.focusAreas = listOf(Camera.Area(rect, 900))
        }
        runCatching {
            if (params.maxNumMeteringAreas > 0) params.meteringAreas = listOf(Camera.Area(rect, 900))
        }
    }

    private fun setupZoomChips() {
        zoomBar.removeAllViews()
        if (zoomRatios.size < 2) {
            zoomBar.visibility = View.GONE
            return
        }
        val maxRatio = (zoomRatios.maxOrNull() ?: 100) / 100f
        val factors = listOf(1.0f, 1.5f, 2.0f, 3.0f).filter { it <= maxRatio + 0.08f }
        if (factors.size < 2) {
            zoomBar.visibility = View.GONE
            return
        }
        zoomBar.visibility = View.VISIBLE
        factors.forEach { factor ->
            val label = when {
                abs(factor - 1.5f) < 0.05f -> "1,5×"
                else -> "${factor.toInt()}×"
            }
            val selected = abs(factor - selectedZoomFactor) < 0.15f
            val chip = TextView(this).apply {
                text = label
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(if (selected) ui.background else Color.WHITE)
                typeface = Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                background = ui.pillRipple(
                    if (selected) ui.accent else 0x88101417.toInt(),
                    16,
                    if (selected) Color.TRANSPARENT else 0x55FFFFFF,
                    darkRipple = selected,
                )
                setPadding(ui.dp(11), ui.dp(5), ui.dp(11), ui.dp(5))
                isFocusable = true
                setOnClickListener { applyZoomFactor(factor, updateChips = true) }
            }
            zoomBar.addView(chip, LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = ui.dp(4)
                marginEnd = ui.dp(4)
            })
        }
    }

    private fun zoomIndexForFactor(factor: Float): Int {
        if (zoomRatios.isEmpty()) return 0
        val target = (factor * 100f).roundToInt()
        return zoomRatios.indices.minByOrNull { abs(zoomRatios[it] - target) }?.coerceIn(0, maxZoomIndex) ?: 0
    }

    private fun applyZoomFactor(factor: Float, updateChips: Boolean) {
        val device = camera ?: return
        if (zoomRatios.isEmpty()) return
        val idx = zoomIndexForFactor(factor)
        selectedZoomFactor = zoomRatios[idx] / 100f
        if (idx != currentZoomIndex) {
            runCatching {
                val p = device.parameters
                if (p.isZoomSupported) {
                    p.zoom = idx
                    device.parameters = p
                    currentZoomIndex = idx
                }
            }
        }
        if (updateChips) setupZoomChips()
    }

    private fun tapToFocus(x: Float, y: Float) {
        val device = camera ?: return
        if (capturing.get()) return
        overlay.showFocusRing(x, y)
        runCatching {
            device.cancelAutoFocus()
            val p = device.parameters
            val focusRect = mapTapToCameraArea(x, y)
            if (focusRect != null) {
                if (p.maxNumFocusAreas > 0) p.focusAreas = listOf(Camera.Area(focusRect, 1000))
                if (p.maxNumMeteringAreas > 0) p.meteringAreas = listOf(Camera.Area(focusRect, 1000))
            }
            val modes = p.supportedFocusModes.orEmpty()
            if (Camera.Parameters.FOCUS_MODE_AUTO in modes) {
                p.focusMode = Camera.Parameters.FOCUS_MODE_AUTO
            } else if (Camera.Parameters.FOCUS_MODE_MACRO in modes) {
                p.focusMode = Camera.Parameters.FOCUS_MODE_MACRO
            }
            device.parameters = p
            device.autoFocus { _, _ ->
                if (resumed && camera === device && !capturing.get()) {
                    handler.removeCallbacks(restoreContinuousFocus)
                    handler.postDelayed(restoreContinuousFocus, 2400L)
                }
            }
        }
    }

    private fun mapTapToCameraArea(tapX: Float, tapY: Float): Rect? {
        val w = previewBounds.width().takeIf { it > 0f } ?: stage.width.toFloat()
        val h = previewBounds.height().takeIf { it > 0f } ?: stage.height.toFloat()
        if (w <= 0f || h <= 0f) return null
        val nx = ((tapX - previewBounds.left) / w).coerceIn(0f, 1f)
        val ny = ((tapY - previewBounds.top) / h).coerceIn(0f, 1f)
        // Map normalized portrait display coords to Camera1 sensor [-1000..1000].
        val (sx, sy) = when (displayOrientation) {
            90 -> ny to (1f - nx)
            180 -> (1f - nx) to (1f - ny)
            270 -> (1f - ny) to nx
            else -> nx to ny
        }
        val cx = (sx * 2000f - 1000f).roundToInt()
        val cy = (sy * 2000f - 1000f).roundToInt()
        val half = 160
        return Rect(
            (cx - half).coerceIn(-1000, 1000 - half),
            (cy - half).coerceIn(-1000, 1000 - half),
            (cx + half).coerceIn(-1000 + half, 1000),
            (cy + half).coerceIn(-1000 + half, 1000),
        )
    }

    private val restoreContinuousFocus = Runnable {
        val device = camera ?: return@Runnable
        val mode = continuousFocusMode ?: return@Runnable
        if (!resumed || capturing.get()) return@Runnable
        runCatching {
            device.cancelAutoFocus()
            val p = device.parameters
            p.focusMode = mode
            applyCenterAreas(p)
            device.parameters = p
        }
    }

    private val periodicRefocus: Runnable = Runnable {
        val device = camera ?: return@Runnable
        if (!resumed || capturing.get()) return@Runnable
        runCatching {
            if (continuousFocusMode == null) {
                device.autoFocus { _, _ ->
                    if (resumed && camera === device && !capturing.get()) {
                        handler.postDelayed(periodicRefocus, 2000L)
                    }
                }
            } else {
                device.autoFocus { _, _ ->
                    if (resumed && camera === device && !capturing.get()) {
                        handler.removeCallbacks(restoreContinuousFocus)
                        handler.postDelayed(restoreContinuousFocus, 1800L)
                        handler.postDelayed(periodicRefocus, 4500L)
                    }
                }
            }
        }
    }

    /** Takes an in-memory high-res JPEG photo (much sharper than preview on budget phones) and decodes ISBN locally. */
    private fun captureHighResAndDecode() {
        val device = camera
        if (device == null || !resumed) {
            status.text = "Câmera indisponível. Use Galeria ou digite o ISBN."
            return
        }
        if (!capturing.compareAndSet(false, true)) return
        val generation = epoch
        captureBtn.isEnabled = false
        status.text = "Capturando em alta resolução…"
        handler.removeCallbacks(periodicRefocus)
        handler.removeCallbacks(restoreContinuousFocus)

        val shoot = {
            runCatching {
                device.takePicture(null, null) { jpeg, owner ->
                    if (camera !== owner || generation != epoch || worker.isShutdown) {
                        capturing.set(false)
                        captureBtn.isEnabled = true
                        return@takePicture
                    }
                    status.text = "Lendo código de barras…"
                    worker.execute {
                        val isbn = runCatching { decodeJpegBytes(jpeg) }.getOrNull()
                        handler.post {
                            if (isbn != null) {
                                deliverIsbn(isbn, generation)
                            } else {
                                capturing.set(false)
                                captureBtn.isEnabled = true
                                if (resumed && camera === owner && generation == epoch) {
                                    status.text = "Não reconhecido. Aproxime, use zoom 2× ou escolha da Galeria."
                                    runCatching { owner.startPreview() }
                                    handler.postDelayed(restoreContinuousFocus, 400L)
                                    handler.postDelayed(periodicRefocus, 3500L)
                                }
                            }
                        }
                    }
                }
            }.onFailure {
                capturing.set(false)
                captureBtn.isEnabled = true
                status.text = "Não foi possível capturar. Tente focar ou use Galeria."
                runCatching { device.startPreview() }
            }
        }

        // Try autofocus before shooting, with a bounded timeout so fixed-focus cameras shoot immediately.
        var shot = false
        val fallback = Runnable {
            if (!shot && resumed && camera === device && generation == epoch) {
                shot = true
                shoot()
            }
        }
        handler.postDelayed(fallback, 1100L)
        runCatching {
            device.autoFocus { _, _ ->
                handler.removeCallbacks(fallback)
                if (!shot && resumed && camera === device && generation == epoch) {
                    shot = true
                    shoot()
                }
            }
        }.onFailure {
            handler.removeCallbacks(fallback)
            if (!shot) {
                shot = true
                shoot()
            }
        }
    }

    private fun decodeJpegBytes(jpeg: ByteArray?): String? {
        if (jpeg == null || jpeg.isEmpty() || jpeg.size > AvatarImagePrep.MAX_SOURCE_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = AvatarImagePrep.computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide = 1600)
        val bmp = BitmapFactory.decodeByteArray(
            jpeg,
            0,
            jpeg.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null
        return try {
            decoder.decodeBitmap(bmp)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun pickFromGallery() {
        if (!GalleryPicker.pickImage(this, REQ_GALLERY)) {
            status.text = "Não foi possível abrir a galeria."
        }
    }

    private fun decodeFromGalleryUri(uri: Uri) {
        if (worker.isShutdown) return
        val gEpoch = ++galleryEpoch
        status.text = "Lendo imagem da galeria…"
        worker.execute {
            val isbn = runCatching {
                val bmp = decodeGalleryBarcodeBitmap(uri) ?: return@runCatching null
                try {
                    decoder.decodeBitmap(bmp)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }.getOrNull()
            handler.post {
                if (gEpoch != galleryEpoch || isFinishing || isDestroyed) return@post
                if (isbn != null) {
                    finishWithIsbn(isbn)
                } else {
                    status.text = "Nenhum ISBN encontrado na imagem escolhida."
                }
            }
        }
    }

    private fun decodeGalleryBarcodeBitmap(uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val src = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val (tw, th) = AvatarImagePrep.computeTargetDimensions(info.size.width, info.size.height, maxSide = 1600)
                    if (tw != info.size.width || th != info.size.height) dec.setTargetSize(tw, th)
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        val raw = runCatching {
            contentResolver.openInputStream(uri)?.let { AvatarImagePrep.readBoundedBytes(it) }
        }.getOrNull() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = AvatarImagePrep.computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide = 1600)
        return BitmapFactory.decodeByteArray(
            raw,
            0,
            raw.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        )
    }

    private fun deliverIsbn(isbn: String, generation: Int) {
        if (generation != epoch || isFinishing || isDestroyed) return
        finishWithIsbn(isbn)
    }

    private fun finishWithIsbn(isbn: String) {
        if (isFinishing || isDestroyed) return
        runCatching {
            stage.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
            )
        }
        setResult(RESULT_OK, Intent().putExtra("isbn", isbn))
        finish()
    }

    private fun toggleTorch() {
        val device = camera ?: return
        runCatching {
            val p = device.parameters
            torch = !torch
            p.flashMode = if (torch) Camera.Parameters.FLASH_MODE_TORCH else Camera.Parameters.FLASH_MODE_OFF
            device.parameters = p
            light.text = if (torch) "Apagar" else "Lanterna"
        }
    }

    private fun release() {
        epoch++
        capturing.set(false)
        handler.removeCallbacks(periodicRefocus)
        handler.removeCallbacks(restoreContinuousFocus)
        val device = camera
        camera = null
        runCatching { device?.setPreviewCallbackWithBuffer(null); device?.stopPreview() }
        runCatching { device?.release() }
    }

    private companion object {
        const val REQ_CAMERA = 1
        const val REQ_GALLERY = 921
        const val FRAME_INTERVAL_MS = 90L
    }
}

/** Editorial viewfinder mask with crisp corner brackets and a fading tap-to-focus ring. */
private class ScannerOverlayView(
    context: Context,
    accentColor: Int,
    private val guideHeightPx: Float,
    private val sideMarginPx: Float,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8A000000.toInt() }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 2.5f
        strokeCap = Paint.Cap.ROUND
        color = accentColor
    }
    private val centerLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1f
        color = (accentColor and 0x00FFFFFF) or 0x70000000
    }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.6f
        color = accentColor
    }
    private val scrimPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val boxRect = RectF()
    private var focusX = -1f
    private var focusY = -1f
    private var focusUntilMs = 0L
    private val clearFocus = Runnable {
        focusX = -1f
        invalidate()
    }

    fun showFocusRing(x: Float, y: Float) {
        focusX = x
        focusY = y
        focusUntilMs = SystemClock.elapsedRealtime() + 800L
        removeCallbacks(clearFocus)
        postDelayed(clearFocus, 820L)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val left = sideMarginPx
        val right = (width - sideMarginPx).coerceAtLeast(left + 60f)
        val top = (height - guideHeightPx) / 2f
        val bottom = top + guideHeightPx
        val radius = density * 10f
        boxRect.set(left, top, right, bottom)

        scrimPath.reset()
        scrimPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        scrimPath.addRoundRect(boxRect, radius, radius, Path.Direction.CW)
        canvas.drawPath(scrimPath, scrimPaint)

        // Subtle horizontal aiming guide across the barcode window
        val cy = (top + bottom) / 2f
        canvas.drawLine(left + density * 12f, cy, right - density * 12f, cy, centerLinePaint)

        // Crisp editorial corner brackets
        val arm = density * 20f
        // Top-left
        canvas.drawLine(left, top + arm, left, top, cornerPaint)
        canvas.drawLine(left, top, left + arm, top, cornerPaint)
        // Top-right
        canvas.drawLine(right - arm, top, right, top, cornerPaint)
        canvas.drawLine(right, top, right, top + arm, cornerPaint)
        // Bottom-left
        canvas.drawLine(left, bottom - arm, left, bottom, cornerPaint)
        canvas.drawLine(left, bottom, left + arm, bottom, cornerPaint)
        // Bottom-right
        canvas.drawLine(right - arm, bottom, right, bottom, cornerPaint)
        canvas.drawLine(right, bottom - arm, right, bottom, cornerPaint)

        if (focusX >= 0f && SystemClock.elapsedRealtime() < focusUntilMs) {
            canvas.drawCircle(focusX, focusY, density * 26f, focusPaint)
        }
    }
}
