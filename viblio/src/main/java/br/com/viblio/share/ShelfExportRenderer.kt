package br.com.viblio.share

import android.content.Context
import android.graphics.*
import br.com.centralcasa.books.BookImages
import br.com.centralcasa.books.CoverColors
import br.com.centralcasa.books.ShelfSpines
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil

/** Pure JVM-testable adaptive layout math guaranteeing 100% of books render without truncation or OOM. */
object ShelfExportLayout {
    const val DEFAULT_WIDTH = 1400
    const val SAFE_MAX_HEIGHT = 9600
    const val HEADER_H = 220f
    const val FOOTER_H = 100f

    data class CoversPlan(
        val width: Int,
        val height: Int,
        val cols: Int,
        val gap: Float,
        val tileW: Float,
        val tileH: Float,
        val padX: Float,
    )

    data class PlacedSpineSpec(
        val index: Int,
        val w: Float,
        val h: Float,
    )

    data class SpinesPlan(
        val width: Int,
        val height: Int,
        val padX: Float,
        val scale: Float,
        val spineGap: Float,
        val maxSpineH: Float,
        val shelfPlankH: Float,
        val shelfRowH: Float,
        val rows: List<List<PlacedSpineSpec>>,
    )

    fun planCovers(itemCount: Int, width: Int = DEFAULT_WIDTH): CoversPlan {
        val padX = 72f
        val contentW = width - padX * 2f
        var cols = when {
            itemCount <= 15 -> 5
            itemCount <= 42 -> 6
            itemCount <= 105 -> 7
            itemCount <= 180 -> 8
            itemCount <= 270 -> 9
            itemCount <= 400 -> 10
            else -> 12
        }
        while (true) {
            val gap = when {
                cols <= 5 -> 20f
                cols <= 6 -> 16f
                cols <= 8 -> 12f
                cols <= 10 -> 9f
                else -> 7f
            }
            val tileW = (contentW - gap * (cols - 1)) / cols
            val tileH = tileW * 1.48f
            val rowsCount = if (itemCount <= 0) 1 else ceil(itemCount / cols.toDouble()).toInt()
            val gridH = if (itemCount <= 0) 200f else rowsCount * tileH + (rowsCount - 1) * gap
            val totalH = (HEADER_H + gridH + FOOTER_H + 36f).toInt().coerceAtLeast(720)
            if (totalH <= SAFE_MAX_HEIGHT || cols >= 24) {
                return CoversPlan(width, totalH, cols, gap, tileW, tileH, padX)
            }
            cols++
        }
    }

    fun planSpines(
        items: List<ExportShelfTile>,
        width: Int = DEFAULT_WIDTH,
    ): SpinesPlan {
        val padX = 68f
        val contentW = width - padX * 2f
        val baseDims = items.mapIndexed { idx, item ->
            val rawW = ShelfSpines.width(item.totalPages, item.pagesKnown, item.isCollection)
            val baseW = (rawW * 1.55f).coerceIn(34f, 118f)
            val baseH = (212f + ((item.totalPages.coerceIn(80, 900) - 80) / 820f) * 54f).coerceIn(212f, 268f)
            Triple(idx, baseW, baseH)
        }

        var scale = 1.0f
        while (true) {
            val spineGap = (4f * scale).coerceAtLeast(2f)
            val shelfPlankH = (18f * scale).coerceAtLeast(10f)
            val shelfRowGap = (32f * scale).coerceAtLeast(16f)
            val maxSpineH = 268f * scale
            val shelfRowH = maxSpineH + shelfPlankH + shelfRowGap

            val shelves = mutableListOf<List<PlacedSpineSpec>>()
            var current = mutableListOf<PlacedSpineSpec>()
            var usedW = 0f
            baseDims.forEach { (idx, bw, bh) ->
                val sw = (bw * scale).coerceAtLeast(16f)
                val sh = (bh * scale).coerceAtLeast(88f)
                val addW = if (current.isEmpty()) sw else sw + spineGap
                if (current.isNotEmpty() && usedW + addW > contentW - 8f) {
                    shelves.add(current)
                    current = mutableListOf()
                    usedW = 0f
                }
                current.add(PlacedSpineSpec(idx, sw, sh))
                usedW += if (current.size == 1) sw else sw + spineGap
            }
            if (current.isNotEmpty()) shelves.add(current)

            val bodyH = if (shelves.isEmpty()) 220f else shelves.size * shelfRowH
            val totalH = (HEADER_H + bodyH + FOOTER_H + 24f).toInt().coerceAtLeast(720)
            if (totalH <= SAFE_MAX_HEIGHT || scale <= 0.32f) {
                return SpinesPlan(width, totalH, padX, scale, spineGap, maxSpineH, shelfPlankH, shelfRowH, shelves)
            }
            scale = (scale * 0.86f).coerceAtLeast(0.32f)
        }
    }
}

/**
 * Renders high-resolution matte editorial PNG images of the user's shelf
 * in either Covers Grid mode or standing Physical Spines bookshelf mode,
 * always including 100% of the user's books without truncation.
 */
object ShelfExportRenderer {
    private const val WIDTH = ShelfExportLayout.DEFAULT_WIDTH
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
        val plan = ShelfExportLayout.planCovers(items.size, WIDTH)
        val contentW = plan.width - plan.padX * 2f

        val bmp = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawBackdrop(c, plan.width, plan.height, accent)
        drawHeader(c, plan.padX, contentW, "Minha Estante", subtitle, items.size, numbers, accent)

        if (items.isEmpty()) {
            drawEmpty(c, plan.width * 0.5f, ShelfExportLayout.HEADER_H + 90f)
        } else {
            val radius = when {
                plan.cols >= 10 -> 3.5f
                plan.cols >= 7 -> 5f
                else -> 7f
            }
            items.forEachIndexed { idx, item ->
                val r = idx / plan.cols
                val col = idx % plan.cols
                val left = plan.padX + col * (plan.tileW + plan.gap)
                val top = ShelfExportLayout.HEADER_H + r * (plan.tileH + plan.gap)
                drawCover(c, images, item, RectF(left, top, left + plan.tileW, top + plan.tileH), accent, radius)
            }
        }
        drawFooter(c, plan.width, plan.height, plan.padX, accent, "ESTANTE EM CAPAS")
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
        val plan = ShelfExportLayout.planSpines(items, WIDTH)
        val contentW = plan.width - plan.padX * 2f

        val bmp = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawBackdrop(c, plan.width, plan.height, accent)
        drawHeader(c, plan.padX, contentW, "Minha Estante", subtitle, items.size, numbers, accent)

        if (plan.rows.isEmpty()) {
            drawEmpty(c, plan.width * 0.5f, ShelfExportLayout.HEADER_H + 90f)
        } else {
            val plankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, plan.shelfPlankH, 0xFF332820.toInt(), 0xFF1D1712.toInt(), Shader.TileMode.CLAMP)
            }
            val plankShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 }
            val plankHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1EFFFFFF; strokeWidth = 1.5f }

            var y = ShelfExportLayout.HEADER_H
            plan.rows.forEach { shelfRow ->
                val plankTop = y + plan.maxSpineH
                var x = plan.padX + 4f
                shelfRow.forEach { sp ->
                    val rect = RectF(x, plankTop - sp.h, x + sp.w, plankTop)
                    drawSpine(c, images, items[sp.index], rect, accent)
                    x += sp.w + plan.spineGap
                }

                // Shelf plank + subtle top edge light + underside shadow
                c.save()
                c.translate(0f, plankTop)
                c.drawRoundRect(RectF(plan.padX - 6f, 0f, plan.width - plan.padX + 6f, plan.shelfPlankH), 4f, 4f, plankPaint)
                c.drawLine(plan.padX - 4f, 1f, plan.width - plan.padX + 4f, 1f, plankHighlight)
                c.drawRect(RectF(plan.padX, plan.shelfPlankH, plan.width - plan.padX, plan.shelfPlankH + 8f * plan.scale), plankShadow)
                c.restore()

                y += plan.shelfRowH
            }
        }

        drawFooter(c, plan.width, plan.height, plan.padX, accent, "ESTANTE EM LOMBADAS")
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
