package app.anashot

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.anashot.api.ConfigurableFeed
import app.anashot.api.ChannelsOnly
import java.net.URI

/**
 * Adaptive overlay container:
 * - Android TV (`FormFactor.TV`): Focus-trapped full-height side panel via [Dialog].
 * - Tablets, Foldables & Landscape (`FormFactor.MEDIUM` / `EXPANDED`): Floating glass side-inspector drawer.
 * - Portrait Phones (`FormFactor.COMPACT`): Bottom sheet with grab handle & IME/nav-bar insets.
 */
@Composable
internal fun Sheet(title: String, dismiss: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val sideDrawer = metrics.useSideSheet
    val maxPhoneSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.86f).dp

    val shape = when {
        tv -> RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp)
        sideDrawer -> RoundedCornerShape(24.dp)
        else -> RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    }

    val content: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxSize()
                .background(Navy.copy(alpha = 0.68f)),
            contentAlignment = if (sideDrawer) Alignment.CenterEnd else Alignment.BottomCenter
        ) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            Box(
                Modifier
                    .then(
                        when {
                            tv -> Modifier.fillMaxHeight()
                            sideDrawer -> Modifier
                                .fillMaxHeight()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(
                                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                                    )
                                )
                                .padding(12.dp)
                            else -> Modifier
                                .windowInsetsPadding(
                                    WindowInsets.statusBars.union(WindowInsets.displayCutout)
                                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                                )
                                .padding(top = 28.dp)
                        }
                    ),
                contentAlignment = if (sideDrawer) Alignment.CenterEnd else Alignment.BottomCenter
            ) {
                val drawerWidth = when (metrics.formFactor) {
                    FormFactor.TV -> 416.dp
                    FormFactor.EXPANDED -> 436.dp
                    FormFactor.MEDIUM -> 392.dp
                    FormFactor.COMPACT -> 560.dp
                }
                Column(
                    Modifier
                        .then(
                            when {
                                tv -> Modifier.fillMaxHeight().width(drawerWidth)
                                sideDrawer -> Modifier.fillMaxHeight().width(drawerWidth)
                                else -> Modifier
                                    .widthIn(max = drawerWidth)
                                    .fillMaxWidth()
                                    .heightIn(min = 180.dp, max = maxPhoneSheetHeight)
                            }
                        )
                        .clip(shape)
                        .background(Panel, shape)
                        .border(1.dp, White.copy(alpha = 0.12f), shape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .then(if (tv) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
                        .padding(horizontal = 20.dp)
                        .padding(top = if (sideDrawer) 18.dp else 12.dp, bottom = 18.dp)
                        .then(
                            if (tv || sideDrawer) Modifier
                            else Modifier.windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.ime)
                                    .only(WindowInsetsSides.Bottom)
                            )
                        )
                ) {
                    if (!sideDrawer) {
                        Box(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(bottom = 10.dp)
                                .width(38.dp)
                                .height(4.dp)
                                .background(White.copy(alpha = 0.24f), Pill)
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Label(title, 20, weight = FontWeight.Black, modifier = Modifier.weight(1f))
                        IconOrb(
                            icon = Icons.Default.Close,
                            description = tr("Close", "إغلاق"),
                            size = 38.dp,
                            onClick = dismiss
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(White.copy(alpha = 0.08f))
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        body()
                    }
                }
            }
        }
    }

    if (tv) {
        Dialog(
            onDismissRequest = dismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            content()
        }
    } else {
        BackHandler(onBack = dismiss)
        content()
    }
}

@Composable
internal fun SettingsPanel(
    onCheckAppUpdate: () -> Unit,
    report: Report,
    busy: Boolean,
    appUpdateState: AppUpdateState = AppUpdateState.Idle,
    onStartAppUpdate: (AppRelease) -> Unit = {},
    onCancelAppUpdate: () -> Unit = {},
    onOpenInstallPermission: () -> Unit = {},
    refresh: () -> Unit,
    language: () -> Unit,
    dismiss: () -> Unit,
    urls: Map<String, String>,
    save: (String, String) -> Unit,
    disabled: Set<String>,
    toggle: (String) -> Unit,
    scheduleSource: String,
    onScheduleSourceChange: (String) -> Unit
) {
    val ar = LocalArabic.current
    val focus = remember { FocusRequester() }
    var editingProviderId by remember { mutableStateOf<String?>(null) }

    Sheet(tr("Settings", "الإعدادات"), dismiss) {
        // 1. Language Card
        Label(tr("Language", "اللغة"), 12, Muted, FontWeight.Bold)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Language, null, tint = Lime, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Label(if (ar) "العربية" else "English", 14, White, FontWeight.Bold)
                    Label(
                        tr("Full RTL & bilingual interface", "واجهة ثنائية اللغة مع دعم كامل للعربية"),
                        11,
                        Muted
                    )
                }
                Action(
                    text = tr("العربية", "English"),
                    modifier = Modifier.focusRequester(focus),
                    compact = true,
                    onClick = language
                )
            }
        }
        if (LocalTv.current) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

        AppUpdateSection(
            state = appUpdateState,
            onStart = onStartAppUpdate,
            onCancel = onCancelAppUpdate,
            onOpenPermission = onOpenInstallPermission,
            onCheck = onCheckAppUpdate
        )

        // 2. Primary Schedule Source
        Label(tr("Match schedule", "جدول المباريات"), 12, Muted, FontWeight.Bold)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Label(
                    tr(
                        "Pick your main match list. Opening any match still aggregates all working providers.",
                        "اختر القائمة الأساسية للمباريات. عند فتح أي مباراة تظهر جميع المصادر الناقلة."
                    ),
                    12,
                    Muted,
                    lines = 3
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val scheduleOptions = report.installed
                        .filterNot { it.provider is ChannelsOnly }
                        .sortedBy { providerDisplayOrder(it.entry.id) }
                        .map { it.entry.id to it.entry.name } +
                        listOf(
                            SOFASCORE_SCHEDULE_ID to "Sofascore",
                            "all" to tr("All", "الكل")
                        )
                    scheduleOptions.forEach { (id, label) ->
                        FilterChipPill(label = label, selected = scheduleSource == id, compact = true) {
                            onScheduleSourceChange(id)
                        }
                    }
                }
            }
        }

        // 3. Installed Extensions & Optional Custom Endpoint Override
        Label(tr("Providers", "المصادر"), 12, Muted, FontWeight.Bold)
        for ((entry, provider) in report.installed) {
            val enabled = entry.id !in disabled
            val configurable = provider is ConfigurableFeed
            val drama = entry.id == DRAMA_LIVE
            val currentOverride = urls[entry.id].orEmpty().trim()
            val isEditing = editingProviderId == entry.id
            var draftUrl by remember(entry.id, currentOverride) { mutableStateOf(currentOverride) }
            var endpointError by remember(entry.id) { mutableStateOf(false) }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Navy,
                border = BorderStroke(1.dp, if (enabled) Lime.copy(alpha = 0.24f) else White.copy(alpha = 0.08f))
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Label(entry.name, 15, White, FontWeight.Bold)
                                SourceBadgePill("v${entry.version}", highlighted = enabled)
                            }
                            val endpointLabel = if (drama) {
                                if (currentOverride.isBlank()) tr("Add FG code or playlist link", "أضف رمز FG أو رابط قائمة")
                                else tr("Playlist configured", "تم إعداد قائمة التشغيل")
                            } else if (currentOverride.isBlank()) {
                                tr("Auto discovery", "اكتشاف تلقائي")
                            } else {
                                val host = runCatching { URI(currentOverride).host }.getOrNull().orEmpty()
                                tr("Custom · ${host.ifBlank { currentOverride }}", "مخصص · ${host.ifBlank { currentOverride }}")
                            }
                            Label(endpointLabel, 11, if (currentOverride.isBlank()) Muted else Lime)
                        }
                        if (configurable && (drama || !LocalTv.current)) {
                            IconOrb(
                                icon = Icons.Default.Tune,
                                description = tr("Configure ${entry.name}", "إعداد ${entry.name}"),
                                size = 36.dp,
                                active = isEditing || currentOverride.isNotBlank(),
                                onClick = {
                                    editingProviderId = if (isEditing) null else entry.id
                                    endpointError = false
                                }
                            )
                        }
                        Action(
                            text = if (enabled) tr("On", "مفعّل") else tr("Off", "متوقف"),
                            primary = enabled,
                            compact = true
                        ) {
                            toggle(entry.id)
                        }
                    }

                    AnimatedVisibility(visible = isEditing && configurable) {
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = draftUrl,
                                onValueChange = {
                                    draftUrl = it
                                    endpointError = false
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Label(if (drama) tr("FG code, FG link or HTTPS M3U link", "رمز FG أو رابطه أو رابط M3U آمن") else "https://example.org", 12, Dim) },
                                visualTransformation = if (drama) androidx.compose.ui.text.input.PasswordVisualTransformation()
                                    else androidx.compose.ui.text.input.VisualTransformation.None,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Panel,
                                    unfocusedContainerColor = Panel,
                                    focusedTextColor = White,
                                    unfocusedTextColor = White,
                                    cursorColor = Lime,
                                    focusedBorderColor = if (endpointError) Coral else Lime,
                                    unfocusedBorderColor = if (endpointError) Coral else White.copy(alpha = 0.14f)
                                )
                            )
                            if (endpointError) {
                                Label(
                                    if (drama) tr("Enter an FG code, an FG link or an HTTPS playlist URL.", "أدخل رمز FG أو رابطه أو رابط قائمة HTTPS.")
                                    else tr("Enter a valid https:// URL or leave blank for auto discovery.", "أدخل رابط https:// صالح أو اتركه فارغاً للاكتشاف التلقائي."),
                                    11,
                                    Coral,
                                    lines = 2
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Action(
                                    text = tr("Save", "حفظ"),
                                    modifier = Modifier.weight(1f),
                                    primary = true,
                                    compact = true
                                ) {
                                    val cleaned = if (drama) draftUrl.trim() else draftUrl.trim().trimEnd('/')
                                    val valid = cleaned.isEmpty() || if (drama) runCatching {
                                        (provider as ConfigurableFeed).withEndpoint(cleaned)
                                    }.isSuccess else runCatching {
                                        val u = URI(cleaned)
                                        u.scheme?.lowercase() == "https" && !u.host.isNullOrBlank()
                                    }.getOrDefault(false)
                                    if (valid) {
                                        save(entry.id, cleaned)
                                        editingProviderId = null
                                    } else {
                                        endpointError = true
                                    }
                                }
                                if (currentOverride.isNotBlank()) {
                                    Action(
                                        text = if (drama) tr("Clear", "مسح") else tr("Reset", "تلقائي"),
                                        compact = true
                                    ) {
                                        draftUrl = ""
                                        save(entry.id, "")
                                        editingProviderId = null
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        ProviderInfo(report, busy, Modifier.fillMaxWidth(), refresh)
    }
}

@Composable
internal fun UpdateGate(
    state: AppUpdateState,
    deferredCode: Long,
    onStart: (AppRelease) -> Unit,
    onCancel: () -> Unit,
    onOpenPermission: () -> Unit,
    onLater: (Long) -> Unit
) {
    val release = when (state) {
        is AppUpdateState.Available -> state.release
        is AppUpdateState.Downloading -> state.release
        is AppUpdateState.Verifying -> state.release
        is AppUpdateState.NeedsInstallPermission -> state.release
        is AppUpdateState.Installing -> state.release
        is AppUpdateState.Failed -> state.release
        else -> null
    } ?: return
    val dismissible = state is AppUpdateState.Available || state is AppUpdateState.Failed ||
        state is AppUpdateState.NeedsInstallPermission
    if (dismissible && release.versionCode == deferredCode) return
    val later = { onLater(release.versionCode) }
    val focus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = later,
        properties = DialogProperties(dismissOnBackPress = dismissible, dismissOnClickOutside = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Panel,
            border = BorderStroke(1.dp, Lime.copy(alpha = 0.35f))
        ) {
            Column(
                Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Refresh, null, tint = Lime, modifier = Modifier.size(22.dp))
                    Label(tr("App update", "تحديث التطبيق"), 15, Lime, FontWeight.Bold)
                }
                AppUpdateSection(state, onStart, onCancel, onOpenPermission, gateFocus = focus)
                if (dismissible) {
                    Action(tr("Later", "لاحقاً"), Modifier.fillMaxWidth(), onClick = later)
                }
                if (LocalTv.current && (dismissible || state is AppUpdateState.Downloading)) {
                    LaunchedEffect(state::class) { focus.requestFocus() }
                }
            }
        }
    }
}

@Composable
private fun AppUpdateSection(
    state: AppUpdateState,
    onStart: (AppRelease) -> Unit,
    onCancel: () -> Unit,
    onOpenPermission: () -> Unit,
    onCheck: (() -> Unit)? = null,
    gateFocus: FocusRequester? = null
) {
    val ar = LocalArabic.current
    val actionModifier = Modifier.fillMaxWidth().then(
        if (gateFocus != null) Modifier.focusRequester(gateFocus) else Modifier
    )
    if (gateFocus == null) Label(tr("App updates", "تحديثات التطبيق"), 12, Muted, FontWeight.Bold)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Navy,
        border = BorderStroke(
            1.dp,
            if (state is AppUpdateState.Available) Lime.copy(alpha = 0.35f) else White.copy(alpha = 0.08f)
        )
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Label("AnaShot", 15, White, FontWeight.Bold)
                SourceBadgePill("v${BuildConfig.VERSION_NAME}", highlighted = true)
            }
            when (state) {
                is AppUpdateState.Idle -> Unit
                is AppUpdateState.UpToDate -> {
                    Label(tr("You have the latest app version", "لديك أحدث إصدار من التطبيق"), 12, Muted)
                }
                is AppUpdateState.Checking -> {
                    Label(tr("Checking for app updates…", "جارٍ البحث عن تحديثات التطبيق…"), 12, Lime)
                }
                is AppUpdateState.Available -> {
                    val rel = state.release
                    Label(
                        tr(
                            "Version ${rel.versionName} is ready (${formatBytes(rel.sizeBytes)})",
                            "الإصدار ${rel.versionName} جاهز (${formatBytes(rel.sizeBytes)})"
                        ),
                        13,
                        Lime,
                        FontWeight.SemiBold
                    )
                    val note = rel.notes(ar)
                    if (note.isNotBlank()) Label(note, 13, Muted, lines = 12)
                    Action(
                        tr("Update to v${rel.versionName}", "التحديث إلى v${rel.versionName}"),
                        actionModifier,
                        primary = true
                    ) { onStart(rel) }
                }
                is AppUpdateState.Downloading -> {
                    Label(
                        tr(
                            "Downloading… ${state.percent}% (${formatBytes(state.downloadedBytes)} / ${formatBytes(state.totalBytes)})",
                            "جارٍ التحميل… ${state.percent}% (${formatBytes(state.downloadedBytes)} / ${formatBytes(state.totalBytes)})"
                        ),
                        13,
                        White
                    )
                    LinearProgressIndicator(
                        progress = { state.percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = Lime,
                        trackColor = White.copy(alpha = 0.12f)
                    )
                    Action(tr("Cancel download", "إلغاء التحميل"), actionModifier) { onCancel() }
                }
                is AppUpdateState.Verifying -> {
                    Label(tr("Verifying update integrity & signature…", "جارٍ التحقق من سلامة وتوقيع التحديث…"), 13, Lime)
                }
                is AppUpdateState.NeedsInstallPermission -> {
                    Label(
                        tr(
                            "Enable \"Install unknown apps\" for AnaShot, then return here to finish installing.",
                            "فعّل \"تثبيت التطبيقات غير المعروفة\" لتطبيق AnaShot ثم عد هنا لإكمال التثبيت."
                        ),
                        12,
                        White,
                        lines = 3
                    )
                    Action(tr("Open permission settings", "فتح إعدادات الإذن"), actionModifier, primary = true) {
                        onOpenPermission()
                    }
                }
                is AppUpdateState.Installing -> {
                    Label(tr("Confirm the update in Android's installer dialog…", "أكّد التحديث في نافذة أندرويد…"), 13, Lime)
                }
                is AppUpdateState.Failed -> {
                    Label(if (ar) state.messageAr else state.messageEn, 13, Coral, lines = 3)
                    state.release?.let { rel ->
                        Action(tr("Retry update", "إعادة المحاولة"), actionModifier, primary = true) {
                            onStart(rel)
                        }
                    }
                }
            }
            if (onCheck != null && (state is AppUpdateState.Idle || state is AppUpdateState.UpToDate ||
                    (state is AppUpdateState.Failed && state.release == null))) {
                Action(tr("Check for app updates", "التحقق من تحديثات التطبيق"), actionModifier, onClick = onCheck)
            }
        }
    }
}

@Composable
private fun ProviderInfo(report: Report, busy: Boolean, modifier: Modifier, refresh: () -> Unit) {
    Label(tr("Provider updates", "تحديثات المصادر"), 12, Muted, FontWeight.Bold)
    val status = when {
        busy -> tr("Checking for updates…", "جارٍ البحث عن تحديثات…")
        report.message == "Catalog unavailable" -> tr("Offline — using saved providers", "دون اتصال — استخدام المصادر المحفوظة")
        report.updated && report.revision > 0L ->
            tr("Updated to Catalog ${report.revision}", "تم التحديث إلى الكتالوج ${report.revision}")
        report.message == "Up to date" -> tr("All providers are up to date", "جميع المصادر محدّثة")
        report.message.startsWith("Catalog ") && report.message.endsWith(" ready") ->
            tr("All providers are up to date", "جميع المصادر محدّثة")
        report.message == "Newer bundled catalog" ->
            tr("Using bundled catalog ${report.revision}", "استخدام الكتالوج المرفق ${report.revision}")
        report.message == "Saved providers" -> tr("Providers ready", "المصادر جاهزة")
        else -> tr("Could not check updates right now", "تعذر التحقق من التحديثات حالياً")
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Navy,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Label(status, 13, if (report.updated) Lime else White, FontWeight.Bold, modifier = Modifier.weight(1f), lines = 2)
                if (report.revision > 0L) {
                    SourceBadgePill("Catalog ${report.revision}")
                }
            }
            if (report.installed.isNotEmpty()) {
                Label(
                    report.installed.joinToString(" · ") { "${it.entry.name} v${it.entry.version}" },
                    12,
                    Muted,
                    lines = 2
                )
            }
            Action(
                text = tr("Check for updates", "البحث عن تحديثات"),
                modifier = modifier,
                icon = { Icon(Icons.Default.Refresh, null, Modifier.size(17.dp), tint = it) },
                onClick = refresh
            )
        }
    }
}

@Composable
internal fun ProviderPage(report: Report, busy: Boolean, refresh: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(
        Modifier
            .fillMaxSize()
            .background(Navy)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Brand()
        ProviderInfo(report, busy, Modifier.focusRequester(focus), refresh)
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

private data class ProviderSourceRow(
    val best: Broadcast,
    val mirrorCount: Int,
    val qualities: List<String>
)

@Composable
internal fun WebWatchActions(game: Fixture, firstFocus: FocusRequester? = null) {
    val context = LocalContext.current
    val unavailable = tr("No browser available", "لا يوجد متصفح متاح")
    game.webBroadcasts.forEachIndexed { index, link ->
        Action(
            text = tr("Watch on ${link.providerName} ↗", "شاهد على ${link.providerName} ↗"),
            modifier = Modifier.fillMaxWidth().then(
                if (index == 0 && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier
            ),
            primary = firstFocus != null && index == 0
        ) {
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link.url))
            try {
                context.startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(context, unavailable, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
internal fun BroadcastPanel(
    game: Fixture,
    current: Broadcast?,
    dismiss: () -> Unit,
    channelsLoading: Boolean = false,
    onOpenStats: (() -> Unit)? = null,
    choose: (Broadcast, Variant?) -> Unit
) {
    val ar = LocalArabic.current
    val prefs = LocalContext.current.preferences
    val providerRows = remember(game.broadcasts) {
        game.broadcasts
            .groupBy { it.source.entry.id }
            .values
            .map { group ->
                val best = group.maxBy { it.qualityRank }
                val quals = group.mapNotNull { it.qualityLabel }.distinct()
                ProviderSourceRow(best = best, mirrorCount = group.size, qualities = quals)
            }
    }
    val activeProviderId = current?.source?.entry?.id
        ?: prefs.getString("provider", null)?.takeIf { pid -> providerRows.any { it.best.source.entry.id == pid } }
        ?: providerRows.firstOrNull()?.best?.source?.entry?.id
    val focus = remember { FocusRequester() }

    Sheet(tr("Choose source", "اختر المصدر"), dismiss) {
        // Context card (Match or Channel)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (game.isChannel) {
                    ChannelLogo(game.logoUrl ?: game.homeLogo, game.channel.orEmpty(), 44.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Label(game.channel.orEmpty(), 15, White, FontWeight.Bold)
                        if (!game.group.isNullOrBlank()) Label(game.group!!, 12, Muted)
                    }
                } else {
                    TeamCrest(game.homeLogo, game.homeMark, game.match.home.name, 34.dp)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Label("${game.home(ar)}  ${game.score(ar)}  ${game.away(ar)}", 14, White, FontWeight.Bold, center = true, lines = 2)
                        val meta = listOfNotNull(
                            if (game.live) tr("LIVE", "مباشر") else game.match.kickoffUtc?.let { timeString(it, "HH:mm", ar) },
                            game.broadcastChannel,
                            game.commentary
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) Label(meta, 11, if (game.live) Coral else Lime, FontWeight.SemiBold, center = true)
                    }
                    TeamCrest(game.awayLogo, game.awayMark, game.match.away.name, 34.dp)
                }
            }
        }

        if (onOpenStats != null) {
            Action(
                text = tr("Match Center · Lineups & stats", "مركز المباراة · التشكيلة والإحصائيات"),
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(Icons.Default.QueryStats, null, Modifier.size(18.dp), tint = it) },
                onClick = onOpenStats
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(
                tr("Available sources (${providerRows.size + game.webBroadcasts.size})", "المصادر المتاحة (${providerRows.size + game.webBroadcasts.size})"),
                12,
                Muted,
                FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (channelsLoading) {
                Label(tr("Finding more…", "جارٍ البحث…"), 11, Lime, FontWeight.SemiBold)
            }
        }

        WebWatchActions(game)
        for (row in providerRows) {
            val option = row.best
            val selected = option.source.entry.id == activeProviderId
            val cardShape = RoundedCornerShape(16.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(if (selected) Modifier.focusRequester(focus) else Modifier)
                    .border(
                        1.dp,
                        if (selected) Lime else White.copy(alpha = 0.10f),
                        cardShape
                    )
                    .action(
                        shape = cardShape,
                        fill = if (selected) Lime.copy(alpha = 0.13f) else Navy
                    ) {
                        prefs.edit().putString("provider", option.source.entry.id).apply()
                        choose(option, null)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .background(if (selected) Lime else White.copy(alpha = 0.08f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (selected) Icons.Default.Check else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = if (selected) Navy else White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Label(
                            option.source.entry.name,
                            15,
                            if (selected) Lime else White,
                            FontWeight.Bold
                        )
                        val sub = when {
                            row.qualities.size > 1 -> row.qualities.joinToString(" · ")
                            row.mirrorCount > 1 -> tr("${row.mirrorCount} backup streams", "${row.mirrorCount} روابط بث")
                            else -> tr("Auto failover ready", "تبديل تلقائي عند الانقطاع")
                        }
                        Label(sub, 11, Muted)
                    }
                    QualityBadgePill(option.qualityLabel)
                }
            }
        }
        if (LocalTv.current) LaunchedEffect(activeProviderId) { runCatching { focus.requestFocus() } }
    }
}

internal fun Variant.title() = listOfNotNull(quality, commentary).filter(String::isNotBlank).joinToString("  ·  ")
