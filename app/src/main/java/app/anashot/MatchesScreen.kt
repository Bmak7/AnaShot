package app.anashot

import android.content.Intent
import app.anashot.api.ChannelsOnly
import app.anashot.api.ConfigurableFeed
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

@Composable
internal fun MatchesScreen(
    report: Report, busy: Boolean, diagnostics: Boolean, onRefresh: () -> Unit, changeLanguage: () -> Unit
) {
    val context = LocalContext.current
    val tv = LocalTv.current
    if (diagnostics) {
        ProviderPage(report, busy, onRefresh)
        return
    }
    var urls by remember(report.installed) {
        mutableStateOf(report.installed.associate { it.entry.id to
            context.preferences.getString("url:" + it.entry.id, "").orEmpty() })
    }
    var disabled by remember { mutableStateOf(context.preferences.getStringSet("disabled", emptySet()).orEmpty()) }
    val active by produceState<List<Installed>>(emptyList(), report.installed, disabled, urls) {
        value = report.installed.filterNot { it.entry.id in disabled }.mapNotNull { source ->
            val adapter = source.provider as? ConfigurableFeed ?: return@mapNotNull source
            val url = urls[source.entry.id].orEmpty()
            providerCall {
                if (url.isBlank()) source.takeIf { adapter.configured }
                else source.copy(provider = adapter.withEndpoint(url).also { it.selfTest() })
            }
        }
    }
    val sources = active.filterNot { it.provider is ChannelsOnly }
    var retry by remember { mutableIntStateOf(0) }
    var feed by remember(sources) { mutableStateOf(ScheduleState(waiting = sources.isNotEmpty())) }
    LaunchedEffect(sources, retry) {
        if (sources.isEmpty()) return@LaunchedEffect
        (context as MainActivity).lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                refreshMatches(sources) { result ->
                    if (result.complete || !feed.complete || feed.fixtures.isEmpty()) feed = result
                }
                delay(60_000)
            }
        }
    }
    val ar = LocalArabic.current
    var filter by rememberSaveable { mutableStateOf(FeedFilter.ALL) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var transition by remember { mutableStateOf(true) }
    val loading = transition || feed.waiting || (report.message.isEmpty() && busy)
    val allFailed = sources.isNotEmpty() && feed.failures.size == sources.size
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val schedule = feed.fixtures
    val games = remember(filter, schedule) { schedule.visible(filter) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val available = games.isNotEmpty()
    fun watch(item: Fixture, source: Broadcast? = null) {
        selected = null
        if (item.broadcasts.isEmpty()) {
            selected = item.key
            return
        }
        PlayerActivity.pending = item
        context.startActivity(Intent(context, PlayerActivity::class.java)
            .putExtra("provider", source?.source?.entry?.id).putExtra("event", item.key))
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
        }
    }
    LaunchedEffect(transition) {
        if (transition) {
            delay(350)
            transition = false
        }
    }
    LaunchedEffect(loading, filter, available) {
        if (!loading && tv && !settings && filter != FeedFilter.CHANNELS) focus.requestFocus()
    }
    LaunchedEffect(schedule) {
        if (!loading && schedule.none { it.key == selected }) selected = null
    }
    BackHandler(filter != FeedFilter.ALL && !settings && selected == null) { filter = FeedFilter.ALL }
    Column(Modifier.fillMaxSize().background(Navy).windowInsetsPadding(WindowInsets.safeDrawing)
        .padding(horizontal = if (tv) 40.dp else 16.dp)) {
        val tabs: @Composable () -> Unit = {
            Row(Modifier.then(if (tv) Modifier else Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()))
                .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 6.dp)) {
                FeedFilter.entries.forEach { tab ->
                    val current = filter == tab
                    val text = when(tab) {
                        FeedFilter.ALL -> tr("Matches", "المباريات")
                        FeedFilter.CHANNELS -> tr("Channels", "القنوات")
                        FeedFilter.LIVE -> tr("Live", "مباشر")
                        FeedFilter.UPCOMING -> tr("Upcoming", "القادمة")
                    }
                    Box(Modifier.semantics { this.selected = current }
                        .action(fill = if (tv) Color.Transparent else if (current) Lime else Panel) { filter = tab }
                        .heightIn(min = if (tv) 38.dp else 46.dp).padding(horizontal = if (tv) 13.dp else 10.dp),
                        contentAlignment = Alignment.Center) {
                        Label(text, if (tv) 16 else 14, if (current) (if (tv) White else Navy) else Muted, FontWeight.Bold)
                        if (tv && current) Box(Modifier.align(Alignment.BottomCenter)
                            .width(42.dp).height(3.dp).background(Lime, Pill))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(if (tv) 74.dp else 60.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Brand()
            Spacer(Modifier.weight(1f))
            if (tv) {
                tabs()
                Spacer(Modifier.weight(1f))
                Label(timeString(now, "HH:mm", ar), 17, weight=FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
            }
            Box(Modifier.size(48.dp).action { settings = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Settings, tr("Settings", "الإعدادات"), tint=White)
            }
        }
        if (!tv) tabs()
        if (filter == FeedFilter.CHANNELS) {
            Channels(active, retry, busy, { settings = true }, { retry++; onRefresh() }) { watch(it) }
        } else {
            if (!loading && !allFailed && feed.failures.isNotEmpty()) {
                Label(tr("Unavailable · ", "غير متاح · ") + feed.failures.joinToString(), 14, Coral)
            }
            LaunchedEffect(filter) { scroll.scrollTo(0) }
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    loading -> CircularProgressIndicator(modifier = Modifier.padding(50.dp), color = Lime)
                    !available -> {
                        Spacer(Modifier.height(60.dp))
                        val title = when {
                            sources.isEmpty() -> tr("No active providers", "لا توجد مصادر مفعلة")
                            allFailed -> tr("Matches unavailable", "المباريات غير متاحة")
                            filter == FeedFilter.LIVE -> tr("No live matches", "لا توجد مباريات مباشرة")
                            filter == FeedFilter.UPCOMING -> tr("No upcoming matches", "لا توجد مباريات قادمة")
                            else -> tr("No matches today", "لا توجد مباريات اليوم")
                        }
                        Label(title, 24, weight = FontWeight.Bold)
                        Label(when {
                            allFailed -> tr("Check your connection and try again.", "تحقق من اتصالك وحاول مجدداً.")
                            sources.isEmpty() -> tr("Check providers in Settings.", "تحقق من المصادر في الإعدادات.")
                            else -> tr("Check back later for new fixtures.", "عد لاحقاً للاطلاع على المباريات الجديدة.")
                        }, 16, Muted, modifier = Modifier.padding(vertical=16.dp), lines = 2, center = true)
                        Action(tr("Retry", "إعادة المحاولة"), Modifier.focusRequester(focus), primary = true) {
                            transition = true
                            retry++
                            onRefresh()
                        }
                    }
                    else -> {
                        val featured = games.first()
                        Box(Modifier.onFocusChanged {
                            if (tv && it.hasFocus && scroll.value > 0) scope.launch { scroll.animateScrollTo(0) }
                        }.focusGroup()) {
                            Hero(featured, focus, now, watch = { watch(featured) }, details = { selected = featured.key })
                        }
                        val rest = games.drop(1)
                        val groups = if (tv) listOf(rest) else listOf(rest.filter { it.live }, rest.filterNot { it.live })
                        for (list in groups.filter { it.isNotEmpty() }) {
                            Row(Modifier.fillMaxWidth().padding(top=19.dp, bottom=11.dp),
                                verticalAlignment=Alignment.CenterVertically) {
                                val heading = when {
                                    tv -> tr("More matches", "مباريات أخرى")
                                    list.first().live -> tr("Also live", "مباشر أيضاً")
                                    else -> tr("Coming up", "قريباً")
                                }
                                Label(heading, if (tv) 21 else 20, weight=FontWeight.Bold, modifier=Modifier.weight(1f))
                                if (tv || list.first().live || filter != FeedFilter.ALL) Label(tr("Today, ", "اليوم، ") + timeString(now, "d MMM", ar), 13, Muted)
                            }
                            for (row in list.chunked(if (tv) 3 else 1)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                                    row.forEach { game ->
                                        key(game.key) {
                                            MatchCard(game, now, Modifier.weight(1f)) {
                                                if (game.live) watch(game) else selected = game.key
                                            }
                                        }
                                    }
                                    if (tv) repeat(3-row.size) { Spacer(Modifier.weight(1f)) }
                                }
                                Spacer(Modifier.height(if (tv) 30.dp else 10.dp))
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
    }
    if (settings) SettingsPanel(report, busy, { retry++; onRefresh() }, changeLanguage, { settings = false },
        urls, { id, url ->
            urls = urls + (id to url)
            context.preferences.edit().putString("url:$id", url).apply()
        }, disabled, { id ->
            disabled = if (id in disabled) disabled - id else disabled + id
            context.preferences.edit().putStringSet("disabled", disabled).apply()
        })
    schedule.firstOrNull { it.key == selected }?.let { game ->
        if (game.live && game.broadcasts.isNotEmpty()) BroadcastPanel(game, null, { selected = null }) {
            watch(game, source = it)
        } else Sheet(tr("Match details", "تفاصيل المباراة"), { selected = null }) {
            Label(game.home(ar) + "  ·  " + game.away(ar), 21, weight=FontWeight.Bold, lines=2)
            Label(game.league(ar) + "   •   " + kickoff(game, now), 16, Lime)
            if (game.live) LiveTag(game.match.minute, true)
            Label(if (game.broadcasts.isEmpty()) tr("Scores only. No stream is linked to this match.",
                "النتيجة فقط. لا يوجد بث مرتبط بهذه المباراة.") else
                tr("Check back at kickoff for coverage.", "تحقق من البث عند انطلاق المباراة."), 16, Muted, lines=3)
            Action(tr("Back to matches", "العودة للمباريات"), primary=true) { selected = null }
        }
    }
}

internal fun timeString(ms: Long, pattern: String, ar: Boolean) =
    SimpleDateFormat(pattern, if (ar) Locale("ar") else Locale.ENGLISH).format(Date(ms))

@Composable
private fun kickoff(game: Fixture, now: Long): String {
    val ar = LocalArabic.current
    val start = game.match.kickoffUtc ?: return tr("Time TBC", "لم يحدد")
    val tomorrow = timeString(start,"yyyyMMdd",ar) != timeString(now,"yyyyMMdd",ar)
    return (if (tomorrow) tr("Tomorrow ", "غداً ") else "") + timeString(start, "HH:mm", ar)
}

@Composable
internal fun LiveTag(minute: Int?, large: Boolean = false) {
    val ar = LocalArabic.current
    Row(Modifier.then(if (large) Modifier.background(Coral.copy(alpha=.12f), Pill)
        .padding(horizontal=10.dp,vertical=4.dp) else Modifier), verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(Coral, CircleShape))
        Spacer(Modifier.width(6.dp))
        Label(tr("LIVE","مباشر") + (minute?.let { "  " + String.format(if(ar) Locale("ar") else Locale.US, "%d′",it) } ?: ""),
            if (large || LocalTv.current) 13 else 12, Coral, FontWeight.Black)
    }
}

@Composable
private fun Hero(game: Fixture, focus: FocusRequester, now: Long, watch: () -> Unit, details: () -> Unit) {
    val tv = LocalTv.current
    val ar = LocalArabic.current
    val score = game.match
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).border(1.dp, White.copy(.09f), RoundedCornerShape(20.dp))) {
        MatchBackdrop()
        // Keep a single D-pad stop per action, while letting touch users tap either crest.
        Box(Modifier.matchParentSize().pointerInput(game) {
            detectTapGestures { if (game.live) watch() else details() }
        })
        Column(Modifier.fillMaxWidth().padding(vertical=if(tv) 16.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                LineIcon(Muted, cup = true)
                Spacer(Modifier.width(7.dp))
                Label(game.league(ar), 14, weight=FontWeight.Bold)
                if (game.broadcasts.isEmpty()) Label(tr("  ·  Scores only","  ·  نتائج فقط"), 13, Muted)
            }
            Spacer(Modifier.height(if (tv) 12.dp else 14.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth(if (tv) .85f else 1f), verticalAlignment=Alignment.CenterVertically) {
                    @Composable fun RowScope.team(name: String, mark: Int, initial: String) {
                        Column(Modifier.weight(1f), horizontalAlignment=Alignment.CenterHorizontally) {
                            Emblem(mark, initial.take(1), if(tv) 92.dp else 62.dp)
                            Spacer(Modifier.height(5.dp))
                            Label(name, if(tv) 21 else 15, weight=FontWeight.Bold, center=true, lines=2)
                        }
                    }
                    team(game.home(ar), game.homeMark, score.home.name)
                    Column(Modifier.weight(.92f), horizontalAlignment=Alignment.CenterHorizontally) {
                        if (game.live) {
                            LiveTag(score.minute, true)
                            Label(game.score(ar), if(tv) 62 else 32, weight=FontWeight.Black, center=true)
                        } else {
                            Label(tr("Kickoff", "البداية"), 13, Muted)
                            Label(score.kickoffUtc?.let { timeString(it,"HH:mm",ar) } ?: tr("TBC","لم يحدد"), if(tv) 44 else 24, weight=FontWeight.Bold)
                        }
                    }
                    team(game.away(ar), game.awayMark, score.away.name)
                }
            }
            Spacer(Modifier.height(if (tv) 14.dp else 10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=10.dp, vertical=6.dp),
                horizontalArrangement=Arrangement.spacedBy(if (tv) 18.dp else 10.dp, Alignment.CenterHorizontally)) {
                if (game.live && game.broadcasts.isNotEmpty()) {
                    Action(tr("Watch live","شاهد الآن"), Modifier.focusRequester(focus), true,
                        { Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp), tint=it) }, watch)
                    val count = game.broadcasts.size
                    Action(when (count) {
                        1 -> tr("1 source", "مصدر واحد")
                        2 -> tr("2 sources", "مصدران")
                        else -> tr("$count sources", "$count مصادر")
                    }, icon = { LineIcon(it) }, onClick=details)
                } else {
                    Action(tr("Match details","تفاصيل المباراة"),
                        Modifier.focusRequester(focus), true, onClick=details)
                }
            }
        }
    }
}

@Composable
private fun MatchCard(game: Fixture, now: Long, modifier: Modifier, onClick: () -> Unit) {
    val tv = LocalTv.current
    val ar = LocalArabic.current
    val shape = RoundedCornerShape(15.dp)
    Column(modifier.border(1.dp, White.copy(.07f), shape).action(shape, Panel, onClick)
        .padding(horizontal=16.dp, vertical=if(tv) 14.dp else 11.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Label(game.league(ar), 13, Muted, modifier=Modifier.weight(1f))
            if (game.live) LiveTag(game.match.minute) else Label(kickoff(game, now), 13, Muted, FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        for (home in listOf(true,false)) {
            val team = if (home) game.match.home else game.match.away
            Row(Modifier.heightIn(min=if(tv) 34.dp else 30.dp), verticalAlignment=Alignment.CenterVertically) {
                Emblem(if(home) game.homeMark else game.awayMark, team.name.take(1), if(tv) 27.dp else 24.dp)
                Spacer(Modifier.width(9.dp))
                Label(if(home) game.home(ar) else game.away(ar), 16, weight=FontWeight.Bold, modifier=Modifier.weight(1f))
                if (game.live) team.goals?.let {
                    Label(String.format(if(ar) Locale("ar") else Locale.US, "%d", it), 17, weight=FontWeight.Black)
                }
            }
        }
    }
}
