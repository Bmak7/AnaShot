package app.anashot

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Lightweight, free, no-key ESPN Public Soccer API client with in-memory TTL caching.
 * Fetches today's global scoreboard (all leagues in 1 call) and per-match summaries
 * (goals, assists, own goals, cards, and boxscore stats).
 */
internal object EspnClient {
    private const val SCOREBOARD_URL = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/scoreboard"
    private const val SUMMARY_URL = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/summary?event="
    private const val SCOREBOARD_TTL_MS = 90_000L
    private const val SUMMARY_TTL_MS = 45_000L

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var scoreboardCache: Pair<Long, List<EspnScoreboardEvent>>? = null
    @Volatile
    private var scoreboardEtag: String? = null
    private val summaryCache = ConcurrentHashMap<String, Pair<Long, EspnMatchSummary>>()

    suspend fun getTodayScoreboard(force: Boolean = false): List<EspnScoreboardEvent> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = scoreboardCache
        if (!force && cached != null && now - cached.first < SCOREBOARD_TTL_MS) {
            return@withContext cached.second
        }
        val dateParam = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(now))
        val etag = if (cached != null) scoreboardEtag else null
        val result = fetchWithEtag("$SCOREBOARD_URL?dates=$dateParam", etag)
        when {
            result == null -> cached?.second.orEmpty()
            result.notModified && cached != null -> {
                scoreboardCache = now to cached.second
                cached.second
            }
            result.body != null -> {
                if (!result.etag.isNullOrBlank()) scoreboardEtag = result.etag
                val parsed = EspnMatchMatcher.parseScoreboard(result.body)
                if (parsed.isNotEmpty()) {
                    scoreboardCache = now to parsed
                }
                parsed.ifEmpty { cached?.second.orEmpty() }
            }
            else -> cached?.second.orEmpty()
        }
    }

    suspend fun getMatchSummary(eventId: String, force: Boolean = false): EspnMatchSummary? = withContext(Dispatchers.IO) {
        val cleanId = eventId.trim()
        if (cleanId.isBlank()) return@withContext null
        val now = System.currentTimeMillis()
        val cached = summaryCache[cleanId]
        if (!force && cached != null && now - cached.first < SUMMARY_TTL_MS) {
            return@withContext cached.second
        }
        val body = fetchWithEtag("$SUMMARY_URL$cleanId", null)?.body ?: return@withContext cached?.second
        val parsed = EspnMatchMatcher.parseSummary(cleanId, body) ?: return@withContext cached?.second
        summaryCache[cleanId] = now to parsed
        parsed
    }

    private data class FetchOutcome(val body: String?, val etag: String?, val notModified: Boolean)

    private fun fetchWithEtag(url: String, etag: String?): FetchOutcome? = runCatching {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .header("Accept", "application/json")
        if (!etag.isNullOrBlank()) {
            builder.header("If-None-Match", etag)
        }
        client.newCall(builder.build()).execute().use { res ->
            if (res.code == 304) return@runCatching FetchOutcome(null, etag, notModified = true)
            if (!res.isSuccessful) return@runCatching null
            FetchOutcome(res.body?.string(), res.header("ETag"), notModified = false)
        }
    }.getOrNull()
}
