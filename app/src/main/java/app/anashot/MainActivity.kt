package app.anashot

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.work.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ProviderUpdates(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        val report = ProviderRuntime.get(applicationContext).refresh(force = true)
        if (report.retry && runAttemptCount < 3) Result.retry() else Result.success()
    } catch (_: Exception) {
        Result.failure()
    }
}

internal val Context.television get() =
    getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature("android.software.leanback")
internal val Context.preferences get() = getSharedPreferences("viewer", Context.MODE_PRIVATE)
internal val Context.arabic get() = preferences.getBoolean("arabic", Locale.getDefault().language == "ar")
internal val LocalTv = staticCompositionLocalOf { false }
internal val LocalArabic = staticCompositionLocalOf { false }

@Composable
internal fun tr(en: String, ar: String) = if (LocalArabic.current) ar else en

// TV's default pivot scrolls the competition out of view on initial focus.
// Keep fully visible controls in place and reserve room for their focus rings.
@OptIn(ExperimentalFoundationApi::class)
private object VisibleControls : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val gutter = 12f.coerceAtMost((containerSize - size).coerceAtLeast(0f) / 2)
        return when {
            offset < gutter -> offset - gutter
            offset + size > containerSize - gutter -> offset + size - containerSize + gutter
            else -> 0f
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShotTheme(tv: Boolean, arabic: Boolean, content: @Composable () -> Unit) {
    val metrics = rememberWindowMetrics(tv)
    CompositionLocalProvider(
        LocalTv provides tv,
        LocalWindowMetrics provides metrics,
        LocalBringIntoViewSpec provides if (tv) VisibleControls else LocalBringIntoViewSpec.current,
        LocalArabic provides arabic,
        LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr,
        content = content
    )
}

class MainActivity : ComponentActivity() {
    companion object {
        @Volatile
        private var startupChecked = false
    }

    private val executor = Executors.newSingleThreadExecutor()
    private var report by mutableStateOf(Report("", emptyList()))
    private var busy by mutableStateOf(true)
    private var refreshing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val diagnostics = BuildConfig.LAB && intent.getBooleanExtra("diagnostics", false)
        setContent {
            var useArabic by rememberSaveable { mutableStateOf(arabic) }
            val updater = remember { AppUpdater.get(applicationContext) }
            val appUpdateState by updater.state.collectAsState()
            ShotTheme(television, useArabic) {
                MatchesScreen(
                    report = report,
                    busy = busy,
                    diagnostics = diagnostics,
                    appUpdateState = appUpdateState,
                    onRefresh = {
                        update(force = true)
                        updater.checkForUpdate(force = true)
                    },
                    onCheckAppUpdate = { updater.checkForUpdate(force = true) },
                    onStartAppUpdate = updater::startUpdate,
                    onCancelAppUpdate = { updater.cancelDownload() },
                    onOpenInstallPermission = { updater.openInstallPermissionSettings(this@MainActivity) }
                ) {
                    useArabic = !useArabic
                    preferences.edit().putBoolean("arabic", useArabic).apply()
                }
            }
        }

        val work = PeriodicWorkRequest.Builder(ProviderUpdates::class.java, 6, TimeUnit.HOURS)
            .setInitialDelay(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("provider-updates", ExistingPeriodicWorkPolicy.KEEP, work)
    }

    override fun onStart() {
        super.onStart()
        val isColdStartup = !startupChecked
        startupChecked = true
        update(force = false, ignoreInterval = isColdStartup)
        AppUpdater.get(applicationContext).checkForUpdate(force = false, ignoreInterval = isColdStartup)
    }

    override fun onResume() {
        super.onResume()
        AppUpdater.get(applicationContext).resumePendingInstallIfPermitted()
    }

    private fun update(force: Boolean, ignoreInterval: Boolean = false) {
        if (refreshing) return
        refreshing = true
        busy = true
        executor.execute {
            val result = try {
                val runtime = ProviderRuntime.get(applicationContext)
                val cached = runtime.restore()
                runOnUiThread { report = cached }
                runtime.refresh(force = force, ignoreInterval = ignoreInterval)
            } catch (_: Exception) {
                Report("Update interrupted", emptyList(), true)
            }
            runOnUiThread {
                if (!isDestroyed) {
                    refreshing = false
                    busy = false
                    report = result
                    if (BuildConfig.LAB) {
                        val ids = result.installed.joinToString(",") { "${it.entry.id}@${it.entry.version}" }
                        Log.i("AnaShotPilot", "${result.message} | [$ids]")
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
