package br.com.viblio.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * Decodes, orientates, crops (default center or user circular selection), and compresses
 * a gallery image into a bounded square EXIF-stripped JPEG ready for PUT /v1/me/avatar.
 */
object AvatarImagePrep {
    const val MAX_SOURCE_BYTES = 24 * 1024 * 1024
    const val MAX_DECODE_SIDE = 1024
    const val MIN_AVATAR_SIDE = 64
    const val MAX_AVATAR_SIDE = 512
    const val MIN_CROP_SCALE = 1f
    const val MAX_CROP_SCALE = 4f

    data class SquareCrop(val left: Int, val top: Int, val side: Int)

    /**
     * Normalized circular crop state:
     * - [scale] in 1f..4f where 1f fits the image's smaller side to the circle diameter.
     * - [normOffsetX]/[normOffsetY] shift of the image center relative to the circle diameter.
     */
    data class AvatarCropSpec(
        val scale: Float = 1f,
        val normOffsetX: Float = 0f,
        val normOffsetY: Float = 0f,
    )

    fun computeSampleSize(width: Int, height: Int, maxSide: Int = MAX_DECODE_SIDE): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        var sample = 1
        val largest = maxOf(width, height)
        while (largest / (sample * 2) >= maxSide) {
            sample *= 2
        }
        return sample
    }

    fun computeTargetDimensions(width: Int, height: Int, maxSide: Int = MAX_DECODE_SIDE): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1 to 1
        val largest = maxOf(width, height)
        if (largest <= maxSide) return width to height
        val scale = maxSide.toDouble() / largest.toDouble()
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        return w to h
    }

    fun computeSquareCrop(width: Int, height: Int): SquareCrop {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val side = minOf(w, h)
        return SquareCrop(left = (w - side) / 2, top = (h - side) / 2, side = side)
    }

    fun clampCropSpec(imgWidth: Int, imgHeight: Int, spec: AvatarCropSpec): AvatarCropSpec {
        val w = imgWidth.coerceAtLeast(1).toFloat()
        val h = imgHeight.coerceAtLeast(1).toFloat()
        val minSide = minOf(w, h)
        val s = spec.scale.coerceIn(MIN_CROP_SCALE, MAX_CROP_SCALE)
        val maxX = ((w * s / minSide - 1f) / 2f).coerceAtLeast(0f)
        val maxY = ((h * s / minSide - 1f) / 2f).coerceAtLeast(0f)
        return AvatarCropSpec(
            scale = s,
            normOffsetX = spec.normOffsetX.coerceIn(-maxX, maxX),
            normOffsetY = spec.normOffsetY.coerceIn(-maxY, maxY),
        )
    }

    fun computeCropRect(imgWidth: Int, imgHeight: Int, spec: AvatarCropSpec): SquareCrop {
        val w = imgWidth.coerceAtLeast(1)
        val h = imgHeight.coerceAtLeast(1)
        val clamped = clampCropSpec(w, h, spec)
        val minSide = minOf(w, h).toFloat()
        val cropSideF = minSide / clamped.scale
        val side = cropSideF.roundToInt().coerceIn(1, minOf(w, h))
        val left = (w / 2f - (0.5f + clamped.normOffsetX) * cropSideF).roundToInt().coerceIn(0, w - side)
        val top = (h / 2f - (0.5f + clamped.normOffsetY) * cropSideF).roundToInt().coerceIn(0, h - side)
        return SquareCrop(left = left, top = top, side = side)
    }

    fun computeOutputSide(cropSide: Int): Int =
        cropSide.coerceIn(MIN_AVATAR_SIDE, MAX_AVATAR_SIDE)

    fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_SOURCE_BYTES): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        input.use { stream ->
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    fun decodePreview(context: Context, uri: Uri): Bitmap? =
        decodeWithImageDecoder(context, uri) ?: decodeWithBitmapFactory(context, uri)

    fun prepareJpeg(context: Context, uri: Uri, spec: AvatarCropSpec = AvatarCropSpec()): ByteArray? {
        val decoded = decodePreview(context, uri) ?: return null
        return try {
            encodeCroppedJpeg(decoded, spec)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    fun encodeCroppedJpeg(source: Bitmap, spec: AvatarCropSpec = AvatarCropSpec()): ByteArray? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val crop = computeCropRect(source.width, source.height, spec)
        val square = Bitmap.createBitmap(source, crop.left, crop.top, crop.side, crop.side)
        val targetSide = computeOutputSide(crop.side)
        var resized: Bitmap = square
        try {
            if (targetSide != square.width) {
                resized = Bitmap.createScaledBitmap(square, targetSide, targetSide, true)
            }
            val flattened = if (resized.hasAlpha()) {
                Bitmap.createBitmap(resized.width, resized.height, Bitmap.Config.ARGB_8888).also { bg ->
                    val canvas = Canvas(bg)
                    canvas.drawColor(Color.rgb(26, 29, 33))
                    canvas.drawBitmap(resized, 0f, 0f, null)
                }
            } else {
                resized
            }
            try {
                val out = ByteArrayOutputStream()
                if (!flattened.compress(Bitmap.CompressFormat.JPEG, 88, out)) return null
                return out.toByteArray().takeIf { it.isNotEmpty() }
            } finally {
                if (flattened !== resized && !flattened.isRecycled) flattened.recycle()
            }
        } finally {
            if (resized !== square && !resized.isRecycled) resized.recycle()
            if (square !== source && !square.isRecycled) square.recycle()
        }
    }

    private fun decodeWithImageDecoder(context: Context, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (tw, th) = computeTargetDimensions(info.size.width, info.size.height)
                if (tw != info.size.width || th != info.size.height) {
                    decoder.setTargetSize(tw, th)
                }
            }
        }.getOrNull()
    }

    private fun decodeWithBitmapFactory(context: Context, uri: Uri): Bitmap? {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.let { readBoundedBytes(it) }
        }.getOrNull() ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sample = computeSampleSize(bounds.outWidth, bounds.outHeight)
        val decoded = BitmapFactory.decodeByteArray(
            raw,
            0,
            raw.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null

        return applyExifOrientation(decoded, raw)
    }

    private fun applyExifOrientation(decoded: Bitmap, raw: ByteArray): Bitmap {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return decoded
        return runCatching {
            val orient = ByteArrayInputStream(raw).use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
            val matrix = Matrix()
            when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.postRotate(90f)
                    matrix.preScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.postRotate(270f)
                    matrix.preScale(-1f, 1f)
                }
                else -> return@runCatching decoded
            }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (it !== decoded) decoded.recycle()
            }
        }.getOrDefault(decoded)
    }
}
