package app.anashot

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class AppUpdateLogicTest {

    private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val publicKeyB64: String = Base64.getEncoder().encodeToString(keyPair.public.encoded)

    private fun signEnvelope(payloadJson: JSONObject): String {
        val payloadBytes = payloadJson.toString().toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(payloadBytes)
        val sigBytes = signer.sign()
        return JSONObject()
            .put("payload", Base64.getEncoder().encodeToString(payloadBytes))
            .put("signature", Base64.getEncoder().encodeToString(sigBytes))
            .toString()
    }

    private fun samplePayload(
        versionCode: Long = 9L,
        channel: String = "pilot",
        minSdk: Int = 24,
        apkUrl: String = "https://github.com/Bmak7/AnaShot/releases/download/v0.6.3-pilot/AnaShot-0.6.3-pilot.apk"
    ): JSONObject = JSONObject()
        .put("schema", 1)
        .put("channel", channel)
        .put("versionCode", versionCode)
        .put("versionName", "0.6.3")
        .put("tag", "v0.6.3-pilot")
        .put("minSdk", minSdk)
        .put("apkUrl", apkUrl)
        .put("sha256", "a".repeat(64))
        .put("sizeBytes", 16_500_000L)
        .put("notesEn", "1-tap in-app updater")
        .put("notesAr", "تحديث تلقائي داخل التطبيق")

    @Test
    fun acceptsValidSignedHigherVersionRelease() {
        val envelope = signEnvelope(samplePayload(versionCode = 9L))
        val release = verifySignedAppRelease(
            envelope = envelope,
            publicKeyBase64 = publicKeyB64,
            expectedChannel = "pilot",
            installedVersionCode = 8L,
            sdkInt = 34
        )
        assertNotNull(release)
        assertEquals(9L, release!!.versionCode)
        assertEquals("0.6.3", release.versionName)
        assertEquals("v0.6.3-pilot", release.tag)
        assertEquals("1-tap in-app updater", release.notes(arabic = false))
        assertEquals("تحديث تلقائي داخل التطبيق", release.notes(arabic = true))
    }

    @Test
    fun ignoresSameOrLowerVersionCodeAndIncompatibleMinSdk() {
        val same = signEnvelope(samplePayload(versionCode = 8L))
        assertNull(verifySignedAppRelease(same, publicKeyB64, "pilot", 8L, 34))

        val older = signEnvelope(samplePayload(versionCode = 7L))
        assertNull(verifySignedAppRelease(older, publicKeyB64, "pilot", 8L, 34))

        val futureSdk = signEnvelope(samplePayload(versionCode = 10L, minSdk = 35))
        assertNull(verifySignedAppRelease(futureSdk, publicKeyB64, "pilot", 8L, 34))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTamperedPayloadSignature() {
        val envelope = JSONObject(signEnvelope(samplePayload(versionCode = 9L)))
        val tampered = samplePayload(versionCode = 99L).toString().toByteArray(Charsets.UTF_8)
        envelope.put("payload", Base64.getEncoder().encodeToString(tampered))
        verifySignedAppRelease(envelope.toString(), publicKeyB64, "pilot", 8L, 34)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedChannel() {
        val envelope = signEnvelope(samplePayload(channel = "stable"))
        verifySignedAppRelease(envelope, publicKeyB64, "pilot", 8L, 34)
    }

    @Test
    fun enforcesStrictUrlAllowList() {
        assertTrue(isAllowedUpdateManifestUrl("https://github.com/Bmak7/AnaShot/releases/download/pilot-channel/app-update.json"))
        assertTrue(isAllowedUpdateManifestUrl("https://raw.githubusercontent.com/Bmak7/AnaShot/main/release/pilot-update.json"))
        assertTrue(isAllowedUpdateApkUrl("https://github.com/Bmak7/AnaShot/releases/download/v0.6.3-pilot/AnaShot-0.6.3-pilot.apk"))
        assertTrue(isAllowedUpdateApkUrl("https://release-assets.githubusercontent.com/github-production-release-asset/123/456"))

        assertFalse(isAllowedUpdateManifestUrl("http://github.com/Bmak7/AnaShot/releases/download/pilot-channel/app-update.json"))
        assertFalse(isAllowedUpdateApkUrl("https://evil.example.com/AnaShot-0.6.3-pilot.apk"))
        assertFalse(isAllowedUpdateApkUrl("https://github.com/OtherUser/AnaShot/releases/download/v1/a.apk"))
        assertFalse(isAllowedUpdateApkUrl("https://user@github.com/Bmak7/AnaShot/releases/download/v1/a.apk"))

        assertFalse(isAllowedUpdateApkUrl("http://127.0.0.1:18731/AnaShot.apk", allowLocalhost = false))
        assertTrue(isAllowedUpdateApkUrl("http://127.0.0.1:18731/AnaShot.apk", allowLocalhost = true))
    }

    @Test fun dedicatedReleaseChannelAndLegacyUpgrade() {
        val repo = "https://github.com/Bmak7/AnaShot-Releases/releases"
        val apk = "$repo/download/v0.7.0-pilot/AnaShot-0.7.0-pilot.apk"
        assertTrue(isAllowedUpdateManifestUrl("$repo/latest/download/app-update.json"))
        assertTrue(isAllowedUpdateManifestUrl("https://raw.githubusercontent.com/Bmak7/AnaShot-Releases/main/app-update.json"))
        assertTrue(isAllowedUpdateApkUrl("https://github.com/Bmak7/AnaShot/releases/download/pilot-channel/AnaShot-0.7.0-pilot.apk"))
        val envelope = signEnvelope(samplePayload(versionCode = 20, apkUrl = apk))
        assertEquals(apk, verifySignedAppRelease(envelope, publicKeyB64, "pilot", 16, 24)?.apkUrl)
        assertNull(verifySignedAppRelease(envelope, publicKeyB64, "pilot", 20, 24))
        assertFalse(isAllowedUpdateApkUrl(apk.replace("github.com/", "github.com:8080/")))
        assertFalse(isAllowedUpdateApkUrl(apk.replace("Bmak7", "Elsewhere")))
        assertFalse(isAllowedUpdateManifestUrl("https://raw.githubusercontent.com/Other/repo/main/app-update.json"))
        assertFalse(isAllowedUpdateManifestUrl("$repo/download/../app-update.json"))
    }

    @Test
    fun formatsFileSizesReadable() {
        assertEquals("512 B", formatBytes(512L))
        assertEquals("500 KB", formatBytes(500L * 1024L))
        assertEquals("16.5 MB", formatBytes((16.5 * 1024 * 1024).toLong()))
    }
}
