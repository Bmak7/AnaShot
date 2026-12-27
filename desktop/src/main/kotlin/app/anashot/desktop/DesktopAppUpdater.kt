package app.anashot.desktop

import app.anashot.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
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
import java.util.zip.ZipFile

internal data class DesktopAppRelease(
    val versionCode: Int,
    val versionName: String,
    val runtimeVersion: Int = 1,
    val exeUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val patchUrl: String? = null,
    val patchSha256: String? = null,
    val patchSizeBytes: Long = 0L,
    val notesEn: String,
    val notesAr: String
) {
    fun canApplyPatch(currentRuntimeVersion: Int = DesktopBuildConfig.RUNTIME_VERSION): Boolean =
        runtimeVersion == currentRuntimeVersion &&
            !patchUrl.isNullOrBlank() &&
            !patchSha256.isNullOrBlank()

    fun effectiveDownloadBytes(currentRuntimeVersion: Int = DesktopBuildConfig.RUNTIME_VERSION): Long =
        if (canApplyPatch(currentRuntimeVersion) && patchSizeBytes > 0L) patchSizeBytes else sizeBytes
}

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
    private const val MAX_PATCH_BYTES = 25L * 1024L * 1024L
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
        val runtimeVersion = data.optInt("runtimeVersion", 1)
        val exeUrl = data.getString("exeUrl").trim()
        val digest = data.getString("sha256").trim().lowercase()
        val sizeBytes = data.optLong("sizeBytes", 0L)
        val patchUrl = data.optString("patchUrl", "").trim().takeIf { it.isNotEmpty() }
        val patchSha256 = data.optString("patchSha256", "").trim().lowercase().takeIf { it.isNotEmpty() }
        val patchSizeBytes = data.optLong("patchSizeBytes", 0L)
        require(versionCode > 0 && versionName.isNotBlank())
        require(digest.matches(Regex("[0-9a-f]{64}"))) { "Invalid installer SHA-256" }
        validateReleaseUrl(exeUrl)
        if (patchUrl != null) {
            validateReleaseUrl(patchUrl)
            require(patchSha256 != null && patchSha256.matches(Regex("[0-9a-f]{64}"))) {
                "Invalid patch SHA-256"
            }
        }

        return DesktopAppRelease(
            versionCode = versionCode,
            versionName = versionName,
            runtimeVersion = runtimeVersion,
            exeUrl = exeUrl,
            sha256 = digest,
            sizeBytes = sizeBytes,
            patchUrl = patchUrl,
            patchSha256 = patchSha256,
            patchSizeBytes = patchSizeBytes,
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
        patchDir: File = File(DesktopPaths.appDataDir, "app-patch"),
        onExitApp: () -> Unit
    ) {
        if (release.canApplyPatch()) {
            downloadAndApplyPatch(release, updatesDir, patchDir, onExitApp)
            return
        }
        downloadAndRunFullInstaller(release, updatesDir, onExitApp)
    }

    private suspend fun downloadAndApplyPatch(
        release: DesktopAppRelease,
        updatesDir: File,
        patchDir: File,
        onExitApp: () -> Unit
    ) {
        val patchUrl = release.patchUrl ?: return
        val expectedSha = release.patchSha256 ?: return
        _state.value = DesktopAppUpdateState.Downloading(release, 0f)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val zipFile = downloadVerifiedFile(
                    url = patchUrl,
                    expectedSha256 = expectedSha,
                    expectedBytes = release.patchSizeBytes,
                    maxBytes = MAX_PATCH_BYTES,
                    targetFile = File(updatesDir, "AnaShot-${release.versionName}-patch.zip"),
                    release = release
                )
                installPatchArchive(zipFile, release, patchDir)
                zipFile
            }
        }
        result.onSuccess { file ->
            _state.value = DesktopAppUpdateState.ReadyToInstall(release, file)
            runCatching {
                val launcherExe = detectInstallDir()?.let { File(it, "AnaShot.exe") }?.takeIf { it.isFile }
                if (launcherExe != null) {
                    ProcessBuilder(launcherExe.absolutePath).start()
                }
                onExitApp()
            }.onFailure { err ->
                _state.value = DesktopAppUpdateState.Error("Patch installed, please restart AnaShot: ${err.message}")
            }
        }.onFailure { err ->
            _state.value = DesktopAppUpdateState.Error(err.message ?: "Patch download failed")
        }
    }

    private suspend fun downloadAndRunFullInstaller(
        release: DesktopAppRelease,
        updatesDir: File,
        onExitApp: () -> Unit
    ) {
        _state.value = DesktopAppUpdateState.Downloading(release, 0f)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                downloadVerifiedFile(
                    url = release.exeUrl,
                    expectedSha256 = release.sha256,
                    expectedBytes = release.sizeBytes,
                    maxBytes = MAX_EXE_BYTES,
                    targetFile = File(updatesDir, "AnaShot-${release.versionName}.exe"),
                    release = release
                )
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

    private fun downloadVerifiedFile(
        url: String,
        expectedSha256: String,
        expectedBytes: Long,
        maxBytes: Long,
        targetFile: File,
        release: DesktopAppRelease
    ): File {
        validateReleaseUrl(url)
        targetFile.parentFile?.mkdirs()
        val tmp = File(targetFile.parentFile, "${targetFile.name}.part")
        if (targetFile.isFile && PatchBootstrap.sha256Hex(targetFile) == expectedSha256) {
            _state.value = DesktopAppUpdateState.Downloading(release, 1f)
            return targetFile
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            useCaches = false
        }
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            require(conn.url.protocol == "https") { "Non-HTTPS redirect blocked" }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        downloaded += n
                        require(downloaded <= maxBytes) { "Update file exceeds size limit" }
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
        val actualSha = PatchBootstrap.sha256Hex(tmp)
        require(actualSha == expectedSha256) { "SHA-256 verification failed" }
        if (targetFile.exists()) targetFile.delete()
        if (!tmp.renameTo(targetFile)) {
            tmp.copyTo(targetFile, overwrite = true)
            tmp.delete()
        }
        return targetFile
    }

    internal fun installPatchArchive(
        zipFile: File,
        release: DesktopAppRelease,
        patchDir: File
    ): File {
        patchDir.mkdirs()
        val versionDir = File(patchDir, "v${release.versionCode}")
        if (versionDir.exists()) versionDir.deleteRecursively()
        versionDir.mkdirs()

        val jarNames = mutableListOf<String>()
        val jarHashes = JSONObject()
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                require(!name.contains("/") && !name.contains("\\") && !name.contains("..") && name.endsWith(".jar")) {
                    "Unexpected patch entry: $name"
                }
                val outFile = File(versionDir, name)
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(outFile).use { output -> input.copyTo(output) }
                }
                jarNames += name
                jarHashes.put(name, PatchBootstrap.sha256Hex(outFile))
            }
        }
        require(jarNames.contains("desktop.jar")) { "Patch archive missing desktop.jar" }

        val activeJson = JSONObject()
            .put("versionCode", release.versionCode)
            .put("versionName", release.versionName)
            .put("runtimeVersion", release.runtimeVersion)
            .put("jars", JSONArray(jarNames))
            .put("sha256", jarHashes)
            .toString(2)

        val activeTmp = File(patchDir, "active.json.tmp")
        val activeFile = File(patchDir, "active.json")
        activeTmp.writeText(activeJson, Charsets.UTF_8)
        if (activeFile.exists()) activeFile.delete()
        if (!activeTmp.renameTo(activeFile)) {
            activeTmp.copyTo(activeFile, overwrite = true)
            activeTmp.delete()
        }

        // Prune older patch directories (keep current running and newly installed)
        patchDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name.startsWith("v") &&
                child.name != "v${release.versionCode}" &&
                child.name != "v${DesktopBuildConfig.VERSION_CODE}"
            ) {
                runCatching { child.deleteRecursively() }
            }
        }
        return activeFile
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
