package app.anashot.desktop

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class DesktopRuntimeTest {
    @Test
    fun settingsStorePersistsRoundTrip() {
        val dir = Files.createTempDirectory("anashot-desktop-settings").toFile()
        try {
            val store = DesktopSettingsStore(File(dir, "settings.json"))
            val expected = DesktopSettings(
                arabic = true,
                disabledProviders = setOf("oscar"),
                scheduleSource = "yacine",
                pinnedChannels = setOf("bein1", "bein2"),
                volume = 85,
                aspectMode = DesktopAspectMode.ZOOM,
                lastCatalogCheckMs = 123456789L,
                lastAppUpdateCheckMs = 987654321L
            )
            store.save(expected)
            assertEquals(expected, store.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun localJvmProvidersLoadViaUrlClassLoader() {
        val localDir = DesktopProviderRuntime.resolveLocalProvidersDir()
        assertNotNull("Expected desktop/resources/providers/providers-local.json", localDir)
        val tmp = Files.createTempDirectory("anashot-desktop-providers").toFile()
        try {
            val runtime = DesktopProviderRuntime(
                providersDir = File(tmp, "providers"),
                stateDir = File(tmp, "state"),
                localProvidersDir = localDir
            )
            val report = runtime.restore()
            val ids = report.installed.map { it.entry.id }.toSet()
            assertTrue("Expected yacine in $ids", "yacine" in ids)
            assertTrue("Expected oscar in $ids", "oscar" in ids)
            assertTrue("Expected genraltv in $ids", "genraltv" in ids)
            assertTrue("Expected koraplus in $ids", "koraplus" in ids)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun libMpvLoadsWhenBundled() {
        val loaded = LibMpvLoader.tryLoad()
        assertNotNull("Expected bundled libmpv-2.dll to load (${loaded.errorDetail})", loaded.native)
        val ver = loaded.native!!.mpv_client_api_version()
        assertTrue("Expected valid libmpv API version from ${loaded.label}, got $ver", ver > 0L)
    }

    @Test
    fun localStreamRelayRegistersLoopbackUrl() {
        LocalStreamRelay().use { relay ->
            val url = relay.register("https://example.com/live/stream.m3u8", mapOf("Referer" to "https://example.com/"))
            assertTrue(url.startsWith("http://127.0.0.1:${relay.port}/stream/"))
            assertTrue(url.endsWith(".m3u8"))
        }
    }

    @Test
    fun todChannelsIncludedAndRankedAfterBeinSports() {
        assertTrue(app.anashot.isSportsChannel("TOD", "TOD 1"))
        assertTrue(app.anashot.isSportsChannel("TOD", "TOD 6"))
        assertFalse(app.anashot.isSportsChannel("News", "Today News"))
        assertFalse(app.anashot.isSportsChannel("Documentary", "Method TV"))
        assertEquals("TOD", app.anashot.normalizeChannelGroup("TOD", "TOD 1"))
        val beinPri = app.anashot.groupPriority("beIN SPORTS")
        val todPri = app.anashot.groupPriority("TOD")
        val sscPri = app.anashot.groupPriority("SSC Sports")
        assertTrue("Expected TOD ($todPri) after beIN ($beinPri) and before SSC ($sscPri)", todPri in (beinPri + 1) until sscPri)
    }

    @Test
    fun desktopAppUpdaterVerifiesSignedManifestAndRejectsTampering() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val pair = kpg.generateKeyPair()
        val pubB64 = Base64.getEncoder().encodeToString(pair.public.encoded)
        val payload = """
            {
              "schema": 1,
              "versionCode": 99,
              "versionName": "0.9.9",
              "exeUrl": "https://github.com/Bmak7/AnaShot/releases/download/v0.9.9-desktop/AnaShot-0.9.9.exe",
              "sha256": "${"a".repeat(64)}",
              "sizeBytes": 1000,
              "expiresUtc": ${System.currentTimeMillis() + 86_400_000L},
              "notesEn": "Test release"
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(pair.private)
            update(payload)
        }.sign()
        val envelope = org.json.JSONObject()
            .put("payload", Base64.getEncoder().encodeToString(payload))
            .put("signature", Base64.getEncoder().encodeToString(sig))
            .toString()

        val rel = DesktopAppUpdater.verifyManifest(envelope, pubB64)
        assertEquals(99, rel.versionCode)
        assertEquals("0.9.9", rel.versionName)

        val badSig = sig.clone().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        val badEnv = org.json.JSONObject()
            .put("payload", Base64.getEncoder().encodeToString(payload))
            .put("signature", Base64.getEncoder().encodeToString(badSig))
            .toString()
        val threw = runCatching { DesktopAppUpdater.verifyManifest(badEnv, pubB64) }.isFailure
        assertTrue("Expected tampered signature to fail verification", threw)
    }
}
