package app.anashot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anashot.api.ChannelProvider
import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private data class Station(val source: Installed, val channel: app.anashot.api.Channel) {
    val key = source.entry.id + ":" + channel.ref
    fun program() = Fixture(
        Match(key, Team(channel.name), Team(""), source.entry.name, status = Status.LIVE),
        0, 0, channel.name, "", source.entry.name, listOf(Broadcast(source, channel.ref)), channel.name
    )
}

@Composable
internal fun Channels(active: List<Installed>, retry: Int, busy: Boolean, settings: () -> Unit,
                      refresh: () -> Unit, play: (Fixture) -> Unit) {
    val sources = active.filter { it.provider is ChannelProvider }
    val results = remember(sources, retry) { mutableStateMapOf<String, List<Station>?>() }
    LaunchedEffect(sources, retry) {
        coroutineScope {
            for (source in sources) launch {
                results[source.entry.id] = providerCall(15_000) {
                    (source.provider as ChannelProvider).listChannels().asSequence()
                        .filter { it.ref.isNotBlank() && it.name.isNotBlank() }.distinctBy { it.ref }
                        .take(500).map { Station(source, it) }.toList()
                }
            }
        }
    }
    val loading = results.size < sources.size || (busy && sources.isEmpty())
    val tv = LocalTv.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (source in sources) {
            val entry = source.entry
            val stations = results[entry.id]
            if (!results.containsKey(entry.id)) continue
            item("provider:" + entry.id) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(entry.name, 20, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Label(when {
                        stations == null -> tr("Unavailable", "غير متاح")
                        stations.isEmpty() -> tr("No channels", "لا توجد قنوات")
                        else -> stations.size.toString()
                    }, 15, if (stations == null) Coral else Lime, FontWeight.Bold)
                }
            }
            val count = if (tv) 3 else 1
            items(stations.orEmpty().chunked(count), key = { "row:" + it.first().key }) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (station in row) {
                        Row(Modifier.weight(1f).action(RoundedCornerShape(16.dp), Panel) { play(station.program()) }
                            .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).background(Lime.copy(alpha=.13f), Pill), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.PlayArrow, null, tint = Lime)
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Label(station.channel.name, 17, White, FontWeight.Bold, lines = 2)
                                station.channel.group?.let { Label(it, 14, Muted) }
                            }
                        }
                    }
                    repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        item {
            if (loading) CircularProgressIndicator(Modifier.padding(12.dp), color = Lime)
            else {
                if (sources.isEmpty()) Label(tr("No active channel providers", "لا توجد مصادر قنوات مفعّلة"), 16, Muted)
                Row(Modifier.padding(vertical=10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action(tr("Providers", "المصادر"), onClick = settings)
                    Action(tr("Refresh", "تحديث"), onClick = refresh)
                }
            }
        }
    }
}
