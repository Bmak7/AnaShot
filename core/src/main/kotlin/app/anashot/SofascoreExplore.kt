package app.anashot

import app.anashot.api.Match
import app.anashot.api.Team
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * Navigation destination for Sofascore's Football Explore & Entity Hub
 * (Championships, Clubs, and Players).
 */
sealed interface ExploreDestination {
    data class Tournament(val uniqueTournamentId: Long, val seasonId: Long? = null) : ExploreDestination
    data class Club(val teamId: Long) : ExploreDestination
    data class Player(val playerId: Long) : ExploreDestination
}

data class FeaturedChampionship(
    val id: Long,
    val nameEn: String,
    val nameAr: String,
    val countryEn: String,
    val countryAr: String,
    val accentHex: String
) {
    val logoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/unique-tournament/$id/image/dark"

    fun displayName(ar: Boolean): String = if (ar) nameAr else nameEn
    fun displayCountry(ar: Boolean): String = if (ar) countryAr else countryEn
}

data class FeaturedClubChip(
    val id: Long,
    val nameEn: String,
    val nameAr: String,
    val accentHex: String
) {
    val badgeUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/team/$id/image"

    fun displayName(ar: Boolean): String = if (ar) nameAr else nameEn
}

data class FeaturedPlayerChip(
    val id: Long,
    val nameEn: String,
    val nameAr: String,
    val clubEn: String,
    val clubAr: String,
    val position: String
) {
    val photoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/player/$id/image"

    fun displayName(ar: Boolean): String = if (ar) nameAr else nameEn
    fun displayClub(ar: Boolean): String = if (ar) clubAr else clubEn
}

data class SofascoreSearchTeam(
    val id: Long,
    val name: String,
    val shortName: String = name,
    val nameAr: String? = null,
    val countryName: String? = null,
    val primaryColorHex: String? = null,
    val secondaryColorHex: String? = null,
    val isNational: Boolean = false,
    val userCount: Int = 0
) {
    val badgeUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/team/$id/image"

    fun displayName(ar: Boolean): String =
        if (ar) nameAr?.ifBlank { null } ?: name else name
}

data class SofascoreSearchPlayer(
    val id: Long,
    val name: String,
    val shortName: String = name,
    val nameAr: String? = null,
    val position: String? = null,
    val jerseyNumber: String? = null,
    val teamId: Long? = null,
    val teamName: String? = null,
    val teamNameAr: String? = null,
    val countryName: String? = null,
    val userCount: Int = 0
) {
    val photoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/player/$id/image"

    val teamBadgeUrl: String?
        get() = teamId?.takeIf { it > 0L }?.let { "$SOFASCORE_IMAGE_BASE/team/$it/image" }

    fun displayName(ar: Boolean): String =
        if (ar) nameAr?.ifBlank { null } ?: name else name

    fun displayTeam(ar: Boolean): String? =
        if (ar) teamNameAr?.ifBlank { null } ?: teamName else teamName
}

data class SofascoreSearchTournament(
    val id: Long,
    val name: String,
    val nameAr: String? = null,
    val categoryName: String? = null,
    val categoryNameAr: String? = null,
    val primaryColorHex: String? = null,
    val userCount: Int = 0
) {
    val logoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/unique-tournament/$id/image/dark"

    fun displayName(ar: Boolean): String =
        if (ar) nameAr?.ifBlank { null } ?: name else name

    fun displayCategory(ar: Boolean): String? =
        if (ar) categoryNameAr?.ifBlank { null } ?: categoryName else categoryName
}

data class SofascoreSearchResults(
    val query: String,
    val teams: List<SofascoreSearchTeam> = emptyList(),
    val players: List<SofascoreSearchPlayer> = emptyList(),
    val tournaments: List<SofascoreSearchTournament> = emptyList()
) {
    val isEmpty: Boolean
        get() = teams.isEmpty() && players.isEmpty() && tournaments.isEmpty()
}

data class SofascoreSquadPlayer(
    val id: Long,
    val name: String,
    val shortName: String = name,
    val nameAr: String? = null,
    val position: String? = null,
    val jerseyNumber: String? = null,
    val countryName: String? = null,
    val countryAlpha2: String? = null,
    val heightCm: Int? = null,
    val dateOfBirthSec: Long? = null,
    val marketValueEur: Long? = null,
    val isInjured: Boolean = false
) {
    val photoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/player/$id/image"

    fun displayName(ar: Boolean): String =
        if (ar) nameAr?.ifBlank { null } ?: name else name

    fun ageYears(nowMs: Long = System.currentTimeMillis()): Int? =
        computeAgeYears(dateOfBirthSec, nowMs)

    fun formattedMarketValue(): String? =
        formatMarketValueEur(marketValueEur)
}

data class SofascoreTransferItem(
    val id: Long,
    val playerId: Long? = null,
    val playerName: String? = null,
    val playerNameAr: String? = null,
    val fromTeamId: Long? = null,
    val fromTeamName: String? = null,
    val fromTeamNameAr: String? = null,
    val toTeamId: Long? = null,
    val toTeamName: String? = null,
    val toTeamNameAr: String? = null,
    val feeText: String? = null,
    val transferDateSec: Long? = null
) {
    val fromBadgeUrl: String?
        get() = fromTeamId?.takeIf { it > 0L }?.let { "$SOFASCORE_IMAGE_BASE/team/$it/image" }

    val toBadgeUrl: String?
        get() = toTeamId?.takeIf { it > 0L }?.let { "$SOFASCORE_IMAGE_BASE/team/$it/image" }

    fun displayPlayer(ar: Boolean): String =
        if (ar) playerNameAr?.ifBlank { null } ?: playerName.orEmpty() else playerName.orEmpty()

    fun displayFrom(ar: Boolean): String =
        if (ar) fromTeamNameAr?.ifBlank { null } ?: fromTeamName.orEmpty() else fromTeamName.orEmpty()

    fun displayTo(ar: Boolean): String =
        if (ar) toTeamNameAr?.ifBlank { null } ?: toTeamName.orEmpty() else toTeamName.orEmpty()
}

data class SofascoreTeamProfile(
    val id: Long,
    val name: String,
    val shortName: String = name,
    val nameAr: String? = null,
    val countryName: String? = null,
    val countryAlpha2: String? = null,
    val stadiumName: String? = null,
    val stadiumCapacity: Int? = null,
    val cityName: String? = null,
    val managerName: String? = null,
    val managerNameAr: String? = null,
    val primaryColorHex: String? = null,
    val secondaryColorHex: String? = null,
    val isNational: Boolean = false,
    val foundationTimestampSec: Long? = null,
    val form: List<String> = emptyList(),
    val pregamePosition: Int? = null,
    val pregameAvgRating: String? = null,
    val tournaments: List<SofascoreSearchTournament> = emptyList(),
    val squad: List<SofascoreSquadPlayer> = emptyList(),
    val upcomingMatches: List<SofascoreEvent> = emptyList(),
    val recentMatches: List<SofascoreEvent> = emptyList(),
    val standings: List<SofascoreStandingsTable> = emptyList(),
    val transfers: List<SofascoreTransferItem> = emptyList()
) {
    val badgeUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/team/$id/image"

    fun displayName(ar: Boolean): String =
        if (ar) nameAr?.ifBlank { null } ?: name else name

    fun displayManager(ar: Boolean): String? =
        if (ar) managerNameAr?.ifBlank { null } ?: managerName else managerName
}

data class SofascorePlayerAttributes(
    val attacking: Int,
    val technical: Int,
    val tactical: Int,
    val defending: Int,
    val creativity: Int,
    val stamina: Int? = null
)

data class SofascorePlayerSeasonStat(
    val uniqueTournamentId: Long,
    val tournamentName: String,
    val tournamentNameAr: String? = null,
    val seasonId: Long,
    val seasonYear: String,
    val teamId: Long? = null,
    val teamName: String? = null,
    val teamNameAr: String? = null,
    val appearances: Int = 0,
    val minutesPlayed: Int = 0,
    val goals: Int = 0,
    val assists: Int = 0,
    val rating: Double? = null,
    val yellowCards: Int = 0,
    val redCards: Int = 0,
    val cleanSheets: Int = 0,
    val keyPasses: Int = 0,
    val accuratePassesPct: Double? = null
) {
    val tournamentLogoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/unique-tournament/$uniqueTournamentId/image/dark"

    val teamBadgeUrl: String?
        get() = teamId?.takeIf { it > 0L }?.let { "$SOFASCORE_IMAGE_BASE/team/$it/image" }

    fun displayTournament(ar: Boolean): String =
        if (ar) tournamentNameAr?.ifBlank { null } ?: tournamentName else tournamentName

    fun displayTeam(ar: Boolean): String? =
        if (ar) teamNameAr?.ifBlank { null } ?: teamName else teamName
}

data class SofascorePlayerRecentMatch(
    val event: SofascoreEvent,
    val rating: Double? = null,
    val minutesPlayed: Int? = null,
    val goals: Int = 0,
    val assists: Int = 0,
    val onBench: Boolean = false
)

data class SofascorePlayerProfile(
    val id: Long,
    val name: String,
    val shortName: String = name,
    val nameAr: String? = null,
    val position: String? = null,
    val detailedPositions: List<String> = emptyList(),
    val jerseyNumber: String? = null,
    val teamId: Long? = null,
    val teamName: String? = null,
    val teamNameAr: String? = null,
    val teamColorHex: String? = null,
    val countryName: String? = null,
    val countryAlpha2: String? = null,
    val heightCm: Int? = null,
    val preferredFoot: String? = null,
    val dateOfBirthSec: Long? = null,
    val contractUntilSec: Long? = null,
    val marketValueEur: Long? = null,
    val isInjured: Boolean = false,
    val attributes: SofascorePlayerAttributes? = null,
    val seasonStats: List<SofascorePlayerSeasonStat> = emptyList(),
    val recentMatches: List<SofascorePlayerRecentMatch> = emptyList(),
    val transfers: List<SofascoreTransferItem> = emptyList()
) {
    val photoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/player/$id/image"

    val teamBadgeUrl: String?
        get() = teamId?.takeIf { it > 0L }?.let { "$SOFASCORE_IMAGE_BASE/team/$it/image" }

    fun displayName(ar: Boolean): String =
        if (ar) nameAr?.ifBlank { null } ?: name else name

    fun displayTeam(ar: Boolean): String? =
        if (ar) teamNameAr?.ifBlank { null } ?: teamName else teamName

    fun ageYears(nowMs: Long = System.currentTimeMillis()): Int? =
        computeAgeYears(dateOfBirthSec, nowMs)

    fun formattedMarketValue(): String? =
        formatMarketValueEur(marketValueEur)

    fun localizedPosition(ar: Boolean): String? =
        localizePositionCode(position, ar)

    fun localizedFoot(ar: Boolean): String? {
        val f = preferredFoot?.trim()?.lowercase(Locale.ROOT) ?: return null
        return when {
            "both" in f -> if (ar) "القدمان" else "Both"
            "left" in f -> if (ar) "اليسرى" else "Left"
            "right" in f -> if (ar) "اليمنى" else "Right"
            else -> preferredFoot
        }
    }
}

data class SofascoreSeasonRef(
    val id: Long,
    val name: String,
    val year: String
)

data class SofascoreTopPlayerEntry(
    val player: SofascorePlayerRef,
    val teamId: Long,
    val teamName: String,
    val teamNameAr: String? = null,
    val appearances: Int = 0,
    val statDisplay: String,
    val statValue: Double,
    val isRating: Boolean = false
) {
    val teamBadgeUrl: String?
        get() = if (teamId > 0L) "$SOFASCORE_IMAGE_BASE/team/$teamId/image" else null

    fun displayTeam(ar: Boolean): String =
        if (ar) teamNameAr?.ifBlank { null } ?: teamName else teamName
}

data class SofascoreTopPlayersBundle(
    val topRated: List<SofascoreTopPlayerEntry> = emptyList(),
    val topScorers: List<SofascoreTopPlayerEntry> = emptyList(),
    val topAssists: List<SofascoreTopPlayerEntry> = emptyList(),
    val topGoalContributions: List<SofascoreTopPlayerEntry> = emptyList()
) {
    val hasAny: Boolean
        get() = topRated.isNotEmpty() || topScorers.isNotEmpty() ||
            topAssists.isNotEmpty() || topGoalContributions.isNotEmpty()
}

data class SofascoreChampionWinner(
    val seasonYear: String,
    val teamId: Long,
    val teamName: String,
    val teamNameAr: String? = null
) {
    val badgeUrl: String?
        get() = if (teamId > 0L) "$SOFASCORE_IMAGE_BASE/team/$teamId/image" else null

    fun displayTeam(ar: Boolean): String =
        if (ar) teamNameAr?.ifBlank { null } ?: teamName else teamName
}

data class SofascoreTournamentProfile(
    val id: Long,
    val name: String,
    val nameAr: String? = null,
    val categoryName: String? = null,
    val categoryNameAr: String? = null,
    val primaryColorHex: String? = null,
    val secondaryColorHex: String? = null,
    val titleHolderTeam: SofascoreSearchTeam? = null,
    val titleHolderCount: Int = 0,
    val recordHolderTeam: SofascoreSearchTeam? = null,
    val recordHolderCount: Int = 0,
    val seasons: List<SofascoreSeasonRef> = emptyList(),
    val activeSeason: SofascoreSeasonRef? = null,
    val standings: List<SofascoreStandingsTable> = emptyList(),
    val topPlayers: SofascoreTopPlayersBundle = SofascoreTopPlayersBundle(),
    val upcomingMatches: List<SofascoreEvent> = emptyList(),
    val recentMatches: List<SofascoreEvent> = emptyList(),
    val pastWinners: List<SofascoreChampionWinner> = emptyList()
) {
    val logoUrl: String
        get() = "$SOFASCORE_IMAGE_BASE/unique-tournament/$id/image/dark"

    fun displayName(ar: Boolean): String =
        if (ar) nameAr?.ifBlank { null } ?: name else name

    fun displayCategory(ar: Boolean): String? =
        if (ar) categoryNameAr?.ifBlank { null } ?: categoryName else categoryName
}

fun localizePositionCode(code: String?, ar: Boolean): String? {
    return when (code?.trim()?.uppercase(Locale.ROOT)) {
        "F", "FW" -> if (ar) "مهاجم" else "Forward"
        "M", "MF" -> if (ar) "وسط" else "Midfielder"
        "D", "DF" -> if (ar) "مدافع" else "Defender"
        "G", "GK" -> if (ar) "حارس مرمى" else "Goalkeeper"
        else -> code?.takeIf { it.isNotBlank() }
    }
}

private fun computeAgeYears(dobSec: Long?, nowMs: Long): Int? {
    if (dobSec == null || dobSec <= 0L) return null
    val dobCal = Calendar.getInstance().apply { timeInMillis = dobSec * 1_000L }
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
    var age = nowCal.get(Calendar.YEAR) - dobCal.get(Calendar.YEAR)
    if (nowCal.get(Calendar.DAY_OF_YEAR) < dobCal.get(Calendar.DAY_OF_YEAR)) age--
    return age.takeIf { it in 13..60 }
}

fun formatMarketValueEur(eur: Long?): String? {
    if (eur == null || eur <= 0L) return null
    return when {
        eur >= 1_000_000L -> {
            val m = eur / 1_000_000.0
            if (m >= 10.0) String.format(Locale.US, "€%.0fM", m)
            else String.format(Locale.US, "€%.1fM", m)
        }
        eur >= 1_000L -> String.format(Locale.US, "€%dK", eur / 1_000L)
        else -> "€$eur"
    }
}

fun SofascoreEvent.toStandaloneFixture(nowMs: Long = System.currentTimeMillis()): Fixture {
    fun mark(n: String) = 2 + (normalizedToken(n).hashCode() and 0xffff) % 30
    val m = Match(
        eventRef = "$SOFASCORE_SCHEDULE_ID:$eventId",
        home = Team(name = homeName, badgeUrl = homeBadgeUrl, goals = homeScore),
        away = Team(name = awayName, badgeUrl = awayBadgeUrl, goals = awayScore),
        competition = tournamentName,
        kickoffUtc = kickoffUtc,
        status = status,
        minute = computeLiveMinute(nowMs),
        channel = broadcastChannel,
        leagueLogoUrl = leagueLogoUrl,
        hasStream = false
    )
    return Fixture(
        match = m,
        homeMark = mark(homeName),
        awayMark = mark(awayName),
        homeArabic = homeDisplay(ar = true),
        awayArabic = awayDisplay(ar = true),
        leagueArabic = tournamentDisplay(ar = true),
        providerIds = setOf(SOFASCORE_SCHEDULE_ID)
    )
}

object SofascoreExplore {

    val featuredChampionships: List<FeaturedChampionship> = listOf(
        FeaturedChampionship(7L, "Champions League", "دوري أبطال أوروبا", "Europe", "أوروبا", "#1D4ED8"),
        FeaturedChampionship(17L, "Premier League", "الدوري الإنجليزي الممتاز", "England", "إنجلترا", "#7C3AED"),
        FeaturedChampionship(8L, "LaLiga", "الدوري الإسباني", "Spain", "إسبانيا", "#EF4444"),
        FeaturedChampionship(23L, "Serie A", "الدوري الإيطالي", "Italy", "إيطاليا", "#0284C7"),
        FeaturedChampionship(35L, "Bundesliga", "الدوري الألماني", "Germany", "ألمانيا", "#DC2626"),
        FeaturedChampionship(34L, "Ligue 1", "الدوري الفرنسي", "France", "فرنسا", "#2563EB"),
        FeaturedChampionship(679L, "Europa League", "الدوري الأوروبي", "Europe", "أوروبا", "#F97316"),
        FeaturedChampionship(955L, "Saudi Pro League", "دوري روشن السعودي", "Saudi Arabia", "السعودية", "#10B981"),
        FeaturedChampionship(841L, "Algerian Ligue 1", "الرابطة المحترفة الجزائرية", "Algeria", "الجزائر", "#22C55E"),
        FeaturedChampionship(1054L, "CAF Champions League", "دوري أبطال أفريقيا", "Africa", "أفريقيا", "#F59E0B"),
        FeaturedChampionship(808L, "Egyptian League", "الدوري المصري الممتاز", "Egypt", "مصر", "#E11D48"),
        FeaturedChampionship(937L, "Botola Pro", "البطولة الاحترافية المغربية", "Morocco", "المغرب", "#16A34A"),
        FeaturedChampionship(16L, "FIFA World Cup", "كأس العالم", "International", "دولي", "#D97706"),
        FeaturedChampionship(270L, "AFCON", "كأس أمم أفريقيا", "Africa", "أفريقيا", "#059669")
    )

    val featuredClubs: List<FeaturedClubChip> = listOf(
        FeaturedClubChip(2829L, "Real Madrid", "ريال مدريد", "#F59E0B"),
        FeaturedClubChip(2817L, "Barcelona", "برشلونة", "#2563EB"),
        FeaturedClubChip(44L, "Liverpool", "ليفربول", "#DC2626"),
        FeaturedClubChip(42L, "Arsenal", "أرسنال", "#EF4444"),
        FeaturedClubChip(17L, "Man City", "مانشستر سيتي", "#38BDF8"),
        FeaturedClubChip(1644L, "PSG", "باريس سان جيرمان", "#1D4ED8"),
        FeaturedClubChip(2672L, "Bayern Munich", "بايرن ميونخ", "#E11D48"),
        FeaturedClubChip(42204L, "MC Alger", "مولودية الجزائر", "#16A34A"),
        FeaturedClubChip(21895L, "Al-Hilal", "الهلال", "#2563EB"),
        FeaturedClubChip(6910L, "Al-Ahly", "الأهلي", "#DC2626"),
        FeaturedClubChip(41757L, "Raja CA", "الرجاء الرياضي", "#10B981"),
        FeaturedClubChip(59628L, "Espérance", "الترجي التونسي", "#F59E0B")
    )

    val featuredPlayers: List<FeaturedPlayerChip> = listOf(
        FeaturedPlayerChip(159665L, "Mohamed Salah", "محمد صلاح", "Liverpool", "ليفربول", "F"),
        FeaturedPlayerChip(826643L, "Kylian Mbappé", "كيليان مبابي", "Real Madrid", "ريال مدريد", "F"),
        FeaturedPlayerChip(1402912L, "Lamine Yamal", "لامين يامال", "Barcelona", "برشلونة", "F"),
        FeaturedPlayerChip(839956L, "Erling Haaland", "إيرلينغ هالاند", "Man City", "مانشستر سيتي", "F"),
        FeaturedPlayerChip(868812L, "Vinícius Jr.", "فينيسيوس جونيور", "Real Madrid", "ريال مدريد", "F"),
        FeaturedPlayerChip(991011L, "Jude Bellingham", "جود بيلينغهام", "Real Madrid", "ريال مدريد", "M"),
        FeaturedPlayerChip(814594L, "Achraf Hakimi", "أشرف حكيمي", "PSG", "باريس سان جيرمان", "D"),
        FeaturedPlayerChip(158213L, "Riyad Mahrez", "رياض محرز", "Al-Ahli", "الأهلي السعودي", "F")
    )

    private fun JSONObject.arTranslation(): String? =
        optJSONObject("fieldTranslations")
            ?.optJSONObject("nameTranslation")
            ?.optString("ar")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun JSONObject.isFootballEntity(): Boolean {
        val directSport = optJSONObject("sport")?.optString("slug")
        if (!directSport.isNullOrBlank()) return directSport == "football"
        val catSport = optJSONObject("category")?.optJSONObject("sport")?.optString("slug")
        if (!catSport.isNullOrBlank()) return catSport == "football"
        val teamSport = optJSONObject("team")?.optJSONObject("sport")?.optString("slug")
        if (!teamSport.isNullOrBlank()) return teamSport == "football"
        return true
    }

    fun parseSearchAll(query: String, jsonText: String): SofascoreSearchResults = runCatching {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("results") ?: JSONArray()
        val teams = mutableListOf<SofascoreSearchTeam>()
        val players = mutableListOf<SofascoreSearchPlayer>()
        val tournaments = mutableListOf<SofascoreSearchTournament>()
        val seenTeams = HashSet<Long>()
        val seenPlayers = HashSet<Long>()
        val seenTournaments = HashSet<Long>()

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val type = item.optString("type")
            val entity = item.optJSONObject("entity") ?: continue
            if (!entity.isFootballEntity()) continue
            val id = entity.optLong("id", 0L)
            if (id <= 0L) continue

            when (type) {
                "team" -> if (seenTeams.add(id)) {
                    teams += parseSearchTeamObj(entity)
                }
                "player" -> if (seenPlayers.add(id)) {
                    val teamObj = entity.optJSONObject("team")
                    players += SofascoreSearchPlayer(
                        id = id,
                        name = entity.optString("name").trim(),
                        shortName = entity.optString("shortName").trim().ifBlank { entity.optString("name").trim() },
                        nameAr = entity.arTranslation(),
                        position = entity.optString("position").takeIf { it.isNotBlank() },
                        jerseyNumber = entity.optString("jerseyNumber").takeIf { it.isNotBlank() },
                        teamId = teamObj?.optLong("id")?.takeIf { it > 0L },
                        teamName = teamObj?.optString("name")?.takeIf { it.isNotBlank() },
                        teamNameAr = teamObj?.arTranslation(),
                        countryName = entity.optJSONObject("country")?.optString("name")?.takeIf { it.isNotBlank() },
                        userCount = entity.optInt("userCount", 0)
                    )
                }
                "uniqueTournament" -> if (seenTournaments.add(id)) {
                    tournaments += parseSearchTournamentObj(entity)
                }
            }
        }
        SofascoreSearchResults(
            query = query,
            teams = teams,
            players = players,
            tournaments = tournaments
        )
    }.getOrDefault(SofascoreSearchResults(query))

    internal fun parseSearchTeamObj(entity: JSONObject): SofascoreSearchTeam {
        val colors = entity.optJSONObject("teamColors")
        val name = entity.optString("name").trim()
        return SofascoreSearchTeam(
            id = entity.optLong("id", 0L),
            name = name,
            shortName = entity.optString("shortName").trim().ifBlank { name },
            nameAr = entity.arTranslation(),
            countryName = entity.optJSONObject("country")?.optString("name")?.takeIf { it.isNotBlank() },
            primaryColorHex = colors?.optString("primary")?.takeIf { it.isNotBlank() },
            secondaryColorHex = colors?.optString("secondary")?.takeIf { it.isNotBlank() },
            isNational = entity.optBoolean("national", false),
            userCount = entity.optInt("userCount", 0)
        )
    }

    internal fun parseSearchTournamentObj(entity: JSONObject): SofascoreSearchTournament {
        val cat = entity.optJSONObject("category")
        return SofascoreSearchTournament(
            id = entity.optLong("id", 0L),
            name = entity.optString("name").trim(),
            nameAr = entity.arTranslation(),
            categoryName = cat?.optString("name")?.takeIf { it.isNotBlank() },
            categoryNameAr = cat?.arTranslation(),
            primaryColorHex = entity.optString("primaryColorHex").takeIf { it.isNotBlank() },
            userCount = entity.optInt("userCount", 0)
        )
    }

    fun parseTeamHeader(jsonText: String): SofascoreTeamProfile? = runCatching {
        val root = JSONObject(jsonText)
        val team = root.optJSONObject("team") ?: return null
        val id = team.optLong("id", 0L)
        if (id <= 0L) return null
        val name = team.optString("name").trim()
        val venue = team.optJSONObject("venue")
        val stadium = venue?.optJSONObject("stadium")
        val manager = team.optJSONObject("manager")
        val colors = team.optJSONObject("teamColors")
        val country = team.optJSONObject("country")
        val pregame = root.optJSONObject("pregameForm")
        val formList = mutableListOf<String>()
        val formArr = pregame?.optJSONArray("form")
        if (formArr != null) {
            for (i in 0 until formArr.length()) {
                val f = formArr.optString(i).trim()
                if (f.isNotEmpty()) formList += f
            }
        }
        SofascoreTeamProfile(
            id = id,
            name = name,
            shortName = team.optString("shortName").trim().ifBlank { name },
            nameAr = team.arTranslation(),
            countryName = country?.optString("name")?.takeIf { it.isNotBlank() },
            countryAlpha2 = country?.optString("alpha2")?.takeIf { it.isNotBlank() },
            stadiumName = stadium?.optString("name")?.takeIf { it.isNotBlank() }
                ?: venue?.optString("name")?.takeIf { it.isNotBlank() },
            stadiumCapacity = stadium?.optInt("capacity", 0)?.takeIf { it > 0 }
                ?: venue?.optInt("capacity", 0)?.takeIf { it > 0 },
            cityName = venue?.optJSONObject("city")?.optString("name")?.takeIf { it.isNotBlank() },
            managerName = manager?.optString("name")?.takeIf { it.isNotBlank() },
            managerNameAr = manager?.arTranslation(),
            primaryColorHex = colors?.optString("primary")?.takeIf { it.isNotBlank() },
            secondaryColorHex = colors?.optString("secondary")?.takeIf { it.isNotBlank() },
            isNational = team.optBoolean("national", false),
            foundationTimestampSec = team.optLong("foundationDateTimestamp", 0L).takeIf { it != 0L },
            form = formList,
            pregamePosition = pregame?.optInt("position", 0)?.takeIf { it > 0 },
            pregameAvgRating = pregame?.optString("avgRating")?.takeIf { it.isNotBlank() }
        )
    }.getOrNull()

    fun parseTeamSquad(jsonText: String): List<SofascoreSquadPlayer> = runCatching {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("players") ?: return emptyList()
        val out = ArrayList<SofascoreSquadPlayer>(arr.length())
        for (i in 0 until arr.length()) {
            val wrapper = arr.optJSONObject(i) ?: continue
            val p = wrapper.optJSONObject("player") ?: wrapper
            val pid = p.optLong("id", 0L)
            if (pid <= 0L) continue
            val name = p.optString("name").trim()
            if (name.isEmpty()) continue
            val mvRaw = p.optJSONObject("proposedMarketValueRaw")?.optLong("value", 0L)?.takeIf { it > 0L }
                ?: p.optLong("proposedMarketValue", 0L).takeIf { it > 0L }
            val jersey = p.optString("jerseyNumber").takeIf { it.isNotBlank() }
                ?: p.optInt("shirtNumber", 0).takeIf { it > 0 }?.toString()
            out += SofascoreSquadPlayer(
                id = pid,
                name = name,
                shortName = p.optString("shortName").trim().ifBlank { name },
                nameAr = p.arTranslation(),
                position = p.optString("position").takeIf { it.isNotBlank() },
                jerseyNumber = jersey,
                countryName = p.optJSONObject("country")?.optString("name")?.takeIf { it.isNotBlank() },
                countryAlpha2 = p.optJSONObject("country")?.optString("alpha2")?.takeIf { it.isNotBlank() },
                heightCm = p.optInt("height", 0).takeIf { it > 0 },
                dateOfBirthSec = p.optLong("dateOfBirthTimestamp", 0L).takeIf { it > 0L },
                marketValueEur = mvRaw,
                isInjured = p.optBoolean("injury", false)
            )
        }
        out
    }.getOrDefault(emptyList())

    fun parseTeamTournaments(jsonText: String): List<SofascoreSearchTournament> = runCatching {
        val arr = JSONObject(jsonText).optJSONArray("uniqueTournaments") ?: return emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optLong("id", 0L) > 0L) add(parseSearchTournamentObj(obj))
            }
        }
    }.getOrDefault(emptyList())

    /** Extracts the primary active `(uniqueTournamentId, seasonId)` pair from `/team/{id}/standings/seasons`. */
    fun parseTeamActiveLeagueSeason(jsonText: String): Pair<Long, Long>? = runCatching {
        val root = JSONObject(jsonText)
        val utSeasons = root.optJSONArray("uniqueTournamentSeasons") ?: return null
        for (i in 0 until utSeasons.length()) {
            val item = utSeasons.optJSONObject(i) ?: continue
            val utId = item.optJSONObject("uniqueTournament")?.optLong("id", 0L) ?: 0L
            val seasons = item.optJSONArray("seasons")
            val firstSid = seasons?.optJSONObject(0)?.optLong("id", 0L) ?: 0L
            if (utId > 0L && firstSid > 0L) return utId to firstSid
        }
        null
    }.getOrNull()

    fun parseTransfers(jsonText: String, rootArrayKey: String = "transferHistory"): List<SofascoreTransferItem> = runCatching {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray(rootArrayKey)
            ?: root.optJSONArray("transfersIn")
            ?: return emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val p = item.optJSONObject("player")
                val fromObj = item.optJSONObject("transferFrom")
                val toObj = item.optJSONObject("transferTo")
                val feeDesc = item.optString("transferFeeDescription").trim().takeIf { it.isNotEmpty() }
                    ?: item.optLong("transferFee", 0L).takeIf { it > 0L }?.let(::formatMarketValueEur)
                add(
                    SofascoreTransferItem(
                        id = item.optLong("id", i.toLong()),
                        playerId = p?.optLong("id")?.takeIf { it > 0L },
                        playerName = p?.optString("name")?.takeIf { it.isNotBlank() },
                        playerNameAr = p?.arTranslation(),
                        fromTeamId = fromObj?.optLong("id")?.takeIf { it > 0L },
                        fromTeamName = fromObj?.optString("name")?.takeIf { it.isNotBlank() }
                            ?: item.optString("fromTeamName").takeIf { it.isNotBlank() },
                        fromTeamNameAr = fromObj?.arTranslation(),
                        toTeamId = toObj?.optLong("id")?.takeIf { it > 0L },
                        toTeamName = toObj?.optString("name")?.takeIf { it.isNotBlank() }
                            ?: item.optString("toTeamName").takeIf { it.isNotBlank() },
                        toTeamNameAr = toObj?.arTranslation(),
                        feeText = feeDesc,
                        transferDateSec = item.optLong("transferDateTimestamp", 0L).takeIf { it > 0L }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun parsePlayerBio(jsonText: String): SofascorePlayerProfile? = runCatching {
        val p = JSONObject(jsonText).optJSONObject("player") ?: return null
        val id = p.optLong("id", 0L)
        if (id <= 0L) return null
        val name = p.optString("name").trim()
        val team = p.optJSONObject("team")
        val mv = p.optJSONObject("proposedMarketValueRaw")?.optLong("value", 0L)?.takeIf { it > 0L }
            ?: p.optLong("proposedMarketValue", 0L).takeIf { it > 0L }
        val jersey = p.optString("jerseyNumber").takeIf { it.isNotBlank() }
            ?: p.optInt("shirtNumber", 0).takeIf { it > 0 }?.toString()
        val detPos = mutableListOf<String>()
        val posArr = p.optJSONArray("positionsDetailed")
        if (posArr != null) {
            for (i in 0 until posArr.length()) {
                val code = posArr.optString(i).trim()
                if (code.isNotEmpty()) detPos += code
            }
        }
        SofascorePlayerProfile(
            id = id,
            name = name,
            shortName = p.optString("shortName").trim().ifBlank { name },
            nameAr = p.arTranslation(),
            position = p.optString("position").takeIf { it.isNotBlank() },
            detailedPositions = detPos,
            jerseyNumber = jersey,
            teamId = team?.optLong("id")?.takeIf { it > 0L },
            teamName = team?.optString("name")?.takeIf { it.isNotBlank() },
            teamNameAr = team?.arTranslation(),
            teamColorHex = team?.optJSONObject("teamColors")?.optString("primary")?.takeIf { it.isNotBlank() },
            countryName = p.optJSONObject("country")?.optString("name")?.takeIf { it.isNotBlank() },
            countryAlpha2 = p.optJSONObject("country")?.optString("alpha2")?.takeIf { it.isNotBlank() },
            heightCm = p.optInt("height", 0).takeIf { it > 0 },
            preferredFoot = p.optString("preferredFoot").takeIf { it.isNotBlank() },
            dateOfBirthSec = p.optLong("dateOfBirthTimestamp", 0L).takeIf { it > 0L },
            contractUntilSec = p.optLong("contractUntilTimestamp", 0L).takeIf { it > 0L },
            marketValueEur = mv,
            isInjured = p.optBoolean("injury", false)
        )
    }.getOrNull()

    fun parsePlayerAttributes(jsonText: String): SofascorePlayerAttributes? = runCatching {
        val root = JSONObject(jsonText)
        val attrsRoot = root.optJSONObject("attributes") ?: root
        val obj = attrsRoot.optJSONArray("attributeOverviews")?.optJSONObject(0)
            ?: attrsRoot.optJSONObject("averageAttributeOverview")
            ?: attrsRoot.optJSONArray("playerAttributeOverviews")?.optJSONObject(0)
            ?: return null

        // Supports both new extended schema (shooting/passing/dribbling/defending/stamina/intensity)
        // and classic 5-axis schema (attacking/technical/tactical/defending/creativity)
        val attacking = (obj.optDouble("shooting", Double.NaN).takeIf { !it.isNaN() }
            ?: obj.optDouble("attacking", 0.0)).toInt().coerceIn(0, 100)
        val technical = (obj.optDouble("dribbling", Double.NaN).takeIf { !it.isNaN() }
            ?: obj.optDouble("technical", 0.0)).toInt().coerceIn(0, 100)
        val creativity = (obj.optDouble("passing", Double.NaN).takeIf { !it.isNaN() }
            ?: obj.optDouble("creativity", 0.0)).toInt().coerceIn(0, 100)
        val tactical = (obj.optDouble("intensity", Double.NaN).takeIf { !it.isNaN() }
            ?: obj.optDouble("tactical", 0.0)).toInt().coerceIn(0, 100)
        val defending = obj.optDouble("defending", 0.0).toInt().coerceIn(0, 100)
        val stamina = obj.optDouble("stamina", Double.NaN).takeIf { !it.isNaN() }?.toInt()?.coerceIn(0, 100)

        if (attacking == 0 && technical == 0 && creativity == 0 && defending == 0) return null
        SofascorePlayerAttributes(
            attacking = attacking,
            technical = technical,
            tactical = tactical,
            defending = defending,
            creativity = creativity,
            stamina = stamina
        )
    }.getOrNull()

    fun parsePlayerCareerStats(jsonText: String): List<SofascorePlayerSeasonStat> = runCatching {
        val arr = JSONObject(jsonText).optJSONArray("seasons") ?: return emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val ut = item.optJSONObject("uniqueTournament") ?: continue
                val season = item.optJSONObject("season")
                val team = item.optJSONObject("team")
                val st = item.optJSONObject("statistics") ?: continue
                val apps = st.optInt("appearances", 0)
                if (apps <= 0 && st.optInt("matchesStarted", 0) <= 0) continue
                add(
                    SofascorePlayerSeasonStat(
                        uniqueTournamentId = ut.optLong("id", 0L),
                        tournamentName = ut.optString("name").trim(),
                        tournamentNameAr = ut.arTranslation(),
                        seasonId = season?.optLong("id", 0L) ?: 0L,
                        seasonYear = item.optString("year").ifBlank { season?.optString("year").orEmpty() },
                        teamId = team?.optLong("id")?.takeIf { it > 0L },
                        teamName = team?.optString("name")?.takeIf { it.isNotBlank() },
                        teamNameAr = team?.arTranslation(),
                        appearances = apps,
                        minutesPlayed = st.optInt("minutesPlayed", 0),
                        goals = st.optInt("goals", 0),
                        assists = st.optInt("assists", 0),
                        rating = st.optDouble("rating", Double.NaN).takeIf { !it.isNaN() && it > 0.0 },
                        yellowCards = st.optInt("yellowCards", 0),
                        redCards = st.optInt("redCards", 0),
                        cleanSheets = st.optInt("cleanSheet", 0),
                        keyPasses = st.optInt("keyPasses", 0),
                        accuratePassesPct = st.optDouble("accuratePassesPercentage", Double.NaN).takeIf { !it.isNaN() }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun parsePlayerRecentMatches(jsonText: String): List<SofascorePlayerRecentMatch> = runCatching {
        val root = JSONObject(jsonText)
        val events = SofascoreMatcher.parseEventsList(jsonText)
        val statsMap = root.optJSONObject("statisticsMap")
        val benchMap = root.optJSONObject("onBenchMap")
        events.take(15).map { ev ->
            val key = ev.eventId.toString()
            val st = statsMap?.optJSONObject(key)
            val bench = benchMap?.optBoolean(key, false) == true
            SofascorePlayerRecentMatch(
                event = ev,
                rating = st?.optDouble("rating", Double.NaN)?.takeIf { !it.isNaN() && it > 0.0 },
                minutesPlayed = st?.optInt("minutesPlayed", 0)?.takeIf { it > 0 },
                goals = st?.optInt("goals", 0) ?: 0,
                assists = st?.optInt("assists", 0) ?: 0,
                onBench = bench
            )
        }
    }.getOrDefault(emptyList())

    fun parseTournamentHeader(jsonText: String): SofascoreTournamentProfile? = runCatching {
        val ut = JSONObject(jsonText).optJSONObject("uniqueTournament") ?: return null
        val id = ut.optLong("id", 0L)
        if (id <= 0L) return null
        val cat = ut.optJSONObject("category")
        val holder = ut.optJSONObject("titleHolder")?.let(::parseSearchTeamObj)
        val recordTeam = ut.optJSONArray("mostTitlesTeams")?.optJSONObject(0)?.let(::parseSearchTeamObj)
        SofascoreTournamentProfile(
            id = id,
            name = ut.optString("name").trim(),
            nameAr = ut.arTranslation(),
            categoryName = cat?.optString("name")?.takeIf { it.isNotBlank() },
            categoryNameAr = cat?.arTranslation(),
            primaryColorHex = ut.optString("primaryColorHex").takeIf { it.isNotBlank() },
            secondaryColorHex = ut.optString("secondaryColorHex").takeIf { it.isNotBlank() },
            titleHolderTeam = holder,
            titleHolderCount = ut.optInt("titleHolderTitles", 0),
            recordHolderTeam = recordTeam,
            recordHolderCount = ut.optInt("mostTitles", 0)
        )
    }.getOrNull()

    fun parseTournamentSeasons(jsonText: String): List<SofascoreSeasonRef> = runCatching {
        val arr = JSONObject(jsonText).optJSONArray("seasons") ?: return emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sid = obj.optLong("id", 0L)
                if (sid <= 0L) continue
                val year = obj.optString("year").trim()
                val name = obj.optString("name").trim().ifBlank { year }
                add(SofascoreSeasonRef(id = sid, name = name, year = year.ifBlank { name }))
            }
        }
    }.getOrDefault(emptyList())

    fun parseTournamentTopPlayers(jsonText: String): SofascoreTopPlayersBundle = runCatching {
        val tp = JSONObject(jsonText).optJSONObject("topPlayers") ?: return SofascoreTopPlayersBundle()

        fun extractList(field: String, statKey: String, isDecimal: Boolean): List<SofascoreTopPlayerEntry> {
            val arr = tp.optJSONArray(field) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val pObj = row.optJSONObject("player") ?: continue
                    val tObj = row.optJSONObject("team")
                    val stObj = row.optJSONObject("statistics") ?: continue
                    val pid = pObj.optLong("id", 0L)
                    if (pid <= 0L) continue
                    val rawVal = stObj.optDouble(statKey, Double.NaN)
                    if (rawVal.isNaN()) continue
                    val pName = pObj.optString("name").trim()
                    val playerRef = SofascorePlayerRef(
                        id = pid,
                        name = pName,
                        shortName = pObj.optString("shortName").trim().ifBlank { pName },
                        nameAr = pObj.arTranslation(),
                        shortNameAr = pObj.optJSONObject("fieldTranslations")
                            ?.optJSONObject("shortNameTranslation")?.optString("ar")?.takeIf { it.isNotBlank() },
                        position = pObj.optString("position").takeIf { it.isNotBlank() }
                    )
                    val display = if (isDecimal) String.format(Locale.US, "%.2f", rawVal) else rawVal.toInt().toString()
                    add(
                        SofascoreTopPlayerEntry(
                            player = playerRef,
                            teamId = tObj?.optLong("id", 0L) ?: 0L,
                            teamName = tObj?.optString("name").orEmpty(),
                            teamNameAr = tObj?.arTranslation(),
                            appearances = stObj.optInt("appearances", 0),
                            statDisplay = display,
                            statValue = rawVal,
                            isRating = field == "rating"
                        )
                    )
                }
            }
        }

        SofascoreTopPlayersBundle(
            topRated = extractList("rating", "rating", isDecimal = true),
            topScorers = extractList("goals", "goals", isDecimal = false),
            topAssists = extractList("assists", "assists", isDecimal = false),
            topGoalContributions = extractList("goalsAssistsSum", "goalsAssistsSum", isDecimal = false)
        )
    }.getOrDefault(SofascoreTopPlayersBundle())

    fun parseTournamentWinners(jsonText: String): List<SofascoreChampionWinner> = runCatching {
        val arr = JSONObject(jsonText).optJSONArray("winners") ?: return emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val team = item.optJSONObject("team") ?: continue
                val tid = team.optLong("id", 0L)
                if (tid <= 0L) continue
                add(
                    SofascoreChampionWinner(
                        seasonYear = item.optString("year").trim(),
                        teamId = tid,
                        teamName = team.optString("name").trim(),
                        teamNameAr = team.arTranslation()
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}
