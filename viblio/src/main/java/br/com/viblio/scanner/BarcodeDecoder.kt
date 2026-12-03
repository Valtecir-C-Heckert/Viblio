package br.com.viblio.scanner

import android.graphics.Bitmap
import br.com.centralcasa.books.Isbn
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/**
 * Local, bounded ISBN barcode decoder tuned for low-quality, noisy, low-contrast,
 * and soft-focus phone cameras without saving camera frames.
 */
class BarcodeDecoder {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(
            BarcodeFormat.EAN_13,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
        ),
        DecodeHintType.TRY_HARDER to true,
    )

    fun decode(luminance: ByteArray, width: Int, height: Int, heavy: Boolean = true): String? {
        if (width !in 1..MAX_DIM || height !in 1..MAX_DIM ||
            width.toLong() * height > MAX_PIXELS ||
            luminance.size < width * height
        ) {
            return null
        }
        val reader = MultiFormatReader()
        reader.setHints(hints)

        // 1) Center ROI (both orientations): concentrates ZXing scan lines on the guide box.
        val useCrop = width >= 240 && height >= 240
        val roiW = if (useCrop) (width * 92 / 100).coerceAtLeast(160) else width
        val roiH = if (useCrop) (height * 58 / 100).coerceAtLeast(120) else height
        val roiLeft = (width - roiW) / 2
        val roiTop = (height - roiH) / 2

        val roiUpright = if (useCrop) crop(luminance, width, roiLeft, roiTop, roiW, roiH) else luminance
        tryRead(reader, roiUpright, roiW, roiH, tryInverted = false)?.let { return it }

        // In portrait mode on Camera1, the horizontal guide sits vertically in the landscape sensor buffer.
        val rotCropW = if (useCrop) (width * 58 / 100).coerceAtLeast(120) else width
        val rotCropH = if (useCrop) (height * 92 / 100).coerceAtLeast(160) else height
        val rotLeft = (width - rotCropW) / 2
        val rotTop = (height - rotCropH) / 2
        val roiRotated = rotate90Crop(luminance, width, rotLeft, rotTop, rotCropW, rotCropH)
        val rotW = rotCropH
        val rotH = rotCropW
        tryRead(reader, roiRotated, rotW, rotH, tryInverted = false)?.let { return it }

        // 2) Low-quality rescue: vertical noise averaging + contrast stretch + 1D horizontal deblur.
        val enhancedRot = enhance1DHorizontal(roiRotated, rotW, rotH, blurRadius = 1)
        tryRead(reader, enhancedRot, rotW, rotH, tryInverted = heavy)?.let { return it }

        val enhancedUpright = enhance1DHorizontal(roiUpright, roiW, roiH, blurRadius = 1)
        tryRead(reader, enhancedUpright, roiW, roiH, tryInverted = heavy)?.let { return it }

        if (!heavy) return null

        // 3) Stronger deblur for fixed-focus / out-of-focus cameras (radius 2 & 3).
        for (radius in intArrayOf(2, 3)) {
            if (rotW >= 120) {
                val sharpRot = enhance1DHorizontal(roiRotated, rotW, rotH, blurRadius = radius)
                tryRead(reader, sharpRot, rotW, rotH, tryInverted = false)?.let { return it }
            }
            if (roiW >= 120) {
                val sharpUp = enhance1DHorizontal(roiUpright, roiW, roiH, blurRadius = radius)
                tryRead(reader, sharpUp, roiW, roiH, tryInverted = false)?.let { return it }
            }
        }

        // 4) Downscaled pass: shrinks wide optical blur kernels so ZXing recovers smeared bars.
        if (rotW >= 480 && rotH >= 160) {
            val (halfRot, hw, hh) = downsample2x(roiRotated, rotW, rotH)
            tryRead(reader, enhance1DHorizontal(halfRot, hw, hh, blurRadius = 1), hw, hh, tryInverted = false)?.let { return it }
        }
        if (roiW >= 480 && roiH >= 160) {
            val (halfUp, hw, hh) = downsample2x(roiUpright, roiW, roiH)
            tryRead(reader, enhance1DHorizontal(halfUp, hw, hh, blurRadius = 1), hw, hh, tryInverted = false)?.let { return it }
        }

        // 5) Full-frame fallback when barcode was held outside the center guide.
        if (useCrop) {
            tryRead(reader, luminance, width, height, tryInverted = true)?.let { return it }
            val fullRot = rotate90Crop(luminance, width, 0, 0, width, height)
            tryRead(reader, fullRot, height, width, tryInverted = true)?.let { return it }
        }
        return null
    }

    /** Multi-scale decoder for high-res still captures and gallery photos. */
    fun decodeBitmap(bitmap: Bitmap): String? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val maxSide = maxOf(bitmap.width, bitmap.height)
        val scaled = if (maxSide > 1600) {
            val factor = 1600f / maxSide.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * factor).toInt().coerceAtLeast(1),
                (bitmap.height * factor).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            bitmap
        }
        try {
            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            val luma = ByteArray(w * h) { i ->
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                ((77 * r + 150 * g + 29 * b) shr 8).toByte()
            }
            decode(luma, w, h, heavy = true)?.let { return it }

            // Try half-scale (helps when still photo is softly out of focus)
            if (w >= 480 && h >= 480) {
                val (half, hw, hh) = downsample2x(luma, w, h)
                decode(half, hw, hh, heavy = true)?.let { return it }
            }

            // Try 3 overlapping vertical bands (top, middle, bottom) for full-cover book photos
            if (h >= 400) {
                val bandH = (h * 45 / 100).coerceAtLeast(160)
                val offsets = intArrayOf(0, (h - bandH) / 2, h - bandH)
                for (top in offsets) {
                    val band = crop(luma, w, 0, top, w, bandH)
                    decode(band, w, bandH, heavy = true)?.let { return it }
                }
            }
            return null
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    private fun tryRead(
        reader: MultiFormatReader,
        data: ByteArray,
        w: Int,
        h: Int,
        tryInverted: Boolean,
    ): String? {
        val source = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
        decodeSource(reader, source)?.let { return it }
        if (tryInverted) {
            decodeSource(reader, source.invert())?.let { return it }
        }
        return null
    }

    private fun decodeSource(reader: MultiFormatReader, source: LuminanceSource): String? {
        // GlobalHistogramBinarizer is consistently stronger than HybridBinarizer on soft/noisy 1D EAN-13.
        try {
            val text = reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))).text
            Isbn.normalize(text)?.let { return it }
        } catch (_: ReaderException) {
            // fall through to HybridBinarizer
        } finally {
            reader.reset()
        }
        return try {
            val text = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
            Isbn.normalize(text)
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }

    companion object {
        private const val MAX_DIM = 2560
        private const val MAX_PIXELS = 2560L * 1920L

        internal fun crop(src: ByteArray, srcW: Int, left: Int, top: Int, w: Int, h: Int): ByteArray {
            val out = ByteArray(w * h)
            for (y in 0 until h) {
                System.arraycopy(src, (top + y) * srcW + left, out, y * w, w)
            }
            return out
        }

        internal fun rotate90Crop(src: ByteArray, srcW: Int, left: Int, top: Int, w: Int, h: Int): ByteArray {
            // Rotates sub-rect (w x h) 90 degrees clockwise into (h x w).
            val out = ByteArray(w * h)
            for (y in 0 until h) {
                val srcRow = (top + y) * srcW + left
                val dstCol = h - 1 - y
                for (x in 0 until w) {
                    out[x * h + dstCol] = src[srcRow + x]
                }
            }
            return out
        }

        internal fun downsample2x(src: ByteArray, w: Int, h: Int): Triple<ByteArray, Int, Int> {
            val nw = (w / 2).coerceAtLeast(1)
            val nh = (h / 2).coerceAtLeast(1)
            val out = ByteArray(nw * nh)
            for (y in 0 until nh) {
                val r0 = (y * 2) * w
                val r1 = (y * 2 + 1).coerceAtMost(h - 1) * w
                val dst = y * nw
                for (x in 0 until nw) {
                    val x0 = x * 2
                    val x1 = (x0 + 1).coerceAtMost(w - 1)
                    val sum = (src[r0 + x0].toInt() and 0xFF) +
                        (src[r0 + x1].toInt() and 0xFF) +
                        (src[r1 + x0].toInt() and 0xFF) +
                        (src[r1 + x1].toInt() and 0xFF)
                    out[dst + x] = (sum shr 2).toByte()
                }
            }
            return Triple(out, nw, nh)
        }

        /**
         * 1D barcode rescue filter:
         * 1) Vertical 5-row averaging along vertical bars (reduces ISO noise without blurring bar edges).
         * 2) Percentile histogram contrast stretch (2%..98%) to fix hazy/low-contrast optics.
         * 3) 1D horizontal unsharp mask at [blurRadius] to restore out-of-focus bar transitions.
         */
        internal fun enhance1DHorizontal(src: ByteArray, w: Int, h: Int, blurRadius: Int = 1): ByteArray {
            if (w < 8 || h < 3) return src
            val n = w * h
            val smooth = IntArray(n)
            val hist = IntArray(256)

            // Step 1: vertical box average (5 rows when available) + histogram accumulation
            for (y in 0 until h) {
                val y0 = (y - 2).coerceAtLeast(0) * w
                val y1 = (y - 1).coerceAtLeast(0) * w
                val y2 = y * w
                val y3 = (y + 1).coerceAtMost(h - 1) * w
                val y4 = (y + 2).coerceAtMost(h - 1) * w
                for (x in 0 until w) {
                    val avg = ((src[y0 + x].toInt() and 0xFF) +
                        (src[y1 + x].toInt() and 0xFF) +
                        (src[y2 + x].toInt() and 0xFF) +
                        (src[y3 + x].toInt() and 0xFF) +
                        (src[y4 + x].toInt() and 0xFF)) / 5
                    smooth[y2 + x] = avg
                    hist[avg]++
                }
            }

            // Step 2: 2%..98% contrast stretch bounds
            val lowTarget = (n * 2) / 100
            val highTarget = (n * 98) / 100
            var acc = 0
            var lo = 0
            var hi = 255
            for (v in 0..255) {
                acc += hist[v]
                if (acc >= lowTarget) {
                    lo = v
                    break
                }
            }
            acc = 0
            for (v in 0..255) {
                acc += hist[v]
                if (acc >= highTarget) {
                    hi = v
                    break
                }
            }
            val span = (hi - lo).coerceAtLeast(16)
            for (i in 0 until n) {
                smooth[i] = (((smooth[i] - lo) * 255) / span).coerceIn(0, 255)
            }

            // Step 3: 1D horizontal unsharp mask (restores blurred horizontal bar edges)
            val out = ByteArray(n)
            val r = blurRadius.coerceIn(1, 4)
            val boost = if (r == 1) 12 else 16 // fixed-point /10 (1.2x or 1.6x detail boost)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val center = smooth[row + x]
                    val left = smooth[row + (x - r).coerceAtLeast(0)]
                    val right = smooth[row + (x + r).coerceAtMost(w - 1)]
                    val localAvg = (left + right) / 2
                    val sharpened = center + ((center - localAvg) * boost) / 10
                    out[row + x] = sharpened.coerceIn(0, 255).toByte()
                }
            }
            return out
        }
    }
}
