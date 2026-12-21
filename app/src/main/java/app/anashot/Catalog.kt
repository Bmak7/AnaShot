package app.anashot

import android.os.Build
import android.util.Base64
import app.anashot.api.PROVIDER_API
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

internal fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

internal data class Entry(
    val id: String, val name: String, val version: Int, val api: Int, val minSdk: Int,
    val className: String, val url: String, val digest: String, val revoked: Boolean
) {
    val compatible get() = api == PROVIDER_API && minSdk <= Build.VERSION.SDK_INT
}

internal data class Catalog(
    val revision: Long, val expires: Long, val entries: List<Entry>, val hash: String
) {
    companion object {
        private val key by lazy {
            KeyFactory.getInstance("RSA").generatePublic(
                X509EncodedKeySpec(Base64.decode(BuildConfig.PUBLIC_KEY, Base64.DEFAULT))
            )
        }

        // Only the envelope is parsed before verification. Sign the exact UTF-8 payload bytes.
        fun verify(envelope: String): Catalog {
            val signed = JSONObject(envelope)
            val payload = Base64.decode(signed.getString("payload"), Base64.DEFAULT)
            val signature = Base64.decode(signed.getString("signature"), Base64.DEFAULT)
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(key)
            verifier.update(payload)
            require(verifier.verify(signature)) { "Invalid catalog signature" }

            val data = JSONObject(payload.toString(Charsets.UTF_8))
            require(data.getInt("schema") == 1)
            val items = data.getJSONArray("providers")
            require(items.length() <= 100)
            val entries = (0 until items.length()).map { i ->
                val p = items.getJSONObject(i)
                val entry = Entry(
                    p.getString("id"), p.getString("name"), p.getInt("version"),
                    p.getInt("api"), p.getInt("minSdk"), p.getString("className"),
                    p.getString("url"), p.getString("sha256"), p.getBoolean("revoked")
                )
                require(entry.id.matches(Regex("[a-z][a-z0-9_-]{0,47}")))
                require(entry.name.length in 1..80 && entry.version > 0)
                require(entry.digest.matches(Regex("[0-9a-f]{64}")))
                require(entry.className.matches(Regex("[a-zA-Z_][a-zA-Z0-9_.]{1,180}")))
                entry
            }
            require(entries.distinctBy { it.id }.size == entries.size)
            val revision = data.getLong("revision")
            require(revision > 0)
            return Catalog(revision, data.getLong("expiresUtc"), entries, payload.sha256())
        }
    }
}

internal const val MAX_MODULE = 8 * 1024 * 1024
internal const val MAX_CATALOG = 256 * 1024

internal fun download(location: String, limit: Int): ByteArray {
    val url = URL(location)
    require(url.userInfo == null)
    if (BuildConfig.PILOT) {
        require(url.protocol == "http" && url.host == "127.0.0.1" && url.port == 18731)
    } else {
        require(url.protocol == "https" && url.host == "github.com" &&
            url.path.startsWith("/Bmak7/AnaShot-Providers/releases/"))
    }
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.useCaches = false
        connection.instanceFollowRedirects = !BuildConfig.PILOT
        connection.setRequestProperty("Accept-Encoding", "identity")
        check(connection.responseCode == 200)
        require(BuildConfig.PILOT || connection.url.protocol == "https")
        require(connection.contentLength <= limit)
        return connection.inputStream.use { input ->
            val bytes = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(bytes.size() + count <= limit)
                bytes.write(buffer, 0, count)
            }
            bytes.toByteArray()
        }
    } finally {
        connection.disconnect()
    }
}
