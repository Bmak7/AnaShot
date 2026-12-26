package app.anashot

import app.anashot.api.Channel
import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LocalFeedCacheTest {
    private fun tempDir(): File = File.createTempFile("feed-cache-test", "").apply {
        delete()
        mkdirs()
    }

    @Test
    fun roundTripsMatchesAndInvalidatesOnProviderVersionBump() {
        val dir = tempDir()
        try {
            val cache = LocalFeedCache(dir)
            val now = 1_798_000_000_000L
            val sample = listOf(
                Match(
                    eventRef = "event:42",
                    home = Team("Aston Villa", goals = 2, badgeUrl = "https://img.example/av.png"),
                    away = Team("Leeds", goals = 0, badgeUrl = "https://img.example/leeds.png"),
                    competition = "Premier League",
                    kickoffUtc = now - 600_000L,
                    endUtc = now + 3_600_000L,
                    status = Status.LIVE,
                    minute = 43,
                    fixtureId = "fix-42",
                    channel = "beIN SPORTS 1",
                    commentary = "Hafid",
                    leagueLogoUrl = "https://img.example/epl.png",
                    hasStream = true
                )
            )
            cache.saveMatches("yacine", providerVersion = 8, matches = sample, now = now)

            val loaded = cache.loadMatches("yacine", expectedVersion = 8, now = now + 60_000L)
            assertNotNull(loaded)
            assertEquals(1, loaded!!.size)
            assertEquals("event:42", loaded[0].eventRef)
            assertEquals(2, loaded[0].home.goals)
            assertEquals(Status.LIVE, loaded[0].status)
            assertEquals("beIN SPORTS 1", loaded[0].channel)

            // Version bump (8 -> 9) must immediately invalidate stale cache
            assertNull(cache.loadMatches("yacine", expectedVersion = 9, now = now + 60_000L))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun roundTripsChannelsAndRecoversFromExpiredOrCorruptFiles() {
        val dir = tempDir()
        try {
            val cache = LocalFeedCache(dir)
            val now = 1_798_000_000_000L
            val sample = listOf(
                Channel("channel:101", "beIN SPORTS 1", "beIN SPORTS (1080P)", "https://img.example/b1.png"),
                Channel("channel:102", "ENTV", "Algeria", null)
            )
            cache.saveChannels("yacine", providerVersion = 9, channels = sample, now = now)

            val loaded = cache.loadChannels("yacine", expectedVersion = 9, now = now + 3_600_000L)
            assertEquals(sample, loaded)

            // Expired (> 24h) returns null
            assertNull(cache.loadChannels("yacine", expectedVersion = 9, now = now + LocalFeedCache.CHANNELS_MAX_AGE_MS + 1L))

            // Corrupt JSON is deleted cleanly without throwing
            val file = File(File(dir, "feed-cache"), "channels_yacine.json")
            file.parentFile?.mkdirs()
            file.writeText("{corrupt json", Charsets.UTF_8)
            assertNull(cache.loadChannels("yacine", expectedVersion = 9, now = now))
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
