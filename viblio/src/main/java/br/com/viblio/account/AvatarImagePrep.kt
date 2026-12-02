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

/**
 * Decodes, orientates, center-crops, and compresses a user-selected gallery image
 * into a bounded square EXIF-stripped JPEG ready for PUT /v1/me/avatar.
 */
object AvatarImagePrep {
    const val MAX_SOURCE_BYTES = 24 * 1024 * 1024
    const val MAX_DECODE_SIDE = 1024
    const val MIN_AVATAR_SIDE = 64
    const val MAX_AVATAR_SIDE = 512

    data class SquareCrop(val left: Int, val top: Int, val side: Int)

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

    fun prepareJpeg(context: Context, uri: Uri): ByteArray? {
        val decoded = decodeWithImageDecoder(context, uri)
            ?: decodeWithBitmapFactory(context, uri)
            ?: return null
        return try {
            encodeSquareJpeg(decoded)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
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

    private fun encodeSquareJpeg(source: Bitmap): ByteArray? {
        if (source.width <= 0 || source.height <= 0) return null
        val crop = computeSquareCrop(source.width, source.height)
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
}
