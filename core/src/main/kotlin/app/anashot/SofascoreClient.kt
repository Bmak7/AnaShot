package app.anashot

import app.anashot.api.WindowUtc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Certificate-verified, TTL & ETag cached Sofascore JSON API client for AnaShot.
 *
 * - Uses single-call `/sport/football/{date}/events/{page}` + `/sport/football/events/live`
 *   to avoid N+1 tournament polling.
 * - Lazily loads `/event/{id}`, `/incidents`, `/statistics`, `/lineups`, `/best-players/summary`,
 *   `/standings/total`, and `/tv/event/{id}/country-channels` on demand when a viewer opens
 *   Match Center.
 * - Respects HTTP 429 `Retry-After` and backs off cleanly on 401/403 so ESPN fallback can
 *   step in without interrupting playback or schedule viewing.
 */
object SofascoreClient {
    private const val BASE_URL = "https://www.sofascore.com/api/v1"
    private const val USER_AGENT = "AnaShot/0.7"

    private const val LIVE_TTL_MS = 45_000L
    private const val DATE_SCHEDULE_TTL_MS = 3L * 60_000L
    private const val DETAIL_LIVE_TTL_MS = 35_000L
    private const val DETAIL_STATIC_TTL_MS = 3L * 60_000L
    private const val STANDINGS_TTL_MS = 10L * 60_000L
    private const val TV_CATALOG_TTL_MS = 12L * 60 * 60_000L
    private const val MAX_JSON_BYTES = 3 * 1024 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    private data class CachedEntry<T>(
        val fetchedAtMs: Long,
        val value: T,
        val etag: String? = null
    )

    private val backoffUntilMs = AtomicLong(0L)
    private val scheduleMutex = Mutex()
    private val tvCatalogMutex = Mutex()

    @Volatile
    private var liveCache: CachedEntry<List<SofascoreEvent>>? = null

    private val dateScheduleCache = ConcurrentHashMap<String, CachedEntry<List<SofascoreEvent>>>()
    private val detailCache = ConcurrentHashMap<Long, CachedEntry<SofascoreMatchDetail>>()
    private val standingsCache = ConcurrentHashMap<String, CachedEntry<List<SofascoreStandingsTable>>>()
    private val eventChannelsCache = ConcurrentHashMap<Long, CachedEntry<List<String>>>()
    private val searchCache = ConcurrentHashMap<String, CachedEntry<SofascoreSearchResults>>()
    private val teamProfileCache = ConcurrentHashMap<Long, CachedEntry<SofascoreTeamProfile>>()
    private val playerProfileCache = ConcurrentHashMap<Long, CachedEntry<SofascorePlayerProfile>>()
    private val tournamentProfileCache = ConcurrentHashMap<String, CachedEntry<SofascoreTournamentProfile>>()

    @Volatile
    private var tvChannelCatalogCache: CachedEntry<Map<Int, String>>? = null

    val isAvailable: Boolean
        get() = System.currentTimeMillis() >= backoffUntilMs.get()

    /**
     * Returns today's global football scoreboard covering [window] merged with the latest live snapshot.
     */
    suspend fun getTodayEvents(
        window: WindowUtc = dayWindow(System.currentTimeMillis()),
        force: Boolean = false
    ): List<SofascoreEvent> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (now < backoffUntilMs.get()) return@withContext cachedEventsSnapshot()

        val dates = utcDatesOverlapping(window)
        val byId = LinkedHashMap<Long, SofascoreEvent>(256)

        scheduleMutex.withLock {
            for (dateStr in dates) {
                val cached = dateScheduleCache[dateStr]
                val dayEvents = if (!force && cached != null && now - cached.fetchedAtMs < DATE_SCHEDULE_TTL_MS) {
                    cached.value
                } else {
                    fetchDateEvents(dateStr, window, cached)
                }
                for (ev in dayEvents) {
                    byId[ev.eventId] = ev
                }
            }
        }

        // Overlay fresh live snapshot (lightweight single GET)
        val liveEvents = getLiveEvents(force = force)
        for (liveEv in liveEvents) {
            val prev = byId[liveEv.eventId]
            byId[liveEv.eventId] = if (prev != null) {
                // Preserve venue/channel/round details if live payload omitted them
                liveEv.copy(
                    venueName = liveEv.venueName ?: prev.venueName,
                    venueNameAr = liveEv.venueNameAr ?: prev.venueNameAr,
                    cityName = liveEv.cityName ?: prev.cityName,
                    broadcastChannel = liveEv.broadcastChannel ?: prev.broadcastChannel
                )
            } else {
                liveEv
            }
        }

        // Attach cached MENA TV broadcast channel names where already known
        val result = ArrayList<SofascoreEvent>(byId.size)
        for (ev in byId.values) {
            val knownCh = eventChannelsCache[ev.eventId]?.value?.firstOrNull()
            result += if (knownCh != null && ev.broadcastChannel == null) {
                ev.copy(broadcastChannel = knownCh)
            } else {
                ev
            }
        }
        result
    }

    suspend fun getLiveEvents(force: Boolean = false): List<SofascoreEvent> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = liveCache
        if (!force && cached != null && now - cached.fetchedAtMs < LIVE_TTL_MS) {
            return@withContext cached.value
        }
        if (now < backoffUntilMs.get()) return@withContext cached?.value.orEmpty()

        val outcome = fetchJson("$BASE_URL/sport/football/events/live", if (!force) cached?.etag else null)
        when {
            outcome == null -> cached?.value.orEmpty()
            outcome.notModified && cached != null -> {
                val refreshed = cached.copy(fetchedAtMs = now)
                liveCache = refreshed
                refreshed.value
            }
            outcome.body != null -> {
                val parsed = SofascoreMatcher.parseEventsList(outcome.body)
                liveCache = CachedEntry(now, parsed, outcome.etag ?: cached?.etag)
                parsed
            }
            else -> cached?.value.orEmpty()
        }
    }

    /**
     * Resolves and caches MENA broadcast TV channels (e.g. `beIN SPORTS 1`, `SSC 1`) for a bounded
     * batch of live or imminent events so match cards automatically link to live TV channel streams.
     */
    suspend fun prefetchBroadcastChannels(events: List<SofascoreEvent>, maxLookups: Int = 8): Map<Long, String> =
        withContext(Dispatchers.IO) {
            if (events.isEmpty() || !isAvailable) return@withContext emptyMap()
            val now = System.currentTimeMillis()
            val catalog = getTvChannelCatalog()
            if (catalog.isEmpty()) return@withContext emptyMap()

            val targets = events
                .filter { ev ->
                    ev.broadcastChannel == null &&
                        SofascoreMatcher.isNotableCompetition(ev) &&
                        (ev.live || (ev.kickoffUtc != null && ev.kickoffUtc - now in -2 * 3_600_000L..6 * 3_600_000L))
                }
                .sortedWith(
                    compareByDescending<SofascoreEvent> { it.live }
                        .thenByDescending { it.priority }
                        .thenByDescending { it.userCount }
                )

            val resolved = HashMap<Long, String>()
            var networkCalls = 0
            for (ev in targets) {
                val cached = eventChannelsCache[ev.eventId]
                if (cached != null) {
                    cached.value.firstOrNull()?.let { resolved[ev.eventId] = it }
                    continue
                }
                if (networkCalls >= maxLookups || !isAvailable) continue
                networkCalls++
                val channels = getEventBroadcastChannels(ev.eventId, catalog)
                channels.firstOrNull()?.let { resolved[ev.eventId] = it }
            }
            resolved
        }

    /**
     * Loads the full Match Center bundle (header event, timeline incidents, period stats,
     * tactical lineups + player ratings, best players, league standings, and TV broadcast channels)
     * in parallel on demand, falling back gracefully to [EspnClient] if Sofascore is unavailable.
     */
    suspend fun getMatchDetail(
        fixture: Fixture,
        matchedEvent: SofascoreEvent?,
        espnFallback: EspnScoreboardEvent? = null,
        force: Boolean = false
    ): SofascoreMatchDetail? = withContext(Dispatchers.IO) {
        val resolvedSofa = matchedEvent ?: run {
            val today = getTodayEvents(force = false)
            SofascoreMatcher.matchFixture(fixture, today)
        }
        val eventId = resolvedSofa?.eventId
            ?: fixture.key.takeIf { it.startsWith("$SOFASCORE_SCHEDULE_ID:") }
                ?.removePrefix("$SOFASCORE_SCHEDULE_ID:")?.toLongOrNull()

        if (eventId != null && eventId > 0L) {
            val now = System.currentTimeMillis()
            val cached = detailCache[eventId]
            val ttl = if (resolvedSofa?.live == true || fixture.live) DETAIL_LIVE_TTL_MS else DETAIL_STATIC_TTL_MS
            if (!force && cached != null && now - cached.fetchedAtMs < ttl) {
                return@withContext cached.value
            }
            if (isAvailable) {
                val detail = coroutineScope {
                    val eventDef = async {
                        fetchJson("$BASE_URL/event/$eventId")?.body?.let(SofascoreMatcher::parseSingleEvent)
                            ?: resolvedSofa
                    }
                    val incidentsDef = async {
                        fetchJson("$BASE_URL/event/$eventId/incidents")?.body
                            ?.let(SofascoreMatcher::parseIncidents).orEmpty()
                    }
                    val statsDef = async {
                        fetchJson("$BASE_URL/event/$eventId/statistics")?.body
                            ?.let(SofascoreMatcher::parseStatistics).orEmpty()
                    }
                    val lineupsDef = async {
                        fetchJson("$BASE_URL/event/$eventId/lineups")?.body
                            ?.let(SofascoreMatcher::parseLineups)
                    }
                    val bestDef = async {
                        fetchJson("$BASE_URL/event/$eventId/best-players/summary")?.body
                            ?.let(SofascoreMatcher::parseBestPlayers)
                    }
                    val channelsDef = async {
                        val cat = getTvChannelCatalog()
                        getEventBroadcastChannels(eventId, cat)
                    }

                    val headerEvent = eventDef.await()
                    val uid = headerEvent?.uniqueTournamentId ?: resolvedSofa?.uniqueTournamentId
                    val sid = headerEvent?.seasonId ?: resolvedSofa?.seasonId
                    val standings = if (uid != null && sid != null) {
                        getStandings(uid, sid)
                    } else {
                        emptyList()
                    }
                    val channels = channelsDef.await()
                    val enrichedEvent = if (headerEvent != null && headerEvent.broadcastChannel == null && channels.isNotEmpty()) {
                        headerEvent.copy(broadcastChannel = channels.first())
                    } else {
                        headerEvent
                    }

                    SofascoreMatchDetail(
                        event = enrichedEvent,
                        incidents = incidentsDef.await(),
                        statPeriods = statsDef.await(),
                        lineups = lineupsDef.await(),
                        bestPlayers = bestDef.await(),
                        standings = standings,
                        broadcastChannels = channels,
                        fromEspnFallback = false
                    )
                }
                if (detail.hasAnyContent) {
                    detailCache[eventId] = CachedEntry(System.currentTimeMillis(), detail)
                    return@withContext detail
                }
                if (cached != null) return@withContext cached.value
            } else if (cached != null) {
                return@withContext cached.value
            }
        }

        // Seamless ESPN fallback when no Sofascore event ID is available or Sofascore is offline
        val espn = espnFallback ?: run {
            val board = EspnClient.getTodayScoreboard(force = false)
            EspnMatchMatcher.matchFixture(fixture, board)
        }
        if (espn != null) {
            val summary = EspnClient.getMatchSummary(espn.eventId, force = force)
            if (summary != null) {
                return@withContext SofascoreMatcher.fromEspnSummaryFallback(fixture, espn, summary)
            }
        }
        null
    }

    /**
     * Universal football search across Clubs/Teams, Players, and Championships/Leagues
     * (works natively for both English and Arabic queries).
     */
    suspend fun searchAll(query: String, force: Boolean = false): SofascoreSearchResults =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.length < 2) return@withContext SofascoreSearchResults(clean)
            val cacheKey = clean.lowercase(Locale.ROOT)
            val now = System.currentTimeMillis()
            val cached = searchCache[cacheKey]
            if (!force && cached != null && now - cached.fetchedAtMs < STANDINGS_TTL_MS) {
                return@withContext cached.value
            }
            if (!isAvailable) return@withContext cached?.value ?: SofascoreSearchResults(clean)
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val body = fetchJson("$BASE_URL/search/all?q=$encoded&page=0")?.body
                ?: return@withContext cached?.value ?: SofascoreSearchResults(clean)
            val parsed = SofascoreExplore.parseSearchAll(clean, body)
            searchCache[cacheKey] = CachedEntry(now, parsed)
            parsed
        }

    /**
     * Loads full Club / Team profile: metadata, stadium, manager, recent form, squad,
     * upcoming & recent fixtures, active league standings, and transfers in parallel.
     */
    suspend fun getTeamProfile(teamId: Long, force: Boolean = false): SofascoreTeamProfile? =
        withContext(Dispatchers.IO) {
            if (teamId <= 0L) return@withContext null
            val now = System.currentTimeMillis()
            val cached = teamProfileCache[teamId]
            if (!force && cached != null && now - cached.fetchedAtMs < DETAIL_STATIC_TTL_MS) {
                return@withContext cached.value
            }
            if (!isAvailable) return@withContext cached?.value
            val profile = coroutineScope {
                val headerDef = async { fetchJson("$BASE_URL/team/$teamId")?.body?.let(SofascoreExplore::parseTeamHeader) }
                val squadDef = async { fetchJson("$BASE_URL/team/$teamId/players")?.body?.let(SofascoreExplore::parseTeamSquad).orEmpty() }
                val tournsDef = async { fetchJson("$BASE_URL/team/$teamId/unique-tournaments")?.body?.let(SofascoreExplore::parseTeamTournaments).orEmpty() }
                val nextDef = async { fetchJson("$BASE_URL/team/$teamId/events/next/0")?.body?.let(SofascoreMatcher::parseEventsList).orEmpty() }
                val lastDef = async { fetchJson("$BASE_URL/team/$teamId/events/last/0")?.body?.let(SofascoreMatcher::parseEventsList).orEmpty() }
                val standSeasonDef = async { fetchJson("$BASE_URL/team/$teamId/standings/seasons")?.body?.let(SofascoreExplore::parseTeamActiveLeagueSeason) }
                val transfersDef = async { fetchJson("$BASE_URL/team/$teamId/transfers")?.body?.let { SofascoreExplore.parseTransfers(it, "transfersIn") }.orEmpty() }

                val base = headerDef.await() ?: return@coroutineScope null
                val leaguePair = standSeasonDef.await()
                val standings = if (leaguePair != null) {
                    getStandings(leaguePair.first, leaguePair.second)
                } else emptyList()

                base.copy(
                    tournaments = tournsDef.await(),
                    squad = squadDef.await(),
                    upcomingMatches = nextDef.await().take(15),
                    recentMatches = lastDef.await().sortedByDescending { it.kickoffUtc ?: 0L }.take(15),
                    standings = standings,
                    transfers = transfersDef.await().take(16)
                )
            }
            if (profile != null) {
                teamProfileCache[teamId] = CachedEntry(System.currentTimeMillis(), profile)
                return@withContext profile
            }
            cached?.value
        }

    /**
     * Loads full Player profile: bio, market value, 6-axis attribute overview, career/season
     * statistics, recent match ratings, and transfer history in parallel.
     */
    suspend fun getPlayerProfile(playerId: Long, force: Boolean = false): SofascorePlayerProfile? =
        withContext(Dispatchers.IO) {
            if (playerId <= 0L) return@withContext null
            val now = System.currentTimeMillis()
            val cached = playerProfileCache[playerId]
            if (!force && cached != null && now - cached.fetchedAtMs < DETAIL_STATIC_TTL_MS) {
                return@withContext cached.value
            }
            if (!isAvailable) return@withContext cached?.value
            val profile = coroutineScope {
                val bioDef = async { fetchJson("$BASE_URL/player/$playerId")?.body?.let(SofascoreExplore::parsePlayerBio) }
                val attrDef = async { fetchJson("$BASE_URL/player/$playerId/attribute-overview-extended")?.body?.let(SofascoreExplore::parsePlayerAttributes) }
                val statsDef = async { fetchJson("$BASE_URL/player/$playerId/statistics")?.body?.let(SofascoreExplore::parsePlayerCareerStats).orEmpty() }
                val recentDef = async { fetchJson("$BASE_URL/player/$playerId/events/last/0")?.body?.let(SofascoreExplore::parsePlayerRecentMatches).orEmpty() }
                val transfersDef = async { fetchJson("$BASE_URL/player/$playerId/transfer-history")?.body?.let { SofascoreExplore.parseTransfers(it, "transferHistory") }.orEmpty() }

                val base = bioDef.await() ?: return@coroutineScope null
                base.copy(
                    attributes = attrDef.await(),
                    seasonStats = statsDef.await(),
                    recentMatches = recentDef.await(),
                    transfers = transfersDef.await()
                )
            }
            if (profile != null) {
                playerProfileCache[playerId] = CachedEntry(System.currentTimeMillis(), profile)
                return@withContext profile
            }
            cached?.value
        }

    /**
     * Loads full Championship / Unique Tournament hub: reigning & record champions, all seasons,
     * selected season standings, top players/scorers/assists, upcoming & recent matches, and past winners.
     */
    suspend fun getTournamentProfile(
        uniqueTournamentId: Long,
        seasonId: Long? = null,
        force: Boolean = false
    ): SofascoreTournamentProfile? = withContext(Dispatchers.IO) {
        if (uniqueTournamentId <= 0L) return@withContext null
        val cacheKey = "$uniqueTournamentId:${seasonId ?: "latest"}"
        val now = System.currentTimeMillis()
        val cached = tournamentProfileCache[cacheKey]
        if (!force && cached != null && now - cached.fetchedAtMs < DETAIL_STATIC_TTL_MS) {
            return@withContext cached.value
        }
        if (!isAvailable) return@withContext cached?.value

        val profile = coroutineScope {
            val headerDef = async { fetchJson("$BASE_URL/unique-tournament/$uniqueTournamentId")?.body?.let(SofascoreExplore::parseTournamentHeader) }
            val seasonsDef = async { fetchJson("$BASE_URL/unique-tournament/$uniqueTournamentId/seasons")?.body?.let(SofascoreExplore::parseTournamentSeasons).orEmpty() }
            val winnersDef = async { fetchJson("$BASE_URL/unique-tournament/$uniqueTournamentId/winners")?.body?.let(SofascoreExplore::parseTournamentWinners).orEmpty() }

            val base = headerDef.await() ?: return@coroutineScope null
            val seasons = seasonsDef.await()
            val chosenSeason = if (seasonId != null) {
                seasons.firstOrNull { it.id == seasonId } ?: seasons.firstOrNull()
            } else {
                seasons.firstOrNull()
            }

            if (chosenSeason == null) {
                return@coroutineScope base.copy(
                    seasons = seasons,
                    pastWinners = winnersDef.await()
                )
            }

            val sid = chosenSeason.id
            val standingsDef = async { getStandings(uniqueTournamentId, sid) }
            val topPlayersDef = async {
                fetchJson("$BASE_URL/unique-tournament/$uniqueTournamentId/season/$sid/top-players/overall")?.body
                    ?.let(SofascoreExplore::parseTournamentTopPlayers) ?: SofascoreTopPlayersBundle()
            }
            val nextEventsDef = async {
                fetchJson("$BASE_URL/unique-tournament/$uniqueTournamentId/season/$sid/events/next/0")?.body
                    ?.let(SofascoreMatcher::parseEventsList).orEmpty()
            }
            val lastEventsDef = async {
                fetchJson("$BASE_URL/unique-tournament/$uniqueTournamentId/season/$sid/events/last/0")?.body
                    ?.let(SofascoreMatcher::parseEventsList).orEmpty()
            }

            base.copy(
                seasons = seasons,
                activeSeason = chosenSeason,
                standings = standingsDef.await(),
                topPlayers = topPlayersDef.await(),
                upcomingMatches = nextEventsDef.await().take(20),
                recentMatches = lastEventsDef.await().sortedByDescending { it.kickoffUtc ?: 0L }.take(20),
                pastWinners = winnersDef.await().take(30)
            )
        }

        if (profile != null) {
            tournamentProfileCache[cacheKey] = CachedEntry(System.currentTimeMillis(), profile)
            if (seasonId == null && profile.activeSeason != null) {
                tournamentProfileCache["$uniqueTournamentId:${profile.activeSeason.id}"] =
                    CachedEntry(System.currentTimeMillis(), profile)
            }
            return@withContext profile
        }
        cached?.value
    }

    private suspend fun getStandings(uniqueTournamentId: Long, seasonId: Long): List<SofascoreStandingsTable> {
        val key = "$uniqueTournamentId:$seasonId"
        val now = System.currentTimeMillis()
        val cached = standingsCache[key]
        if (cached != null && now - cached.fetchedAtMs < STANDINGS_TTL_MS) {
            return cached.value
        }
        val body = fetchJson("$BASE_URL/unique-tournament/$uniqueTournamentId/season/$seasonId/standings/total")?.body
            ?: return cached?.value.orEmpty()
        val parsed = SofascoreMatcher.parseStandings(body)
        standingsCache[key] = CachedEntry(now, parsed)
        return parsed
    }

    private suspend fun getTvChannelCatalog(): Map<Int, String> {
        val now = System.currentTimeMillis()
        tvChannelCatalogCache?.takeIf { now - it.fetchedAtMs < TV_CATALOG_TTL_MS }?.let { return it.value }
        return tvCatalogMutex.withLock {
            tvChannelCatalogCache?.takeIf { now - it.fetchedAtMs < TV_CATALOG_TTL_MS }?.let { return@withLock it.value }
            val merged = HashMap<Int, String>(256)
            for (country in listOf("DZ", "SA")) {
                val body = fetchJson("$BASE_URL/tv/country/$country/channels")?.body ?: continue
                merged.putAll(SofascoreMatcher.parseCountryChannelCatalog(body))
            }
            if (merged.isNotEmpty()) {
                tvChannelCatalogCache = CachedEntry(now, merged)
            }
            merged
        }
    }

    private fun getEventBroadcastChannels(eventId: Long, catalog: Map<Int, String>): List<String> {
        if (catalog.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        eventChannelsCache[eventId]?.takeIf { now - it.fetchedAtMs < TV_CATALOG_TTL_MS }?.let { return it.value }
        val body = fetchJson("$BASE_URL/tv/event/$eventId/country-channels")?.body ?: return emptyList()
        val parsed = SofascoreMatcher.parseEventBroadcastChannels(body, catalog)
        eventChannelsCache[eventId] = CachedEntry(now, parsed)
        return parsed
    }

    private fun fetchDateEvents(
        dateStr: String,
        window: WindowUtc,
        previous: CachedEntry<List<SofascoreEvent>>?
    ): List<SofascoreEvent> {
        val now = System.currentTimeMillis()
        val indexBody = fetchJson("$BASE_URL/sport/football/$dateStr/events/index")?.body
        val pages = if (indexBody != null) {
            SofascoreMatcher.parseEventsIndexPages(indexBody, window.start, window.end)
        } else {
            listOf(1)
        }
        val combined = LinkedHashMap<Long, SofascoreEvent>(256)
        var anySuccess = false
        for (page in pages) {
            val outcome = fetchJson("$BASE_URL/sport/football/$dateStr/events/$page")
            if (outcome?.body != null) {
                anySuccess = true
                for (ev in SofascoreMatcher.parseEventsList(outcome.body)) {
                    combined[ev.eventId] = ev
                }
            }
        }
        if (!anySuccess && previous != null) return previous.value
        val list = combined.values.toList()
        if (list.isNotEmpty() || anySuccess) {
            dateScheduleCache[dateStr] = CachedEntry(now, list)
        }
        return list
    }

    private fun cachedEventsSnapshot(): List<SofascoreEvent> {
        val byId = LinkedHashMap<Long, SofascoreEvent>()
        for (entry in dateScheduleCache.values) {
            for (ev in entry.value) byId[ev.eventId] = ev
        }
        liveCache?.value?.forEach { byId[it.eventId] = it }
        return byId.values.toList()
    }

    private fun utcDatesOverlapping(window: WindowUtc): List<String> {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val startDate = fmt.format(Date((window.start - 3 * 3_600_000L).coerceAtLeast(0L)))
        val endDate = fmt.format(Date((window.end - 1_000L).coerceAtLeast(0L)))
        return listOf(startDate, endDate).distinct()
    }

    private data class HttpOutcome(
        val body: String?,
        val etag: String?,
        val notModified: Boolean
    )

    private fun fetchJson(url: String, etag: String? = null): HttpOutcome? = runCatching {
        if (System.currentTimeMillis() < backoffUntilMs.get()) return@runCatching null
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
        if (!etag.isNullOrBlank()) {
            reqBuilder.header("If-None-Match", etag)
        }
        client.newCall(reqBuilder.build()).execute().use { res ->
            when (res.code) {
                304 -> return@runCatching HttpOutcome(null, etag, notModified = true)
                404 -> return@runCatching null
                429 -> {
                    val retrySec = res.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(15L, 900L) ?: 120L
                    backoffUntilMs.set(System.currentTimeMillis() + retrySec * 1_000L)
                    return@runCatching null
                }
                401, 403 -> {
                    backoffUntilMs.set(System.currentTimeMillis() + 15L * 60_000L)
                    return@runCatching null
                }
            }
            if (!res.isSuccessful) return@runCatching null
            val source = res.body?.source() ?: return@runCatching null
            if (source.request(MAX_JSON_BYTES.toLong() + 1L)) return@runCatching null
            HttpOutcome(source.readUtf8(), res.header("ETag"), notModified = false)
        }
    }.getOrNull()
}
