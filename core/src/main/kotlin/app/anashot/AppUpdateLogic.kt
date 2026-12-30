package app.anashot

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Locale

const val MAX_UPDATE_MANIFEST_BYTES = 64 * 1024
const val MAX_UPDATE_APK_BYTES = 80L * 1024 * 1024

data class AppRelease(
    val channel: String,
    val versionCode: Long,
    val versionName: String,
    val tag: String,
    val minSdk: Int,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val notesEn: String,
    val notesAr: String
) {
    fun notes(arabic: Boolean): String = if (arabic) notesAr.ifBlank { notesEn } else notesEn.ifBlank { notesAr }
}

private fun allowedUpdateUrl(location: String, local: Boolean, manifest: Boolean): Boolean {
    val url = runCatching { java.net.URI(location) }.getOrNull() ?: return false
    if (url.userInfo != null || url.fragment != null || url.normalize() != url) return false
    if (local && url.scheme == "http" && url.host == "127.0.0.1" && url.port in 1024..65535) return true
    if (url.scheme != "https" || url.port !in listOf(-1, 443)) return false
    // GitHub redirects the release download to a short-lived, signed asset URL.
    if (url.host == "objects.githubusercontent.com" || url.host == "release-assets.githubusercontent.com") return true
    val path = url.rawPath ?: return false
    if (url.query != null || path.contains('%')) return false
    if (manifest && url.host == "raw.githubusercontent.com") return path in setOf(
        "/Bmak7/AnaShot-Releases/main/app-update.json",
        "/Bmak7/AnaShot/main/release/pilot-update.json",
        "/Bmak7/AnaShot/main/release/stable-update.json"
    )
    if (url.host != "github.com") return false
    val prefix = "/Bmak7/AnaShot(?:-Releases)?/releases/"
    val download = "(?:latest/download|download/[A-Za-z0-9._-]+)"
    val file = if (manifest) "app-update[.]json" else "[A-Za-z0-9._-]+[.]apk"
    return Regex("$prefix$download/$file").matches(path)
}

fun isAllowedUpdateManifestUrl(location: String, allowLocalhost: Boolean = false) =
    allowedUpdateUrl(location, allowLocalhost, manifest = true)

fun isAllowedUpdateApkUrl(location: String, allowLocalhost: Boolean = false) =
    allowedUpdateUrl(location, allowLocalhost, manifest = false)

fun verifySignedAppRelease(
    envelope: String,
    publicKeyBase64: String,
    expectedChannel: String,
    installedVersionCode: Long,
    sdkInt: Int,
    allowLocalhost: Boolean = false
): AppRelease? {
    val signed = JSONObject(envelope)
    val payload = decodeBase64Strict(signed.getString("payload"))
    val signature = decodeBase64Strict(signed.getString("signature"))

    val key = KeyFactory.getInstance("RSA").generatePublic(
        X509EncodedKeySpec(decodeBase64Strict(publicKeyBase64))
    )
    val verifier = Signature.getInstance("SHA256withRSA")
    verifier.initVerify(key)
    verifier.update(payload)
    require(verifier.verify(signature)) { "Invalid app update signature" }

    val data = JSONObject(payload.toString(Charsets.UTF_8))
    require(data.getInt("schema") == 1) { "Unsupported app update schema" }
    val channel = data.getString("channel").trim()
    require(channel == expectedChannel) { "Channel mismatch: $channel != $expectedChannel" }

    val versionCode = data.getLong("versionCode")
    val versionName = data.getString("versionName").trim()
    val tag = data.getString("tag").trim()
    val minSdk = data.optInt("minSdk", 24)
    val apkUrl = data.getString("apkUrl").trim()
    val sha256 = data.getString("sha256").trim().lowercase(Locale.ROOT)
    val sizeBytes = data.getLong("sizeBytes")
    val notesEn = data.optString("notesEn", "").trim()
    val notesAr = data.optString("notesAr", "").trim()

    require(versionCode > 0L) { "Invalid versionCode" }
    require(versionName.length in 1..40) { "Invalid versionName" }
    require(tag.matches(Regex("[A-Za-z0-9._-]{1,64}"))) { "Invalid tag" }
    require(sha256.matches(Regex("[0-9a-f]{64}"))) { "Invalid sha256" }
    require(sizeBytes in 1L..MAX_UPDATE_APK_BYTES) { "Invalid sizeBytes" }
    require(isAllowedUpdateApkUrl(apkUrl, allowLocalhost)) { "Disallowed APK URL" }

    if (minSdk > sdkInt) return null
    if (versionCode <= installedVersionCode) return null

    return AppRelease(
        channel = channel,
        versionCode = versionCode,
        versionName = versionName,
        tag = tag,
        minSdk = minSdk,
        apkUrl = apkUrl,
        sha256 = sha256,
        sizeBytes = sizeBytes,
        notesEn = notesEn,
        notesAr = notesAr
    )
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f MB", mb)
}

fun decodeBase64Strict(input: String): ByteArray {
    val clean = buildString(input.length) {
        for (c in input) {
            if (!c.isWhitespace()) append(c)
        }
    }
    require(clean.isNotEmpty() && clean.length % 4 == 0) { "Invalid base64 length" }
    val out = ByteArrayOutputStream((clean.length / 4) * 3)
    var i = 0
    while (i < clean.length) {
        val c0 = base64Value(clean[i])
        val c1 = base64Value(clean[i + 1])
        val p2 = clean[i + 2] == '='
        val p3 = clean[i + 3] == '='
        require(c0 >= 0 && c1 >= 0) { "Invalid base64 character" }
        val c2 = if (p2) 0 else base64Value(clean[i + 2]).also { require(it >= 0) { "Invalid base64 character" } }
        val c3 = if (p3) 0 else base64Value(clean[i + 3]).also { require(it >= 0) { "Invalid base64 character" } }
        if (p2) require(p3 && i + 4 == clean.length) { "Invalid base64 padding" }
        if (p3) require(i + 4 == clean.length) { "Invalid base64 padding" }

        val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
        out.write((triple ushr 16) and 0xFF)
        if (!p2) out.write((triple ushr 8) and 0xFF)
        if (!p3) out.write(triple and 0xFF)
        i += 4
    }
    return out.toByteArray()
}

private fun base64Value(c: Char): Int = when (c) {
    in 'A'..'Z' -> c - 'A'
    in 'a'..'z' -> c - 'a' + 26
    in '0'..'9' -> c - '0' + 52
    '+' -> 62
    '/' -> 63
    else -> -1
}
