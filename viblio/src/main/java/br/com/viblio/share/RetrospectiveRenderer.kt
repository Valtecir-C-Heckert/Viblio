package br.com.viblio.share

import android.content.Context
import android.graphics.*
import br.com.centralcasa.books.BookImages
import br.com.centralcasa.books.RetrospectiveBook
import br.com.centralcasa.books.RetrospectiveData
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil

enum class RetrospectiveFormat(val label: String, val width: Int, val height: Int) {
    STORIES("Stories 9:16", 1080, 1920),
    FEED("Feed 4:5", 1080, 1350),
}

enum class RetrospectiveMode(val label: String) {
    MAGAZINE("Revista"),
    LIST("Lista"),
}

data class CoverSlot(
    val bookIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val isHero: Boolean = false,
)

data class CoverLayoutPlan(
    val slots: List<CoverSlot>,
    val totalHeight: Float,
    val usesHero: Boolean,
    val gridColumns: Int,
)

/**
 * Pure JVM-testable adaptive cover layout engine that guarantees 100% of read books
 * in a month or year are shown in true 2:3 cover proportions without "+N" truncation.
 */
object RetrospectiveCoverLayout {
    private const val COVER_RATIO = 1.48f

    fun compute(count: Int, areaWidth: Float, stories: Boolean = true): CoverLayoutPlan {
        if (count <= 0 || areaWidth <= 0f) {
            return CoverLayoutPlan(emptyList(), 180f, usesHero = false, gridColumns = 0)
        }
        val slots = mutableListOf<CoverSlot>()
        return when {
            count == 1 -> {
                val heroW = areaWidth * if (stories) 0.50f else 0.36f
                val heroH = heroW * COVER_RATIO
                val left = (areaWidth - heroW) * 0.5f
                slots.add(CoverSlot(0, left, 0f, left + heroW, heroH, isHero = true))
                CoverLayoutPlan(slots, heroH, usesHero = true, gridColumns = 1)
            }
            count in 2..4 -> {
                val gap = 20f
                val heroW = areaWidth * if (stories) 0.48f else 0.42f
                val rightW = areaWidth - heroW - gap
                if (count == 2) {
                    val secondW = minOf(rightW * 0.88f, heroW * 0.86f)
                    val heroH = heroW * COVER_RATIO
                    val secondH = secondW * COVER_RATIO
                    val secondTop = (heroH - secondH) * 0.5f
                    val secondLeft = heroW + gap + (rightW - secondW) * 0.5f
                    slots.add(CoverSlot(0, 0f, 0f, heroW, heroH, isHero = true))
                    slots.add(CoverSlot(1, secondLeft, secondTop, secondLeft + secondW, secondTop + secondH))
                    CoverLayoutPlan(slots, heroH, usesHero = true, gridColumns = 2)
                } else {
                    val subGap = 16f
                    val subW = (rightW - subGap) / 2f
                    val subH = subW * COVER_RATIO
                    val subRows = if (count == 3) 1 else 2
                    val rightH = subRows * subH + (subRows - 1) * subGap
                    val heroH = if (count == 4) maxOf(heroW * COVER_RATIO, rightH) else heroW * COVER_RATIO
                    val totalH = maxOf(heroH, rightH)
                    val heroTop = (totalH - heroH) * 0.5f
                    val rightTop = (totalH - rightH) * 0.5f
                    slots.add(CoverSlot(0, 0f, heroTop, heroW, heroTop + heroH, isHero = true))
                    for (i in 1 until count) {
                        val idx = i - 1
                        val r = idx / 2
                        val c = idx % 2
                        val l = heroW + gap + c * (subW + subGap)
                        val t = rightTop + r * (subH + subGap)
                        slots.add(CoverSlot(i, l, t, l + subW, t + subH))
                    }
                    CoverLayoutPlan(slots, totalH, usesHero = true, gridColumns = 2)
                }
            }
            count in 5..12 -> {
                val gap = 18f
                val subGap = 14f
                val heroW = areaWidth * if (stories) 0.46f else 0.40f
                val rightW = areaWidth - heroW - gap
                val subW = (rightW - subGap) / 2f
                val subH = subW * COVER_RATIO
                val topH = subH * 2f + subGap
                slots.add(CoverSlot(0, 0f, 0f, heroW, topH, isHero = true))
                for (i in 1..4) {
                    val idx = i - 1
                    val r = idx / 2
                    val c = idx % 2
                    val l = heroW + gap + c * (subW + subGap)
                    val t = r * (subH + subGap)
                    slots.add(CoverSlot(i, l, t, l + subW, t + subH))
                }
                val rem = count - 5
                val cols = 4
                val bGap = 16f
                val bW = (areaWidth - bGap * (cols - 1)) / cols
                val bH = bW * COVER_RATIO
                val baseTop = topH + gap
                for (i in 0 until rem) {
                    val r = i / cols
                    val c = i % cols
                    val l = c * (bW + bGap)
                    val t = baseTop + r * (bH + bGap)
                    slots.add(CoverSlot(5 + i, l, t, l + bW, t + bH))
                }
                val bottomRows = ceil(rem / cols.toDouble()).toInt()
                val totalH = if (bottomRows > 0) {
                    baseTop + bottomRows * bH + (bottomRows - 1) * bGap
                } else {
                    topH
                }
                CoverLayoutPlan(slots, totalH, usesHero = true, gridColumns = cols)
            }
            else -> {
                val cols = when {
                    count <= 20 -> 5
                    count <= 36 -> 6
                    else -> 7
                }
                val gap = when (cols) {
                    5 -> 14f
                    6 -> 12f
                    else -> 10f
                }
                val tileW = (areaWidth - gap * (cols - 1)) / cols
                val tileH = tileW * COVER_RATIO
                for (i in 0 until count) {
                    val r = i / cols
                    val c = i % cols
                    val l = c * (tileW + gap)
                    val t = r * (tileH + gap)
                    slots.add(CoverSlot(i, l, t, l + tileW, t + tileH))
                }
                val rows = ceil(count / cols.toDouble()).toInt()
                val totalH = rows * tileH + (rows - 1) * gap
                CoverLayoutPlan(slots, totalH, usesHero = false, gridColumns = cols)
            }
        }
    }
}

/**
 * Renders the editorial matte Reading Retrospective (Magazine or Monthly List)
 * showing 100% of read book covers without decorative borders or "+N" truncation.
 */
object RetrospectiveRenderer {
    private const val MAX_CANVAS_HEIGHT = 4200
    private const val BG_MATTE = 0xFF0E1013.toInt()
    private const val TEXT_PRIMARY = 0xFFF2EFE9.toInt()
    private const val TEXT_MUTED = 0xFF8E939D.toInt()
    private const val HAIRLINE = 0x20FFFFFF

    fun render(
        context: Context,
        data: RetrospectiveData,
        format: RetrospectiveFormat,
        accentColor: Int = 0xFFC9A77C.toInt(),
    ): Bitmap {
        val w = format.width
        val stories = format == RetrospectiveFormat.STORIES
        val padX = 72f
        val contentW = w - padX * 2f
        val books = data.showcaseBooks
        val layout = RetrospectiveCoverLayout.compute(books.size, contentW, stories)

        val headerTop = if (stories) 96f else 76f
        val headerBlockH = if (stories) 144f else 124f
        val highlightLineH = if (!layout.usesHero && data.topRatedBook != null) 54f else 0f
        val postCoversGap = if (stories) 56f else 44f
        val metricsBlockH = if (stories) 172f else 154f
        val metaLineH = if (data.topGenres.isNotEmpty() || data.bestStreakInPeriod > 1 || (layout.usesHero && data.topRatedBook != null)) 74f else 20f
        val footerH = 104f

        val neededH = (headerTop + headerBlockH + highlightLineH + layout.totalHeight + postCoversGap + metricsBlockH + metaLineH + footerH).toInt()
        val h = maxOf(format.height, neededH).coerceAtMost(MAX_CANVAS_HEIGHT)

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val images = BookImages(context)
        val numbers = NumberFormat.getIntegerInstance(Locale("pt", "BR"))
        val accent = normalizeAccent(accentColor)

        drawMatteBackdrop(c, w, h, accent)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = HAIRLINE
            strokeWidth = 1.5f
        }
        val kickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 22f
            letterSpacing = 0.16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 24f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_PRIMARY
            textSize = if (stories) 78f else 68f
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }

        // 1) Editorial header (serif title left, quiet kicker + book count right)
        var y = headerTop
        val periodHeadline = data.periodLabel.replaceFirstChar { it.titlecase(Locale("pt", "BR")) }
        val countTag = if (books.size == 1) "1 livro" else "${numbers.format(books.size)} livros"
        val rightKicker = "RETROSPECTIVA"
        val rightMaxW = maxOf(kickerPaint.measureText(rightKicker), mutedPaint.measureText(countTag)) + 24f

        c.drawText(ellipsize(periodHeadline, titlePaint, contentW - rightMaxW), padX, y + 66f, titlePaint)
        c.drawText(rightKicker, w - padX - kickerPaint.measureText(rightKicker), y + 26f, kickerPaint)
        c.drawText(countTag, w - padX - mutedPaint.measureText(countTag), y + 62f, mutedPaint)

        y += headerBlockH - 22f
        c.drawLine(padX, y, w - padX, y, linePaint)
        y += 32f

        // Optional single-line favorite highlight above dense 13+ grids
        if (!layout.usesHero && data.topRatedBook != null) {
            val top = data.topRatedBook
            val starStr = top.rating?.let { String.format(Locale("pt", "BR"), "★ %.1f  ", it) }.orEmpty()
            val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                textSize = 25f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val topTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = TEXT_PRIMARY
                textSize = 26f
                typeface = Typeface.create("serif", Typeface.NORMAL)
            }
            val starW = if (starStr.isNotBlank()) starPaint.measureText(starStr) else 0f
            if (starStr.isNotBlank()) c.drawText(starStr, padX, y + 22f, starPaint)
            val label = listOf(top.title, top.author).filter { it.isNotBlank() }.joinToString(" · ")
            c.drawText(ellipsize(label, topTitlePaint, contentW - starW), padX + starW, y + 22f, topTitlePaint)
            y += highlightLineH
        }

        // 2) Full Covers Grid (100% of showcaseBooks, true 2:3 ratio, soft shadows, rounded corners)
        val coversTop = y
        val maxCoversBottom = h - footerH - metricsBlockH - metaLineH - 24f
        if (books.isEmpty()) {
            val emptyP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = TEXT_MUTED
                textSize = 28f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create("serif", Typeface.NORMAL)
            }
            c.drawText("Nenhuma leitura registrada neste período", w * 0.5f, coversTop + 100f, emptyP)
            y = coversTop + 180f
        } else {
            // If there is generous spare vertical space (e.g. Stories with 2-4 books), center covers slightly
            val availForCovers = maxCoversBottom - coversTop
            val extraSpace = (availForCovers - layout.totalHeight).coerceAtLeast(0f)
            val verticalOffset = (extraSpace * 0.38f).coerceAtMost(140f)
            val drawOriginY = coversTop + verticalOffset
            var lowestDrawn = drawOriginY

            val cornerRadius = when {
                layout.gridColumns >= 6 -> 5f
                layout.gridColumns == 5 -> 6f
                else -> 8f
            }
            layout.slots.forEach { slot ->
                val book = books.getOrNull(slot.bookIndex) ?: return@forEach
                val rect = RectF(
                    padX + slot.left,
                    drawOriginY + slot.top,
                    padX + slot.right,
                    drawOriginY + slot.bottom,
                )
                if (rect.top < maxCoversBottom) {
                    drawCoverTile(c, images, book, rect, accent, cornerRadius, showHeroBadge = slot.isHero)
                    if (rect.bottom > lowestDrawn) lowestDrawn = rect.bottom
                }
            }
            y = maxOf(lowestDrawn + postCoversGap, h - footerH - metricsBlockH - metaLineH - 8f)
                .coerceAtMost(h - footerH - metricsBlockH - metaLineH)
        }

        // 3) Single hairline-divided 3-column metrics strip
        val metricsTop = (h - footerH - metricsBlockH - metaLineH).coerceAtLeast(y)
        c.drawLine(padX, metricsTop, w - padX, metricsTop, linePaint)

        val colW = contentW / 3f
        val numAccent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = if (stories) 62f else 54f
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        val numWhite = Paint(numAccent).apply { color = TEXT_PRIMARY }
        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 20f
            letterSpacing = 0.10f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        val numY = metricsTop + if (stories) 78f else 70f
        val capY = numY + 38f
        val divTop = metricsTop + 26f
        val divBot = metricsTop + metricsBlockH - 26f

        // Col 1: Books completed (or read in period)
        val displayCount = if (data.completedCount > 0) data.completedCount else books.size
        val countCaption = when {
            data.completedCount == 1 -> "LIVRO CONCLUÍDO"
            data.completedCount > 1 -> "LIVROS CONCLUÍDOS"
            books.size == 1 -> "LIVRO LIDO"
            else -> "LIVROS LIDOS"
        }
        c.drawText(numbers.format(displayCount), padX, numY, numAccent)
        c.drawText(countCaption, padX, capY, capPaint)

        c.drawLine(padX + colW, divTop, padX + colW, divBot, linePaint)

        // Col 2: Pages read
        val col2X = padX + colW + 28f
        c.drawText(numbers.format(data.totalPagesRead), col2X, numY, numWhite)
        c.drawText("PÁGINAS LIDAS", col2X, capY, capPaint)

        c.drawLine(padX + colW * 2f, divTop, padX + colW * 2f, divBot, linePaint)

        // Col 3: Time + Active days
        val col3X = padX + colW * 2f + 28f
        val timeText = if (data.totalDurationMs > 0L) formatTime(data.totalDurationMs) else "${numbers.format(data.activeDays)}d"
        val timeCap = when {
            data.totalDurationMs > 0L && data.activeDays > 0 -> "${numbers.format(data.activeDays)} DIAS LIDOS"
            data.totalDurationMs > 0L -> "TEMPO LIDO"
            else -> "DIAS ATIVOS"
        }
        c.drawText(timeText, col3X, numY, numWhite)
        c.drawText(timeCap, col3X, capY, capPaint)

        val metricsBottom = metricsTop + metricsBlockH
        c.drawLine(padX, metricsBottom, w - padX, metricsBottom, linePaint)

        // 4) Quiet editorial metadata row (genres + streak / highlight title)
        val metaY = metricsBottom + 44f
        val metaLeftParts = buildList {
            if (data.topGenres.isNotEmpty()) add(data.topGenres.joinToString(" · "))
            if (layout.usesHero && data.topRatedBook != null && data.topGenres.isEmpty()) {
                add("Destaque: ${data.topRatedBook.title}")
            }
        }
        val streakText = if (data.bestStreakInPeriod > 1) "Sequência ${data.bestStreakInPeriod} dias" else ""
        val rightMetaW = if (streakText.isNotBlank()) mutedPaint.measureText(streakText) + 24f else 0f
        if (metaLeftParts.isNotEmpty()) {
            c.drawText(ellipsize(metaLeftParts.joinToString(" · "), mutedPaint, contentW - rightMetaW), padX, metaY, mutedPaint)
        }
        if (streakText.isNotBlank()) {
            c.drawText(streakText, w - padX - mutedPaint.measureText(streakText), metaY, mutedPaint)
        }

        // 5) Minimal footer
        drawFooter(c, w, h, padX, accent, data.title.uppercase(Locale("pt", "BR")))
        return bmp
    }

    /**
     * Renders the editorial borderless "Leituras do mês" vertical list PNG
     * displaying every read book in the month with real 2:3 cover, title, author/pages, and rating.
     */
    fun renderMonthlyList(
        context: Context,
        data: RetrospectiveData,
        format: RetrospectiveFormat,
        accentColor: Int = 0xFFC9A77C.toInt(),
    ): Bitmap {
        val w = format.width
        val padX = 72f
        val contentW = w - padX * 2f
        val books = data.showcaseBooks
        val accent = normalizeAccent(accentColor)
        val numbers = NumberFormat.getIntegerInstance(Locale("pt", "BR"))
        val images = BookImages(context)

        val headerH = 264f
        val rowH = 148f
        val footerH = 110f
        val listH = if (books.isEmpty()) 200f else books.size * rowH
        val neededH = (headerH + listH + footerH + 36f).toInt()
        val h = maxOf(format.height, neededH).coerceAtMost(MAX_CANVAS_HEIGHT)

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawMatteBackdrop(c, w, h, accent)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = HAIRLINE
            strokeWidth = 1.5f
        }
        val kickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 22f
            letterSpacing = 0.16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_PRIMARY
            textSize = 66f
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 24f
        }

        // Header
        val topY = 96f
        c.drawText("LEITURAS DO MÊS", padX, topY, kickerPaint)
        val monthTitle = data.periodLabel.replaceFirstChar { it.titlecase(Locale("pt", "BR")) }
        c.drawText(ellipsize(monthTitle, titlePaint, contentW), padX, topY + 76f, titlePaint)

        val summaryParts = buildList {
            val count = if (data.completedCount > 0) data.completedCount else books.size
            add(if (count == 1) "1 livro" else "${numbers.format(count)} livros")
            if (data.totalPagesRead > 0L) add("${numbers.format(data.totalPagesRead)} páginas")
            if (data.totalDurationMs > 0L) add(formatTime(data.totalDurationMs))
        }.joinToString(" · ")
        c.drawText(summaryParts, padX, topY + 122f, subPaint)
        c.drawLine(padX, headerH - 18f, w - padX, headerH - 18f, linePaint)

        // Vertical borderless book rows
        var y = headerH
        val maxListBottom = h - footerH - 16f
        val bookTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_PRIMARY
            textSize = 31f
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        val bookMetaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 22f
        }
        val ratingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 25f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        if (books.isEmpty()) {
            c.drawText("Nenhuma leitura registrada neste mês.", padX, y + 64f, bookMetaPaint)
        } else {
            val coverW = 74f
            val coverH = 110f
            books.forEachIndexed { idx, book ->
                if (y + rowH > maxListBottom) return@forEachIndexed
                if (idx > 0) {
                    c.drawLine(padX, y, w - padX, y, linePaint)
                }
                val coverTop = y + (rowH - coverH) * 0.5f
                val coverRect = RectF(padX, coverTop, padX + coverW, coverTop + coverH)
                drawCoverTile(c, images, book, coverRect, accent, cornerRadius = 6f, showHeroBadge = false)

                val ratingStr = book.rating?.let { String.format(Locale("pt", "BR"), "★ %.1f", it) }.orEmpty()
                val ratingW = if (ratingStr.isNotBlank()) ratingPaint.measureText(ratingStr) + 20f else 0f
                val textX = coverRect.right + 26f
                val textMaxW = (w - padX - ratingW - textX).coerceAtLeast(120f)

                c.drawText(ellipsize(book.title, bookTitlePaint, textMaxW), textX, y + 62f, bookTitlePaint)
                val meta = buildList {
                    if (book.author.isNotBlank()) add(book.author)
                    if (book.pages > 0) add("${numbers.format(book.pages)} págs")
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    c.drawText(ellipsize(meta, bookMetaPaint, textMaxW), textX, y + 102f, bookMetaPaint)
                }
                if (ratingStr.isNotBlank()) {
                    c.drawText(ratingStr, w - padX - ratingPaint.measureText(ratingStr), y + 82f, ratingPaint)
                }
                y += rowH
            }
        }

        drawFooter(c, w, h, padX, accent, data.periodLabel.uppercase(Locale("pt", "BR")))
        return bmp
    }

    private fun drawMatteBackdrop(c: Canvas, w: Int, h: Int, accent: Int) {
        c.drawColor(BG_MATTE)
        // Ultra-subtle ambient warmth at top (no harsh gradient, no outer box)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f,
                0f,
                w * 0.95f,
                intArrayOf(Color.argb(26, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h * 0.45f, glow)
    }

    private fun drawFooter(c: Canvas, w: Int, h: Int, padX: Float, accent: Int, rightText: String) {
        val footerY = h - 46f
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 21f
            letterSpacing = 0.14f
        }
        val footIcon = 26f
        val footTop = footerY - footIcon + 4f
        val footMark = br.com.viblio.ui.ViblioBookMarkDrawable(accent, Color.WHITE)
        footMark.setBounds(padX.toInt(), footTop.toInt(), (padX + footIcon).toInt(), (footTop + footIcon).toInt())
        footMark.draw(c)
        c.drawText("VIBLIO", padX + footIcon + 10f, footerY, mutedPaint)
        c.drawText(rightText, w - padX - mutedPaint.measureText(rightText), footerY, mutedPaint)
    }

    private fun drawCoverTile(
        c: Canvas,
        images: BookImages,
        book: RetrospectiveBook,
        rect: RectF,
        accent: Int,
        cornerRadius: Float,
        showHeroBadge: Boolean,
    ) {
        // Soft natural elevation shadow
        val shadowRect = RectF(rect.left + 2f, rect.top + 8f, rect.right + 2f, rect.bottom + 10f)
        c.drawRoundRect(shadowRect, cornerRadius, cornerRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55000000
        })

        val save = c.save()
        val clipPath = Path().apply { addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW) }
        c.clipPath(clipPath)

        val bmp = if (book.cover.isNotBlank()) runCatching { images.thumbnail(book.cover) }.getOrNull() else null
        if (bmp != null) {
            val srcRatio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
            val dstRatio = rect.width() / rect.height().coerceAtLeast(1f)
            val srcRect = if (srcRatio > dstRatio) {
                val cropW = (bmp.height * dstRatio).toInt().coerceIn(1, bmp.width)
                val left = (bmp.width - cropW) / 2
                Rect(left, 0, left + cropW, bmp.height)
            } else {
                val cropH = (bmp.width / dstRatio).toInt().coerceIn(1, bmp.height)
                val top = (bmp.height - cropH) / 2
                Rect(0, top, bmp.width, top + cropH)
            }
            c.drawBitmap(bmp, srcRect, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            c.drawRect(rect, Paint().apply { color = 0xFF1A1D22.toInt() })
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                textSize = (rect.width() * 0.13f).coerceIn(16f, 28f)
                typeface = Typeface.create("serif", Typeface.NORMAL)
            }
            c.drawText(ellipsize(book.title, tp, rect.width() - 20f), rect.left + 10f, rect.bottom - 18f, tp)
        }

        if (showHeroBadge && book.rating != null && rect.width() >= 240f) {
            val ratingStr = String.format(Locale("pt", "BR"), "★ %.1f", book.rating)
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                textSize = 24f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val bw = badgePaint.measureText(ratingStr) + 28f
            val bh = 42f
            val bRect = RectF(rect.left + 14f, rect.bottom - 14f - bh, rect.left + 14f + bw, rect.bottom - 14f)
            c.drawRoundRect(bRect, 21f, 21f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC0E1013.toInt() })
            c.drawText(ratingStr, bRect.left + 14f, bRect.top + 29f, badgePaint)
        }

        c.restoreToCount(save)
        c.drawRoundRect(rect, cornerRadius, cornerRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = 0x24FFFFFF
        })
    }

    private fun formatTime(ms: Long): String {
        val sec = ms.coerceAtLeast(0L) / 1000L
        val h = sec / 3600L
        val m = (sec / 60L) % 60L
        return when {
            h > 0L -> if (m == 0L) "${h}h" else "${h}h${m.toString().padStart(2, '0')}"
            m > 0L -> "${m} min"
            else -> "0 min"
        }
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
            if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
                end--
            }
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
