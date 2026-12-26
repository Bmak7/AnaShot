package app.anashot

import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data class Available(val release: AppRelease) : AppUpdateState
    data class Downloading(
        val release: AppRelease,
        val percent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState
    data class Verifying(val release: AppRelease) : AppUpdateState
    data class NeedsInstallPermission(val release: AppRelease, val apkPath: String) : AppUpdateState
    data class Installing(val release: AppRelease) : AppUpdateState
    data class Failed(
        val release: AppRelease?,
        val messageEn: String,
        val messageAr: String
    ) : AppUpdateState
}

internal class AppUpdater private constructor(private val appContext: Context) {
    private val io = Executors.newCachedThreadPool()
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeRelease: AppRelease? = null

    @Volatile
    private var cancelledByUser = false

    private val updatesDir: File
        get() = File(appContext.cacheDir, "updates").apply { mkdirs() }

    fun checkForUpdate(force: Boolean = false, ignoreInterval: Boolean = false) {
        val current = _state.value
        if (current is AppUpdateState.Checking ||
            current is AppUpdateState.Downloading ||
            current is AppUpdateState.Verifying ||
            current is AppUpdateState.Installing
        ) return

        val now = System.currentTimeMillis()
        val lastChecked = appContext.preferences.getLong(PREF_LAST_CHECK, 0L)
        if (!force && !ignoreInterval && lastChecked > 0L && now - lastChecked < CHECK_INTERVAL_MS) return

        io.execute {
            cleanupOldApks()
            if (force) _state.value = AppUpdateState.Checking
            val urls = listOf(BuildConfig.APP_UPDATE_URL, BuildConfig.APP_UPDATE_MIRROR_URL)
                .filter { it.isNotBlank() }
            if (urls.isEmpty()) {
                if (force) _state.value = AppUpdateState.UpToDate
                return@execute
            }

            var lastError: Exception? = null
            for (manifestUrl in urls) {
                try {
                    val envelope = fetchText(manifestUrl, MAX_UPDATE_MANIFEST_BYTES) { url, allowLocal ->
                        isAllowedUpdateManifestUrl(url, allowLocal)
                    }
                    val release = verifySignedAppRelease(
                        envelope = envelope,
                        publicKeyBase64 = BuildConfig.PUBLIC_KEY,
                        expectedChannel = BuildConfig.APP_UPDATE_CHANNEL,
                        installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
                        sdkInt = Build.VERSION.SDK_INT,
                        allowLocalhost = BuildConfig.APP_UPDATE_ALLOW_LOCALHOST
                    )
                    appContext.preferences.edit().putLong(PREF_LAST_CHECK, System.currentTimeMillis()).apply()
                    if (release != null) {
                        activeRelease = release
                        _state.value = AppUpdateState.Available(release)
                    } else {
                        activeRelease = null
                        _state.value = AppUpdateState.UpToDate
                    }
                    return@execute
                } catch (e: Exception) {
                    lastError = e
                }
            }

            if (force && lastError != null) {
                _state.value = AppUpdateState.Failed(
                    release = null,
                    messageEn = "Could not check for app updates right now",
                    messageAr = "تعذر التحقق من تحديثات التطبيق حالياً"
                )
            }
        }
    }

    fun startUpdate(activity: Activity, release: AppRelease) {
        val current = _state.value
        if (current is AppUpdateState.Downloading ||
            current is AppUpdateState.Verifying ||
            current is AppUpdateState.Installing
        ) return

        activeRelease = release
        cancelledByUser = false

        io.execute {
            val targetApk = File(updatesDir, "${release.tag}.apk")
            val partApk = File(updatesDir, "${release.tag}.apk.part")
            try {
                // Reuse already-downloaded verified APK if present (e.g., returning from Settings)
                val cachedValid = targetApk.isFile &&
                    targetApk.length() in 1L..MAX_UPDATE_APK_BYTES &&
                    sha256File(targetApk).equals(release.sha256, ignoreCase = true)

                if (!cachedValid) {
                    targetApk.delete()
                    partApk.delete()
                    _state.value = AppUpdateState.Downloading(release, 0, 0L, release.sizeBytes)
                    downloadApk(release, partApk)
                    _state.value = AppUpdateState.Verifying(release)
                    val digest = sha256File(partApk)
                    if (!digest.equals(release.sha256, ignoreCase = true)) {
                        partApk.delete()
                        _state.value = AppUpdateState.Failed(
                            release = release,
                            messageEn = "Downloaded update failed integrity check",
                            messageAr = "فشل التحقق من سلامة ملف التحديث"
                        )
                        return@execute
                    }
                    if (!partApk.renameTo(targetApk)) {
                        partApk.copyTo(targetApk, overwrite = true)
                        partApk.delete()
                    }
                } else {
                    _state.value = AppUpdateState.Verifying(release)
                }

                val apkError = verifyDownloadedApk(targetApk, release)
                if (apkError != null) {
                    targetApk.delete()
                    _state.value = AppUpdateState.Failed(release, apkError.first, apkError.second)
                    return@execute
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !appContext.packageManager.canRequestPackageInstalls()
                ) {
                    _state.value = AppUpdateState.NeedsInstallPermission(release, targetApk.absolutePath)
                    activity.runOnUiThread { openUnknownSourcesSettings(activity) }
                    return@execute
                }

                commitPackageInstallerSession(targetApk, release)
            } catch (e: IOException) {
                partApk.delete()
                if (cancelledByUser) {
                    _state.value = AppUpdateState.Available(release)
                } else {
                    _state.value = AppUpdateState.Failed(
                        release = release,
                        messageEn = "Download interrupted. Tap retry to continue.",
                        messageAr = "انقطع التحميل. اضغط إعادة المحاولة للمتابعة."
                    )
                }
            } catch (_: Exception) {
                partApk.delete()
                _state.value = AppUpdateState.Failed(
                    release = release,
                    messageEn = "Could not prepare update",
                    messageAr = "تعذر تجهيز التحديث"
                )
            } finally {
                activeCall = null
            }
        }
    }

    fun cancelDownload() {
        cancelledByUser = true
        activeCall?.cancel()
        activeCall = null
        val release = when (val cur = _state.value) {
            is AppUpdateState.Downloading -> cur.release
            is AppUpdateState.Verifying -> cur.release
            else -> activeRelease
        }
        if (release != null) _state.value = AppUpdateState.Available(release)
    }

    fun resumePendingInstallIfPermitted() {
        val current = _state.value as? AppUpdateState.NeedsInstallPermission ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()
        ) return

        val apkFile = File(current.apkPath)
        if (!apkFile.isFile) {
            _state.value = AppUpdateState.Available(current.release)
            return
        }
        io.execute {
            try {
                commitPackageInstallerSession(apkFile, current.release)
            } catch (_: Exception) {
                _state.value = AppUpdateState.Failed(
                    release = current.release,
                    messageEn = "Could not start installer",
                    messageAr = "تعذر تشغيل مثبت التحديث"
                )
            }
        }
    }

    fun openInstallPermissionSettings(activity: Activity) {
        openUnknownSourcesSettings(activity)
    }

    internal fun onInstallResult(status: Int, confirmIntent: Intent?, context: Context) {
        val release = activeRelease
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }.onFailure {
                        _state.value = AppUpdateState.Failed(
                            release = release,
                            messageEn = "Could not open Android installer",
                            messageAr = "تعذر فتح مثبت أندرويد"
                        )
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                cleanupOldApks()
                _state.value = AppUpdateState.UpToDate
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _state.value = if (release != null) AppUpdateState.Available(release) else AppUpdateState.Idle
            }
            else -> {
                _state.value = AppUpdateState.Failed(
                    release = release,
                    messageEn = "Installation did not complete",
                    messageAr = "لم يكتمل التثبيت"
                )
            }
        }
    }

    private fun openUnknownSourcesSettings(activity: Activity) {
        val pkgUri = Uri.parse("package:${activity.packageName}")
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                add(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri))
            }
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            add(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
        for (intent in intents) {
            try {
                activity.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // Try next fallback for Android TV / restricted OEMs
            }
        }
    }

    private fun commitPackageInstallerSession(apkFile: File, release: AppRelease) {
        _state.value = AppUpdateState.Installing(release)
        val installer = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(appContext.packageName)
            setSize(apkFile.length())
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0, apkFile.length()).use { out ->
                FileInputStream(apkFile).use { input ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        out.write(buf, 0, read)
                    }
                }
                session.fsync(out)
            }
            val callbackIntent = Intent(appContext, UpdateInstallReceiver::class.java).apply {
                action = ACTION_INSTALL_RESULT
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(appContext, sessionId, callbackIntent, flags)
            session.commit(pendingIntent.intentSender)
        } catch (e: Exception) {
            runCatching { session.abandon() }
            throw e
        } finally {
            session.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyDownloadedApk(apkFile: File, release: AppRelease): Pair<String, String>? {
        val pm = appContext.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return "Downloaded APK is invalid" to "ملف التحديث غير صالح"
        if (archiveInfo.packageName != appContext.packageName) {
            return "Update package ID does not match this app" to "معرف حزمة التحديث غير مطابق للتطبيق"
        }
        val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            archiveInfo.versionCode.toLong()
        }
        if (archiveCode <= BuildConfig.VERSION_CODE.toLong() || archiveCode != release.versionCode) {
            return "Update version mismatch" to "رقم إصدار التحديث غير مطابق"
        }

        val installedInfo = pm.getPackageInfo(appContext.packageName, flags)
        val installedSigners = extractSignerDigests(installedInfo)
        val archiveSigners = extractSignerDigests(archiveInfo)
        if (installedSigners.isEmpty() || archiveSigners.isEmpty() || installedSigners != archiveSigners) {
            return "Update signing certificate does not match" to "شهادة توقيع التحديث غير مطابقة"
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun extractSignerDigests(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        return sigs?.map { it.toByteArray().sha256() }?.toSet().orEmpty()
    }

    private fun downloadApk(release: AppRelease, destination: File) {
        openVerifiedResponse(release.apkUrl) { url, allowLocal ->
            isAllowedUpdateApkUrl(url, allowLocal)
        }.use { response ->
            val body = response.body ?: throw IOException("Empty body")
            val contentLength = body.contentLength().takeIf { it > 0L } ?: release.sizeBytes
            if (contentLength > MAX_UPDATE_APK_BYTES) throw IOException("APK exceeds size limit")

            var totalRead = 0L
            var lastEmitAt = 0L
            var lastPercent = -1
            body.byteStream().use { input ->
                FileOutputStream(destination).use { out ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        if (cancelledByUser) throw IOException("Cancelled")
                        val count = input.read(buffer)
                        if (count < 0) break
                        totalRead += count
                        if (totalRead > MAX_UPDATE_APK_BYTES) throw IOException("APK exceeds size limit")
                        out.write(buffer, 0, count)

                        val now = System.currentTimeMillis()
                        val pct = ((totalRead * 100L) / contentLength.coerceAtLeast(1L)).toInt().coerceIn(0, 100)
                        if (pct != lastPercent && (now - lastEmitAt >= 120L || pct == 100)) {
                            lastPercent = pct
                            lastEmitAt = now
                            _state.value = AppUpdateState.Downloading(release, pct, totalRead, contentLength)
                        }
                    }
                }
            }
        }
    }

    private fun fetchText(
        url: String,
        limitBytes: Int,
        validator: (String, Boolean) -> Boolean
    ): String = openVerifiedResponse(url, validator).use { response ->
        val body = response.body ?: throw IOException("Empty response")
        if (body.contentLength() > limitBytes) throw IOException("Response exceeds limit")
        val bytes = body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > limitBytes) throw IOException("Response exceeds limit")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        bytes.toString(Charsets.UTF_8)
    }

    private fun openVerifiedResponse(
        initialUrl: String,
        validator: (String, Boolean) -> Boolean
    ): Response {
        val allowLocal = BuildConfig.APP_UPDATE_ALLOW_LOCALHOST
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) {
            if (!validator(currentUrl, allowLocal)) {
                throw IOException("Disallowed update URL: $currentUrl")
            }
            val call = client.newCall(
                Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "AnaShot/${BuildConfig.VERSION_NAME}")
                    .header("Accept-Encoding", "identity")
                    .build()
            )
            activeCall = call
            val response = call.execute()
            if (response.code in listOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) throw IOException("Redirect without location")
                currentUrl = URL(URL(currentUrl), location).toString()
                return@repeat
            }
            if (!response.isSuccessful) {
                val code = response.code
                response.close()
                throw IOException("HTTP $code")
            }
            return response
        }
        throw IOException("Too many redirects")
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun cleanupOldApks() {
        val dir = File(appContext.cacheDir, "updates")
        if (!dir.isDirectory) return
        val currentTag = "v${BuildConfig.VERSION_NAME}-${BuildConfig.APP_UPDATE_CHANNEL}.apk"
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") || file.name == currentTag) {
                file.delete()
            } else if (System.currentTimeMillis() - file.lastModified() > 7L * 24 * 60 * 60 * 1000) {
                file.delete()
            }
        }
    }

    companion object {
        private const val CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000L
        private const val MAX_REDIRECTS = 5
        private const val PREF_LAST_CHECK = "app_update_checked_at"
        internal const val ACTION_INSTALL_RESULT = "app.anashot.ACTION_UPDATE_INSTALL_RESULT"

        @Volatile
        private var instance: AppUpdater? = null

        fun get(context: Context): AppUpdater = instance ?: synchronized(this) {
            instance ?: AppUpdater(context.applicationContext).also { instance = it }
        }
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AppUpdater.ACTION_INSTALL_RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        AppUpdater.get(context).onInstallResult(status, confirmIntent, context)
    }
}
