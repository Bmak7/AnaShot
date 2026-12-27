package app.anashot.desktop

import app.anashot.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal data class DesktopAppRelease(
    val versionCode: Int,
    val versionName: String,
    val exeUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val notesEn: String,
    val notesAr: String
)

internal sealed interface DesktopAppUpdateState {
    data object Idle : DesktopAppUpdateState
    data object Checking : DesktopAppUpdateState
    data object UpToDate : DesktopAppUpdateState
    data class Available(val release: DesktopAppRelease) : DesktopAppUpdateState
    data class Downloading(val release: DesktopAppRelease, val progress: Float) : DesktopAppUpdateState
    data class ReadyToInstall(val release: DesktopAppRelease, val file: File) : DesktopAppUpdateState
    data class Error(val message: String) : DesktopAppUpdateState
}

internal object DesktopAppUpdater {
    const val CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000L
    private const val MAX_MANIFEST_BYTES = 128 * 1024
    private const val MAX_EXE_BYTES = 250L * 1024L * 1024L

    private val _state = MutableStateFlow<DesktopAppUpdateState>(DesktopAppUpdateState.Idle)
    val state: StateFlow<DesktopAppUpdateState> = _state.asStateFlow()

    fun verifyManifest(
        envelope: String,
        publicKeyB64: String = DesktopBuildConfig.PUBLIC_KEY
    ): DesktopAppRelease {
        val key = KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64.trim()))
        )
        val signed = JSONObject(envelope)
        val payload = Base64.getDecoder().decode(signed.getString("payload"))
        val signature = Base64.getDecoder().decode(signed.getString("signature"))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(key)
        verifier.update(payload)
        require(verifier.verify(signature)) { "Invalid desktop update signature" }

        val data = JSONObject(payload.toString(Charsets.UTF_8))
        require(data.getInt("schema") == 1) { "Unsupported update schema" }
        val expires = data.optLong("expiresUtc", Long.MAX_VALUE)
        require(expires > System.currentTimeMillis()) { "Update manifest expired" }
        val versionCode = data.getInt("versionCode")
        val versionName = data.getString("versionName").trim()
        val exeUrl = data.getString("exeUrl").trim()
        val digest = data.getString("sha256").trim().lowercase()
        val sizeBytes = data.optLong("sizeBytes", 0L)
        require(versionCode > 0 && versionName.isNotBlank())
        require(digest.matches(Regex("[0-9a-f]{64}"))) { "Invalid installer SHA-256" }
        validateReleaseUrl(exeUrl)

        return DesktopAppRelease(
            versionCode = versionCode,
            versionName = versionName,
            exeUrl = exeUrl,
            sha256 = digest,
            sizeBytes = sizeBytes,
            notesEn = data.optString("notesEn", "").trim(),
            notesAr = data.optString("notesAr", "").trim()
        )
    }

    suspend fun checkForUpdate(
        currentVersionCode: Int = DesktopBuildConfig.VERSION_CODE,
        manual: Boolean = false
    ) {
        if (_state.value is DesktopAppUpdateState.Downloading) return
        if (manual) _state.value = DesktopAppUpdateState.Checking
        val outcome = withContext(Dispatchers.IO) {
            val urls = listOf(DesktopBuildConfig.APP_UPDATE_URL, DesktopBuildConfig.APP_UPDATE_MIRROR_URL)
                .filter { it.isNotBlank() }
            var lastErr: Throwable? = null
            for (u in urls) {
                val res = runCatching {
                    val raw = downloadText(u, MAX_MANIFEST_BYTES)
                    verifyManifest(raw)
                }
                if (res.isSuccess) return@withContext Result.success(res.getOrThrow())
                lastErr = res.exceptionOrNull()
            }
            Result.failure(lastErr ?: IllegalStateException("Update check failed"))
        }
        outcome.onSuccess { rel ->
            _state.value = if (rel.versionCode > currentVersionCode) {
                DesktopAppUpdateState.Available(rel)
            } else {
                if (manual) DesktopAppUpdateState.UpToDate else DesktopAppUpdateState.Idle
            }
        }.onFailure { err ->
            if (manual) {
                _state.value = DesktopAppUpdateState.Error(err.message ?: "Update check failed")
            }
        }
    }

    suspend fun downloadAndLaunch(
        release: DesktopAppRelease,
        updatesDir: File = File(DesktopPaths.appDataDir, "updates"),
        onExitApp: () -> Unit
    ) {
        _state.value = DesktopAppUpdateState.Downloading(release, 0f)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                validateReleaseUrl(release.exeUrl)
                updatesDir.mkdirs()
                val target = File(updatesDir, "AnaShot-${release.versionName}.exe")
                val tmp = File(updatesDir, "AnaShot-${release.versionName}.exe.part")
                if (target.isFile && target.readBytes().sha256() == release.sha256) {
                    return@runCatching target
                }
                val conn = (URL(release.exeUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    useCaches = false
                }
                try {
                    check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
                    require(conn.url.protocol == "https") { "Non-HTTPS redirect blocked" }
                    val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
                    var downloaded = 0L
                    conn.inputStream.use { input ->
                        FileOutputStream(tmp).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                downloaded += n
                                require(downloaded <= MAX_EXE_BYTES) { "Installer exceeds size limit" }
                                output.write(buf, 0, n)
                                if (total > 0L) {
                                    _state.value = DesktopAppUpdateState.Downloading(
                                        release,
                                        (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    )
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                val actualSha = tmp.readBytes().sha256()
                require(actualSha == release.sha256) { "SHA-256 verification failed" }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target
            }
        }
        result.onSuccess { file ->
            _state.value = DesktopAppUpdateState.ReadyToInstall(release, file)
            runCatching {
                ProcessBuilder(buildInstallerCommand(file)).start()
                onExitApp()
            }.onFailure { err ->
                _state.value = DesktopAppUpdateState.Error("Downloaded, failed to launch installer: ${err.message}")
            }
        }.onFailure { err ->
            _state.value = DesktopAppUpdateState.Error(err.message ?: "Download failed")
        }
    }

    internal fun detectInstallDir(
        appPathProperty: String? = System.getProperty("jpackage.app-path"),
        codeSourceFile: File? = runCatching {
            File(DesktopAppUpdater::class.java.protectionDomain.codeSource.location.toURI())
        }.getOrNull()
    ): File? {
        val fromAppPath = appPathProperty?.trim()?.trim('\'', '"')
            ?.takeIf { it.isNotEmpty() }
            ?.let { File(it) }
            ?.takeIf { it.name.equals("AnaShot.exe", ignoreCase = true) && it.parentFile?.isDirectory == true }
            ?.parentFile
        if (fromAppPath != null) return fromAppPath

        val appDir = codeSourceFile?.parentFile
        val rootDir = appDir?.parentFile
        if (appDir?.name.equals("app", ignoreCase = true) &&
            rootDir != null &&
            File(rootDir, "AnaShot.exe").isFile
        ) {
            return rootDir
        }
        return null
    }

    internal fun buildInstallerCommand(
        installerExe: File,
        installDir: File? = detectInstallDir()
    ): List<String> {
        val cmd = mutableListOf(installerExe.absolutePath)
        val raw = installDir?.absolutePath?.trim()
        if (!raw.isNullOrEmpty()) {
            // Avoid trailing backslash before closing quote in Windows CommandLineToArgvW / msiexec.
            val cleaned = raw.trimEnd('\\', '/')
            if (cleaned.isNotEmpty()) {
                val value = if (cleaned.endsWith(":")) "$cleaned\\" else cleaned
                cmd += "INSTALLDIR=$value"
            }
        }
        return cmd
    }

    private fun validateReleaseUrl(location: String) {
        val url = URL(location)
        require(url.userInfo == null)
        require(
            url.protocol == "https" &&
                (url.host == "github.com" && url.path.startsWith("/Bmak7/AnaShot/releases/") ||
                    url.host == "raw.githubusercontent.com" && url.path.startsWith("/Bmak7/AnaShot/"))
        ) { "Blocked untrusted update URL" }
    }

    private fun downloadText(location: String, limit: Int): String {
        validateReleaseUrl(location)
        val conn = (URL(location).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            require(conn.url.protocol == "https")
            return conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16384)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= limit) { "Manifest too large" }
                    out.write(buf, 0, n)
                }
                out.toString(Charsets.UTF_8)
            }
        } finally {
            conn.disconnect()
        }
    }
}
