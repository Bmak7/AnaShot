package app.anashot

import app.anashot.api.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlaybackQueueTest {
    private fun handle(name: String, ref: String = "$name-ref") = Broadcast(Installed(
        Entry(name, name, 1, PROVIDER_API, 24, "", "", "", false),
        object : MatchProvider {
            override val id = name
            override val version = 1
            override fun selfTest() = Unit
            override fun listMatches(windowUtc: WindowUtc) = emptyList<Match>()
            override fun resolve(eventRef: String) = emptyList<Stream>()
        }
    ), ref)
    private val a = handle("a")
    private val b = handle("b")
    private val live = Stream("https://example.org/primary.m3u8", Format.HLS, "720p", "English")
    private val other = Stream("https://example.org/spare.mpd", Format.DASH, "540p", "Arabic")
    private var clock = 1_000L
    private val queue = PlaybackQueue(listOf(b, a), a, Variant(null, null)) { clock }

    @Test fun expiredDescriptorRefreshesOnceThenFallsBack() = runBlocking {
        val calls = mutableListOf<Broadcast>()
        val choice = queue.next(null) {
            calls += it
            if (it == a) listOf(live.copy(expiresUtc = clock)) else listOf(other)
        }
        assertEquals(listOf(a, a, b), calls)
        assertEquals(other, choice?.stream)
        assertNull(queue.next(Failure.UNPLAYABLE) { error("Loop") })
    }

    @Test fun multipleChannelRefsFromSameProviderFallBackInOrder() = runBlocking {
        val hd = handle("yacine", "channel:1080")
        val sd = handle("yacine", "channel:720")
        val multi = PlaybackQueue(listOf(hd, sd), hd, Variant(null, null)) { clock }
        val first = multi.next(null) { if (it == hd) emptyList() else listOf(live) }
        assertEquals(sd, first?.broadcast)
    }

    @Test fun refreshedHeadersWinEvenAtSameUrl() = runBlocking {
        val updated = live.copy(headers = mapOf("X-Test" to "new"))
        queue.next(null) { listOf(live, other) }
        assertEquals(updated, queue.next(Failure.EXPIRED) { listOf(updated) }?.stream)
        assertEquals(other, queue.next(Failure.EXPIRED) { error("second renewal") }?.stream)
        assertEquals(b, queue.next(Failure.UNPLAYABLE) { listOf(live) }?.broadcast)
    }

    @Test fun retryChecksClockAndSkipsStaleSource() = runBlocking {
        queue.next(null) { listOf(live.copy(expiresUtc = clock + 5)) }
        clock += 10
        assertEquals(other, queue.next(Failure.TEMPORARY) { listOf(other) }?.stream)
    }

    @Test fun retryAndLiveRecoveryAreBoundedUntilStable() = runBlocking {
        queue.next(null) { listOf(live) }
        assertEquals(a, queue.next(Failure.TEMPORARY) { error("unnecessary lookup") }?.broadcast)
        assertEquals(a, queue.next(Failure.BEHIND_LIVE) { error("unnecessary lookup") }?.broadcast)
        queue.stablePlayback()
        assertEquals(a, queue.next(Failure.TEMPORARY) { error("unnecessary lookup") }?.broadcast)
        assertEquals(b, queue.next(Failure.TEMPORARY) { listOf(other) }?.broadcast)
    }

    @Test fun preferencesNeverSelectAnExpiredStream() = runBlocking {
        val plan = PlaybackQueue(listOf(a), a, other.variant) { clock }
        val choice = plan.next(null) { listOf(live, other, other.copy(expiresUtc = 1)) }
        assertEquals(other, choice?.stream)
        assertEquals(setOf(other.variant, live.variant), choice?.variants?.toSet())
        assertEquals(live, plan.next(Failure.UNPLAYABLE) { error("unnecessary lookup") }?.stream)
    }

    @Test fun manyBrokenVariantsCannotPlayForever() = runBlocking {
        val urls = List(30) { live.copy(url = "https://example.org/$it.m3u8") }
        repeat(6) { assertNotNull(queue.next(Failure.UNPLAYABLE) { urls }) }
        assertNull(queue.next(Failure.UNPLAYABLE) { urls })
    }

    @Test fun emptyOrFailedProviderDoesNotHideBackup() = runBlocking {
        val choice = queue.next(null) { if (it == a) emptyList() else listOf(live) }
        assertEquals(b, choice?.broadcast)
        assertNull(queue.next(Failure.UNPLAYABLE) { error("must stop") })
    }

    @Test fun classifyPlaybackErrors() {
        for (status in listOf(401, 403, 410)) assertEquals(Failure.EXPIRED, classifyFailure(status, false, true))
        for (status in listOf(null, 408, 429, 503)) assertEquals(Failure.TEMPORARY, classifyFailure(status, false, true))
        assertEquals(Failure.UNPLAYABLE, classifyFailure(404, false, true))
        assertEquals(Failure.UNPLAYABLE, classifyFailure(null, false, false))
        assertEquals(Failure.BEHIND_LIVE, classifyFailure(null, true, true))
    }

    @Test fun skipStaysInSeekWindow() {
        val window = SeekWindow(5_000, 12_000, true)
        assertEquals(0L, window.shift(-10_000))
        assertEquals(12_000L, window.shift(10_000))
        assertEquals(7_000L, window.behind)
        assertFalse(SeekWindow().enabled)
    }

    @Test fun deadStreamIsNotRetriedBeforeRemainingServersOnRefresh() = runBlocking {
        val first = queue.next(null) { listOf(live, other) }
        assertEquals(live, first?.stream)
        val second = queue.next(Failure.EXPIRED) { listOf(live, other) }
        assertEquals(other, second?.stream)
    }

    @Test fun deadProviderRotatesToBackupBeforeBurningFullBudget() = runBlocking {
        val brokenA = List(10) { live.copy(url = "https://a.example/$it.m3u8") }
        val chosen = mutableListOf<String>()
        var lastFailure: Failure? = null
        repeat(4) {
            val pick = queue.next(lastFailure) { bCast ->
                if (bCast == a) brokenA else listOf(other)
            }
            if (pick != null) chosen += pick.broadcast.source.entry.id
            lastFailure = Failure.UNPLAYABLE
        }
        assertEquals(listOf("a", "a", "a", "b"), chosen)
    }

    @Test fun failoverRotatesAcrossProvidersBeforeLowerQualityMirrors() = runBlocking {
        val y1080 = handle("yacine", "c1080").copy(qualityLabel = "1080p", qualityRank = 5)
        val y720 = handle("yacine", "c720").copy(qualityLabel = "720p", qualityRank = 4)
        val y360 = handle("yacine", "c360").copy(qualityLabel = "360p", qualityRank = 2)
        val o720 = handle("oscar", "o720").copy(qualityLabel = "720p", qualityRank = 4)
        val o1080 = handle("oscar", "o1080").copy(qualityLabel = "1080p", qualityRank = 5)
        val g720 = handle("genraltv", "g720").copy(qualityLabel = "720p", qualityRank = 4)

        val ordered = orderFailoverBroadcasts(listOf(y1080, y720, y360, o720, o1080, g720), y1080)
        assertEquals(
            listOf("c1080", "o1080", "g720", "y720", "o720", "y360").map { it.replace("y720", "c720").replace("y360", "c360") },
            ordered.map { it.ref }
        )
    }
}
