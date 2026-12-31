package app.anashot

import app.anashot.api.Format
import org.junit.Assert.*
import org.junit.Test

class FootArchivesTest {

    @Test
    fun preservesStringPostIdsLabelsAndUnknownKickoffDates() {
        val sampleJson = """
            {
              "feed": {
                "openSearch${'$'}totalResults": { "${'$'}t": "6216" },
                "openSearch${'$'}startIndex": { "${'$'}t": "1" },
                "category": [
                  { "term": "الدوري الانجليزي 2026/2027" },
                  { "term": "كاس العالم 1998" }
                ],
                "entry": [
                  {
                    "id": { "${'$'}t": "tag:blogger.com,1999:blog-846889068332567934.post-6891405981763211802" },
                    "published": { "${'$'}t": "2026-12-31T03:44:41.696+00:00" },
                    "updated": { "${'$'}t": "2026-12-31T03:44:41.696+00:00" },
                    "category": [{ "term": "الدوري الانجليزي 2026/2027" }],
                    "title": { "${'$'}t": "مباراة ايبسويتش و تشيلسي الدوري الانجليزي 2026/2027" },
                    "content": {
                      "${'$'}t": "<div class=\"separator\"><img src=\"https://blogger.googleusercontent.com/img/b/abc/s320/ipswich-chelsea.png\" /></div><iframe src=\"https://geo.dailymotion.com/player/xaikw.html?video=xc9vo2a\"></iframe>\nالشوط الثاني\n<iframe src=\"https://geo.dailymotion.com/player/xaimg.html?video=xc9w8m2\"></iframe>"
                    },
                    "link": [
                      { "rel": "alternate", "href": "https://www.footarchives.com/2026/12/20262027_0430879829.html" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val page = FootArchivesParser.parseResponse(sampleJson)
        assertEquals(1, page.posts.size)
        assertEquals(listOf("الدوري الانجليزي 2026/2027", "كاس العالم 1998"), page.labels)

        val post = page.posts.first()
        assertEquals("6891405981763211802", post.id)
        assertEquals("footarchives:6891405981763211802", post.eventRef)
        assertNull(post.matchKickoffUtc)
        assertNotNull(post.publishedUtcMs)
        assertEquals("https://blogger.googleusercontent.com/img/b/abc/s320/ipswich-chelsea.png", post.thumbnailUrl)
        assertEquals("https://blogger.googleusercontent.com/img/b/abc/s800/ipswich-chelsea.png", post.hdThumbnailUrl)

        assertEquals(2, post.media.size)
        assertEquals(ReplayMediaKind.WEB_PLAYER, post.media[0].kind)
        assertEquals("xc9vo2a", post.media[0].videoId)
        assertEquals("xaikw", post.media[0].playerId)
        assertNull(post.media[0].part)

        assertEquals(ReplayMediaKind.WEB_PLAYER, post.media[1].kind)
        assertEquals("xc9w8m2", post.media[1].videoId)
        assertEquals(ReplayPart.SECOND_HALF, post.media[1].part)

        // UI grouping infers 1st Half for the unlabelled embed before 2nd Half without mutating raw media[0].part
        val groups = post.groupedPlayableMedia()
        assertEquals(2, groups.size)
        assertEquals(ReplayPart.FIRST_HALF, groups[0].part)
        assertEquals(ReplayPart.SECOND_HALF, groups[1].part)
    }

    @Test
    fun fullMatchLabelDoesNotLeakToSubsequentUnlabelledHalf() {
        val html = """
            <p>المباراة كاملة</p>
            <iframe src="https://s3.g.megas4.com/bucket/match/everton_vs_city_2026/everton_vs_city_2026_player.html"></iframe>
            <iframe src="https://geo.dailymotion.com/player/xaikw.html?video=xc9l3mu"></iframe>
            الشوط الثاني
            <iframe src="https://geo.dailymotion.com/player/xaimg.html?video=xc9ku02"></iframe>
        """.trimIndent()

        val media = FootArchivesParser.extractMedia(html, "https://www.footarchives.com/2026/12/test.html")
        assertEquals(3, media.size)
        assertEquals(ReplayPart.FULL_MATCH, media[0].part)
        assertTrue(media[0].isHostedMegas4Player)
        assertNull(media[1].part)
        assertEquals(ReplayPart.SECOND_HALF, media[2].part)
    }

    @Test
    fun nestedHalfAndQualityJsLiteralsAreParsedWithoutExecutingJs() {
        val html = """
            <div id="player"></div>
            <script>
            // Relaxed JS literal with unquoted keys, single quotes, and trailing commas
            const matchSources = {
                first: {
                    "720": 'https://s3.g.megas4.com/b/match/first_720p_Original.mp4',
                    '480': "https://s3.g.megas4.com/b/match/first_480p.mp4",
                    "360p": "https://s3.g.megas4.com/b/match/first_360p.mp4",
                },
                second: {
                    "720": "https://s3.g.megas4.com/b/match/second_720p_Original.mp4",
                    "480": "https://s3.g.megas4.com/b/match/second_480p.mp4",
                    "360": "https://s3.g.megas4.com/b/match/second_360p.mp4"
                }
            };
            </script>
        """.trimIndent()

        val media = FootArchivesParser.extractMedia(html, "https://www.footarchives.com/2026/12/arsenal-manutd.html")
        assertEquals(6, media.size)
        assertTrue(media.all { it.kind == ReplayMediaKind.DIRECT_MEDIA && it.format == Format.MP4 })
        assertEquals(setOf(ReplayPart.FIRST_HALF, ReplayPart.SECOND_HALF), media.mapNotNull { it.part }.toSet())
        assertEquals(setOf("720p", "480p", "360p"), media.mapNotNull { it.quality }.toSet())
    }

    @Test
    fun hostedPlayerLiteralExtractsQualitiesAndIgnoresPosterImages() {
        val unifiedPlayerHtml = """
            <div class="player-box">
                <select id="qualitySelect"><option value="720" selected>720p</option></select>
                <div id="singlePlayer"></div>
            </div>
            <script src="//ssl.p.jwpcdn.com/player/v/8.17.7/jwplayer.js"></script>
            <script>
            const STORAGE_KEY = "single_player_time";
            const qualities = {
                "720": "https://s3.g.megas4.com/jmmeqqk52xn3nr7wjgwdas4iwiuexqxmcitg3/match/everton_vs_city_2026/everton_vs_city_2026_720p_Original.mp4",
                "poster": "https://s3.g.megas4.com/jmmeqqk52xn3nr7wjgwdas4iwiuexqxmcitg3/match/everton_vs_city_2026/poster.mp4"
            };
            let player = jwplayer("singlePlayer").setup({
                file: qualities[qualitySelect.value],
                image: "https://s3.g.megas4.com/jmmeqqk52xn3nr7wjgwdas4iwiuexqxmcitg3/match/everton_vs_city_2026/everton_vs_city_2026_poster.jpg"
            });
            </script>
        """.trimIndent()

        val media = FootArchivesParser.extractMedia(unifiedPlayerHtml, "https://s3.g.megas4.com/player.html")
        assertEquals(1, media.size)
        assertEquals("720p", media[0].quality)
        assertEquals(Format.MP4, media[0].format)
        assertTrue(media[0].isDirect)
    }

    @Test
    fun searchPaginationComputesNextStartCandidateDespiteIncompleteTotalResults() {
        val searchJson = """
            {
              "feed": {
                "openSearch${'$'}totalResults": { "${'$'}t": "5" },
                "openSearch${'$'}startIndex": { "${'$'}t": "1" },
                "link": [
                  { "rel": "self", "href": "https://www.footarchives.com/feeds/posts/default?alt=json&q=arsenal" }
                ],
                "entry": [
                  {
                    "id": { "${'$'}t": "tag:blogger.com,1999:blog-1.post-101" },
                    "title": { "${'$'}t": "مباراة فولهام و ارسنال الدوري الانجليزي 2026/2027" },
                    "content": { "${'$'}t": "" },
                    "link": [{ "rel": "alternate", "href": "https://www.footarchives.com/2026/12/a.html" }]
                  },
                  {
                    "id": { "${'$'}t": "tag:blogger.com,1999:blog-1.post-102" },
                    "title": { "${'$'}t": "مباراة ارسنال و ريال مدريد دوري ابطال اوروبا 2026/2027" },
                    "content": { "${'$'}t": "" },
                    "link": [{ "rel": "alternate", "href": "https://www.footarchives.com/2026/12/b.html" }]
                  }
                ]
              }
            }
        """.trimIndent()

        val page = FootArchivesParser.parseResponse(searchJson)
        assertEquals(5, page.reportedTotal)
        assertFalse(page.upstreamNextLinkPresent)
        assertEquals(3, page.nextStartCandidate)
    }

    @Test
    fun labelPaginationRebuildsOriginalPathWithPercentEncodedSlash() {
        val url = FootArchivesParser.buildFeedUrl(
            startIndex = 6,
            limit = 5,
            label = "الدوري الانجليزي 2026/2027"
        )
        assertEquals(1, url.split("/-/").size - 1)
        assertTrue("Expected slash in season to be encoded as %2F in $url", "2026%2F2027" in url)
        assertTrue("start-index=6" in url)
        assertTrue("max-results=5" in url)
    }

    @Test
    fun dynamicCodeAndNonWebSchemesAreRejected() {
        val maliciousHtml = """
            <iframe src="javascript:alert(1)"></iframe>
            <iframe src="data:text/html,<script>alert(1)</script>"></iframe>
            <video src="file:///etc/passwd.mp4"></video>
            <script>
            const sources = {"720": stealCookies()};
            const dupes = {"720": "https://example.com/a.mp4", "720": "https://example.com/b.mp4"};
            window.surprise = fetch("https://example.invalid/side-effect.mp4");
            </script>
        """.trimIndent()

        val media = FootArchivesParser.extractMedia(maliciousHtml, "https://www.footarchives.com/")
        assertTrue("Expected zero media entries from dynamic JS or non-web schemes", media.isEmpty())
    }

    @Test
    fun missingFeedThrowsAndSinglePostEntryIsSupported() {
        assertThrows(IllegalArgumentException::class.java) {
            FootArchivesParser.parseResponse("""{"error": "unavailable"}""")
        }

        val singlePostJson = """
            {
              "entry": {
                "id": { "${'$'}t": "tag:blogger.com,1999:blog-846889068332567934.post-6891405981763211802" },
                "title": { "${'$'}t": "مباراة ايبسويتش و تشيلسي الدوري الانجليزي 2026/2027" },
                "category": [{ "term": "الدوري الانجليزي 2026/2027" }],
                "content": { "${'$'}t": "<iframe src=\"https://geo.dailymotion.com/player/xaikw.html?video=xc9vo2a\"></iframe>" },
                "link": [{ "rel": "alternate", "href": "https://www.footarchives.com/2026/12/20262027_0430879829.html" }]
              }
            }
        """.trimIndent()

        val result = FootArchivesParser.parseResponse(singlePostJson)
        assertEquals(1, result.posts.size)
        assertEquals("6891405981763211802", result.posts[0].id)
    }

    @Test
    fun parsesBilingualTeamsCompetitionSeasonAndVirtualDirectPlayback() {
        val post = ReplayPost(
            id = "6809463500409299088",
            title = "مباراة ارسنال و مانشستر يونايتد الدوري الانجليزي 2026/2027",
            pageUrl = "https://www.footarchives.com/2026/12/20262027_0280697528.html",
            labels = listOf("الدوري الانجليزي 2026/2027"),
            media = listOf(
                ReplayMediaOption(
                    kind = ReplayMediaKind.DIRECT_MEDIA,
                    url = "https://s3.g.megas4.com/b/match/first_720p.mp4",
                    format = Format.MP4,
                    part = ReplayPart.FIRST_HALF,
                    quality = "720p"
                ),
                ReplayMediaOption(
                    kind = ReplayMediaKind.DIRECT_MEDIA,
                    url = "https://s3.g.megas4.com/b/match/first_480p.mp4",
                    format = Format.MP4,
                    part = ReplayPart.FIRST_HALF,
                    quality = "480p"
                )
            )
        )

        assertEquals("ارسنال", post.homeDisplay(ar = true))
        assertEquals("مانشستر يونايتد", post.awayDisplay(ar = true))
        assertEquals("Arsenal", post.homeDisplay(ar = false))
        assertEquals("Manchester United", post.awayDisplay(ar = false))
        assertEquals("Premier League", post.competitionDisplay(ar = false))
        assertEquals("الدوري الإنجليزي", post.competitionDisplay(ar = true))
        assertEquals("2026/2027", post.seasonDisplay)

        // English -> Arabic query translation for archive search
        assertEquals("ارسنال", FootArchivesParser.toFootArchivesSearchQuery("Arsenal"))
        assertEquals("كاس العالم", FootArchivesParser.toFootArchivesSearchQuery("World Cup"))

        // Virtual direct playback builds multi-quality broadcasts for the chosen part
        val group = post.groupedPlayableMedia().single()
        val built = FootArchivesDirectPlayback.buildPlayableFixture(post, group, ar = false)
        assertNotNull(built)
        val (fixture, preferred) = built!!
        assertEquals(2, fixture.broadcasts.size)
        assertEquals("720p", preferred.qualityLabel)
        val resolvedStreams = preferred.source.provider.resolve(preferred.ref)
        assertEquals(2, resolvedStreams.size)
        assertEquals("https://s3.g.megas4.com/b/match/first_720p.mp4", resolvedStreams.first().url)
    }
}
