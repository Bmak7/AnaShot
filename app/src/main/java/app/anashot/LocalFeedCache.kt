package app.anashot

import app.anashot.api.Channel
import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Version-keyed local disk cache for per-provider matches and channels.
 * Enables instant cold startup (<100ms) while live network refreshes run in the background,
 * and automatically discards stale cached data whenever a provider's OTA version bumps.
 */
internal class LocalFeedCache(cacheRoot: File) {
    private val dir = File(cacheRoot, "feed-cache")

    private fun safeId(providerId: String): String =
        providerId.replace(Regex("[^a-zA-Z0-9_-]"), "_")

    private fun matchesFile(providerId: String) = File(dir, "matches_${safeId(providerId)}.json")
    private fun channelsFile(providerId: String) = File(dir, "channels_${safeId(providerId)}.json")

    fun saveMatches(providerId: String, providerVersion: Int, matches: List<Match>, now: Long = System.currentTimeMillis()) {
        runCatching {
            dir.mkdirs()
            val arr = JSONArray()
            for (m in matches) {
                arr.put(
                    JSONObject().apply {
                        put("eventRef", m.eventRef)
                        put("homeName", m.home.name)
                        if (m.home.goals != null) put("homeGoals", m.home.goals)
                        if (!m.home.badgeUrl.isNullOrBlank()) put("homeBadge", m.home.badgeUrl)
                        put("awayName", m.away.name)
                        if (m.away.goals != null) put("awayGoals", m.away.goals)
                        if (!m.away.badgeUrl.isNullOrBlank()) put("awayBadge", m.away.badgeUrl)
                        if (!m.competition.isNullOrBlank()) put("competition", m.competition)
                        if (m.kickoffUtc != null) put("kickoffUtc", m.kickoffUtc)
                        if (m.endUtc != null) put("endUtc", m.endUtc)
                        put("status", m.status.name)
                        if (m.minute != null) put("minute", m.minute)
                        if (!m.fixtureId.isNullOrBlank()) put("fixtureId", m.fixtureId)
                        if (!m.channel.isNullOrBlank()) put("channel", m.channel)
                        if (!m.commentary.isNullOrBlank()) put("commentary", m.commentary)
                        if (!m.leagueLogoUrl.isNullOrBlank()) put("leagueLogoUrl", m.leagueLogoUrl)
                        put("hasStream", m.hasStream)
                    }
                )
            }
            val root = JSONObject()
                .put("version", providerVersion)
                .put("savedAt", now)
                .put("matches", arr)
            writeAtomic(matchesFile(providerId), root.toString())
        }
    }

    fun loadMatches(providerId: String, expectedVersion: Int, now: Long = System.currentTimeMillis()): List<Match>? {
        val file = matchesFile(providerId)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val version = root.optInt("version", -1)
            val savedAt = root.optLong("savedAt", 0L)
            if (version != expectedVersion || now - savedAt !in 0L..MATCHES_MAX_AGE_MS) {
                file.delete()
                return null
            }
            val arr = root.optJSONArray("matches") ?: run {
                file.delete()
                return null
            }
            val out = ArrayList<Match>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val eventRef = o.optString("eventRef", "")
                val homeName = o.optString("homeName", "")
                val awayName = o.optString("awayName", "")
                if (eventRef.isBlank() || homeName.isBlank() || awayName.isBlank()) continue
                val status = runCatching { Status.valueOf(o.optString("status", Status.SCHEDULED.name)) }
                    .getOrDefault(Status.SCHEDULED)
                out += Match(
                    eventRef = eventRef,
                    home = Team(
                        name = homeName,
                        goals = if (o.has("homeGoals")) o.optInt("homeGoals") else null,
                        badgeUrl = o.optString("homeBadge", "").ifBlank { null }
                    ),
                    away = Team(
                        name = awayName,
                        goals = if (o.has("awayGoals")) o.optInt("awayGoals") else null,
                        badgeUrl = o.optString("awayBadge", "").ifBlank { null }
                    ),
                    competition = o.optString("competition", "").ifBlank { null },
                    kickoffUtc = if (o.has("kickoffUtc")) o.optLong("kickoffUtc") else null,
                    endUtc = if (o.has("endUtc")) o.optLong("endUtc") else null,
                    status = status,
                    minute = if (o.has("minute")) o.optInt("minute") else null,
                    fixtureId = o.optString("fixtureId", "").ifBlank { null },
                    channel = o.optString("channel", "").ifBlank { null },
                    commentary = o.optString("commentary", "").ifBlank { null },
                    leagueLogoUrl = o.optString("leagueLogoUrl", "").ifBlank { null },
                    hasStream = o.optBoolean("hasStream", true)
                )
            }
            out
        }.getOrElse {
            file.delete()
            null
        }
    }

    fun saveChannels(providerId: String, providerVersion: Int, channels: List<Channel>, now: Long = System.currentTimeMillis()) {
        runCatching {
            dir.mkdirs()
            val arr = JSONArray()
            for (c in channels) {
                arr.put(
                    JSONObject().apply {
                        put("ref", c.ref)
                        put("name", c.name)
                        if (!c.group.isNullOrBlank()) put("group", c.group)
                        if (!c.logoUrl.isNullOrBlank()) put("logoUrl", c.logoUrl)
                    }
                )
            }
            val root = JSONObject()
                .put("version", providerVersion)
                .put("savedAt", now)
                .put("channels", arr)
            writeAtomic(channelsFile(providerId), root.toString())
        }
    }

    fun loadChannels(providerId: String, expectedVersion: Int, now: Long = System.currentTimeMillis()): List<Channel>? {
        val file = channelsFile(providerId)
        if (!file.isFile) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val version = root.optInt("version", -1)
            val savedAt = root.optLong("savedAt", 0L)
            if (version != expectedVersion || now - savedAt !in 0L..CHANNELS_MAX_AGE_MS) {
                file.delete()
                return null
            }
            val arr = root.optJSONArray("channels") ?: run {
                file.delete()
                return null
            }
            val out = ArrayList<Channel>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ref = o.optString("ref", "")
                val name = o.optString("name", "")
                if (ref.isBlank() || name.isBlank()) continue
                out += Channel(
                    ref = ref,
                    name = name,
                    group = o.optString("group", "").ifBlank { null },
                    logoUrl = o.optString("logoUrl", "").ifBlank { null }
                )
            }
            out
        }.getOrElse {
            file.delete()
            null
        }
    }

    private fun writeAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        internal const val MATCHES_MAX_AGE_MS = 3L * 60 * 60 * 1000L
        internal const val CHANNELS_MAX_AGE_MS = 24L * 60 * 60 * 1000L
    }
}
