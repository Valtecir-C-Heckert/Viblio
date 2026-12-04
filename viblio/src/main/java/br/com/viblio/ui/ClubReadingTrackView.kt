package br.com.viblio.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import br.com.centralcasa.ui.DisplayUi
import kotlin.math.abs

data class ClubTrackMember(
    val monogram: String,
    val page: Long,
    val isMe: Boolean,
    val avatarPath: String = "",
)

data class ClubTrackStage(
    val number: Int,
    val pageLimit: Long,
    val isCurrent: Boolean,
)

/** Pure-Kotlin positioning math for the dual-lane club reading track (JVM unit-testable). */
object ClubReadingTrackLayout {
    data class PeerCluster(
        val anchorX: Float,
        val members: List<ClubTrackMember>,
    )

    fun fraction(page: Long, totalPages: Long): Float {
        if (totalPages <= 0L) return 0f
        return (page.coerceIn(0L, totalPages).toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Dual-lane assignment: current user sits in the upper lane (-1),
     * peers sit in the lower lane (+1) with horizontal fanning when clustered.
     */
    fun place(members: List<ClubTrackMember>, totalPages: Long, clusterThreshold: Float = 0.06f): List<Pair<Float, Int>> {
        val sortedPeers = members.mapIndexedNotNull { idx, m ->
            if (m.isMe) null else idx to fraction(m.page, totalPages)
        }.sortedBy { it.second }
        val peerSlot = mutableMapOf<Int, Int>()
        var lastFrac = -1f
        var slot = 1
        sortedPeers.forEach { (idx, frac) ->
            if (lastFrac >= 0f && (frac - lastFrac) < clusterThreshold) {
                slot++
            } else {
                slot = 1
            }
            peerSlot[idx] = slot
            lastFrac = frac
        }
        return members.mapIndexed { idx, m ->
            val f = fraction(m.page, totalPages)
            if (m.isMe) f to -1 else f to (peerSlot[idx] ?: 1)
        }
    }

    /** Groups peer avatars within [thresholdPx] horizontally so tied readers fan cleanly below the rail. */
    fun clusterPeers(
        peers: List<ClubTrackMember>,
        totalPages: Long,
        left: Float,
        span: Float,
        thresholdPx: Float,
    ): List<PeerCluster> {
        if (peers.isEmpty()) return emptyList()
        val ordered = peers.sortedWith(compareBy<ClubTrackMember> { fraction(it.page, totalPages) }.thenBy { it.monogram })
        val clusters = mutableListOf<MutableList<Pair<Float, ClubTrackMember>>>()
        for (peer in ordered) {
            val x = left + span * fraction(peer.page, totalPages)
            val last = clusters.lastOrNull()
            if (last != null && abs(x - last.first().first) <= thresholdPx) {
                last.add(x to peer)
            } else {
                clusters.add(mutableListOf(x to peer))
            }
        }
        return clusters.map { group ->
            val avgX = group.map { it.first }.average().toFloat()
            PeerCluster(anchorX = avgX, members = group.map { it.second })
        }
    }

    /** Computes clamped horizontal centers for [count] fanned circles around [anchorX]. */
    fun fanCenters(
        anchorX: Float,
        count: Int,
        stepPx: Float,
        minX: Float,
        maxX: Float,
    ): List<Float> {
        if (count <= 0) return emptyList()
        val hi = maxX.coerceAtLeast(minX)
        if (count == 1) return listOf(anchorX.coerceIn(minX, hi))
        val available = (hi - minX).coerceAtLeast(0f)
        val effStep = if (stepPx * (count - 1) > available) available / (count - 1) else stepPx
        val totalW = effStep * (count - 1)
        val start = (anchorX - totalW / 2f).coerceIn(minX, (hi - totalW).coerceAtLeast(minX))
        return List(count) { idx -> (start + idx * effStep).coerceIn(minX, hi) }
    }
}

/**
 * Editorial dual-lane club reading track (Alternative B):
 * - Current user ("Você") always sits above the rail with an accent pin pointing to their exact page.
 * - Other participants always sit below the rail, fanning cleanly horizontally when tied on the same page.
 * - The central progress rail and stage tick marks remain unobstructed in the middle.
 */
class ClubReadingTrackView(
    context: Context,
    private val ui: DisplayUi,
    private val totalPages: Long,
    private val members: List<ClubTrackMember>,
    private val stages: List<ClubTrackStage>,
    loader: FriendCoverLoader? = null,
    ownBitmap: Bitmap? = null,
    private val animateEntry: Boolean = false,
) : View(context) {
    private val avatars = mutableMapOf<String, Bitmap>()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clipPath = Path()
    private val dstRect = RectF()
    private val hasPeers = members.any { !it.isMe }
    private var entryProgress = if (animateEntry && android.animation.ValueAnimator.areAnimatorsEnabled()) 0f else 1f
    private var entryAnimator: android.animation.ValueAnimator? = null

    init {
        if (ownBitmap != null && !ownBitmap.isRecycled) {
            members.firstOrNull { it.isMe && it.avatarPath.isNotBlank() }?.let {
                avatars[it.avatarPath] = ownBitmap
            }
        }
        if (loader != null) {
            members.map { it.avatarPath }.filter { it.isNotBlank() && !avatars.containsKey(it) }.distinct().forEach { path ->
                loader.bitmap(path, eager = true) { bmp ->
                    if (bmp != null && !bmp.isRecycled) {
                        avatars[path] = bmp
                        invalidate()
                    }
                }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animateEntry && entryProgress < 1f && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            entryAnimator?.cancel()
            entryAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 580L
                interpolator = android.view.animation.DecelerateInterpolator(2.2f)
                addUpdateListener {
                    entryProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            entryProgress = 1f
        }
    }

    override fun onDetachedFromWindow() {
        entryAnimator?.cancel()
        entryAnimator = null
        super.onDetachedFromWindow()
    }

    private val density = context.resources.displayMetrics.density
    private val scaledDensity = context.resources.displayMetrics.scaledDensity
    private val meRadius = 12.5f * density
    private val peerRadius = 10f * density
    private val padX = meRadius + 5f * density
    private val meY = 16f * density
    private val trackY = 39f * density
    private val peerY = 58f * density
    private val labelY = (if (hasPeers) 82f else 57f) * density
    private val totalHeightPx = ((if (hasPeers) 88f else 63f) * density).toInt()

    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.galleryHairline(130)
        strokeWidth = (2f * density).coerceAtLeast(2f)
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.tint(ui.accent, 118)
        strokeWidth = (2f * density).coerceAtLeast(2f)
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = (2f * density).coerceAtLeast(2f)
        strokeCap = Paint.Cap.ROUND
    }
    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }
    private val fillCircle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (2.2f * density).coerceAtLeast(2f)
        color = ui.background
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(ui.dp(200))
        setMeasuredDimension(w, totalHeightPx)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = padX
        val right = (width - padX).coerceAtLeast(left + 1f)
        val span = right - left
        val anim = entryProgress.coerceIn(0f, 1f)

        // 1) Central progress rail
        canvas.drawLine(left, trackY, right, trackY, railPaint)

        val me = members.firstOrNull { it.isMe }
        if (me != null) {
            val mx = left + span * ClubReadingTrackLayout.fraction(me.page, totalPages) * anim
            if (mx > left + 1f) canvas.drawLine(left, trackY, mx, trackY, fillPaint)
        }

        // 2) Stage ticks on the unobstructed central rail + sparse labels at the bottom
        val drawnLabels = mutableListOf<Float>()
        fun drawTickLabel(x: Float, text: String, color: Int) {
            if (drawnLabels.any { abs(it - x) < 38f * density }) return
            drawnLabels.add(x)
            labelPaint.color = color
            val clampedX = x.coerceIn(18f * density, (width - 18f * density).coerceAtLeast(18f * density))
            canvas.drawText(text, clampedX, labelY, labelPaint)
        }

        stages.sortedByDescending { if (it.isCurrent) 1 else 0 }.forEach { st ->
            val f = ClubReadingTrackLayout.fraction(st.pageLimit, totalPages)
            val sx = left + span * f
            val halfH = (if (st.isCurrent) 7f else 5f) * density
            tickPaint.color = if (st.isCurrent) ui.accent else ui.galleryHairline(180)
            canvas.drawLine(sx, trackY - halfH, sx, trackY + halfH, tickPaint)
            drawTickLabel(sx, "E${st.number}·${st.pageLimit}", if (st.isCurrent) ui.accent else ui.tint(ui.muted, 175))
        }
        drawTickLabel(left, "p.0", ui.tint(ui.muted, 155))
        drawTickLabel(right, totalPages.toString(), ui.tint(ui.muted, 155))

        // 3) Upper lane: current user ("Você") with accent pin down to exact page on rail
        if (me != null) {
            val mx = left + span * ClubReadingTrackLayout.fraction(me.page, totalPages) * anim
            stemPaint.color = ui.accent
            stemPaint.strokeWidth = (1.5f * density).coerceAtLeast(1.5f)
            canvas.drawLine(mx, meY + meRadius, mx, trackY, stemPaint)

            fillCircle.color = ui.accent
            canvas.drawCircle(mx, trackY, 3f * density, fillCircle)

            drawAvatarCircle(canvas, mx, meY, meRadius, me)
        }

        // 4) Lower lane: peers below the rail, fanned horizontally when clustered
        val peers = members.filter { !it.isMe }
        if (peers.isNotEmpty()) {
            val clusters = ClubReadingTrackLayout.clusterPeers(
                peers = peers,
                totalPages = totalPages,
                left = left,
                span = span,
                thresholdPx = 16f * density,
            )
            val minPeerX = peerRadius + 3f * density
            val maxPeerX = (width - peerRadius - 3f * density).coerceAtLeast(minPeerX)
            val fanStep = 15f * density * anim

            for (cluster in clusters) {
                val anchorX = left + (cluster.anchorX - left) * anim
                stemPaint.color = ui.galleryHairline(165)
                stemPaint.strokeWidth = (1.3f * density).coerceAtLeast(1.2f)
                canvas.drawLine(anchorX, trackY + 2f * density, anchorX, peerY - peerRadius, stemPaint)

                val showOverflow = cluster.members.size > MAX_CLUSTER_VISIBLE
                val visible = if (showOverflow) cluster.members.take(MAX_CLUSTER_VISIBLE - 1) else cluster.members
                val overflowCount = if (showOverflow) cluster.members.size - visible.size else 0
                val slots = visible.size + if (showOverflow) 1 else 0
                val centers = ClubReadingTrackLayout.fanCenters(anchorX, slots, fanStep, minPeerX, maxPeerX)

                visible.forEachIndexed { idx, peer ->
                    drawAvatarCircle(canvas, centers[idx], peerY, peerRadius, peer)
                }
                if (showOverflow) {
                    drawOverflowBadge(canvas, centers.last(), peerY, peerRadius, "+$overflowCount")
                }
            }
        }
    }

    private fun drawAvatarCircle(canvas: Canvas, cx: Float, cy: Float, r: Float, m: ClubTrackMember) {
        // Dark cutout ring separates adjacent fanned avatars cleanly
        canvas.drawCircle(cx, cy, r + 1.1f * density, cutoutPaint)

        fillCircle.color = if (m.isMe) ui.accent else ui.surface
        canvas.drawCircle(cx, cy, r, fillCircle)

        val bmp = m.avatarPath.takeIf { it.isNotBlank() }?.let { avatars[it] }?.takeIf { !it.isRecycled }
        if (bmp != null) {
            val save = canvas.save()
            clipPath.reset()
            clipPath.addCircle(cx, cy, r, Path.Direction.CW)
            canvas.clipPath(clipPath)
            dstRect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawBitmap(bmp, null, dstRect, bitmapPaint)
            canvas.restoreToCount(save)
        } else {
            monoPaint.color = if (m.isMe) ui.background else ui.text
            monoPaint.textSize = (if (m.isMe) 10.5f else 9f) * scaledDensity
            monoPaint.typeface = Typeface.create(if (m.isMe) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            val fm = monoPaint.fontMetrics
            val dy = -(fm.ascent + fm.descent) * 0.5f
            canvas.drawText(m.monogram.take(1), cx, cy + dy, monoPaint)
        }

        ringPaint.color = if (m.isMe) ui.text else ui.galleryHairline(210)
        ringPaint.strokeWidth = (if (m.isMe) 1.8f else 1.4f) * density
        canvas.drawCircle(cx, cy, r, ringPaint)
    }

    private fun drawOverflowBadge(canvas: Canvas, cx: Float, cy: Float, r: Float, label: String) {
        canvas.drawCircle(cx, cy, r + 1.1f * density, cutoutPaint)
        fillCircle.color = ui.activeSurface
        canvas.drawCircle(cx, cy, r, fillCircle)

        monoPaint.color = ui.accent
        monoPaint.textSize = 8.5f * scaledDensity
        monoPaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val fm = monoPaint.fontMetrics
        val dy = -(fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, cx, cy + dy, monoPaint)

        ringPaint.color = ui.galleryHairline(210)
        ringPaint.strokeWidth = 1.4f * density
        canvas.drawCircle(cx, cy, r, ringPaint)
    }

    private companion object {
        const val MAX_CLUSTER_VISIBLE = 4
    }
}
