package br.com.viblio.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import br.com.centralcasa.R
import br.com.centralcasa.data.HomeAssistantCredentials
import br.com.viblio.ViblioActivity
import br.com.viblio.account.AccountApi
import br.com.viblio.account.AccountConnection
import br.com.viblio.account.SocialRequests
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.concurrent.Executors

data class SocialSummary(
    val friendRequests: Int = 0,
    val clubInvites: Int = 0,
    val openVotes: Int = 0,
    val unreadMessages: Int = 0,
) {
    val clubsTotal: Int get() = unreadMessages + clubInvites + openVotes
    val total: Int get() = friendRequests + clubsTotal

    fun targetTab(): String = when {
        clubsTotal > 0 -> "clubs"
        friendRequests > 0 -> "friends"
        else -> "feed"
    }

    fun signature(): String = "$friendRequests:$clubInvites:$openVotes:$unreadMessages"

    fun notificationBody(): String {
        val parts = mutableListOf<String>()
        if (unreadMessages > 0) parts.add(if (unreadMessages == 1) "1 nova mensagem no clube" else "$unreadMessages novas mensagens nos clubes")
        if (friendRequests > 0) parts.add(if (friendRequests == 1) "1 pedido de amizade" else "$friendRequests pedidos de amizade")
        if (clubInvites > 0) parts.add(if (clubInvites == 1) "1 convite de clube" else "$clubInvites convites de clube")
        if (openVotes > 0) parts.add(if (openVotes == 1) "1 votação aberta" else "$openVotes votações abertas")
        return parts.joinToString(" · ")
    }

    companion object {
        fun fromJson(obj: JsonObject?): SocialSummary {
            if (obj == null) return SocialSummary()
            fun num(k: String) = obj.get(k)?.takeIf { it.isJsonPrimitive }?.runCatching { asInt }?.getOrDefault(0)?.coerceAtLeast(0) ?: 0
            return SocialSummary(
                friendRequests = num("friend_requests"),
                clubInvites = num("club_invites"),
                openVotes = num("open_votes"),
                unreadMessages = num("unread_messages"),
            )
        }
    }
}

data class SocialClubPreview(
    val clubId: String,
    val clubName: String,
    val bookTitle: String,
    val coverPath: String,
    val unreadCount: Int,
)

/**
 * 100% self-hosted periodic social activity checker using native Android JobScheduler (no Firebase).
 */
class SocialCheckJobService : JobService() {
    @Volatile private var activeConnection: AccountConnection? = null
    @Volatile private var cancelled = false

    override fun onStartJob(params: JobParameters): Boolean {
        val appCtx = applicationContext
        if (!SocialNotifier.isEnabled(appCtx)) return false
        cancelled = false
        executor.execute {
            try {
                val summary = SocialNotifier.fetchSummaryBlocking(appCtx) { activeConnection = it }
                if (!cancelled && summary != null) {
                    SocialNotifier.maybeNotifyWithCoverBlocking(appCtx, summary) { activeConnection = it }
                }
            } finally {
                activeConnection = null
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        cancelled = true
        val conn = activeConnection
        activeConnection = null
        if (conn != null) executor.execute { runCatching { conn.cancel() } }
        return false
    }

    private companion object {
        val executor = Executors.newSingleThreadExecutor()
    }
}

object SocialNotifier {
    private const val PREFS = "viblio_social_notifier"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_SIG = "last_sig"
    private const val KEY_LAST_TOTAL = "last_total"
    private const val LEGACY_CHANNEL_ID = "viblio_social_activity"
    private const val CHANNEL_ID = "viblio_social_messages_v2"
    private const val NOTIF_ID = 6204
    private const val JOB_ID = 6204
    internal const val INTERVAL_MS = 15L * 60L * 1000L
    private const val FLEX_MS = 5L * 60L * 1000L

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
        if (enabled) schedule(appCtx, forceReschedule = true) else cancel(appCtx)
    }

    /**
     * Schedules the periodic JobScheduler task WITHOUT cancelling/resetting an already pending job
     * of the same interval (resetting on every onStart() delays periodic execution).
     */
    fun schedule(context: Context, forceReschedule: Boolean = false) {
        val appCtx = context.applicationContext
        if (!isEnabled(appCtx)) return
        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (!forceReschedule && Build.VERSION.SDK_INT >= 24) {
            val existing = runCatching { scheduler.getPendingJob(JOB_ID) }.getOrNull()
            if (existing != null && existing.intervalMillis == INTERVAL_MS) return
        }
        val builder = JobInfo.Builder(JOB_ID, ComponentName(appCtx, SocialCheckJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
        if (Build.VERSION.SDK_INT >= 24) {
            builder.setPeriodic(INTERVAL_MS, FLEX_MS)
        } else {
            builder.setPeriodic(INTERVAL_MS)
        }
        runCatching { scheduler.schedule(builder.build()) }
    }

    fun cancel(context: Context) {
        val appCtx = context.applicationContext
        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        runCatching { scheduler?.cancel(JOB_ID) }
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { nm?.cancel(NOTIF_ID) }
    }

    fun clearState(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_LAST_SIG)
            .remove(KEY_LAST_TOTAL)
            .apply()
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { nm?.cancel(NOTIF_ID) }
    }

    fun markSeen(context: Context, summary: SocialSummary) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_SIG, summary.signature())
            .putInt(KEY_LAST_TOTAL, summary.total)
            .apply()
        if (summary.total == 0) {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            runCatching { nm?.cancel(NOTIF_ID) }
        }
    }

    internal fun shouldNotify(previousSig: String, previousTotal: Int, next: SocialSummary): Boolean {
        if (next.total <= 0) return false
        if (next.signature() == previousSig) return false
        return next.total > previousTotal || previousSig.isBlank()
    }

    internal fun pickNotificationClub(clubsResponse: JsonObject?): SocialClubPreview? {
        val items = clubsResponse?.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        fun JsonObject.str(k: String) = get(k)?.takeUnless { it.isJsonNull }?.runCatching { asString }?.getOrNull().orEmpty().trim()
        fun JsonObject.num(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.runCatching { asInt }?.getOrDefault(0) ?: 0
        fun JsonObject.obj(k: String) = get(k)?.takeIf { it.isJsonObject }?.asJsonObject

        val parsed = items.mapNotNull { el ->
            val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val id = o.str("id")
            if (id.isBlank()) return@mapNotNull null
            val status = o.str("status")
            val book = o.obj("book")
            Triple(
                status,
                o.str("state"),
                SocialClubPreview(
                    clubId = id,
                    clubName = o.str("name"),
                    bookTitle = book?.str("title").orEmpty(),
                    coverPath = book?.str("cover").orEmpty(),
                    unreadCount = o.num("unread_count").coerceAtLeast(0),
                ),
            )
        }
        val unreadBest = parsed
            .filter { (status, _, preview) -> status != "invited" && preview.unreadCount > 0 }
            .sortedWith(
                compareByDescending<Triple<String, String, SocialClubPreview>> { it.third.unreadCount }
                    .thenByDescending { it.third.coverPath.isNotBlank() },
            )
            .firstOrNull()?.third
        if (unreadBest != null) return unreadBest
        return parsed.firstOrNull { (status, state, _) -> status == "invited" || state == "voting" }?.third
    }

    private fun openSessionApi(context: Context): AccountApi? {
        val secret = HomeAssistantCredentials(context, "viblio_account_session", "viblio_account_session_key")
        val raw = runCatching { secret.load() }.getOrNull().orEmpty()
        if (raw.isBlank()) return null
        val session = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return null
        val address = session.get("address")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        val token = session.get("token")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (address.isBlank() || token.isBlank()) return null
        return AccountApi(address, token)
    }

    internal fun fetchSummaryBlocking(
        context: Context,
        onConnection: (AccountConnection) -> Unit = {},
    ): SocialSummary? {
        val api = openSessionApi(context) ?: return null
        val conn = AccountConnection()
        onConnection(conn)
        return try {
            val res = SocialRequests.call(api, "/v1/social/summary", "GET", null, conn)
            SocialSummary.fromJson(res)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { api.close() }
        }
    }

    private fun decodeSquareCover(bytes: ByteArray, sizePx: Int = 192): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        return try {
            val srcW = decoded.width
            val srcH = decoded.height
            val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val scale = maxOf(sizePx.toFloat() / srcW, sizePx.toFloat() / srcH)
            val cropW = (sizePx / scale).toInt().coerceIn(1, srcW)
            val cropH = (sizePx / scale).toInt().coerceIn(1, srcH)
            val left = ((srcW - cropW) / 2).coerceAtLeast(0)
            val top = ((srcH - cropH) / 2).coerceAtLeast(0)
            canvas.drawBitmap(decoded, Rect(left, top, left + cropW, top + cropH), Rect(0, 0, sizePx, sizePx), null)
            out
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /**
     * Checks deduplication first, then (only when notifying about club activity) fetches the
     * active club's book cover so the Android notification displays the book cover as its large icon.
     */
    internal fun maybeNotifyWithCoverBlocking(
        context: Context,
        summary: SocialSummary,
        onConnection: (AccountConnection) -> Unit = {},
    ) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prevSig = prefs.getString(KEY_LAST_SIG, "").orEmpty()
        val prevTotal = prefs.getInt(KEY_LAST_TOTAL, 0)
        prefs.edit().putString(KEY_LAST_SIG, summary.signature()).putInt(KEY_LAST_TOTAL, summary.total).apply()
        if (!shouldNotify(prevSig, prevTotal, summary)) return

        var preview: SocialClubPreview? = null
        var coverBitmap: Bitmap? = null
        if (summary.clubsTotal > 0) {
            val api = openSessionApi(appCtx)
            if (api != null) {
                try {
                    val conn = AccountConnection()
                    onConnection(conn)
                    val clubsRes = runCatching { SocialRequests.call(api, "/v1/clubs", "GET", null, conn) }.getOrNull()
                    preview = pickNotificationClub(clubsRes)
                    val coverPath = preview?.coverPath.orEmpty()
                    if (coverPath.isNotBlank()) {
                        val bytes = runCatching { api.thumbnail(coverPath) }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            coverBitmap = runCatching { decodeSquareCover(bytes) }.getOrNull()
                        }
                    }
                } finally {
                    runCatching { api.close() }
                }
            }
        }
        postNotification(appCtx, summary, preview, coverBitmap)
    }

    @Suppress("DEPRECATION")
    internal fun maybeNotify(context: Context, summary: SocialSummary) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prevSig = prefs.getString(KEY_LAST_SIG, "").orEmpty()
        val prevTotal = prefs.getInt(KEY_LAST_TOTAL, 0)
        prefs.edit().putString(KEY_LAST_SIG, summary.signature()).putInt(KEY_LAST_TOTAL, summary.total).apply()
        if (!shouldNotify(prevSig, prevTotal, summary)) return
        postNotification(appCtx, summary, null, null)
    }

    @Suppress("DEPRECATION")
    private fun postNotification(
        appCtx: Context,
        summary: SocialSummary,
        club: SocialClubPreview?,
        coverBitmap: Bitmap?,
    ) {
        val baseBody = summary.notificationBody()
        if (baseBody.isBlank()) return
        val title = when {
            club != null && club.clubName.isNotBlank() && summary.unreadMessages > 0 -> club.clubName
            summary.clubsTotal > 0 -> "Viblio · Clubes"
            else -> "Viblio · Amigos"
        }
        val body = if (club != null && club.bookTitle.isNotBlank() && summary.unreadMessages > 0) {
            "${club.bookTitle} · $baseBody"
        } else baseBody

        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
            val ch = NotificationChannel(CHANNEL_ID, "Mensagens e clubes", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avisos de novas mensagens nos clubes, convites e votações."
                enableVibration(true)
                setShowBadge(true)
            }
            nm.createNotificationChannel(ch)
        }
        val deepLink = Uri.parse("viblio://friends?tab=${summary.targetTab()}")
        val openIntent = Intent(Intent.ACTION_VIEW, deepLink, appCtx, ViblioActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val pi = PendingIntent.getActivity(appCtx, NOTIF_ID, openIntent, flags)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(appCtx, CHANNEL_ID)
        } else {
            android.app.Notification.Builder(appCtx)
                .setPriority(android.app.Notification.PRIORITY_HIGH)
                .setDefaults(android.app.Notification.DEFAULT_ALL)
        }
        builder
            .setSmallIcon(R.drawable.ic_viblio_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(android.app.Notification.BigTextStyle().bigText(body))
            .setCategory(android.app.Notification.CATEGORY_MESSAGE)
            .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setAutoCancel(true)
            .setContentIntent(pi)
        if (coverBitmap != null && !coverBitmap.isRecycled) {
            builder.setLargeIcon(coverBitmap)
        }
        runCatching { nm.notify(NOTIF_ID, builder.build()) }
    }
}
