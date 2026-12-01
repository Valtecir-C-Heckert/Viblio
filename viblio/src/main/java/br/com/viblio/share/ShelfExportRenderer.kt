package br.com.viblio.share

import android.content.Context
import android.graphics.*
import br.com.centralcasa.books.BookImages
import br.com.centralcasa.books.CoverColors
import br.com.centralcasa.books.ShelfSpines
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil

/**
 * Renders high-resolution matte editorial PNG images of the user's shelf
 * in either Covers Grid mode or standing Physical Spines bookshelf mode.
 */
object ShelfExportRenderer {
    private const val WIDTH = 1400
    private const val MAX_HEIGHT = 4200
    private const val BG_MATTE = 0xFF0E1013.toInt()
    private const val TEXT_PRIMARY = 0xFFF2EFE9.toInt()
    private const val TEXT_MUTED = 0xFF8E939D.toInt()
    private const val HAIRLINE = 0x20FFFFFF

    fun renderCoversPng(
        context: Context,
        items: List<ExportShelfTile>,
        subtitle: String,
        accentColor: Int = 0xFFC9A77C.toInt(),
    ): Bitmap {
        val accent = normalizeAccent(accentColor)
        val images = BookImages(context)
        val numbers = NumberFormat.getIntegerInstance(Locale("pt", "BR"))
        val padX = 72f
        val contentW = WIDTH - padX * 2f

        val cols = when {
            items.size <= 15 -> 5
            items.size <= 42 -> 6
            else -> 7
        }
        val gap = when (cols) {
            5 -> 20f
            6 -> 16f
            else -> 12f
        }
        val tileW = (contentW - gap * (cols - 1)) / cols
        val tileH = tileW * 1.48f
        val rowsCount = if (items.isEmpty()) 1 else ceil(items.size / cols.toDouble()).toInt()
        val headerH = 220f
        val footerH = 100f
        val gridH = if (items.isEmpty()) 200f else rowsCount * tileH + (rowsCount - 1) * gap
        val height = (headerH + gridH + footerH + 36f).toInt().coerceIn(720, MAX_HEIGHT)

        val bmp = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawBackdrop(c, WIDTH, height, accent)
        drawHeader(c, padX, contentW, "Minha Estante", subtitle, items.size, numbers, accent)

        val maxBottom = height - footerH - 12f
        var shown = 0
        if (items.isEmpty()) {
            drawEmpty(c, WIDTH * 0.5f, headerH + 90f)
        } else {
            val radius = if (cols >= 7) 5f else 7f
            items.forEachIndexed { idx, item ->
                val r = idx / cols
                val col = idx % cols
                val left = padX + col * (tileW + gap)
                val top = headerH + r * (tileH + gap)
                if (top + tileH > maxBottom) return@forEachIndexed
                drawCover(c, images, item, RectF(left, top, left + tileW, top + tileH), accent, radius)
                shown++
            }
        }
        val overflow = (items.size - shown).coerceAtLeast(0)
        val rightFoot = if (overflow > 0) "+${numbers.format(overflow)} itens · CAPAS" else "ESTANTE EM CAPAS"
        drawFooter(c, WIDTH, height, padX, accent, rightFoot)
        return bmp
    }

    fun renderSpinesPng(
        context: Context,
        items: List<ExportShelfTile>,
        subtitle: String,
        accentColor: Int = 0xFFC9A77C.toInt(),
    ): Bitmap {
        val accent = normalizeAccent(accentColor)
        val images = BookImages(context)
        val numbers = NumberFormat.getIntegerInstance(Locale("pt", "BR"))
        val padX = 68f
        val contentW = WIDTH - padX * 2f
        val spineGap = 4f
        val shelfPlankH = 18f
        val shelfRowGap = 32f
        val maxSpineH = 268f
        val shelfRowH = maxSpineH + shelfPlankH + shelfRowGap

        data class PlacedSpine(val item: ExportShelfTile, val w: Float, val h: Float)

        // Pack items into horizontal shelf rows preserving exact order
        val shelves = mutableListOf<List<PlacedSpine>>()
        var current = mutableListOf<PlacedSpine>()
        var usedW = 0f
        items.forEach { item ->
            val rawW = ShelfSpines.width(item.totalPages, item.pagesKnown, item.isCollection)
            val sw = (rawW * 1.55f).coerceIn(34f, 118f)
            val sh = (212f + ((item.totalPages.coerceIn(80, 900) - 80) / 820f) * 54f).coerceIn(212f, maxSpineH)
            val addW = if (current.isEmpty()) sw else sw + spineGap
            if (current.isNotEmpty() && usedW + addW > contentW) {
                shelves.add(current)
                current = mutableListOf()
                usedW = 0f
            }
            current.add(PlacedSpine(item, sw, sh))
            usedW += if (current.size == 1) sw else sw + spineGap
        }
        if (current.isNotEmpty()) shelves.add(current)

        val headerH = 220f
        val footerH = 100f
        val bodyH = if (shelves.isEmpty()) 220f else shelves.size * shelfRowH
        val height = (headerH + bodyH + footerH + 24f).toInt().coerceIn(720, MAX_HEIGHT)

        val bmp = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawBackdrop(c, WIDTH, height, accent)
        drawHeader(c, padX, contentW, "Minha Estante", subtitle, items.size, numbers, accent)

        val maxBottom = height - footerH - 12f
        var shown = 0
        if (shelves.isEmpty()) {
            drawEmpty(c, WIDTH * 0.5f, headerH + 90f)
        } else {
            val plankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, shelfPlankH, 0xFF332820.toInt(), 0xFF1D1712.toInt(), Shader.TileMode.CLAMP)
            }
            val plankShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 }
            val plankHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1EFFFFFF; strokeWidth = 1.5f }

            var y = headerH
            shelves.forEach { shelfRow ->
                val plankTop = y + maxSpineH
                if (plankTop + shelfPlankH > maxBottom) return@forEach

                var x = padX + 8f
                shelfRow.forEach { sp ->
                    val rect = RectF(x, plankTop - sp.h, x + sp.w, plankTop)
                    drawSpine(c, images, sp.item, rect, accent)
                    x += sp.w + spineGap
                    shown++
                }

                // Shelf plank + subtle top edge light + underside shadow
                c.save()
                c.translate(0f, plankTop)
                c.drawRoundRect(RectF(padX - 6f, 0f, WIDTH - padX + 6f, shelfPlankH), 4f, 4f, plankPaint)
                c.drawLine(padX - 4f, 1f, WIDTH - padX + 4f, 1f, plankHighlight)
                c.drawRect(RectF(padX, shelfPlankH, WIDTH - padX, shelfPlankH + 10f), plankShadow)
                c.restore()

                y += shelfRowH
            }
        }

        val overflow = (items.size - shown).coerceAtLeast(0)
        val rightFoot = if (overflow > 0) "+${numbers.format(overflow)} itens · LOMBADAS" else "ESTANTE EM LOMBADAS"
        drawFooter(c, WIDTH, height, padX, accent, rightFoot)
        return bmp
    }

    private fun drawSpine(
        c: Canvas,
        images: BookImages,
        item: ExportShelfTile,
        rect: RectF,
        fallbackAccent: Int,
    ) {
        val spineBmp = item.spineImage.takeIf { it.isNotBlank() }?.let { runCatching { images.thumbnail(it) }.getOrNull() }
        val save = c.save()
        val path = Path().apply {
            addRoundRect(rect, floatArrayOf(4f, 4f, 4f, 4f, 0f, 0f, 0f, 0f), Path.Direction.CW)
        }
        c.clipPath(path)

        if (spineBmp != null) {
            c.drawBitmap(spineBmp, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            val rawColor = item.cover.takeIf { it.isNotBlank() }?.let { runCatching { images.coverColor(it) }.getOrNull() }
                ?: deterministicSpineColor(item.title, fallbackAccent)
            val face = ShelfSpines.materialFace(rawColor)
            val ink = ShelfSpines.materialInk(face)

            // Subtle vertical cylindrical spine lighting
            val grad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    rect.left, 0f, rect.right, 0f,
                    intArrayOf(ShelfSpines.textureLight(face), face, ShelfSpines.textureDark(face)),
                    floatArrayOf(0f, 0.35f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            c.drawRect(rect, grad)

            // Subtle top & bottom foil bands
            val bandP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, Color.red(ink), Color.green(ink), Color.blue(ink)) }
            c.drawRect(rect.left, rect.top + 12f, rect.right, rect.top + 14.5f, bandP)
            c.drawRect(rect.left, rect.bottom - 14.5f, rect.right, rect.bottom - 12f, bandP)

            // Vertical title rotated 90 degrees
            val titleSize = (rect.width() * 0.34f).coerceIn(12f, 22f)
            val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink
                textSize = titleSize
                typeface = Typeface.create("serif", Typeface.NORMAL)
            }
            val availH = (rect.height() - 56f).coerceAtLeast(40f)
            val label = ellipsize(item.title, titleP, availH)
            c.save()
            c.translate(rect.centerX(), rect.top + 24f)
            c.rotate(90f)
            val fm = titleP.fontMetrics
            val baselineOffset = -(fm.ascent + fm.descent) * 0.5f
            c.drawText(label, 0f, baselineOffset, titleP)
            c.restore()
        }

        // Edge highlight + groove shadow
        c.drawLine(rect.left + 1f, rect.top, rect.left + 1f, rect.bottom, Paint().apply { color = 0x26FFFFFF; strokeWidth = 1.5f })
        c.drawLine(rect.right - 1f, rect.top, rect.right - 1f, rect.bottom, Paint().apply { color = 0x44000000; strokeWidth = 2f })
        c.restoreToCount(save)
    }

    private fun deterministicSpineColor(title: String, fallback: Int): Int {
        val palette = intArrayOf(
            0xFF263C52.toInt(), 0xFF4A2328.toInt(), 0xFF2E4739.toInt(),
            0xFF6B4C2E.toInt(), 0xFF332D4C.toInt(), 0xFF314247.toInt(),
            0xFF563226.toInt(), 0xFF2A3B2E.toInt(), fallback,
        )
        return palette[(title.hashCode() and 0x7fffffff) % palette.size]
    }

    private fun drawCover(
        c: Canvas,
        images: BookImages,
        item: ExportShelfTile,
        rect: RectF,
        accent: Int,
        radius: Float,
    ) {
        c.drawRoundRect(RectF(rect.left + 2f, rect.top + 6f, rect.right + 2f, rect.bottom + 8f), radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55000000
        })
        val save = c.save()
        c.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
        val bmp = item.cover.takeIf { it.isNotBlank() }?.let { runCatching { images.thumbnail(it) }.getOrNull() }
        if (bmp != null) {
            val srcRatio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
            val dstRatio = rect.width() / rect.height().coerceAtLeast(1f)
            val srcRect = if (srcRatio > dstRatio) {
                val cw = (bmp.height * dstRatio).toInt().coerceIn(1, bmp.width)
                val l = (bmp.width - cw) / 2
                Rect(l, 0, l + cw, bmp.height)
            } else {
                val ch = (bmp.width / dstRatio).toInt().coerceIn(1, bmp.height)
                val t = (bmp.height - ch) / 2
                Rect(0, t, bmp.width, t + ch)
            }
            c.drawBitmap(bmp, srcRect, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            c.drawRect(rect, Paint().apply { color = 0xFF1A1D22.toInt() })
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                textSize = (rect.width() * 0.12f).coerceIn(14f, 22f)
                typeface = Typeface.create("serif", Typeface.NORMAL)
            }
            c.drawText(ellipsize(item.title, tp, rect.width() - 16f), rect.left + 8f, rect.bottom - 14f, tp)
        }
        c.restoreToCount(save)
        c.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = 0x24FFFFFF
        })
    }

    private fun drawBackdrop(c: Canvas, w: Int, h: Int, accent: Int) {
        c.drawColor(BG_MATTE)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f, 0f, w * 0.9f,
                intArrayOf(Color.argb(24, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h * 0.35f, glow)
    }

    private fun drawHeader(
        c: Canvas,
        padX: Float,
        contentW: Float,
        title: String,
        subtitle: String,
        count: Int,
        numbers: NumberFormat,
        accent: Int,
    ) {
        val kickerP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 21f
            letterSpacing = 0.16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_PRIMARY
            textSize = 62f
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 23f
        }
        val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = HAIRLINE
            strokeWidth = 1.5f
        }
        val countLbl = if (count == 1) "1 item" else "${numbers.format(count)} itens"
        c.drawText("VIBLIO", padX, 82f, kickerP)
        c.drawText(countLbl, padX + contentW - subP.measureText(countLbl), 82f, subP)
        c.drawText(title, padX, 148f, titleP)
        if (subtitle.isNotBlank()) {
            c.drawText(ellipsize(subtitle, subP, contentW), padX, 184f, subP)
        }
        c.drawLine(padX, 202f, padX + contentW, 202f, lineP)
    }

    private fun drawEmpty(c: Canvas, cx: Float, cy: Float) {
        val ep = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 28f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        c.drawText("Nenhum item encontrado com este filtro.", cx, cy, ep)
    }

    private fun drawFooter(c: Canvas, w: Int, h: Int, padX: Float, accent: Int, rightText: String) {
        val footerY = h - 40f
        val mutedP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 20f
            letterSpacing = 0.14f
        }
        val iconSz = 24
        val mark = br.com.viblio.ui.ViblioBookMarkDrawable(accent, Color.WHITE)
        mark.setBounds(padX.toInt(), (footerY - iconSz + 4).toInt(), (padX + iconSz).toInt(), (footerY + 4).toInt())
        mark.draw(c)
        c.drawText("VIBLIO", padX + iconSz + 10f, footerY, mutedP)
        c.drawText(rightText, w - padX - mutedP.measureText(rightText), footerY, mutedP)
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
            if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        }
        return text.substring(0, end.coerceAtLeast(0)).trimEnd() + "…"
    }

    private fun normalizeAccent(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[1] = hsv[1].coerceAtMost(0.60f)
        hsv[2] = hsv[2].coerceAtLeast(0.76f)
        return Color.HSVToColor(hsv)
    }
}
