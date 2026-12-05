package br.com.viblio.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import br.com.centralcasa.ui.DisplayUi
import kotlin.math.abs

data class ClubTrackMember(
    val monogram: String,
    val page: Long,
    val isMe: Boolean,
    val avatarPath: String = "",
    val previousPage: Long = page,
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

    fun fraction(page: Float, totalPages: Long): Float {
        if (totalPages <= 0L) return 0f
        return (page.coerceIn(0f, totalPages.toFloat()) / totalPages.toFloat()).coerceIn(0f, 1f)
    }

    /** Smoothly interpolates a single member's page between [previousPage] and [page] at eased [t]. */
    fun interpolatedPage(previousPage: Long, page: Long, t: Float): Float {
        if (previousPage == page) return page.toFloat()
        val clamped = t.coerceIn(0f, 1f)
        return previousPage.toFloat() + (page - previousPage).toFloat() * clamped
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
    ): List<PeerCluster> = clusterPeersAt(peers, totalPages, left, span, thresholdPx) { it.page.toFloat() }

    /** Groups peer avatars at dynamic [pageOf] positions (used during delta-only member glides). */
    fun clusterPeersAt(
        peers: List<ClubTrackMember>,
        totalPages: Long,
        left: Float,
        span: Float,
        thresholdPx: Float,
        pageOf: (ClubTrackMember) -> Float,
    ): List<PeerCluster> {
        if (peers.isEmpty()) return emptyList()
        val ordered = peers.map { it to fraction(pageOf(it), totalPages) }
            .sortedWith(compareBy<Pair<ClubTrackMember, Float>> { it.second }.thenBy { it.first.monogram })
        val clusters = mutableListOf<MutableList<Pair<Float, ClubTrackMember>>>()
        for ((peer, frac) in ordered) {
            val x = left + span * frac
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
 * - Zero p.0 entry animation: every member opens directly on their real page, and only members whose
 *   page changed since the user's previous club visit glide smoothly from previousPage -> page.
 */
class ClubReadingTrackView(
    context: Context,
    private val ui: DisplayUi,
    private val totalPages: Long,
    private val members: List<ClubTrackMember>,
    private val stages: List<ClubTrackStage>,
    loader: FriendCoverLoader? = null,
    ownBitmap: Bitmap? = null,
    private val animStartUptimeMs: Long = 0L,
) : View(context) {
    private val avatars = mutableMapOf<String, Bitmap>()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clipPath = Path()
    private val dstRect = RectF()
    private val drawnLabels = mutableListOf<Float>()
    private val meMember = members.firstOrNull { it.isMe }
    private val peers = members.filter { !it.isMe }
    private val hasPeers = peers.isNotEmpty()
    private val hasAnyDelta = members.any { it.previousPage != it.page }
    private val hasPeerDelta = peers.any { it.previousPage != it.page }
    private val sortedStages = stages.sortedByDescending { if (it.isCurrent) 1 else 0 }
    private val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private var cachedClustersWidth = -1
    private var cachedClusters: List<ClubReadingTrackLayout.PeerCluster> = emptyList()

    private var rawProgress = computeRawProgress()
    private var ticking = false
    private val frameTick = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) {
                ticking = false
                return
            }
            rawProgress = computeRawProgress()
            invalidate()
            if (rawProgress < 1f) {
                postOnAnimation(this)
            } else {
                ticking = false
            }
        }
    }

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

    private fun computeRawProgress(): Float {
        if (!hasAnyDelta || animStartUptimeMs <= 0L || !animatorsEnabled()) return 1f
        val elapsed = SystemClock.uptimeMillis() - animStartUptimeMs
        if (elapsed <= 0L) return 0f
        if (elapsed >= ANIM_DURATION_MS) return 1f
        return elapsed.toFloat() / ANIM_DURATION_MS.toFloat()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rawProgress = computeRawProgress()
        if (rawProgress < 1f && !ticking) {
            ticking = true
            postOnAnimation(frameTick)
        }
    }

    override fun onDetachedFromWindow() {
        ticking = false
        removeCallbacks(frameTick)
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
    private val meTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val peerTypeface = Typeface.create("sans-serif", Typeface.NORMAL)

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
        typeface = peerTypeface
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
        val raw = rawProgress.coerceIn(0f, 1f)
        val ease = if (raw >= 1f) 1f else if (raw <= 0f) 0f else interpolator.getInterpolation(raw)

        // 1) Central progress rail
        canvas.drawLine(left, trackY, right, trackY, railPaint)

        val me = meMember
        if (me != null) {
            val mePage = ClubReadingTrackLayout.interpolatedPage(me.previousPage, me.page, ease)
            val mx = left + span * ClubReadingTrackLayout.fraction(mePage, totalPages)
            if (mx > left + 1f) canvas.drawLine(left, trackY, mx, trackY, fillPaint)
        }

        // 2) Stage ticks on the unobstructed central rail + sparse labels at the bottom
        drawnLabels.clear()
        fun drawTickLabel(x: Float, text: String, color: Int) {
            if (drawnLabels.any { abs(it - x) < 38f * density }) return
            drawnLabels.add(x)
            labelPaint.color = color
            val clampedX = x.coerceIn(18f * density, (width - 18f * density).coerceAtLeast(18f * density))
            canvas.drawText(text, clampedX, labelY, labelPaint)
        }

        sortedStages.forEach { st ->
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
            val mePage = ClubReadingTrackLayout.interpolatedPage(me.previousPage, me.page, ease)
            val mx = left + span * ClubReadingTrackLayout.fraction(mePage, totalPages)
            stemPaint.color = ui.accent
            stemPaint.strokeWidth = (1.5f * density).coerceAtLeast(1.5f)
            canvas.drawLine(mx, meY + meRadius, mx, trackY, stemPaint)

            fillCircle.color = ui.accent
            canvas.drawCircle(mx, trackY, 3f * density, fillCircle)

            drawAvatarCircle(canvas, mx, meY, meRadius, me)
        }

        // 4) Lower lane: peers below the rail, fanned horizontally when clustered
        if (peers.isNotEmpty()) {
            val clusters = if (hasPeerDelta && raw < 1f) {
                ClubReadingTrackLayout.clusterPeersAt(
                    peers = peers,
                    totalPages = totalPages,
                    left = left,
                    span = span,
                    thresholdPx = 16f * density,
                ) { peer -> ClubReadingTrackLayout.interpolatedPage(peer.previousPage, peer.page, ease) }
            } else {
                if (cachedClustersWidth != width) {
                    cachedClustersWidth = width
                    cachedClusters = ClubReadingTrackLayout.clusterPeers(
                        peers = peers,
                        totalPages = totalPages,
                        left = left,
                        span = span,
                        thresholdPx = 16f * density,
                    )
                }
                cachedClusters
            }
            val minPeerX = peerRadius + 3f * density
            val maxPeerX = (width - peerRadius - 3f * density).coerceAtLeast(minPeerX)
            val fanStep = 15f * density

            for (cluster in clusters) {
                val anchorX = cluster.anchorX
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
            monoPaint.typeface = if (m.isMe) meTypeface else peerTypeface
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
        monoPaint.typeface = meTypeface
        val fm = monoPaint.fontMetrics
        val dy = -(fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, cx, cy + dy, monoPaint)

        ringPaint.color = ui.galleryHairline(210)
        ringPaint.strokeWidth = 1.4f * density
        canvas.drawCircle(cx, cy, r, ringPaint)
    }

    companion object {
        private const val MAX_CLUSTER_VISIBLE = 4
        const val ANIM_DURATION_MS = 750L
    }
}
