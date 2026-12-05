package br.com.viblio.ui

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.MessageDigest

/**
 * Lightweight profile-scoped offline cache for the first page of Feed, Clubs list,
 * and last-seen club reading track pages (for entry-only delta glides).
 * Never stores tokens or credentials; strictly bounded and cleared on logout/profile switch.
 */
class SocialCache(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "viblio_social_cache"
        const val MAX_JSON_BYTES = 256 * 1024
        const val MAX_TRACK_KEYS = 64

        internal fun scopeKey(identity: String): String {
            if (identity.isBlank()) return ""
            return MessageDigest.getInstance("SHA-256")
                .digest(identity.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
                .take(24)
        }

        internal fun parseBounded(raw: String?): JsonObject? {
            if (raw.isNullOrBlank()) return null
            if (raw.length > MAX_JSON_BYTES || raw.toByteArray().size > MAX_JSON_BYTES) return null
            return runCatching { JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()
        }

        internal fun readTrackPagesFrom(root: JsonObject?, trackKey: String): Map<String, Long>? {
            if (root == null || trackKey.isBlank()) return null
            val entry = root.get(trackKey)?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val result = linkedMapOf<String, Long>()
            for ((user, value) in entry.entrySet()) {
                if (user.isBlank() || !value.isJsonPrimitive) continue
                val page = runCatching { value.asLong }.getOrNull() ?: continue
                if (page >= 0L) result[user] = page
            }
            return result
        }

        internal fun writeTrackPagesTo(
            existing: JsonObject?,
            trackKey: String,
            pages: Map<String, Long>,
            maxKeys: Int = MAX_TRACK_KEYS,
        ): JsonObject {
            val ordered = linkedMapOf<String, JsonObject>()
            if (existing != null) {
                for ((k, v) in existing.entrySet()) {
                    if (k.isNotBlank() && k != trackKey && v.isJsonObject) {
                        ordered[k] = v.asJsonObject
                    }
                }
            }
            val next = JsonObject()
            pages.entries.take(150).forEach { (user, page) ->
                if (user.isNotBlank() && page >= 0L) next.addProperty(user, page)
            }
            if (trackKey.isNotBlank()) ordered[trackKey] = next
            val limit = maxKeys.coerceAtLeast(1)
            while (ordered.size > limit) {
                val eldest = ordered.keys.firstOrNull() ?: break
                ordered.remove(eldest)
            }
            return JsonObject().apply {
                ordered.forEach { (k, v) -> add(k, v) }
            }
        }
    }

    private fun key(identity: String, slot: String): String? {
        val scope = scopeKey(identity)
        return if (scope.isBlank()) null else "${scope}_$slot"
    }

    fun saveFeed(identity: String, payload: JsonObject) = save(identity, "feed", payload)
    fun loadFeed(identity: String): JsonObject? = load(identity, "feed")

    fun saveClubs(identity: String, payload: JsonObject) = save(identity, "clubs", payload)
    fun loadClubs(identity: String): JsonObject? = load(identity, "clubs")

    fun loadClubTrackPages(identity: String, trackKey: String): Map<String, Long>? {
        if (identity.isBlank() || trackKey.isBlank()) return null
        return readTrackPagesFrom(load(identity, "club_track_pages"), trackKey)
    }

    fun saveClubTrackPages(identity: String, trackKey: String, pages: Map<String, Long>) {
        if (identity.isBlank() || trackKey.isBlank()) return
        val updated = writeTrackPagesTo(load(identity, "club_track_pages"), trackKey, pages)
        save(identity, "club_track_pages", updated)
    }

    fun clear(identity: String) {
        val scope = scopeKey(identity)
        if (scope.isBlank()) return
        prefs.edit()
            .remove("${scope}_feed")
            .remove("${scope}_clubs")
            .remove("${scope}_club_track_pages")
            .apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun save(identity: String, slot: String, payload: JsonObject) {
        val k = key(identity, slot) ?: return
        val raw = payload.toString()
        if (raw.length > MAX_JSON_BYTES || raw.toByteArray().size > MAX_JSON_BYTES) return
        prefs.edit().putString(k, raw).apply()
    }

    private fun load(identity: String, slot: String): JsonObject? {
        val k = key(identity, slot) ?: return null
        return parseBounded(prefs.getString(k, null))
    }
}
