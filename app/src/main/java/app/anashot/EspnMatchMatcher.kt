package app.anashot

import app.anashot.api.Status
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

internal data class EspnScoreboardEvent(
    val eventId: String,
    val homeName: String,
    val awayName: String,
    val homeShort: String,
    val awayShort: String,
    val homeScore: Int?,
    val awayScore: Int?,
    val kickoffUtc: Long?,
    val live: Boolean,
    val finished: Boolean,
    val minute: Int?,
    val statusDetail: String
)

internal enum class EspnEventKind { GOAL, OWN_GOAL, PENALTY, YELLOW_CARD, RED_CARD }

internal data class EspnMatchEvent(
    val minute: String,
    val kind: EspnEventKind,
    val isHome: Boolean,
    val teamName: String,
    val playerName: String,
    val assistName: String? = null
)

internal data class EspnStatRow(
    val key: String,
    val labelEn: String,
    val labelAr: String,
    val homeValue: String,
    val awayValue: String
)

internal data class EspnMatchSummary(
    val eventId: String,
    val homeName: String,
    val awayName: String,
    val homeScore: Int?,
    val awayScore: Int?,
    val statusDetail: String,
    val live: Boolean,
    val events: List<EspnMatchEvent>,
    val stats: List<EspnStatRow>
)

internal object EspnMatchMatcher {
    private val ISO_FORMATS = listOf(
        "yyyy-MM-dd'T'HH:mm'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
    )

    private val ASSISTED_BY_REGEX = Regex("Assisted by ([^.(]+?)(?:\\s+(?:with|following|from)|[.(]|$)", RegexOption.IGNORE_CASE)
    private val MINUTE_REGEX = Regex("(\\d+)")
    private val DIACRITICS_REGEX = Regex("[\\p{M}ـ]")
    private val STOP_WORDS = setOf("fc", "cf", "sc", "ac", "afc", "club", "de", "la", "el", "al", "the", "and")

    /** Curated map for non-phonetic Arabic club & national team names. */
    private val ARABIC_ALIASES = mapOf(
        // National teams
        "المغرب" to "morocco",
        "الجزائر" to "algeria",
        "تونس" to "tunisia",
        "مصر" to "egypt",
        "السعوديه" to "saudi arabia",
        "قطر" to "qatar",
        "الامارات" to "united arab emirates",
        "العراق" to "iraq",
        "الاردن" to "jordan",
        "فلسطين" to "palestine",
        "لبنان" to "lebanon",
        "سوريا" to "syria",
        "عمان" to "oman",
        "البحرين" to "bahrain",
        "الكويت" to "kuwait",
        "ليبيا" to "libya",
        "السودان" to "sudan",
        "موريتانيا" to "mauritania",
        "السنغال" to "senegal",
        "نيجيريا" to "nigeria",
        "الكاميرون" to "cameroon",
        "ساحل العاج" to "ivory coast",
        "كوت ديفوار" to "ivory coast",
        "جنوب افريقيا" to "south africa",
        "غانا" to "ghana",
        "مالي" to "mali",
        "اسبانيا" to "spain",
        "فرنسا" to "france",
        "المانيا" to "germany",
        "انجلترا" to "england",
        "ايطاليا" to "italy",
        "البرتغال" to "portugal",
        "هولندا" to "netherlands",
        "بلجيكا" to "belgium",
        "كرواتيا" to "croatia",
        "سويسرا" to "switzerland",
        "النمسا" to "austria",
        "الدنمارك" to "denmark",
        "السويد" to "sweden",
        "النرويج" to "norway",
        "بولندا" to "poland",
        "تركيا" to "turkey",
        "اليونان" to "greece",
        "اسكتلندا" to "scotland",
        "ويلز" to "wales",
        "البرازيل" to "brazil",
        "الارجنتين" to "argentina",
        "اوروجواي" to "uruguay",
        "كولومبيا" to "colombia",
        "المكسيك" to "mexico",
        "امريكا" to "united states",
        "الولايات المتحده" to "united states",
        "كندا" to "canada",
        "اليابان" to "japan",
        "كوريا الجنوبيه" to "south korea",
        "استراليا" to "australia",
        // Major clubs with non-obvious Arabic spellings
        "ريال مدريد" to "real madrid",
        "برشلونه" to "barcelona",
        "اتلتيكو مدريد" to "atletico madrid",
        "اشبيليه" to "sevilla",
        "فالنسيا" to "valencia",
        "فياريال" to "villarreal",
        "ريال سوسيداد" to "real sociedad",
        "اتلتيك بلباو" to "athletic club",
        "مانشستر سيتي" to "manchester city",
        "مانشستر يونايتد" to "manchester united",
        "ليفربول" to "liverpool",
        "ارسنال" to "arsenal",
        "تشيلسي" to "chelsea",
        "توتنهام" to "tottenham hotspur",
        "نيوكاسل" to "newcastle united",
        "استون فيلا" to "aston villa",
        "برايتون" to "brighton",
        "وست هام" to "west ham",
        "نوتينغهام فورست" to "nottingham forest",
        "بايرن ميونخ" to "bayern munich",
        "بوروسيا دورتموند" to "borussia dortmund",
        "باير ليفركوزن" to "bayer leverkusen",
        "لايبزيج" to "rb leipzig",
        "باريس سان جيرمان" to "paris saint germain",
        "مارسيليا" to "marseille",
        "ليون" to "lyon",
        "موناكو" to "monaco",
        "يوفنتوس" to "juventus",
        "انتر ميلان" to "inter",
        "ميلان" to "ac milan",
        "نابولي" to "napoli",
        "روما" to "roma",
        "لاتسيو" to "lazio",
        "اتالانتا" to "atalanta",
        "فيورنتينا" to "fiorentina",
        "الهلال" to "al hilal",
        "النصر" to "al nassr",
        "الاتحاد" to "al ittihad",
        "الاهلي" to "al ahly",
        "الزمالك" to "zamalek",
        "الترجي" to "esperance",
        "الوداد" to "wydad",
        "الرجاء" to "raja"
    )

    fun parseScoreboard(rawJson: String): List<EspnScoreboardEvent> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val events = root.optJSONArray("events") ?: return emptyList()
        val out = ArrayList<EspnScoreboardEvent>(events.length())
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val id = ev.optString("id", "").trim()
            if (id.isBlank()) continue
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val competitors = comp.optJSONArray("competitors") ?: continue
            var home: JSONObject? = null
            var away: JSONObject? = null
            for (c in 0 until competitors.length()) {
                val item = competitors.optJSONObject(c) ?: continue
                when (item.optString("homeAway", "").lowercase(Locale.ROOT)) {
                    "home" -> home = item
                    "away" -> away = item
                }
            }
            if (home == null && competitors.length() >= 2) {
                home = competitors.optJSONObject(0)
                away = competitors.optJSONObject(1)
            }
            if (home == null || away == null) continue

            val homeTeam = home.optJSONObject("team")
            val awayTeam = away.optJSONObject("team")
            val homeName = homeTeam?.optString("displayName", "")?.trim().orEmpty()
            val awayName = awayTeam?.optString("displayName", "")?.trim().orEmpty()
            if (homeName.isBlank() || awayName.isBlank()) continue
            val homeShort = homeTeam?.optString("shortDisplayName", homeName)?.trim().orEmpty().ifBlank { homeName }
            val awayShort = awayTeam?.optString("shortDisplayName", awayName)?.trim().orEmpty().ifBlank { awayName }

            val statusObj = ev.optJSONObject("status") ?: comp.optJSONObject("status")
            val statusType = statusObj?.optJSONObject("type")
            val state = statusType?.optString("state", "").orEmpty().lowercase(Locale.ROOT)
            val completed = statusType?.optBoolean("completed", false) == true || state == "post"
            val live = state == "in"
            val shortDetail = statusType?.optString("shortDetail", "").orEmpty().trim()
            val clockStr = statusObj?.optString("displayClock", "").orEmpty().trim()
            val minute = if (live) MINUTE_REGEX.find(clockStr.ifBlank { shortDetail })?.groupValues?.get(1)?.toIntOrNull() else null

            val hasStarted = live || completed
            val homeScore = if (hasStarted) home.optString("score", "").trim().toIntOrNull() else null
            val awayScore = if (hasStarted) away.optString("score", "").trim().toIntOrNull() else null
            val kickoffUtc = parseIsoUtc(ev.optString("date", "").ifBlank { comp.optString("date", "") })

            out += EspnScoreboardEvent(
                eventId = id,
                homeName = homeName,
                awayName = awayName,
                homeShort = homeShort,
                awayShort = awayShort,
                homeScore = homeScore,
                awayScore = awayScore,
                kickoffUtc = kickoffUtc,
                live = live,
                finished = completed,
                minute = minute,
                statusDetail = shortDetail
            )
        }
        return out
    }

    fun parseSummary(eventId: String, rawJson: String): EspnMatchSummary? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val headerComp = root.optJSONObject("header")?.optJSONArray("competitions")?.optJSONObject(0)
        val competitors = headerComp?.optJSONArray("competitors")
        var homeId = ""
        var awayId = ""
        var homeName = ""
        var awayName = ""
        var homeScore: Int? = null
        var awayScore: Int? = null
        if (competitors != null) {
            for (i in 0 until competitors.length()) {
                val c = competitors.optJSONObject(i) ?: continue
                val t = c.optJSONObject("team")
                val name = t?.optString("displayName", "").orEmpty().trim()
                val tid = t?.optString("id", "").orEmpty().trim()
                val sc = c.optString("score", "").trim().toIntOrNull()
                if (c.optString("homeAway", "").equals("home", ignoreCase = true) || (i == 0 && homeName.isBlank())) {
                    homeId = tid
                    homeName = name
                    homeScore = sc
                } else {
                    awayId = tid
                    awayName = name
                    awayScore = sc
                }
            }
        }
        val statusType = headerComp?.optJSONObject("status")?.optJSONObject("type")
        val state = statusType?.optString("state", "").orEmpty().lowercase(Locale.ROOT)
        val live = state == "in"
        val statusDetail = statusType?.optString("shortDetail", "").orEmpty().trim()

        val parsedEvents = mutableListOf<EspnMatchEvent>()
        val keyEvents = root.optJSONArray("keyEvents")
        if (keyEvents != null) {
            for (i in 0 until keyEvents.length()) {
                val ke = keyEvents.optJSONObject(i) ?: continue
                val typeText = ke.optJSONObject("type")?.optString("text", "").orEmpty().trim()
                val typeLower = typeText.lowercase(Locale.ROOT)
                val scoringPlay = ke.optBoolean("scoringPlay", false)
                val kind = when {
                    "own goal" in typeLower -> EspnEventKind.OWN_GOAL
                    "penalty" in typeLower && ("scored" in typeLower || scoringPlay) -> EspnEventKind.PENALTY
                    scoringPlay || typeLower == "goal" -> EspnEventKind.GOAL
                    "red card" in typeLower -> EspnEventKind.RED_CARD
                    "yellow card" in typeLower -> EspnEventKind.YELLOW_CARD
                    else -> continue
                }
                val minute = ke.optJSONObject("clock")?.optString("displayValue", "").orEmpty().trim()
                val teamObj = ke.optJSONObject("team")
                val teamId = teamObj?.optString("id", "").orEmpty().trim()
                val teamName = teamObj?.optString("displayName", "").orEmpty().trim()
                val isHome = when {
                    homeId.isNotBlank() && teamId == homeId -> true
                    awayId.isNotBlank() && teamId == awayId -> false
                    homeName.isNotBlank() && teamName.equals(homeName, ignoreCase = true) -> true
                    else -> false
                }
                val participants = ke.optJSONArray("participants")
                val names = mutableListOf<String>()
                if (participants != null) {
                    for (p in 0 until participants.length()) {
                        val name = participants.optJSONObject(p)?.optJSONObject("athlete")
                            ?.optString("displayName", "").orEmpty().trim()
                        if (name.isNotBlank()) names += name
                    }
                }
                val playerName = names.firstOrNull().orEmpty()
                if (playerName.isBlank()) continue
                val text = ke.optString("text", "")
                val assistName = if (kind == EspnEventKind.GOAL || kind == EspnEventKind.PENALTY) {
                    names.getOrNull(1)?.takeIf { it.isNotBlank() && !it.equals(playerName, ignoreCase = true) }
                        ?: ASSISTED_BY_REGEX.find(text)?.groupValues?.get(1)?.trim()
                            ?.takeIf { it.isNotBlank() && !it.equals(playerName, ignoreCase = true) }
                } else {
                    null
                }
                parsedEvents += EspnMatchEvent(
                    minute = minute,
                    kind = kind,
                    isHome = isHome,
                    teamName = teamName,
                    playerName = playerName,
                    assistName = assistName
                )
            }
        }

        // Parse Boxscore stats
        val statsByTeam = mutableMapOf<Boolean, Map<String, String>>()
        val boxTeams = root.optJSONObject("boxscore")?.optJSONArray("teams")
        if (boxTeams != null) {
            for (i in 0 until boxTeams.length()) {
                val tb = boxTeams.optJSONObject(i) ?: continue
                val tid = tb.optJSONObject("team")?.optString("id", "").orEmpty().trim()
                val tname = tb.optJSONObject("team")?.optString("displayName", "").orEmpty().trim()
                val isHome = when {
                    tb.optString("homeAway", "").equals("home", ignoreCase = true) -> true
                    tb.optString("homeAway", "").equals("away", ignoreCase = true) -> false
                    homeId.isNotBlank() && tid == homeId -> true
                    awayId.isNotBlank() && tid == awayId -> false
                    else -> i == 0 || tname.equals(homeName, ignoreCase = true)
                }
                val statsArr = tb.optJSONArray("statistics") ?: continue
                val map = mutableMapOf<String, String>()
                for (s in 0 until statsArr.length()) {
                    val st = statsArr.optJSONObject(s) ?: continue
                    val k = st.optString("name", "").trim()
                    val v = st.optString("displayValue", "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) map[k] = v
                }
                statsByTeam[isHome] = map
            }
        }
        val homeStats = statsByTeam[true].orEmpty()
        val awayStats = statsByTeam[false].orEmpty()
        val statSpecs = listOf(
            Triple("possessionPct", "Possession", "الاستحواذ"),
            Triple("totalShots", "Total Shots", "التسديدات"),
            Triple("shotsOnTarget", "Shots on Target", "على المرمى"),
            Triple("wonCorners", "Corners", "الركنيات"),
            Triple("foulsCommitted", "Fouls", "الأخطاء")
        )
        val statRows = statSpecs.mapNotNull { (key, en, ar) ->
            val hv = homeStats[key] ?: return@mapNotNull null
            val av = awayStats[key] ?: return@mapNotNull null
            val suffix = if (key == "possessionPct" && !hv.endsWith("%")) "%" else ""
            EspnStatRow(key, en, ar, hv + suffix, av + suffix)
        }

        return EspnMatchSummary(
            eventId = eventId,
            homeName = homeName,
            awayName = awayName,
            homeScore = homeScore,
            awayScore = awayScore,
            statusDetail = statusDetail,
            live = live,
            events = parsedEvents,
            stats = statRows
        )
    }

    fun matchFixture(fixture: Fixture, events: List<EspnScoreboardEvent>): EspnScoreboardEvent? {
        if (events.isEmpty()) return null
        val fxHome = canonicalLatin(fixture.match.home.name)
        val fxAway = canonicalLatin(fixture.match.away.name)
        if (fxHome.length < 3 || fxAway.length < 3) return null

        var bestEvent: EspnScoreboardEvent? = null
        var bestScore = 0.0

        for (ev in events) {
            // Check kickoff time compatibility (within 45 min, or both live)
            val fxTime = fixture.match.kickoffUtc
            val evTime = ev.kickoffUtc
            val timeCompatible = when {
                fixture.live && ev.live -> true
                fxTime != null && evTime != null -> abs(fxTime - evTime) <= 45 * 60_000L
                else -> true
            }
            if (!timeCompatible) continue

            val evHome = canonicalLatin(ev.homeName)
            val evHomeShort = canonicalLatin(ev.homeShort)
            val evAway = canonicalLatin(ev.awayName)
            val evAwayShort = canonicalLatin(ev.awayShort)

            val directHome = maxOf(teamSimilarity(fxHome, evHome), teamSimilarity(fxHome, evHomeShort))
            val directAway = maxOf(teamSimilarity(fxAway, evAway), teamSimilarity(fxAway, evAwayShort))
            val swappedHome = maxOf(teamSimilarity(fxHome, evAway), teamSimilarity(fxHome, evAwayShort))
            val swappedAway = maxOf(teamSimilarity(fxAway, evHome), teamSimilarity(fxAway, evHomeShort))

            val (hSim, aSim) = if (directHome + directAway >= swappedHome + swappedAway) {
                directHome to directAway
            } else {
                swappedHome to swappedAway
            }

            val exactKickoff = fxTime != null && evTime != null && abs(fxTime - evTime) <= 15 * 60_000L
            val bothStrong = hSim >= 0.48 && aSim >= 0.48
            val anchoredMatch = (exactKickoff || (fixture.live && ev.live)) &&
                maxOf(hSim, aSim) >= 0.85 && minOf(hSim, aSim) >= 0.30

            // Require BOTH teams to match reasonably well, or 1 near-exact anchor team + same kickoff window
            if (bothStrong || anchoredMatch) {
                val combined = (hSim + aSim) / 2.0 + (if (exactKickoff) 0.08 else 0.0)
                if (combined > bestScore) {
                    bestScore = combined
                    bestEvent = ev
                }
            }
        }
        return if (bestScore >= 0.56) bestEvent else null
    }

    fun enrichFixtureWithEspn(fixture: Fixture, espn: EspnScoreboardEvent?): Fixture {
        if (espn == null) return fixture
        val m = fixture.match
        val hasEspnScore = (espn.live || espn.finished) && espn.homeScore != null && espn.awayScore != null
        val useEspnGoals = hasEspnScore && (m.home.goals != espn.homeScore || m.away.goals != espn.awayScore)
        val useEspnMinute = espn.live && espn.minute != null && m.minute != espn.minute
        val shouldMarkLive = espn.live && m.status == Status.SCHEDULED
        if (!useEspnGoals && !useEspnMinute && !shouldMarkLive) return fixture
        val updatedMatch = m.copy(
            home = if (useEspnGoals) m.home.copy(goals = espn.homeScore) else m.home,
            away = if (useEspnGoals) m.away.copy(goals = espn.awayScore) else m.away,
            minute = if (useEspnMinute) espn.minute else m.minute,
            status = if (shouldMarkLive) Status.LIVE else m.status
        )
        return fixture.copy(match = updatedMatch)
    }

    internal fun canonicalLatin(raw: String): String {
        val cleaned = Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
            .replace(DIACRITICS_REGEX, "")
            .lowercase(Locale.ROOT)
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')
            .replace('ؤ', 'و')
            .replace('ئ', 'ي')
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Check curated Arabic alias map first (exact or contained)
        ARABIC_ALIASES[cleaned]?.let { return normalizeLatinTokens(it) }
        for ((ar, en) in ARABIC_ALIASES) {
            if (cleaned.contains(ar)) return normalizeLatinTokens(en)
        }

        // Transliterate Arabic characters phonetically to Latin
        val sb = StringBuilder(cleaned.length)
        for (ch in cleaned) {
            when (ch) {
                'ا' -> sb.append('a')
                'ب' -> sb.append('b')
                'ت' -> sb.append('t')
                'ث' -> sb.append("th")
                'ج' -> sb.append('g')
                'ح' -> sb.append('h')
                'خ' -> sb.append("kh")
                'د' -> sb.append('d')
                'ذ' -> sb.append('d')
                'ر' -> sb.append('r')
                'ز' -> sb.append('z')
                'س' -> sb.append('s')
                'ش' -> sb.append("sh")
                'ص' -> sb.append('s')
                'ض' -> sb.append('d')
                'ط' -> sb.append('t')
                'ظ' -> sb.append('z')
                'ع' -> sb.append('a')
                'غ' -> sb.append('g')
                'ف' -> sb.append('f')
                'ق' -> sb.append('k')
                'ك' -> sb.append('k')
                'ل' -> sb.append('l')
                'م' -> sb.append('m')
                'ن' -> sb.append('n')
                'ه' -> sb.append('h')
                'و' -> sb.append('o')
                'ي' -> sb.append('i')
                else -> sb.append(ch)
            }
        }
        return normalizeLatinTokens(sb.toString())
    }

    private fun normalizeLatinTokens(input: String): String {
        val tokens = input.lowercase(Locale.ROOT)
            .replace("gh", "")
            .replace("ph", "f")
            .replace("v", "f")
            .replace("p", "b")
            .replace(Regex("c(?=[iey])"), "s")
            .replace("c", "k")
            .replace("q", "k")
            .replace("z", "s")
            .replace("y", "i")
            .replace("w", "o")
            .replace("u", "o")
            .replace("e", "i")
            .replace(Regex("([a-z])\\1+"), "$1")
            .split(' ')
            .filter { it.isNotBlank() && it !in STOP_WORDS }
        return tokens.joinToString(" ")
    }

    internal fun teamSimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        val ac = a.replace(" ", "")
        val bc = b.replace(" ", "")
        if (ac == bc) return 1.0
        if (ac.length >= 4 && bc.length >= 4 && (ac.contains(bc) || bc.contains(ac))) return 0.88
        val fullDice = diceCoefficient(ac, bc)
        // Also compare consonant skeletons (Arabic drops short vowels!)
        val aCons = ac.replace(Regex("[aeiou]"), "")
        val bCons = bc.replace(Regex("[aeiou]"), "")
        val consDice = if (aCons.length >= 3 && bCons.length >= 3) diceCoefficient(aCons, bCons) else 0.0
        return maxOf(fullDice, consDice)
    }

    private fun diceCoefficient(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0
        val aBigrams = mutableMapOf<String, Int>()
        for (i in 0 until a.length - 1) {
            val bg = a.substring(i, i + 2)
            aBigrams[bg] = (aBigrams[bg] ?: 0) + 1
        }
        var overlap = 0
        for (i in 0 until b.length - 1) {
            val bg = b.substring(i, i + 2)
            val count = aBigrams[bg] ?: 0
            if (count > 0) {
                overlap++
                aBigrams[bg] = count - 1
            }
        }
        return (2.0 * overlap) / ((a.length - 1) + (b.length - 1))
    }

    private fun parseIsoUtc(raw: String): Long? {
        val text = raw.trim()
        if (text.isBlank()) return null
        for (pattern in ISO_FORMATS) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
