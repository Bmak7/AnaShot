package fixtures

import app.anashot.api.*
import java.util.concurrent.atomic.AtomicInteger

/** Only for the loopback playback tests. Every resolution gets a distinct request marker. */
abstract class Stadium(final override val id: String, final override val version: Int) : MatchProvider {
    private val attempts = AtomicInteger()

    override fun selfTest() = Unit

    override fun listMatches(windowUtc: WindowUtc) = listOf(
        Match("$id-game", Team("Westhaven", goals = 2), Team("Riverside", goals = 1),
            "Continental Cup", status = Status.LIVE, minute = 68, fixtureId = "pilot-14")
    )

    override fun resolve(eventRef: String): List<Stream> {
        require(eventRef == "$id-game")
        val source = if (id == "arena") "wide" else "close"
        val marker = "$id-$version-${attempts.incrementAndGet()}"
        return listOf(Stream("http://127.0.0.1:18731/$source/live.m3u8", Format.HLS,
            if (source == "wide") "720p" else "540p", if (source == "wide") "English" else "العربية",
            mapOf("X-Test-Source" to source, "X-Test-Play" to marker)))
    }
}

class ArenaOne : Stadium("arena", 1)
class ArenaTwo : Stadium("arena", 2)
class Reserve : Stadium("reserve", 1)
