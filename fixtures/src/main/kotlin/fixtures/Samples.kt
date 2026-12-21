package fixtures

import app.anashot.api.*

abstract class Sample(final override val id: String, final override val version: Int) : MatchProvider {
    override fun selfTest() {
        check(resolve("demo").single().format == Format.HLS)
    }

    override fun listMatches(windowUtc: WindowUtc) = listOf(
        Match("demo", Team("Northbridge"), Team("Eastport"), status = Status.LIVE)
    )

    override fun resolve(eventRef: String): List<Stream> {
        require(eventRef == "demo")
        return listOf(Stream("https://example.invalid/$id/v$version.m3u8", Format.HLS))
    }
}
class AlphaOne : Sample("alpha", 1)
class AlphaTwo : Sample("alpha", 2)
class Bravo : Sample("bravo", 1)
class Broken : Sample("alpha", 3) {
    override fun selfTest() = error("Simulated initialization failure")
}
