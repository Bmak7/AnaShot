package app.anashot.desktop

import app.anashot.Entry
import app.anashot.Installed
import app.anashot.api.MatchProvider
import app.anashot.api.PROVIDER_API
import app.anashot.api.StatefulProvider
import app.anashot.sha256
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLClassLoader
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal data class DesktopCatalog(
    val revision: Long,
    val expires: Long,
    val entries: List<Entry>,
    val hash: String
) {
    companion object {
        fun verify(envelope: String, publicKeyB64: String = DesktopBuildConfig.PUBLIC_KEY): DesktopCatalog {
            val key = KeyFactory.getInstance("RSA").generatePublic(
                X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64.trim()))
            )
            val signed = JSONObject(envelope)
            val payload = Base64.getDecoder().decode(signed.getString("payload"))
            val signature = Base64.getDecoder().decode(signed.getString("signature"))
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
                    id = p.getString("id"),
                    name = p.getString("name"),
                    version = p.getInt("version"),
                    api = p.getInt("api"),
                    minSdk = p.getInt("minSdk"),
                    className = p.getString("className"),
                    url = p.getString("url"),
                    digest = p.getString("sha256"),
                    revoked = p.getBoolean("revoked"),
                    jvmUrl = p.optString("jvmUrl", "").takeIf { it.isNotBlank() },
                    jvmDigest = p.optString("jvmSha256", "").takeIf { it.isNotBlank() }
                )
                require(entry.id.matches(Regex("[a-z][a-z0-9_-]{0,47}")))
                require(entry.name.length in 1..80 && entry.version > 0)
                require(entry.digest.matches(Regex("[0-9a-f]{64}")))
                require(entry.className.matches(Regex("[a-zA-Z_][a-zA-Z0-9_.]{1,180}")))
                entry.jvmDigest?.let { require(it.matches(Regex("[0-9a-f]{64}"))) }
                entry
            }
            require(entries.distinctBy { it.id }.size == entries.size)
            val revision = data.getLong("revision")
            require(revision > 0)
            return DesktopCatalog(revision, data.getLong("expiresUtc"), entries, payload.sha256())
        }
    }
}

internal data class DesktopProviderReport(
    val message: String,
    val installed: List<Installed>,
    val revision: Long = 0L,
    val updated: Boolean = false
)

internal class DesktopProviderRuntime(
    private val providersDir: File = DesktopPaths.providersDir,
    private val stateDir: File = DesktopPaths.providerStateDir,
    private val localProvidersDir: File? = resolveLocalProvidersDir(),
    private val catalogUrl: String = DesktopBuildConfig.CATALOG_URL,
    private val publicKeyB64: String = DesktopBuildConfig.PUBLIC_KEY
) {
    companion object {
        const val REFRESH_INTERVAL_MS = 6L * 60 * 60 * 1000L
        private const val MAX_CATALOG = 256 * 1024
        private const val MAX_MODULE = 8 * 1024 * 1024

        fun resolveLocalProvidersDir(): File? {
            val resProp = System.getProperty("compose.application.resources.dir")?.trim()?.trim('\'', '"')
            val jarParent = runCatching {
                val f = File(DesktopProviderRuntime::class.java.protectionDomain.codeSource.location.toURI())
                if (f.isFile) f.parentFile else f
            }.getOrNull()
            val candidates = listOfNotNull(
                System.getProperty("anashot.local.providers.dir")?.trim()?.trim('\'', '"')?.let(::File),
                resProp?.takeIf { it.isNotBlank() }?.let { File(it, "providers") },
                jarParent?.let { File(it, "resources/providers") },
                File(System.getProperty("user.dir"), "desktop/resources/common/providers"),
                File(System.getProperty("user.dir"), "desktop/resources/providers"),
                File(System.getProperty("user.dir"), "resources/providers")
            )
            return candidates.firstOrNull { File(it, "providers-local.json").isFile }
        }
    }

    private val loaded = linkedMapOf<String, Installed>()
    private val loaders = linkedMapOf<String, URLClassLoader>()
    private var currentRevision: Long = 0L

    @Synchronized
    fun restore(): DesktopProviderReport {
        if (loaded.isNotEmpty()) {
            return DesktopProviderReport("Providers ready", loaded.values.sortedBy { it.entry.id }, currentRevision)
        }
        // 1. Restore cached RSA-verified OTA JVM providers first.
        val cachedEnvelopeFile = File(providersDir, "providers.json")
        var cachedIds = emptySet<String>()
        if (cachedEnvelopeFile.isFile) {
            runCatching {
                val cat = DesktopCatalog.verify(cachedEnvelopeFile.readText(Charsets.UTF_8), publicKeyB64)
                currentRevision = cat.revision
                cachedIds = cat.entries.map { it.id }.toSet()
                for (entry in cat.entries) {
                    if (entry.revoked || entry.api != PROVIDER_API) continue
                    val digest = entry.jvmDigest ?: continue
                    val jar = File(providersDir, "$digest-jvm.jar")
                    if (jar.isFile && jar.readBytes().sha256() == digest) {
                        loadJar(entry, jar)
                    }
                }
            }
        }
        // Local builds can bundle new providers before the next catalog is published.
        // Keep the signed catalog authoritative for every ID it covers, including revocations.
        loadLocalBundledProviders(cachedIds)
        return DesktopProviderReport(
            message = if (loaded.isEmpty()) "No providers loaded yet" else "Loaded ${loaded.size} providers",
            installed = loaded.values.sortedBy { it.entry.id },
            revision = currentRevision
        )
    }

    @Synchronized
    fun refresh(): DesktopProviderReport {
        var updated = false
        val remoteError = runCatching {
            val raw = downloadVerifiedUrl(catalogUrl, MAX_CATALOG).toString(Charsets.UTF_8)
            val cat = DesktopCatalog.verify(raw, publicKeyB64)
            require(cat.expires > System.currentTimeMillis()) { "Catalog expired" }
            if (cat.revision >= currentRevision) {
                providersDir.mkdirs()
                File(providersDir, "providers.json").writeText(raw, Charsets.UTF_8)
                currentRevision = cat.revision
            }
            for (entry in cat.entries) {
                if (entry.revoked) {
                    loaded.remove(entry.id)
                    loaders.remove(entry.id)?.close()
                    continue
                }
                if (entry.api != PROVIDER_API) continue
                val jvmUrl = entry.jvmUrl ?: continue
                val jvmDigest = entry.jvmDigest ?: continue
                val existing = loaded[entry.id]
                if (existing != null && existing.entry.jvmDigest == jvmDigest && existing.entry.version >= entry.version) {
                    continue
                }
                val jarFile = File(providersDir, "$jvmDigest-jvm.jar")
                if (!jarFile.isFile || jarFile.readBytes().sha256() != jvmDigest) {
                    val bytes = downloadVerifiedUrl(jvmUrl, MAX_MODULE)
                    require(bytes.sha256() == jvmDigest) { "SHA-256 mismatch for ${entry.id}" }
                    providersDir.mkdirs()
                    jarFile.writeBytes(bytes)
                }
                if (loadJar(entry, jarFile)) {
                    updated = true
                }
            }
        }.exceptionOrNull()

        if (loaded.isEmpty()) {
            loadLocalBundledProviders()
        }

        val msg = when {
            updated -> "Providers updated (catalog #$currentRevision)"
            remoteError != null && loaded.isNotEmpty() -> "Using local providers (catalog check: ${remoteError.message})"
            remoteError != null -> "Catalog refresh failed: ${remoteError.message}"
            else -> if (currentRevision > 0L) "Up to date (catalog #$currentRevision)" else "Local providers ready"
        }
        return DesktopProviderReport(msg, loaded.values.sortedBy { it.entry.id }, currentRevision, updated)
    }

    private fun loadLocalBundledProviders(excluded: Set<String> = emptySet()) {
        val dir = localProvidersDir ?: return
        val manifestFile = File(dir, "providers-local.json")
        if (!manifestFile.isFile) return
        runCatching {
            val root = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val arr = root.getJSONArray("providers")
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                if (p.optBoolean("revoked", false) || p.getString("id") in excluded) continue
                val api = p.optInt("api", 0)
                if (api != PROVIDER_API) continue
                val jarFile = File(dir, p.getString("file"))
                if (!jarFile.isFile) continue
                val digest = p.getString("sha256")
                if (jarFile.readBytes().sha256() != digest) continue
                val entry = Entry(
                    id = p.getString("id"),
                    name = p.getString("name"),
                    version = p.getInt("version"),
                    api = api,
                    minSdk = 24,
                    className = p.getString("className"),
                    url = jarFile.toURI().toString(),
                    digest = digest,
                    revoked = false,
                    jvmUrl = jarFile.toURI().toString(),
                    jvmDigest = digest
                )
                loadJar(entry, jarFile)
            }
        }
    }

    private fun loadJar(entry: Entry, jarFile: File): Boolean {
        return runCatching {
            val loader = URLClassLoader(arrayOf(jarFile.toURI().toURL()), MatchProvider::class.java.classLoader)
            val cls = loader.loadClass(entry.className)
            val provider = cls.getDeclaredConstructor().newInstance() as MatchProvider
            require(provider.id == entry.id) {
                "Provider identity mismatch for ${entry.id}"
            }
            provider.selfTest()
            if (provider is StatefulProvider) {
                val dir = File(stateDir, entry.id).apply { mkdirs() }
                provider.initStorage(dir)
            }
            loaders.put(entry.id, loader)?.close()
            loaded[entry.id] = Installed(entry, provider)
            true
        }.getOrDefault(false)
    }

    private fun downloadVerifiedUrl(location: String, limit: Int): ByteArray {
        val url = URL(location)
        require(url.userInfo == null)
        require(
            url.protocol == "https" &&
                url.host == "github.com" &&
                url.path.startsWith("/Bmak7/AnaShot-Providers/releases/")
        ) { "Blocked untrusted provider URL" }
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.useCaches = false
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept-Encoding", "identity")
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            require(conn.url.protocol == "https")
            require(conn.contentLength <= limit)
            return conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16384)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= limit)
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}
