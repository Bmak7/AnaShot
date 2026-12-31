package app.anashot

import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import app.anashot.api.WindowUtc
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

const val SOFASCORE_SCHEDULE_ID = "sofascore"
const val SOFASCORE_IMAGE_BASE = "https://img.sofascore.com/api/v1"

data class SofascoreEvent(
    val eventId: Long,
    val customId: String? = null,
    val homeId: Long = 0L,
    val homeName: String,
    val homeShort: String = homeName,
    val homeNameAr: String? = null,
    val homeShortAr: String? = null,
    val homeColorHex: String? = null,
    val awayId: Long = 0L,
    val awayName: String,
    val awayShort: String = awayName,
    val awayNameAr: String? = null,
    val awayShortAr: String? = null,
    val awayColorHex: String? = null,
    val tournamentName: String = "",
    val tournamentNameAr: String? = null,
    val uniqueTournamentId: Long? = null,
    val seasonId: Long? = null,
    val categoryName: String? = null,
    val categoryNameAr: String? = null,
    val countryAlpha2: String? = null,
    val priority: Int = 0,
    val userCount: Int = 0,
    val isYouthOrAmateur: Boolean = false,
    val round: Int? = null,
    val roundName: String? = null,
    val venueName: String? = null,
    val venueNameAr: String? = null,
    val cityName: String? = null,
    val homeManager: String? = null,
    val homeManagerAr: String? = null,
    val awayManager: String? = null,
    val awayManagerAr: String? = null,
    val kickoffUtc: Long? = null,
    val status: Status = Status.UNKNOWN,
    val statusCode: Int = 0,
    val statusDescription: String = "",
    val homeScore: Int? = null,
    val awayScore: Int? = null,
    val homeHtScore: Int? = null,
    val awayHtScore: Int? = null,
    val homePenScore: Int? = null,
    val awayPenScore: Int? = null,
    val currentPeriodStartSec: Long? = null,
    val initialElapsedSec: Int? = null,
    val maxPeriodSec: Int? = null,
    val hasXg: Boolean = false,
    val hasPlayerStats: Boolean = false,
    val broadcastChannel: String? = null
) {
    val live: Boolean get() = status == Status.LIVE || status == Status.BREAK
    val finished: Boolean get() = status == Status.FINISHED
    val isHalftime: Boolean get() = status == Status.BREAK || statusCode == 31
    val isPenalties: Boolean get() = statusCode == 50

    val homeBadgeUrl: String?
        get() = if (homeId > 0L) "$SOFASCORE_IMAGE_BASE/team/$homeId/image" else null

    val awayBadgeUrl: String?
        get() = if (awayId > 0L) "$SOFASCORE_IMAGE_BASE/team/$awayId/image" else null

    val leagueLogoUrl: String?
        get() = uniqueTournamentId?.takeIf { it > 0L }?.let {
            "$SOFASCORE_IMAGE_BASE/unique-tournament/$it/image/dark"
        }

    fun homeDisplay(ar: Boolean, short: Boolean = false): String = if (ar) {
        if (short) homeShortAr?.ifBlank { null } ?: homeNameAr?.ifBlank { null } ?: homeShort
        else homeNameAr?.ifBlank { null } ?: homeShortAr?.ifBlank { null } ?: homeName
    } else {
        if (short) homeShort.ifBlank { homeName } else homeName
    }

    fun awayDisplay(ar: Boolean, short: Boolean = false): String = if (ar) {
        if (short) awayShortAr?.ifBlank { null } ?: awayNameAr?.ifBlank { null } ?: awayShort
        else awayNameAr?.ifBlank { null } ?: awayShortAr?.ifBlank { null } ?: awayName
    } else {
        if (short) awayShort.ifBlank { awayName } else awayName
    }

    fun tournamentDisplay(ar: Boolean): String = if (ar) {
        tournamentNameAr?.ifBlank { null } ?: tournamentName
    } else {
        tournamentName
    }

    fun roundDisplay(ar: Boolean): String? {
        val rn = roundName?.trim()?.takeIf { it.isNotBlank() }
        if (rn != null) {
            if (!ar) return rn
            return when (rn.lowercase(Locale.ROOT)) {
                "final" -> "النهائي"
                "semifinals", "semi-finals" -> "نصف النهائي"
                "quarterfinals", "quarter-finals" -> "ربع النهائي"
                "round of 16" -> "دور الـ 16"
                "round of 32" -> "دور الـ 32"
                else -> if (round != null && rn.startsWith("Round", ignoreCase = true)) "الجولة $round" else rn
            }
        }
        return round?.takeIf { it > 0 }?.let { if (ar) "الجولة $it" else "Round $it" }
    }

    fun venueDisplay(ar: Boolean): String? {
        val stadium = if (ar) venueNameAr?.ifBlank { null } ?: venueName else venueName
        if (stadium.isNullOrBlank()) return null
        return if (!cityName.isNullOrBlank() && !ar && !stadium.contains(cityName, ignoreCase = true)) {
            "$stadium · $cityName"
        } else {
            stadium
        }
    }

    fun managerDisplay(isHome: Boolean, ar: Boolean): String? = if (isHome) {
        if (ar) homeManagerAr?.ifBlank { null } ?: homeManager else homeManager
    } else {
        if (ar) awayManagerAr?.ifBlank { null } ?: awayManager else awayManager
    }

    fun computeLiveMinute(nowMs: Long = System.currentTimeMillis()): Int? {
        if (!live) return null
        if (statusCode == 31) return 45
        if (statusCode == 33) return 105
        if (statusCode == 50) return 120
        val startSec = currentPeriodStartSec?.takeIf { it > 0L } ?: return null
        val initSec = initialElapsedSec ?: 0
        val nowSec = nowMs / 1_000L
        val deltaSec = (nowSec - startSec).coerceIn(0L, 4_200L)
        return ((initSec + deltaSec) / 60L).toInt() + 1
    }

    fun clockBadgeText(ar: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        return when {
            status == Status.FINISHED -> if (ar) "انتهت" else "FT"
            status == Status.POSTPONED -> if (ar) "مؤجلة" else "Postponed"
            statusCode == 31 || status == Status.BREAK -> if (ar) "استراحة" else "HT"
            statusCode == 32 || statusCode == 34 -> if (ar) "نهاية الوقت الأصلي" else "AET"
            statusCode == 33 -> if (ar) "استراحة الأشواط الإضافية" else "ET HT"
            statusCode == 50 -> if (ar) "ركلات الترجيح" else "PEN"
            live -> {
                val rawMin = computeLiveMinute(nowMs)
                if (rawMin == null) {
                    if (ar) "مباشر" else "LIVE"
                } else {
                    val regMaxMin = (maxPeriodSec ?: 0) / 60
                    val initMin = (initialElapsedSec ?: 0) / 60
                    when {
                        initMin == 0 && regMaxMin == 45 && rawMin > 45 -> "45+${rawMin - 45}′"
                        initMin == 45 && regMaxMin == 90 && rawMin > 90 -> "90+${rawMin - 90}′"
                        initMin == 90 && regMaxMin == 105 && rawMin > 105 -> "105+${rawMin - 105}′"
                        initMin == 105 && regMaxMin == 120 && rawMin > 120 -> "120+${rawMin - 120}′"
                        else -> "${rawMin}′"
                    }
                }
            }
            else -> statusDescription.ifBlank { if (ar) "لم تبدأ" else "Scheduled" }
        }
    }
}

data class SofascorePlayerRef(
    val id: Long,
    val name: String,
    val shortName: String = name,
    val nameAr: String? = null,
    val shortNameAr: String? = null,
    val jerseyNumber: String? = null,
    val position: String? = null
) {
    val photoUrl: String?
        get() = if (id > 0L) "$SOFASCORE_IMAGE_BASE/player/$id/image" else null

    fun displayName(ar: Boolean, short: Boolean = false): String = if (ar) {
        if (short) shortNameAr?.ifBlank { null } ?: nameAr?.ifBlank { null } ?: shortName.ifBlank { name }
        else nameAr?.ifBlank { null } ?: shortNameAr?.ifBlank { null } ?: name
    } else {
        if (short) shortName.ifBlank { name } else name
    }
}

enum class SofascoreIncidentKind {
    GOAL,
    PENALTY_GOAL,
    OWN_GOAL,
    PENALTY_MISSED,
    YELLOW_CARD,
    YELLOW_RED_CARD,
    RED_CARD,
    SUBSTITUTION,
    VAR_DECISION,
    PERIOD,
    INJURY_TIME
}

data class SofascoreIncident(
    val id: Long,
    val kind: SofascoreIncidentKind,
    val time: Int,
    val addedTime: Int? = null,
    val isHome: Boolean = true,
    val player: SofascorePlayerRef? = null,
    val assist: SofascorePlayerRef? = null,
    val playerIn: SofascorePlayerRef? = null,
    val playerOut: SofascorePlayerRef? = null,
    val homeScore: Int? = null,
    val awayScore: Int? = null,
    val reason: String? = null,
    val periodText: String? = null,
    val injuryLength: Int? = null,
    val xg: Double? = null,
    val isInjurySub: Boolean = false
) {
    fun minuteLabel(): String {
        if (time <= 0) return "—"
        return if (addedTime != null && addedTime in 1..30) "$time+$addedTime′" else "$time′"
    }

    fun localizedReason(ar: Boolean): String? {
        val r = reason?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (!ar) {
            return when (r) {
                "penaltyAwarded" -> "Penalty awarded"
                "penaltyNotAwarded" -> "No penalty"
                "goalAwarded" -> "Goal confirmed"
                "goalNotAwarded" -> "Goal disallowed"
                "cardUpgrade" -> "Card upgraded"
                "mistakenIdentity" -> "Mistaken identity"
                else -> r
            }
        }
        return when (r.lowercase(Locale.ROOT)) {
            "foul" -> "خطأ"
            "handball" -> "لمسة يد"
            "time wasting" -> "إضاعة الوقت"
            "argument" -> "اعتراض"
            "simulation" -> "تمثيل"
            "unsportsmanlike conduct" -> "سلوك غير رياضي"
            "professional foul last man" -> "إعاقة انفراد"
            "violent conduct" -> "سلوك عنيف"
            "penaltyawarded" -> "احتساب ركلة جزاء"
            "penaltynotawarded" -> "إلغاء ركلة جزاء"
            "goalawarded" -> "تأكيد الهدف"
            "goalnotawarded" -> "إلغاء الهدف"
            "cardupgrade" -> "ترقية البطاقة"
            else -> r
        }
    }
}

data class SofascoreStatItem(
    val key: String,
    val labelEn: String,
    val labelAr: String,
    val homeDisplay: String,
    val awayDisplay: String,
    val homeValue: Double,
    val awayValue: Double,
    val compareCode: Int = 3,
    val isNegative: Boolean = false
) {
    val homeLeads: Boolean
        get() = when {
            compareCode == 1 -> true
            compareCode == 2 -> false
            isNegative -> homeValue < awayValue
            else -> homeValue > awayValue
        }

    val awayLeads: Boolean
        get() = when {
            compareCode == 2 -> true
            compareCode == 1 -> false
            isNegative -> awayValue < homeValue
            else -> awayValue > homeValue
        }
}

data class SofascoreStatGroup(
    val key: String,
    val titleEn: String,
    val titleAr: String,
    val items: List<SofascoreStatItem>
)

data class SofascoreStatPeriod(
    val period: String,
    val labelEn: String,
    val labelAr: String,
    val groups: List<SofascoreStatGroup>
)

data class SofascoreLineupPlayer(
    val player: SofascorePlayerRef,
    val shirtNumber: Int?,
    val position: String?,
    val substitute: Boolean,
    val captain: Boolean = false,
    val rating: Double? = null,
    val goals: Int = 0,
    val assists: Int = 0,
    val minutesPlayed: Int? = null
) {
    val numberLabel: String
        get() = shirtNumber?.takeIf { it > 0 }?.toString()
            ?: player.jerseyNumber?.takeIf { it.isNotBlank() }
            ?: "—"
}

data class SofascoreMissingPlayer(
    val player: SofascorePlayerRef,
    val type: String,
    val description: String? = null
)

data class SofascoreTeamLineup(
    val formation: String?,
    val primaryColorHex: String?,
    val numberColorHex: String?,
    val starters: List<SofascoreLineupPlayer>,
    val substitutes: List<SofascoreLineupPlayer>,
    val missingPlayers: List<SofascoreMissingPlayer>
)

data class SofascoreLineups(
    val confirmed: Boolean,
    val home: SofascoreTeamLineup,
    val away: SofascoreTeamLineup
)

data class SofascoreBestPlayer(
    val player: SofascorePlayerRef,
    val rating: String
)

data class SofascoreBestPlayers(
    val playerOfTheMatch: SofascoreBestPlayer?,
    val bestHome: List<SofascoreBestPlayer>,
    val bestAway: List<SofascoreBestPlayer>
)

data class SofascoreStandingRow(
    val position: Int,
    val teamId: Long,
    val teamName: String,
    val teamNameAr: String?,
    val played: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    val goalsFor: Int,
    val goalsAgainst: Int,
    val goalDiff: String,
    val points: Int,
    val promotionText: String? = null
) {
    val teamBadgeUrl: String?
        get() = if (teamId > 0L) "$SOFASCORE_IMAGE_BASE/team/$teamId/image" else null

    fun teamDisplay(ar: Boolean): String =
        if (ar) teamNameAr?.ifBlank { null } ?: teamName else teamName
}

data class SofascoreStandingsTable(
    val name: String,
    val nameAr: String?,
    val rows: List<SofascoreStandingRow>
)

data class SofascoreMatchDetail(
    val event: SofascoreEvent? = null,
    val incidents: List<SofascoreIncident> = emptyList(),
    val statPeriods: List<SofascoreStatPeriod> = emptyList(),
    val lineups: SofascoreLineups? = null,
    val bestPlayers: SofascoreBestPlayers? = null,
    val standings: List<SofascoreStandingsTable> = emptyList(),
    val broadcastChannels: List<String> = emptyList(),
    val fromEspnFallback: Boolean = false
) {
    val hasAnyContent: Boolean
        get() = incidents.isNotEmpty() || statPeriods.isNotEmpty() ||
            lineups != null || bestPlayers != null || standings.isNotEmpty() || event != null
}

object SofascoreMatcher {
    private val YOUTH_OR_WOMEN_REGEX = Regex(
        "(?:\\bu-?(?:1[5-9]|2[0-3])\\b|\\bwomen\\b|\\bladies\\b|\\bfemenino\\b|\\bfeminin\\b|\\breserves?\\b|تحت\\s*(?:1[5-9]|2[0-3])|للسيدات|سيدات|رديف|هواة)",
        RegexOption.IGNORE_CASE
    )

    private val PRIORITY_COUNTRIES = setOf(
        "GB", "EN", "ES", "IT", "DE", "FR", "PT", "NL", "TR", "BE", "SC",
        "DZ", "MA", "TN", "EG", "SA", "QA", "AE", "IQ", "JO", "SY", "LB", "PS", "KW", "BH", "OM", "LY", "SD", "MR",
        "SN", "NG", "CI", "CM", "GH", "ZA", "ML", "BR", "AR"
    )

    private val PRIORITY_TOURNAMENT_IDS = setOf(
        7L,     // UEFA Champions League
        679L,   // UEFA Europa League
        17015L, // UEFA Conference League
        17L,    // Premier League
        8L,     // LaLiga
        23L,    // Serie A
        35L,    // Bundesliga
        34L,    // Ligue 1
        16L,    // FIFA World Cup
        1L,     // UEFA Euro
        270L,   // Africa Cup of Nations
        1044L,  // CAF Champions League
        1045L,  // CAF Confederation Cup
        463L,   // AFC Champions League Elite
        955L,   // Saudi Pro League
        841L,   // Algerian Ligue 1
        1588L,  // Algerian Cup
        808L,   // Egyptian Premier League
        937L,   // Botola Pro (Morocco)
        984L,   // Tunisian Ligue 1
        971L,   // UAE Pro League
        1256L,  // Qatar Stars League
        19L,    // FA Cup
        21L,    // EFL Cup
        329L,   // Copa del Rey
        328L,   // Coppa Italia
        217L,   // DFB-Pokal
        335L,   // Coupe de France
        238L,   // Liga Portugal
        37L,    // Eredivisie
        52L     // Trendyol Süper Lig
    )

    private val STAT_GROUP_AR = mapOf(
        "match overview" to "نظرة عامة",
        "shots" to "التسديدات",
        "attack" to "الهجوم",
        "passes" to "التمريرات",
        "duels" to "الالتحامات",
        "defending" to "الدفاع",
        "goalkeeping" to "حراسة المرمى",
        "physical" to "الأداء البدني"
    )

    private val STAT_LABEL_AR = mapOf(
        "ballPossession" to "الاستحواذ",
        "expectedGoals" to "الأهداف المتوقعة (xG)",
        "expectedGoalsOnTarget" to "أهداف متوقعة على المرمى",
        "bigChanceCreated" to "فرص محققة",
        "bigChanceScored" to "فرص محققة مسجلة",
        "bigChanceMissed" to "فرص محققة ضائعة",
        "totalShotsOnGoal" to "إجمالي التسديدات",
        "shotsOnGoal" to "تسديدات على المرمى",
        "shotsOffGoal" to "تسديدات خارج المرمى",
        "blockedScoringAttempt" to "تسديدات معترضة",
        "totalShotsInsideBox" to "تسديدات داخل المنطقة",
        "totalShotsOutsideBox" to "تسديدات خارج المنطقة",
        "hitWoodwork" to "في القائم أو العارضة",
        "goalkeeperSaves" to "تصديات الحارس",
        "goalsPrevented" to "أهداف تم منعها",
        "highClaims" to "التقاط الكرات العالية",
        "punches" to "إبعاد بقبضة اليد",
        "goalKicks" to "ركلات المرمى",
        "cornerKicks" to "الركنيات",
        "fouls" to "الأخطاء",
        "offsides" to "التسلل",
        "freeKicks" to "الركلات الحرة",
        "throwIns" to "رميات التماس",
        "yellowCards" to "بطاقات صفراء",
        "redCards" to "بطاقات حمراء",
        "passes" to "إجمالي التمريرات",
        "accuratePasses" to "تمريرات دقيقة",
        "accurateLongBalls" to "كرات طويلة دقيقة",
        "accurateCross" to "عرضيات دقيقة",
        "finalThirdEntries" to "دخول الثلث الأخير",
        "finalThirdPhaseStatistic" to "تمريرات الثلث الأخير",
        "touchesInOppBox" to "لمسات داخل منطقة الخصم",
        "fouledFinalThird" to "أخطاء مكتسبة بالثلث الأخير",
        "totalTackle" to "افتكاك الكرة",
        "wonTacklePercent" to "نسبة نجاح الافتكاك",
        "interceptionWon" to "اعتراض الكرة",
        "ballRecovery" to "استرجاع الكرة",
        "totalClearance" to "تشتيت الكرة",
        "duelWonPercent" to "الالتحامات الرابحة",
        "groundDuelsPercentage" to "التحامات أرضية",
        "aerialDuelsPercentage" to "التحامات هوائية",
        "dribblesPercentage" to "المراوغات الناجحة",
        "dispossessed" to "فقدان الكرة",
        "errorsLeadToShot" to "أخطاء أدت لتسديدة",
        "errorsLeadToGoal" to "أخطاء أدت لهدف",
        "kilometersCovered" to "المسافة المقطوعة",
        "metersCoveredHighSpeedRunning" to "جري عالي السرعة",
        "metersCoveredSprinting" to "مسافة السرعة القصوى",
        "numberOfSprints" to "الانطلاقات السريعة",
        "topSpeed" to "السرعة القصوى",
        "avgRating" to "متوسط التقييم"
    )

    private fun JSONObject?.arName(short: Boolean = false): String? {
        val ft = this?.optJSONObject("fieldTranslations") ?: return null
        if (short) {
            ft.optJSONObject("shortNameTranslation")?.optString("ar", "")?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return ft.optJSONObject("nameTranslation")?.optString("ar", "")?.trim()?.takeIf { it.isNotBlank() }
            ?: ft.optJSONObject("shortNameTranslation")?.optString("ar", "")?.trim()?.takeIf { it.isNotBlank() }
    }

    fun parseEventsList(rawJson: String): List<SofascoreEvent> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("events") ?: return emptyList()
        val out = ArrayList<SofascoreEvent>(arr.length())
        val seen = HashSet<Long>(arr.length())
        for (i in 0 until arr.length()) {
            val evObj = arr.optJSONObject(i) ?: continue
            val parsed = parseEventObject(evObj) ?: continue
            if (seen.add(parsed.eventId)) {
                out += parsed
            }
        }
        return out
    }

    fun parseSingleEvent(rawJson: String): SofascoreEvent? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val evObj = root.optJSONObject("event") ?: return null
        return parseEventObject(evObj)
    }

    fun parseEventsIndexPages(rawJson: String, windowStartMs: Long, windowEndMs: Long): List<Int> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return listOf(1)
        val pages = root.optJSONArray("pages")
        if (pages == null || pages.length() == 0) {
            val total = root.optInt("totalPages", 1).coerceIn(1, 5)
            return (1..total).toList()
        }
        val matching = mutableListOf<Int>()
        for (i in 0 until pages.length()) {
            val p = pages.optJSONObject(i) ?: continue
            val pageNum = p.optInt("page", -1)
            if (pageNum <= 0) continue
            val minMs = parseOffsetIsoMs(p.optString("minStartDate", ""))
            val maxMs = parseOffsetIsoMs(p.optString("maxStartDate", ""))
            val overlaps = if (minMs != null && maxMs != null) {
                maxMs >= (windowStartMs - 4 * 3_600_000L) && minMs < windowEndMs
            } else {
                true
            }
            if (overlaps) matching += pageNum
        }
        return matching.distinct().take(4).ifEmpty { listOf(1) }
    }

    internal fun parseEventObject(ev: JSONObject): SofascoreEvent? {
        val id = ev.optLong("id", 0L)
        if (id <= 0L) return null
        val homeTeam = ev.optJSONObject("homeTeam") ?: return null
        val awayTeam = ev.optJSONObject("awayTeam") ?: return null
        val homeName = homeTeam.optString("name", "").trim()
        val awayName = awayTeam.optString("name", "").trim()
        if (homeName.isBlank() || awayName.isBlank()) return null

        val homeShort = homeTeam.optString("shortName", "").trim().ifBlank { homeName }
        val awayShort = awayTeam.optString("shortName", "").trim().ifBlank { awayName }
        val homeId = homeTeam.optLong("id", 0L)
        val awayId = awayTeam.optLong("id", 0L)

        val tournament = ev.optJSONObject("tournament")
        val uniqueTournament = tournament?.optJSONObject("uniqueTournament")
        val category = uniqueTournament?.optJSONObject("category") ?: tournament?.optJSONObject("category")

        val sportSlug = category?.optJSONObject("sport")?.optString("slug", "football").orEmpty()
        if (sportSlug.isNotBlank() && !sportSlug.equals("football", ignoreCase = true)) return null

        val tournName = uniqueTournament?.optString("name", "")?.trim()?.takeIf { it.isNotBlank() }
            ?: tournament?.optString("name", "")?.trim().orEmpty()
        val tournNameAr = uniqueTournament.arName() ?: tournament.arName()
        val uniqueId = uniqueTournament?.optLong("id", 0L)?.takeIf { it > 0L }
        val seasonId = ev.optJSONObject("season")?.optLong("id", 0L)?.takeIf { it > 0L }
        val priority = maxOf(
            tournament?.optInt("priority", 0) ?: 0,
            category?.optInt("priority", 0) ?: 0
        )
        val userCount = maxOf(
            uniqueTournament?.optInt("userCount", 0) ?: 0,
            homeTeam.optInt("userCount", 0) + awayTeam.optInt("userCount", 0)
        )

        val catName = category?.optString("name", "")?.trim()?.takeIf { it.isNotBlank() }
        val catNameAr = category.arName()
        val alpha2 = (category?.optString("alpha2", "")?.ifBlank { null }
            ?: category?.optJSONObject("country")?.optString("alpha2", "")?.ifBlank { null })?.uppercase(Locale.ROOT)

        val levels = ev.optJSONObject("eventFilters")?.optJSONArray("level")
        val levelSet = mutableSetOf<String>()
        if (levels != null) {
            for (j in 0 until levels.length()) {
                levels.optString(j, "").trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }?.let(levelSet::add)
            }
        }
        val isEditorOrCrowd = ev.optBoolean("crowdsourcingEnabled", false) ||
            (ev.optBoolean("isEditor", false) && "pro" !in levelSet && "top-competitions" !in levelSet)
        val isYouthLevel = ("youth" in levelSet || "contributor" in levelSet) &&
            "pro" !in levelSet && "top-competitions" !in levelSet
        val catSlug = category?.optString("slug", "").orEmpty().lowercase(Locale.ROOT)
        val isYouthOrAmateur = isEditorOrCrowd || isYouthLevel || catSlug.endsWith("-amateur")

        val statusObj = ev.optJSONObject("status")
        val statusCode = statusObj?.optInt("code", 0) ?: 0
        val statusType = statusObj?.optString("type", "").orEmpty().lowercase(Locale.ROOT)
        val statusDesc = statusObj?.optString("description", "").orEmpty().trim()
        val status = mapStatus(statusType, statusCode)

        val hasStarted = status == Status.LIVE || status == Status.BREAK || status == Status.FINISHED
        val homeScoreObj = ev.optJSONObject("homeScore")
        val awayScoreObj = ev.optJSONObject("awayScore")
        val homeScore = if (hasStarted && homeScoreObj != null && homeScoreObj.has("current")) {
            homeScoreObj.optInt("current")
        } else null
        val awayScore = if (hasStarted && awayScoreObj != null && awayScoreObj.has("current")) {
            awayScoreObj.optInt("current")
        } else null
        val homeHt = if (hasStarted && homeScoreObj != null && homeScoreObj.has("period1")) homeScoreObj.optInt("period1") else null
        val awayHt = if (hasStarted && awayScoreObj != null && awayScoreObj.has("period1")) awayScoreObj.optInt("period1") else null
        val homePen = if (hasStarted && homeScoreObj != null && homeScoreObj.has("penalties")) homeScoreObj.optInt("penalties") else null
        val awayPen = if (hasStarted && awayScoreObj != null && awayScoreObj.has("penalties")) awayScoreObj.optInt("penalties") else null

        val startSec = ev.optLong("startTimestamp", 0L)
        val kickoffUtc = if (startSec > 0L) startSec * 1_000L else null

        val timeObj = ev.optJSONObject("time")
        val statusTimeObj = ev.optJSONObject("statusTime")
        val periodStartSec = listOfNotNull(
            timeObj?.optLong("currentPeriodStartTimestamp", 0L)?.takeIf { it > 0L },
            ev.optLong("currentPeriodStartTimestamp", 0L).takeIf { it > 0L },
            statusTimeObj?.optLong("timestamp", 0L)?.takeIf { it > 0L }
        ).firstOrNull()
        val initialSec = when {
            timeObj != null && timeObj.has("initial") -> timeObj.optInt("initial")
            statusTimeObj != null && statusTimeObj.has("initial") -> statusTimeObj.optInt("initial")
            statusCode == 7 -> 2_700 // 2nd half fallback when initial omitted
            statusCode == 6 -> 0     // 1st half fallback when initial omitted
            else -> null
        }
        val maxSec = when {
            timeObj != null && timeObj.has("max") -> timeObj.optInt("max")
            statusTimeObj != null && statusTimeObj.has("max") -> statusTimeObj.optInt("max")
            statusCode == 6 -> 2_700
            statusCode == 7 -> 5_400
            else -> null
        }

        val roundObj = ev.optJSONObject("roundInfo")
        val venueObj = ev.optJSONObject("venue") ?: homeTeam.optJSONObject("venue")
        val stadiumName = venueObj?.optString("name", "")?.trim()?.ifBlank {
            venueObj.optJSONObject("stadium")?.optString("name", "")?.trim()
        }?.takeIf { it.isNotBlank() }
        val cityName = venueObj?.optJSONObject("city")?.optString("name", "")?.trim()?.takeIf { it.isNotBlank() }

        val homeMgrObj = homeTeam.optJSONObject("manager")
        val awayMgrObj = awayTeam.optJSONObject("manager")

        return SofascoreEvent(
            eventId = id,
            customId = ev.optString("customId", "").trim().ifBlank { null },
            homeId = homeId,
            homeName = homeName,
            homeShort = homeShort,
            homeNameAr = homeTeam.arName(short = false),
            homeShortAr = homeTeam.arName(short = true),
            homeColorHex = homeTeam.optJSONObject("teamColors")?.optString("primary", "")?.ifBlank { null },
            awayId = awayId,
            awayName = awayName,
            awayShort = awayShort,
            awayNameAr = awayTeam.arName(short = false),
            awayShortAr = awayTeam.arName(short = true),
            awayColorHex = awayTeam.optJSONObject("teamColors")?.optString("primary", "")?.ifBlank { null },
            tournamentName = tournName,
            tournamentNameAr = tournNameAr,
            uniqueTournamentId = uniqueId,
            seasonId = seasonId,
            categoryName = catName,
            categoryNameAr = catNameAr,
            countryAlpha2 = alpha2,
            priority = priority,
            userCount = userCount,
            isYouthOrAmateur = isYouthOrAmateur,
            round = roundObj?.optInt("round", 0)?.takeIf { it > 0 },
            roundName = roundObj?.optString("name", "")?.trim()?.ifBlank { null },
            venueName = stadiumName,
            venueNameAr = venueObj.arName(),
            cityName = cityName,
            homeManager = homeMgrObj?.optString("name", "")?.trim()?.ifBlank { null },
            homeManagerAr = homeMgrObj.arName(),
            awayManager = awayMgrObj?.optString("name", "")?.trim()?.ifBlank { null },
            awayManagerAr = awayMgrObj.arName(),
            kickoffUtc = kickoffUtc,
            status = status,
            statusCode = statusCode,
            statusDescription = statusDesc,
            homeScore = homeScore,
            awayScore = awayScore,
            homeHtScore = homeHt,
            awayHtScore = awayHt,
            homePenScore = homePen,
            awayPenScore = awayPen,
            currentPeriodStartSec = periodStartSec,
            initialElapsedSec = initialSec,
            maxPeriodSec = maxSec,
            hasXg = ev.optBoolean("hasXg", false),
            hasPlayerStats = ev.optBoolean("hasEventPlayerStatistics", false) ||
                (uniqueTournament?.optBoolean("hasEventPlayerStatistics", false) == true)
        )
    }

    internal fun mapStatus(type: String, code: Int): Status = when (type) {
        "notstarted" -> Status.SCHEDULED
        "inprogress" -> when (code) {
            31, 32, 33, 34 -> Status.BREAK
            else -> Status.LIVE
        }
        "finished" -> Status.FINISHED
        "postponed", "canceled", "cancelled", "abandoned", "interrupted" -> Status.POSTPONED
        else -> Status.UNKNOWN
    }

    private fun parsePlayerRef(obj: JSONObject?): SofascorePlayerRef? {
        if (obj == null) return null
        val name = obj.optString("name", "").trim()
        if (name.isBlank()) return null
        val short = obj.optString("shortName", "").trim().ifBlank { name }
        return SofascorePlayerRef(
            id = obj.optLong("id", 0L),
            name = name,
            shortName = short,
            nameAr = obj.arName(short = false),
            shortNameAr = obj.arName(short = true),
            jerseyNumber = obj.optString("jerseyNumber", "").trim().ifBlank { null },
            position = obj.optString("position", "").trim().ifBlank { null }
        )
    }

    fun parseIncidents(rawJson: String): List<SofascoreIncident> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("incidents") ?: return emptyList()
        val out = ArrayList<SofascoreIncident>(arr.length())
        for (i in 0 until arr.length()) {
            val inc = arr.optJSONObject(i) ?: continue
            val type = inc.optString("incidentType", "").trim()
            val cls = inc.optString("incidentClass", "").trim()
            val time = inc.optInt("time", 0)
            // Period dividers carry sentinel addedTime: 999 in Sofascore payloads — never render as +999'.
            val rawAdded = if (inc.has("addedTime")) inc.optInt("addedTime", 0) else 0
            val added = rawAdded.takeIf { it in 1..45 && type != "period" }
            val isHome = inc.optBoolean("isHome", true)
            val id = inc.optLong("id", i.toLong() + 1L)
            val hScore = if (inc.has("homeScore")) inc.optInt("homeScore") else null
            val aScore = if (inc.has("awayScore")) inc.optInt("awayScore") else null

            when (type) {
                "goal" -> {
                    val from = inc.optString("from", "").lowercase(Locale.ROOT)
                    val kind = when {
                        cls.equals("ownGoal", ignoreCase = true) || from == "owngoal" -> SofascoreIncidentKind.OWN_GOAL
                        cls.equals("penalty", ignoreCase = true) || from == "penalty" -> SofascoreIncidentKind.PENALTY_GOAL
                        cls.contains("missed", ignoreCase = true) -> SofascoreIncidentKind.PENALTY_MISSED
                        else -> SofascoreIncidentKind.GOAL
                    }
                    val player = parsePlayerRef(inc.optJSONObject("player")) ?: continue
                    val assist = parsePlayerRef(inc.optJSONObject("assist1"))
                    val xg = extractGoalXg(inc.optJSONArray("footballPassingNetworkAction"))
                    out += SofascoreIncident(
                        id = id,
                        kind = kind,
                        time = time,
                        addedTime = added,
                        isHome = isHome,
                        player = player,
                        assist = assist,
                        homeScore = hScore,
                        awayScore = aScore,
                        xg = xg
                    )
                }
                "inGamePenalty" -> {
                    val player = parsePlayerRef(inc.optJSONObject("player")) ?: continue
                    val missed = cls.contains("missed", ignoreCase = true) || cls.contains("saved", ignoreCase = true)
                    out += SofascoreIncident(
                        id = id,
                        kind = if (missed) SofascoreIncidentKind.PENALTY_MISSED else SofascoreIncidentKind.PENALTY_GOAL,
                        time = time,
                        addedTime = added,
                        isHome = isHome,
                        player = player,
                        homeScore = hScore,
                        awayScore = aScore
                    )
                }
                "card" -> {
                    if (inc.optBoolean("rescinded", false)) continue
                    val player = parsePlayerRef(inc.optJSONObject("player"))
                        ?: inc.optString("playerName", "").trim().takeIf { it.isNotBlank() }
                            ?.let { SofascorePlayerRef(0L, it) }
                        ?: continue
                    val kind = when (cls.lowercase(Locale.ROOT)) {
                        "red" -> SofascoreIncidentKind.RED_CARD
                        "yellowred" -> SofascoreIncidentKind.YELLOW_RED_CARD
                        else -> SofascoreIncidentKind.YELLOW_CARD
                    }
                    out += SofascoreIncident(
                        id = id,
                        kind = kind,
                        time = time,
                        addedTime = added,
                        isHome = isHome,
                        player = player,
                        reason = inc.optString("reason", "").trim().ifBlank { null }
                    )
                }
                "substitution" -> {
                    val pIn = parsePlayerRef(inc.optJSONObject("playerIn")) ?: continue
                    val pOut = parsePlayerRef(inc.optJSONObject("playerOut")) ?: continue
                    out += SofascoreIncident(
                        id = id,
                        kind = SofascoreIncidentKind.SUBSTITUTION,
                        time = time,
                        addedTime = added,
                        isHome = isHome,
                        playerIn = pIn,
                        playerOut = pOut,
                        isInjurySub = inc.optBoolean("injury", false)
                    )
                }
                "varDecision" -> {
                    val player = parsePlayerRef(inc.optJSONObject("player"))
                    out += SofascoreIncident(
                        id = id,
                        kind = SofascoreIncidentKind.VAR_DECISION,
                        time = time,
                        addedTime = added,
                        isHome = isHome,
                        player = player,
                        reason = cls.ifBlank { null }
                    )
                }
                "period" -> {
                    val txt = inc.optString("text", "").trim()
                    if (txt.isNotBlank()) {
                        out += SofascoreIncident(
                            id = id,
                            kind = SofascoreIncidentKind.PERIOD,
                            time = time,
                            isHome = true,
                            homeScore = hScore,
                            awayScore = aScore,
                            periodText = txt
                        )
                    }
                }
                "injuryTime" -> {
                    val len = inc.optInt("length", 0)
                    if (len > 0) {
                        out += SofascoreIncident(
                            id = id,
                            kind = SofascoreIncidentKind.INJURY_TIME,
                            time = time,
                            injuryLength = len
                        )
                    }
                }
            }
        }
        return out
    }

    private fun extractGoalXg(actions: JSONArray?): Double? {
        if (actions == null) return null
        for (i in actions.length() - 1 downTo 0) {
            val act = actions.optJSONObject(i) ?: continue
            if (act.optString("eventType", "").equals("goal", ignoreCase = true) && act.has("xg")) {
                val v = act.optDouble("xg", Double.NaN)
                if (!v.isNaN() && v > 0.0) return v
            }
        }
        return null
    }

    fun parseStatistics(rawJson: String): List<SofascoreStatPeriod> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val periodsArr = root.optJSONArray("statistics") ?: return emptyList()
        val out = ArrayList<SofascoreStatPeriod>(periodsArr.length())
        for (p in 0 until periodsArr.length()) {
            val pObj = periodsArr.optJSONObject(p) ?: continue
            val periodCode = pObj.optString("period", "ALL").trim().uppercase(Locale.ROOT)
            val (labelEn, labelAr) = when (periodCode) {
                "ALL" -> "Full Match" to "المباراة كاملة"
                "1ST" -> "1st Half" to "الشوط الأول"
                "2ND" -> "2nd Half" to "الشوط الثاني"
                "ET" -> "Extra Time" to "الأشواط الإضافية"
                else -> periodCode to periodCode
            }
            val groupsArr = pObj.optJSONArray("groups") ?: continue
            val groups = ArrayList<SofascoreStatGroup>(groupsArr.length())
            for (g in 0 until groupsArr.length()) {
                val gObj = groupsArr.optJSONObject(g) ?: continue
                val gName = gObj.optString("groupName", "Overview").trim()
                val gNameAr = STAT_GROUP_AR[gName.lowercase(Locale.ROOT)] ?: gName
                val itemsArr = gObj.optJSONArray("statisticsItems") ?: continue
                val items = ArrayList<SofascoreStatItem>(itemsArr.length())
                for (s in 0 until itemsArr.length()) {
                    val item = itemsArr.optJSONObject(s) ?: continue
                    val key = item.optString("key", "").trim()
                    val nameEn = item.optString("name", key).trim()
                    val homeDisp = item.optString("home", "").trim()
                    val awayDisp = item.optString("away", "").trim()
                    if (nameEn.isBlank() || homeDisp.isBlank() || awayDisp.isBlank()) continue
                    val hVal = item.optDouble("homeValue", homeDisp.replace("%", "").toDoubleOrNull() ?: 0.0)
                    val aVal = item.optDouble("awayValue", awayDisp.replace("%", "").toDoubleOrNull() ?: 0.0)
                    val hTotal = item.optDouble("homeTotal", 0.0)
                    val aTotal = item.optDouble("awayTotal", 0.0)
                    val normHome = if (hTotal > 0.0 && aTotal > 0.0 && item.optInt("renderType") >= 3) {
                        (hVal / hTotal) * 100.0
                    } else hVal
                    val normAway = if (hTotal > 0.0 && aTotal > 0.0 && item.optInt("renderType") >= 3) {
                        (aVal / aTotal) * 100.0
                    } else aVal
                    items += SofascoreStatItem(
                        key = key.ifBlank { nameEn },
                        labelEn = nameEn,
                        labelAr = STAT_LABEL_AR[key] ?: nameEn,
                        homeDisplay = homeDisp,
                        awayDisplay = awayDisp,
                        homeValue = normHome.takeIf { !it.isNaN() } ?: 0.0,
                        awayValue = normAway.takeIf { !it.isNaN() } ?: 0.0,
                        compareCode = item.optInt("compareCode", 3),
                        isNegative = item.optString("statisticsType", "").equals("negative", ignoreCase = true)
                    )
                }
                if (items.isNotEmpty()) {
                    groups += SofascoreStatGroup(
                        key = gName.lowercase(Locale.ROOT).replace(' ', '_'),
                        titleEn = gName,
                        titleAr = gNameAr,
                        items = items
                    )
                }
            }
            if (groups.isNotEmpty()) {
                out += SofascoreStatPeriod(periodCode, labelEn, labelAr, groups)
            }
        }
        return out
    }

    fun parseLineups(rawJson: String): SofascoreLineups? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val homeObj = root.optJSONObject("home") ?: return null
        val awayObj = root.optJSONObject("away") ?: return null
        val home = parseTeamLineup(homeObj)
        val away = parseTeamLineup(awayObj)
        if (home.starters.isEmpty() && away.starters.isEmpty()) return null
        return SofascoreLineups(
            confirmed = root.optBoolean("confirmed", false),
            home = home,
            away = away
        )
    }

    private fun parseTeamLineup(obj: JSONObject): SofascoreTeamLineup {
        val formation = obj.optString("formation", "").trim().ifBlank { null }
        val pColor = obj.optJSONObject("playerColor")
        val primaryHex = pColor?.optString("primary", "")?.trim()?.ifBlank { null }
        val numberHex = pColor?.optString("number", "")?.trim()?.ifBlank { null }

        val starters = mutableListOf<SofascoreLineupPlayer>()
        val subs = mutableListOf<SofascoreLineupPlayer>()
        val playersArr = obj.optJSONArray("players")
        if (playersArr != null) {
            for (i in 0 until playersArr.length()) {
                val pEntry = playersArr.optJSONObject(i) ?: continue
                val pRef = parsePlayerRef(pEntry.optJSONObject("player")) ?: continue
                val isSub = pEntry.optBoolean("substitute", false)
                val shirt = pEntry.optInt("shirtNumber", 0).takeIf { it > 0 }
                    ?: pEntry.optString("jerseyNumber", "").trim().toIntOrNull()
                val pos = pEntry.optString("position", "").trim().ifBlank { pRef.position }
                val stats = pEntry.optJSONObject("statistics")
                val rating = stats?.optDouble("rating", Double.NaN)?.takeIf { !it.isNaN() && it > 0.0 }
                val goals = stats?.optInt("goals", 0) ?: 0
                val assists = stats?.optInt("goalAssist", 0) ?: 0
                val mins = stats?.optInt("minutesPlayed", 0)?.takeIf { it > 0 }
                val item = SofascoreLineupPlayer(
                    player = pRef,
                    shirtNumber = shirt,
                    position = pos,
                    substitute = isSub,
                    captain = pEntry.optBoolean("captain", false),
                    rating = rating,
                    goals = goals,
                    assists = assists,
                    minutesPlayed = mins
                )
                if (isSub) subs += item else starters += item
            }
        }

        val missing = mutableListOf<SofascoreMissingPlayer>()
        val missArr = obj.optJSONArray("missingPlayers")
        if (missArr != null) {
            for (i in 0 until missArr.length()) {
                val mObj = missArr.optJSONObject(i) ?: continue
                val pRef = parsePlayerRef(mObj.optJSONObject("player")) ?: continue
                missing += SofascoreMissingPlayer(
                    player = pRef,
                    type = mObj.optString("type", "missing").trim(),
                    description = mObj.optString("description", "").trim().ifBlank { null }
                )
            }
        }

        return SofascoreTeamLineup(
            formation = formation,
            primaryColorHex = primaryHex,
            numberColorHex = numberHex,
            starters = starters,
            substitutes = subs,
            missingPlayers = missing
        )
    }

    fun parseBestPlayers(rawJson: String): SofascoreBestPlayers? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        fun parseOne(obj: JSONObject?): SofascoreBestPlayer? {
            if (obj == null) return null
            val p = parsePlayerRef(obj.optJSONObject("player")) ?: return null
            val valStr = obj.optString("value", "").trim()
            if (valStr.isBlank()) return null
            return SofascoreBestPlayer(p, valStr)
        }
        fun parseArr(arr: JSONArray?): List<SofascoreBestPlayer> {
            if (arr == null) return emptyList()
            val list = mutableListOf<SofascoreBestPlayer>()
            for (i in 0 until arr.length()) {
                parseOne(arr.optJSONObject(i))?.let(list::add)
            }
            return list
        }
        val potm = parseOne(root.optJSONObject("playerOfTheMatch"))
        val home = parseArr(root.optJSONArray("bestHomeTeamPlayers"))
        val away = parseArr(root.optJSONArray("bestAwayTeamPlayers"))
        if (potm == null && home.isEmpty() && away.isEmpty()) return null
        return SofascoreBestPlayers(potm, home, away)
    }

    fun parseStandings(rawJson: String): List<SofascoreStandingsTable> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("standings") ?: return emptyList()
        val out = mutableListOf<SofascoreStandingsTable>()
        for (i in 0 until arr.length()) {
            val st = arr.optJSONObject(i) ?: continue
            val rowsArr = st.optJSONArray("rows") ?: continue
            val rows = ArrayList<SofascoreStandingRow>(rowsArr.length())
            for (r in 0 until rowsArr.length()) {
                val row = rowsArr.optJSONObject(r) ?: continue
                val team = row.optJSONObject("team") ?: continue
                val tName = team.optString("name", "").trim()
                if (tName.isBlank()) continue
                val gf = row.optInt("scoresFor", 0)
                val ga = row.optInt("scoresAgainst", 0)
                val diff = row.optString("scoreDiffFormatted", "").trim().ifBlank {
                    val d = gf - ga
                    if (d > 0) "+$d" else d.toString()
                }
                rows += SofascoreStandingRow(
                    position = row.optInt("position", r + 1),
                    teamId = team.optLong("id", 0L),
                    teamName = tName,
                    teamNameAr = team.arName(short = false),
                    played = row.optInt("matches", 0),
                    wins = row.optInt("wins", 0),
                    draws = row.optInt("draws", 0),
                    losses = row.optInt("losses", 0),
                    goalsFor = gf,
                    goalsAgainst = ga,
                    goalDiff = diff,
                    points = row.optInt("points", 0),
                    promotionText = row.optJSONObject("promotion")?.optString("text", "")?.trim()?.ifBlank { null }
                )
            }
            if (rows.isNotEmpty()) {
                val tourn = st.optJSONObject("tournament")
                out += SofascoreStandingsTable(
                    name = st.optString("name", "").trim().ifBlank { tourn?.optString("name", "").orEmpty() },
                    nameAr = tourn.arName(),
                    rows = rows
                )
            }
        }
        return out
    }

    fun parseCountryChannelCatalog(rawJson: String): Map<Int, String> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyMap()
        val arr = root.optJSONArray("channels") ?: return emptyMap()
        val map = HashMap<Int, String>(arr.length())
        for (i in 0 until arr.length()) {
            val ch = arr.optJSONObject(i) ?: continue
            val id = ch.optInt("id", 0)
            val name = ch.optString("name", "").trim()
            if (id > 0 && name.isNotBlank()) map[id] = name
        }
        return map
    }

    fun parseEventBroadcastChannels(rawJson: String, catalog: Map<Int, String>): List<String> {
        if (catalog.isEmpty()) return emptyList()
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val cc = root.optJSONObject("countryChannels") ?: return emptyList()
        val preferredCountries = listOf("DZ", "QA", "SA", "EG", "AE", "MA", "TN", "IQ", "JO", "KW", "FR", "GB", "ES")
        val orderedIds = LinkedHashSet<Int>()
        for (country in preferredCountries) {
            val ids = cc.optJSONArray(country) ?: continue
            for (i in 0 until ids.length()) {
                val id = ids.optInt(i, 0)
                if (id > 0) orderedIds += id
            }
        }
        if (orderedIds.isEmpty()) {
            val keys = cc.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val ids = cc.optJSONArray(k) ?: continue
                for (i in 0 until ids.length()) {
                    val id = ids.optInt(i, 0)
                    if (id > 0) orderedIds += id
                }
            }
        }
        val names = orderedIds.mapNotNull { catalog[it] }.distinct()
        // Prioritize sports networks recognized by AnaShot's channel matcher (beIN SPORTS, SSC, Alkass, AD Sports, ON Sport, etc.)
        return names.sortedWith(
            compareByDescending<String> { isBeinSportsChannel("Sports", it) }
                .thenByDescending { isSportsChannel("Sports", it) }
        )
    }

    private fun hasYouthOrWomenMarker(vararg texts: String?): Boolean =
        texts.any { !it.isNullOrBlank() && YOUTH_OR_WOMEN_REGEX.containsMatchIn(it) }

    private fun teamMatchScore(
        fxNames: List<String>,
        evNames: List<String>
    ): Double {
        var best = 0.0
        for (fn in fxNames) {
            if (fn.isBlank()) continue
            val fnToken = normalizedToken(fn)
            val fnLatin = EspnMatchMatcher.canonicalLatin(fn)
            for (en in evNames) {
                if (en.isBlank()) continue
                val enToken = normalizedToken(en)
                if (fnToken.length >= 3 && fnToken == enToken) return 1.0
                if (fnToken.length >= 4 && enToken.length >= 4 && (fnToken.contains(enToken) || enToken.contains(fnToken))) {
                    best = maxOf(best, 0.90)
                }
                val enLatin = EspnMatchMatcher.canonicalLatin(en)
                if (fnLatin.length >= 3 && enLatin.length >= 3) {
                    best = maxOf(best, EspnMatchMatcher.teamSimilarity(fnLatin, enLatin))
                }
            }
        }
        return best
    }

    fun matchFixture(fixture: Fixture, events: List<SofascoreEvent>): SofascoreEvent? {
        if (events.isEmpty()) return null
        if (fixture.key.startsWith("$SOFASCORE_SCHEDULE_ID:")) {
            val directId = fixture.key.removePrefix("$SOFASCORE_SCHEDULE_ID:").toLongOrNull()
            if (directId != null) {
                events.firstOrNull { it.eventId == directId }?.let { return it }
            }
        }

        val fxHomeNames = listOfNotNull(fixture.match.home.name, fixture.homeArabic).distinct()
        val fxAwayNames = listOfNotNull(fixture.match.away.name, fixture.awayArabic).distinct()
        val fxYouthOrWomen = hasYouthOrWomenMarker(
            fixture.match.home.name,
            fixture.match.away.name,
            fixture.homeArabic,
            fixture.awayArabic,
            fixture.match.competition,
            fixture.leagueArabic
        )

        var bestEvent: SofascoreEvent? = null
        var bestScore = 0.0

        for (ev in events) {
            val fxTime = fixture.match.kickoffUtc
            val evTime = ev.kickoffUtc
            val timeCompatible = when {
                fixture.live && ev.live -> fxTime == null || evTime == null || abs(fxTime - evTime) <= 90 * 60_000L
                fxTime != null && evTime != null -> abs(fxTime - evTime) <= 45 * 60_000L
                else -> true
            }
            if (!timeCompatible) continue

            val evYouthOrWomen = ev.isYouthOrAmateur || hasYouthOrWomenMarker(
                ev.homeName, ev.awayName, ev.tournamentName, ev.homeNameAr, ev.awayNameAr, ev.tournamentNameAr
            )
            // Prevent senior first-team fixtures from colliding with U19 / Women / Reserve games
            if (fxYouthOrWomen != evYouthOrWomen) continue

            val evHomeNames = listOfNotNull(ev.homeName, ev.homeShort, ev.homeNameAr, ev.homeShortAr)
            val evAwayNames = listOfNotNull(ev.awayName, ev.awayShort, ev.awayNameAr, ev.awayShortAr)

            val directHome = teamMatchScore(fxHomeNames, evHomeNames)
            val directAway = teamMatchScore(fxAwayNames, evAwayNames)
            val swappedHome = teamMatchScore(fxHomeNames, evAwayNames)
            val swappedAway = teamMatchScore(fxAwayNames, evHomeNames)

            val (hSim, aSim) = if (directHome + directAway >= swappedHome + swappedAway) {
                directHome to directAway
            } else {
                swappedHome to swappedAway
            }

            val exactKickoff = fxTime != null && evTime != null && abs(fxTime - evTime) <= 15 * 60_000L
            val bothStrong = hSim >= 0.48 && aSim >= 0.48
            val anchored = (exactKickoff || (fixture.live && ev.live)) &&
                maxOf(hSim, aSim) >= 0.85 && minOf(hSim, aSim) >= 0.30

            if (bothStrong || anchored) {
                val compSim = teamMatchScore(
                    listOfNotNull(fixture.match.competition, fixture.leagueArabic),
                    listOfNotNull(ev.tournamentName, ev.tournamentNameAr)
                )
                val combined = (hSim + aSim) / 2.0 +
                    (if (exactKickoff) 0.08 else 0.0) +
                    (if (compSim >= 0.65) 0.04 else 0.0)
                if (combined > bestScore) {
                    bestScore = combined
                    bestEvent = ev
                }
            }
        }
        return if (bestScore >= 0.56) bestEvent else null
    }

    private fun String.containsArabic(): Boolean = any { it in '\u0600'..'\u06FF' }

    fun enrichFixtureWithSofascore(
        fixture: Fixture,
        ev: SofascoreEvent?,
        nowMs: Long = System.currentTimeMillis()
    ): Fixture {
        if (ev == null) return fixture
        val m = fixture.match
        val swapped = isSwappedOrder(fixture, ev)
        val evHomeGoals = if (swapped) ev.awayScore else ev.homeScore
        val evAwayGoals = if (swapped) ev.homeScore else ev.awayScore
        val evHomeBadge = if (swapped) ev.awayBadgeUrl else ev.homeBadgeUrl
        val evAwayBadge = if (swapped) ev.homeBadgeUrl else ev.awayBadgeUrl
        val evHomeEn = if (swapped) ev.awayName else ev.homeName
        val evAwayEn = if (swapped) ev.homeName else ev.awayName
        val evHomeAr = if (swapped) ev.awayDisplay(ar = true) else ev.homeDisplay(ar = true)
        val evAwayAr = if (swapped) ev.homeDisplay(ar = true) else ev.awayDisplay(ar = true)

        val hasScores = (ev.live || ev.finished) && evHomeGoals != null && evAwayGoals != null
        val liveMin = ev.computeLiveMinute(nowMs) ?: m.minute
        val nextStatus = when {
            ev.status == Status.BREAK -> Status.BREAK
            ev.status == Status.LIVE -> Status.LIVE
            m.status == Status.SCHEDULED && ev.finished -> m.status
            else -> m.status
        }

        val homeNameEn = if (m.home.name.containsArabic() && evHomeEn.isNotBlank()) evHomeEn else m.home.name
        val awayNameEn = if (m.away.name.containsArabic() && evAwayEn.isNotBlank()) evAwayEn else m.away.name
        val compEn = if (m.competition.orEmpty().containsArabic() && ev.tournamentName.isNotBlank()) {
            ev.tournamentName
        } else {
            m.competition ?: ev.tournamentName.ifBlank { null }
        }

        val homeAr = when {
            fixture.homeArabic.containsArabic() -> fixture.homeArabic
            evHomeAr.containsArabic() -> evHomeAr
            else -> fixture.homeArabic.ifBlank { evHomeAr }
        }
        val awayAr = when {
            fixture.awayArabic.containsArabic() -> fixture.awayArabic
            evAwayAr.containsArabic() -> evAwayAr
            else -> fixture.awayArabic.ifBlank { evAwayAr }
        }
        val leagueAr = when {
            fixture.leagueArabic.containsArabic() -> fixture.leagueArabic
            !ev.tournamentNameAr.isNullOrBlank() -> ev.tournamentNameAr
            else -> fixture.leagueArabic.ifBlank { ev.tournamentDisplay(ar = true) }
        }

        val nextChannel = fixture.broadcastChannel ?: ev.broadcastChannel
        val updatedMatch = m.copy(
            home = m.home.copy(
                name = homeNameEn,
                goals = if (hasScores) evHomeGoals else m.home.goals,
                badgeUrl = m.home.badgeUrl?.takeIf { it.isNotBlank() } ?: evHomeBadge
            ),
            away = m.away.copy(
                name = awayNameEn,
                goals = if (hasScores) evAwayGoals else m.away.goals,
                badgeUrl = m.away.badgeUrl?.takeIf { it.isNotBlank() } ?: evAwayBadge
            ),
            competition = compEn,
            kickoffUtc = m.kickoffUtc ?: ev.kickoffUtc,
            status = nextStatus,
            minute = if (ev.live) liveMin else m.minute,
            channel = m.channel?.takeIf { it.isNotBlank() } ?: ev.broadcastChannel,
            leagueLogoUrl = m.leagueLogoUrl?.takeIf { it.isNotBlank() } ?: ev.leagueLogoUrl
        )

        return fixture.copy(
            match = updatedMatch,
            homeArabic = homeAr,
            awayArabic = awayAr,
            leagueArabic = leagueAr,
            channel = fixture.channel ?: nextChannel?.takeIf { fixture.isChannel }
        )
    }

    private fun isSwappedOrder(fixture: Fixture, ev: SofascoreEvent): Boolean {
        val fxHome = listOfNotNull(fixture.match.home.name, fixture.homeArabic)
        val fxAway = listOfNotNull(fixture.match.away.name, fixture.awayArabic)
        val evHome = listOfNotNull(ev.homeName, ev.homeShort, ev.homeNameAr, ev.homeShortAr)
        val evAway = listOfNotNull(ev.awayName, ev.awayShort, ev.awayNameAr, ev.awayShortAr)
        val direct = teamMatchScore(fxHome, evHome) + teamMatchScore(fxAway, evAway)
        val swapped = teamMatchScore(fxHome, evAway) + teamMatchScore(fxAway, evHome)
        return swapped > direct + 0.15
    }

    fun isNotableCompetition(ev: SofascoreEvent): Boolean {
        if (ev.isYouthOrAmateur) return false
        if (ev.uniqueTournamentId != null && ev.uniqueTournamentId in PRIORITY_TOURNAMENT_IDS) return true
        if (ev.priority >= 20) return true
        if (ev.userCount >= 3_000) return true
        if (ev.countryAlpha2 != null && ev.countryAlpha2 in PRIORITY_COUNTRIES && ev.userCount >= 900) return true
        if (ev.live && ev.userCount >= 600) return true
        return false
    }

    /**
     * Builds a clean, curated standalone schedule from Sofascore events for [window],
     * automatically attaching any matching playable broadcasts & web broadcasts from active providers.
     */
    fun buildSofascoreSchedule(
        events: List<SofascoreEvent>,
        providerFixtures: List<Fixture>,
        window: WindowUtc,
        nowMs: Long = System.currentTimeMillis(),
        includeFinished: Boolean = false
    ): List<Fixture> {
        if (events.isEmpty()) return emptyList()
        val inWindow = events.filter { ev ->
            when (ev.status) {
                Status.LIVE, Status.BREAK -> ev.kickoffUtc?.let { it in (window.start - 86_400_000L) until window.end } ?: true
                Status.SCHEDULED -> ev.kickoffUtc?.let { it in window.start until window.end } ?: false
                Status.FINISHED -> includeFinished && (ev.kickoffUtc?.let { it in window.start until window.end } ?: false)
                else -> false
            }
        }
        if (inWindow.isEmpty()) return emptyList()

        // Match provider fixtures to Sofascore events so streamed games are ALWAYS included & playable
        val providerByEventId = HashMap<Long, MutableList<Fixture>>()
        for (pf in providerFixtures) {
            val matched = matchFixture(pf, inWindow)
            if (matched != null) {
                providerByEventId.getOrPut(matched.eventId) { mutableListOf() }.add(pf)
            }
        }

        val notable = inWindow.filter { ev ->
            ev.eventId in providerByEventId || isNotableCompetition(ev)
        }
        val selected = if (notable.size >= 8) {
            notable
        } else {
            (notable + inWindow.filterNot { it.isYouthOrAmateur })
                .distinctBy { it.eventId }
                .sortedWith(
                    compareByDescending<SofascoreEvent> { it.eventId in providerByEventId }
                        .thenByDescending { it.live }
                        .thenByDescending { it.priority }
                        .thenByDescending { it.userCount }
                        .thenBy { it.kickoffUtc ?: Long.MAX_VALUE }
                )
                .take(100)
        }

        fun mark(name: String) = 2 + (normalizedToken(name).hashCode() and 0xffff) % 30

        return selected.sortedWith(
            compareByDescending<SofascoreEvent> { it.live }
                .thenByDescending { it.priority }
                .thenByDescending { it.userCount }
                .thenBy { it.kickoffUtc ?: Long.MAX_VALUE }
        ).take(140).map { ev ->
            val linked = providerByEventId[ev.eventId].orEmpty()
            val broadcasts = linked.flatMap { it.broadcasts }.distinctBy { it.source.entry.id to it.ref }
            val webBroadcasts = linked.flatMap { it.webBroadcasts }.distinctBy { it.url }
            val channel = linked.firstNotNullOfOrNull { it.broadcastChannel } ?: ev.broadcastChannel
            val commentary = linked.firstNotNullOfOrNull { it.commentary }
            val providerIds = (linked.flatMap { it.providerIds } + SOFASCORE_SCHEDULE_ID).toSet()
            val match = Match(
                eventRef = "$SOFASCORE_SCHEDULE_ID:${ev.eventId}",
                home = Team(
                    name = ev.homeName,
                    badgeUrl = ev.homeBadgeUrl ?: linked.firstNotNullOfOrNull { it.homeLogo },
                    goals = ev.homeScore ?: linked.firstNotNullOfOrNull { it.match.home.goals }
                ),
                away = Team(
                    name = ev.awayName,
                    badgeUrl = ev.awayBadgeUrl ?: linked.firstNotNullOfOrNull { it.awayLogo },
                    goals = ev.awayScore ?: linked.firstNotNullOfOrNull { it.match.away.goals }
                ),
                competition = ev.tournamentName.ifBlank { linked.firstNotNullOfOrNull { it.match.competition } },
                kickoffUtc = ev.kickoffUtc,
                status = ev.status,
                minute = ev.computeLiveMinute(nowMs),
                channel = channel,
                commentary = commentary,
                leagueLogoUrl = ev.leagueLogoUrl ?: linked.firstNotNullOfOrNull { it.leagueLogo },
                hasStream = broadcasts.isNotEmpty() || webBroadcasts.isNotEmpty()
            )
            Fixture(
                match = match,
                homeMark = mark(ev.homeName),
                awayMark = mark(ev.awayName),
                homeArabic = ev.homeDisplay(ar = true),
                awayArabic = ev.awayDisplay(ar = true),
                leagueArabic = ev.tournamentDisplay(ar = true),
                broadcasts = broadcasts,
                providerIds = providerIds,
                webBroadcasts = webBroadcasts
            )
        }
    }

    /**
     * Unified schedule selector across streaming providers and Sofascore:
     * - `"sofascore"`: uses curated Sofascore schedule (with provider streams attached), falling back to providers if offline.
     * - `"all"`: combines all provider fixtures with unmatched notable Sofascore fixtures.
     * - specific provider (`"yacine"`, `"oscar"`, etc.): selects that provider's Sofascore-enriched schedule, falling back to other providers or Sofascore if empty.
     */
    fun resolveScheduleWithSofascore(
        enrichedProviderFixtures: List<Fixture>,
        sofascoreEvents: List<SofascoreEvent>,
        preferredSourceId: String,
        window: WindowUtc,
        nowMs: Long = System.currentTimeMillis(),
        includeFinished: Boolean = false
    ): ScheduleSelection {
        val sofaSchedule = buildSofascoreSchedule(
            events = sofascoreEvents,
            providerFixtures = enrichedProviderFixtures,
            window = window,
            nowMs = nowMs,
            includeFinished = includeFinished
        )
        if (preferredSourceId == SOFASCORE_SCHEDULE_ID) {
            if (sofaSchedule.isNotEmpty()) {
                return ScheduleSelection(sofaSchedule, activeProviderId = SOFASCORE_SCHEDULE_ID, fellBack = false)
            }
            return selectScheduleFixtures(enrichedProviderFixtures, preferredSourceId)
        }
        if (preferredSourceId == "all") {
            if (sofaSchedule.isEmpty()) {
                return ScheduleSelection(enrichedProviderFixtures, activeProviderId = "all", fellBack = false)
            }
            val matchedIds = enrichedProviderFixtures.mapNotNull { matchFixture(it, sofascoreEvents)?.eventId }.toSet()
            val extraSofa = sofaSchedule.filter { fx ->
                val id = fx.key.removePrefix("$SOFASCORE_SCHEDULE_ID:").toLongOrNull()
                id != null && id !in matchedIds
            }
            return ScheduleSelection(
                fixtures = enrichedProviderFixtures + extraSofa,
                activeProviderId = "all",
                fellBack = false
            )
        }
        val base = selectScheduleFixtures(enrichedProviderFixtures, preferredSourceId)
        if (base.fixtures.isNotEmpty() || sofaSchedule.isEmpty()) return base
        return ScheduleSelection(sofaSchedule, activeProviderId = SOFASCORE_SCHEDULE_ID, fellBack = true)
    }

    fun fromEspnSummaryFallback(
        fixture: Fixture,
        espnEvent: EspnScoreboardEvent?,
        summary: EspnMatchSummary
    ): SofascoreMatchDetail {
        val incidents = summary.events.mapIndexed { idx, ev ->
            val kind = when (ev.kind) {
                EspnEventKind.GOAL -> SofascoreIncidentKind.GOAL
                EspnEventKind.OWN_GOAL -> SofascoreIncidentKind.OWN_GOAL
                EspnEventKind.PENALTY -> SofascoreIncidentKind.PENALTY_GOAL
                EspnEventKind.YELLOW_CARD -> SofascoreIncidentKind.YELLOW_CARD
                EspnEventKind.RED_CARD -> SofascoreIncidentKind.RED_CARD
            }
            val minNum = Regex("(\\d+)").find(ev.minute)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val plusNum = Regex("\\+(\\d+)").find(ev.minute)?.groupValues?.get(1)?.toIntOrNull()
            SofascoreIncident(
                id = idx.toLong() + 1L,
                kind = kind,
                time = minNum,
                addedTime = plusNum,
                isHome = ev.isHome,
                player = SofascorePlayerRef(0L, ev.playerName),
                assist = ev.assistName?.takeIf { it.isNotBlank() }?.let { SofascorePlayerRef(0L, it) }
            )
        }
        val statPeriods = if (summary.stats.isNotEmpty()) {
            listOf(
                SofascoreStatPeriod(
                    period = "ALL",
                    labelEn = "Full Match",
                    labelAr = "المباراة كاملة",
                    groups = listOf(
                        SofascoreStatGroup(
                            key = "overview",
                            titleEn = "Match overview",
                            titleAr = "نظرة عامة",
                            items = summary.stats.map { row ->
                                val hv = row.homeValue.replace("%", "").toDoubleOrNull() ?: 0.0
                                val av = row.awayValue.replace("%", "").toDoubleOrNull() ?: 0.0
                                val neg = row.key == "foulsCommitted"
                                val cmp = when {
                                    hv == av -> 3
                                    (hv > av) != neg -> 1
                                    else -> 2
                                }
                                SofascoreStatItem(
                                    key = row.key,
                                    labelEn = row.labelEn,
                                    labelAr = row.labelAr,
                                    homeDisplay = row.homeValue,
                                    awayDisplay = row.awayValue,
                                    homeValue = hv,
                                    awayValue = av,
                                    compareCode = cmp,
                                    isNegative = neg
                                )
                            }
                        )
                    )
                )
            )
        } else emptyList()

        val syntheticEvent = SofascoreEvent(
            eventId = espnEvent?.eventId?.toLongOrNull() ?: 0L,
            homeName = fixture.match.home.name,
            homeNameAr = fixture.homeArabic,
            awayName = fixture.match.away.name,
            awayNameAr = fixture.awayArabic,
            tournamentName = fixture.match.competition.orEmpty(),
            tournamentNameAr = fixture.leagueArabic,
            kickoffUtc = espnEvent?.kickoffUtc ?: fixture.match.kickoffUtc,
            status = when {
                summary.live || espnEvent?.live == true -> Status.LIVE
                espnEvent?.finished == true -> Status.FINISHED
                else -> fixture.match.status
            },
            statusDescription = summary.statusDetail,
            homeScore = summary.homeScore ?: espnEvent?.homeScore ?: fixture.match.home.goals,
            awayScore = summary.awayScore ?: espnEvent?.awayScore ?: fixture.match.away.goals,
            broadcastChannel = fixture.broadcastChannel
        )

        return SofascoreMatchDetail(
            event = syntheticEvent,
            incidents = incidents,
            statPeriods = statPeriods,
            fromEspnFallback = true
        )
    }

    private fun parseOffsetIsoMs(raw: String): Long? {
        val text = raw.trim()
        if (text.isBlank()) return null
        return runCatching {
            val normalized = if (text.endsWith("Z")) {
                text.removeSuffix("Z") + "+0000"
            } else {
                // Convert +00:00 -> +0000 for SimpleDateFormat Z
                Regex("([+-]\\d\\d):(\\d\\d)$").replace(text, "$1$2")
            }
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(normalized)?.time
        }.getOrNull()
    }
}
