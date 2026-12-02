package br.com.viblio.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import br.com.centralcasa.ui.DisplayUi
import br.com.viblio.account.AvatarImagePrep

/**
 * Interactive circular avatar cropper: drag to pan, pinch or slide to zoom, double-tap to toggle zoom.
 * Produces an exact [AvatarImagePrep.AvatarCropSpec] matching the circular aperture pixel-for-pixel.
 */
object AvatarCropDialog {
    fun show(
        activity: Activity,
        ui: DisplayUi,
        bitmap: Bitmap,
        onConfirm: (AvatarImagePrep.AvatarCropSpec) -> Unit,
        onCancel: () -> Unit,
    ) {
        var confirmed = false
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(16))
            background = ui.pillShape(ui.background, 18, ui.galleryHairline(145))
        }

        root.addView(
            TextView(activity).apply {
                text = "Ajustar foto"
                textSize = 20f
                setTextColor(ui.text)
                typeface = Typeface.create("serif", Typeface.NORMAL)
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(14) },
        )

        val zoomSlider = SeekBar(activity).apply {
            max = 300
            progress = 0
        }
        ui.styleGallerySlider(zoomSlider, ui.accent, ui.galleryHairline(120))

        var syncingSlider = false
        val cropView = AvatarCropView(activity, bitmap, ui.accent, ui.dp(12).toFloat()) { newScale ->
            if (!syncingSlider) {
                syncingSlider = true
                zoomSlider.progress = (((newScale - AvatarImagePrep.MIN_CROP_SCALE) /
                    (AvatarImagePrep.MAX_CROP_SCALE - AvatarImagePrep.MIN_CROP_SCALE)) * 300f)
                    .toInt().coerceIn(0, 300)
                syncingSlider = false
            }
        }

        val maxBox = (activity.resources.displayMetrics.widthPixels - ui.dp(68)).coerceIn(ui.dp(220), ui.dp(320))
        root.addView(
            cropView,
            LinearLayout.LayoutParams(maxBox, maxBox).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = ui.dp(14)
            },
        )

        val zoomRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        zoomRow.addView(
            TextView(activity).apply {
                text = "−"
                textSize = 15f
                setTextColor(ui.muted)
                setPadding(ui.dp(4), 0, ui.dp(8), 0)
            },
            LinearLayout.LayoutParams(-2, -2),
        )
        zoomRow.addView(zoomSlider, LinearLayout.LayoutParams(0, ui.dp(32), 1f))
        zoomRow.addView(
            TextView(activity).apply {
                text = "+"
                textSize = 15f
                setTextColor(ui.muted)
                setPadding(ui.dp(8), 0, ui.dp(4), 0)
            },
            LinearLayout.LayoutParams(-2, -2),
        )
        root.addView(zoomRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(16) })

        zoomSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || syncingSlider) return
                val targetScale = AvatarImagePrep.MIN_CROP_SCALE +
                    (progress / 300f) * (AvatarImagePrep.MAX_CROP_SCALE - AvatarImagePrep.MIN_CROP_SCALE)
                cropView.setZoomScale(targetScale)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        actions.addView(
            TextView(activity).apply {
                text = "Cancelar"
                textSize = 13.5f
                setTextColor(ui.muted)
                setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
                background = ui.pillRipple(Color.TRANSPARENT, 16)
                isFocusable = true
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(8) },
        )
        actions.addView(
            TextView(activity).apply {
                text = "Usar foto"
                textSize = 13.5f
                setTextColor(ui.background)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(10))
                background = ui.pillRipple(ui.accent, 20, darkRipple = true)
                isFocusable = true
                setOnClickListener {
                    confirmed = true
                    val spec = cropView.currentCropSpec()
                    dialog.dismiss()
                    onConfirm(spec)
                }
            },
            LinearLayout.LayoutParams(-2, -2),
        )
        root.addView(actions, LinearLayout.LayoutParams(-1, -2))

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        dialog.setOnDismissListener {
            if (!confirmed) onCancel()
        }
        dialog.show()
    }
}

private class AvatarCropView(
    context: Context,
    private val bitmap: Bitmap,
    accentColor: Int,
    private val ringInsetPx: Float,
    private val onScaleChanged: (Float) -> Unit,
) : View(context) {
    private var spec = AvatarImagePrep.AvatarCropSpec()
    private var dragging = false
    private var lastX = 0f
    private var lastY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private val matrix = Matrix()
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8000000.toInt() }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density * 1.5f
        color = accentColor
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density * 0.75f
        color = 0x44FFFFFF
    }
    private val scrimPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val clipCircle = Path()

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val d = circleDiameter()
            if (d <= 0f) return false
            val oldScale = spec.scale
            val newScale = (oldScale * detector.scaleFactor).coerceIn(
                AvatarImagePrep.MIN_CROP_SCALE,
                AvatarImagePrep.MAX_CROP_SCALE,
            )
            if (newScale != oldScale) {
                val ratio = newScale / oldScale
                val cx = width / 2f
                val cy = height / 2f
                val focusNormX = (detector.focusX - cx) / d
                val focusNormY = (detector.focusY - cy) / d
                val nextOffX = focusNormX + (spec.normOffsetX - focusNormX) * ratio
                val nextOffY = focusNormY + (spec.normOffsetY - focusNormY) * ratio
                spec = AvatarImagePrep.clampCropSpec(
                    bitmap.width,
                    bitmap.height,
                    AvatarImagePrep.AvatarCropSpec(newScale, nextOffX, nextOffY),
                )
                onScaleChanged(spec.scale)
                invalidate()
            }
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val next = if (spec.scale > 1.35f) 1f else 2f
            spec = AvatarImagePrep.clampCropSpec(
                bitmap.width,
                bitmap.height,
                AvatarImagePrep.AvatarCropSpec(next, 0f, 0f),
            )
            onScaleChanged(spec.scale)
            invalidate()
            return true
        }
    })

    fun setZoomScale(newScale: Float) {
        val oldScale = spec.scale
        val clampedScale = newScale.coerceIn(AvatarImagePrep.MIN_CROP_SCALE, AvatarImagePrep.MAX_CROP_SCALE)
        val ratio = if (oldScale > 0f) clampedScale / oldScale else 1f
        spec = AvatarImagePrep.clampCropSpec(
            bitmap.width,
            bitmap.height,
            AvatarImagePrep.AvatarCropSpec(clampedScale, spec.normOffsetX * ratio, spec.normOffsetY * ratio),
        )
        invalidate()
    }

    fun currentCropSpec(): AvatarImagePrep.AvatarCropSpec =
        AvatarImagePrep.clampCropSpec(bitmap.width, bitmap.height, spec)

    private fun circleDiameter(): Float =
        (minOf(width, height).toFloat() - ringInsetPx * 2f).coerceAtLeast(1f)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap.isRecycled) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                activePointerId = event.getPointerId(0)
                lastX = event.x
                lastY = event.y
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val x = event.getX(idx)
                        val y = event.getY(idx)
                        val d = circleDiameter()
                        if (d > 0f) {
                            val dx = (x - lastX) / d
                            val dy = (y - lastY) / d
                            spec = AvatarImagePrep.clampCropSpec(
                                bitmap.width,
                                bitmap.height,
                                spec.copy(
                                    normOffsetX = spec.normOffsetX + dx,
                                    normOffsetY = spec.normOffsetY + dy,
                                ),
                            )
                            invalidate()
                        }
                        lastX = x
                        lastY = y
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val upIdx = event.actionIndex
                if (event.getPointerId(upIdx) == activePointerId) {
                    val newIdx = if (upIdx == 0) 1 else 0
                    if (newIdx < event.pointerCount) {
                        activePointerId = event.getPointerId(newIdx)
                        lastX = event.getX(newIdx)
                        lastY = event.getY(newIdx)
                    } else {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bitmap.isRecycled || width <= 0 || height <= 0) return

        val cx = width / 2f
        val cy = height / 2f
        val d = circleDiameter()
        val radius = d / 2f
        val minSide = minOf(bitmap.width, bitmap.height).coerceAtLeast(1).toFloat()
        val drawScale = (d * spec.scale) / minSide

        canvas.drawColor(0xFF0A0D10.toInt())

        matrix.reset()
        matrix.postTranslate(-bitmap.width / 2f, -bitmap.height / 2f)
        matrix.postScale(drawScale, drawScale)
        matrix.postTranslate(cx + spec.normOffsetX * d, cy + spec.normOffsetY * d)
        canvas.drawBitmap(bitmap, matrix, bmpPaint)

        // Subtle alignment guides inside circle while actively adjusting
        if (dragging || scaleDetector.isInProgress) {
            clipCircle.reset()
            clipCircle.addCircle(cx, cy, radius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipCircle)
            val third = d / 3f
            val left = cx - radius
            val top = cy - radius
            canvas.drawLine(left + third, top, left + third, top + d, guidePaint)
            canvas.drawLine(left + third * 2f, top, left + third * 2f, top + d, guidePaint)
            canvas.drawLine(left, top + third, left + d, top + third, guidePaint)
            canvas.drawLine(left, top + third * 2f, left + d, top + third * 2f, guidePaint)
            canvas.restore()
        }

        // Dimmed outer scrim with crisp circular hole
        scrimPath.reset()
        scrimPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        scrimPath.addCircle(cx, cy, radius, Path.Direction.CW)
        canvas.drawPath(scrimPath, scrimPaint)

        // Crisp accent ring around circular aperture
        canvas.drawCircle(cx, cy, radius, ringPaint)
    }
}
