package app.anashot

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.anashot.api.ConfigurableFeed
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun Sheet(title: String, dismiss: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    val tv = LocalTv.current
    val shape = if (tv) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val content: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxSize()
                .background(Navy.copy(alpha = 0.6f)),
            contentAlignment = if (tv) Alignment.CenterEnd else Alignment.BottomCenter
        ) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            Box(
                Modifier
                    .then(
                        if (tv) Modifier.fillMaxHeight()
                        else Modifier
                            .windowInsetsPadding(
                                WindowInsets.statusBars.union(WindowInsets.displayCutout)
                                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                            )
                            .padding(top = 24.dp)
                    ),
                contentAlignment = if (tv) Alignment.CenterEnd else Alignment.BottomCenter
            ) {
                Column(
                    Modifier
                        .then(
                            if (tv) Modifier.fillMaxHeight().width(390.dp)
                            else Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 180.dp)
                        )
                        .background(Panel, shape)
                        .border(1.dp, White.copy(alpha = 0.09f), shape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .then(if (tv) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp)
                        .padding(top = if (tv) 20.dp else 12.dp, bottom = 20.dp)
                        .then(
                            if (tv) Modifier
                            else Modifier.windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.ime)
                                    .only(WindowInsetsSides.Bottom)
                            )
                        ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (!tv) {
                        Box(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(36.dp)
                                .height(4.dp)
                                .background(White.copy(alpha = 0.22f), Pill)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(title, 21, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Box(Modifier.size(44.dp).action(click = dismiss), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Close, tr("Close", "إغلاق"), tint = White)
                        }
                    }
                    body()
                }
            }
        }
    }
    if (tv) {
        // Modal Dialog traps D-pad focus inside the side panel and restores focus to the caller card on Back.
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
    val focus = remember { FocusRequester() }
    Sheet(tr("Settings", "الإعدادات"), dismiss) {
        Label(tr("Language", "اللغة"), 14, Muted)
        Action(
            tr("العربية", "English"),
            Modifier.fillMaxWidth().focusRequester(focus),
            icon = { Icon(Icons.Default.Language, null, Modifier.size(18.dp), tint = it) },
            onClick = language
        )
        if (LocalTv.current) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

        Label(tr("Match schedule", "جدول المباريات"), 14, Muted)
        Label(
            tr(
                "Pick your main match list. Opening any match still shows all available providers.",
                "اختر القائمة الأساسية للمباريات. عند فتح أي مباراة ستظهر جميع المصادر الناقلة."
            ),
            12,
            Muted,
            lines = 3
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val scheduleOptions = listOf(
                "yacine" to "YacineTV",
                "oscar" to "OS TV",
                "genraltv" to "GENRAL TV",
                "all" to tr("All", "الكل")
            )
            scheduleOptions.forEach { (id, label) ->
                FilterChipPill(label = label, selected = scheduleSource == id, compact = true) {
                    onScheduleSourceChange(id)
                }
            }
        }

        Label(tr("Providers", "المصادر"), 14, Muted)
        for ((entry, provider) in report.installed) {
            val enabled = entry.id !in disabled
            val url = urls[entry.id].orEmpty()
            val configurable = provider is ConfigurableFeed
            val statusText = when {
                !enabled -> tr("Off", "متوقف")
                url.isNotBlank() -> tr("Custom link", "رابط مخصص")
                else -> tr("Active", "نشط")
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Navy,
                border = BorderStroke(1.dp, if (enabled) Lime.copy(alpha = 0.22f) else White.copy(alpha = 0.08f))
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Label(entry.name, 16, White, FontWeight.Bold)
                            Label(statusText, 12, if (enabled) Lime else Muted)
                        }
                        Action(if (enabled) tr("On", "مفعّل") else tr("Off", "متوقف"), primary = enabled) {
                            toggle(entry.id)
                        }
                    }
                    if (configurable) {
                        var editing by remember(entry.id) { mutableStateOf(false) }
                        if (!editing) {
                            Action(
                                if (url.isNotBlank()) tr("Edit custom link", "تعديل الرابط المخصص")
                                else tr("Custom link", "رابط مخصص"),
                                Modifier.fillMaxWidth()
                            ) { editing = true }
                        } else {
                            var text by remember(url) { mutableStateOf(url) }
                            val parsed = text.trim().toHttpUrlOrNull()
                            val valid = parsed != null && parsed.isHttps && parsed.username.isEmpty() &&
                                parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null
                            Label(
                                tr(
                                    "Optional HTTPS link. Leave blank to use the default address.",
                                    "رابط HTTPS اختياري. اتركه فارغاً لاستخدام العنوان الافتراضي."
                                ),
                                13,
                                Muted,
                                lines = 3
                            )
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Label("https://", 14, Muted) },
                                isError = text.isNotBlank() && !valid,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = White,
                                    unfocusedTextColor = White,
                                    cursorColor = Lime,
                                    focusedBorderColor = Lime,
                                    unfocusedBorderColor = White.copy(alpha = 0.18f)
                                )
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (valid || text.isBlank()) {
                                    Action(tr("Save", "حفظ"), primary = true) {
                                        save(entry.id, text.trim().trimEnd('/'))
                                        editing = false
                                    }
                                }
                                Action(tr("Cancel", "إلغاء")) { editing = false }
                            }
                        }
                    }
                }
            }
        }
        AppUpdateSection(
            state = appUpdateState,
            onStart = onStartAppUpdate,
            onCancel = onCancelAppUpdate,
            onOpenPermission = onOpenInstallPermission
        )
        ProviderInfo(report, busy, Modifier.fillMaxWidth(), refresh)
    }
}

@Composable
internal fun AppUpdateBanner(
    state: AppUpdateState,
    dismissedCode: Long,
    sidePad: androidx.compose.ui.unit.Dp,
    onStart: (AppRelease) -> Unit,
    onCancel: () -> Unit,
    onOpenPermission: () -> Unit,
    onDismiss: (Long) -> Unit
) {
    val ar = LocalArabic.current
    val visible = when (state) {
        is AppUpdateState.Available -> state.release.versionCode != dismissedCode
        is AppUpdateState.Downloading,
        is AppUpdateState.Verifying,
        is AppUpdateState.NeedsInstallPermission,
        is AppUpdateState.Installing -> true
        is AppUpdateState.Failed -> state.release != null
        else -> false
    }
    if (!visible) return

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = sidePad, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = Panel,
        border = BorderStroke(1.dp, Lime.copy(alpha = 0.35f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (state) {
                is AppUpdateState.Available -> {
                    val rel = state.release
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Label(
                                tr(
                                    "AnaShot ${rel.versionName} available · ${formatBytes(rel.sizeBytes)}",
                                    "تحديث AnaShot ${rel.versionName} متاح · ${formatBytes(rel.sizeBytes)}"
                                ),
                                13,
                                White,
                                FontWeight.Bold
                            )
                            val note = rel.notes(ar)
                            if (note.isNotBlank()) Label(note, 11, Muted, lines = 2)
                        }
                        Action(tr("Update", "تحديث"), primary = true) { onStart(rel) }
                        Box(
                            Modifier.size(34.dp).action { onDismiss(rel.versionCode) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Close, tr("Dismiss", "إخفاء"), tint = Muted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                is AppUpdateState.Downloading -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Label(
                                tr(
                                    "Downloading AnaShot ${state.release.versionName}… ${state.percent}%",
                                    "جارٍ تحميل AnaShot ${state.release.versionName}… ${state.percent}%"
                                ),
                                13,
                                White,
                                FontWeight.Bold
                            )
                            LinearProgressIndicator(
                                progress = { state.percent / 100f },
                                modifier = Modifier.fillMaxWidth().height(5.dp),
                                color = Lime,
                                trackColor = White.copy(alpha = 0.12f)
                            )
                        }
                        Action(tr("Cancel", "إلغاء")) { onCancel() }
                    }
                }
                is AppUpdateState.Verifying -> {
                    Label(
                        tr("Verifying update signature…", "جارٍ التحقق من سلامة التحديث…"),
                        13,
                        Lime,
                        FontWeight.SemiBold
                    )
                }
                is AppUpdateState.NeedsInstallPermission -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Label(
                            tr(
                                "Allow AnaShot to install updates in Settings, then return here.",
                                "اسمح لتطبيق AnaShot بتثبيت التحديثات من الإعدادات ثم عد إلى هنا."
                            ),
                            12,
                            White,
                            lines = 2,
                            modifier = Modifier.weight(1f)
                        )
                        Action(tr("Allow", "سماح"), primary = true) { onOpenPermission() }
                    }
                }
                is AppUpdateState.Installing -> {
                    Label(
                        tr("Opening Android installer…", "جارٍ فتح مثبت أندرويد…"),
                        13,
                        Lime,
                        FontWeight.SemiBold
                    )
                }
                is AppUpdateState.Failed -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Label(
                            if (ar) state.messageAr else state.messageEn,
                            12,
                            Coral,
                            lines = 2,
                            modifier = Modifier.weight(1f)
                        )
                        state.release?.let { rel ->
                            Action(tr("Retry", "إعادة"), primary = true) { onStart(rel) }
                        }
                    }
                }
                else -> {}
            }
        }
    }
}

@Composable
private fun AppUpdateSection(
    state: AppUpdateState,
    onStart: (AppRelease) -> Unit,
    onCancel: () -> Unit,
    onOpenPermission: () -> Unit
) {
    val ar = LocalArabic.current
    Label(tr("App updates", "تحديثات التطبيق"), 14, Muted)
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
            Label("AnaShot v${BuildConfig.VERSION_NAME}", 15, White, FontWeight.Bold)
            when (state) {
                is AppUpdateState.Idle, is AppUpdateState.UpToDate -> {
                    Label(tr("You have the latest app version", "لديك أحدث إصدار من التطبيق"), 13, Muted)
                }
                is AppUpdateState.Checking -> {
                    Label(tr("Checking for app updates…", "جارٍ البحث عن تحديثات التطبيق…"), 13, Lime)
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
                    if (note.isNotBlank()) Label(note, 12, Muted, lines = 3)
                    Action(
                        tr("Update to v${rel.versionName}", "التحديث إلى v${rel.versionName}"),
                        Modifier.fillMaxWidth(),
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
                    Action(tr("Cancel download", "إلغاء التحميل"), Modifier.fillMaxWidth()) { onCancel() }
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
                    Action(tr("Open permission settings", "فتح إعدادات الإذن"), Modifier.fillMaxWidth(), primary = true) {
                        onOpenPermission()
                    }
                }
                is AppUpdateState.Installing -> {
                    Label(tr("Confirm the update in Android's installer dialog…", "أكّد التحديث في نافذة أندرويد…"), 13, Lime)
                }
                is AppUpdateState.Failed -> {
                    Label(if (ar) state.messageAr else state.messageEn, 13, Coral, lines = 3)
                    state.release?.let { rel ->
                        Action(tr("Retry update", "إعادة المحاولة"), Modifier.fillMaxWidth(), primary = true) {
                            onStart(rel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderInfo(report: Report, busy: Boolean, modifier: Modifier, refresh: () -> Unit) {
    Label(tr("Provider updates", "تحديثات المصادر"), 14, Muted)
    val status = when {
        busy -> tr("Checking for updates…", "جارٍ البحث عن تحديثات…")
        report.message == "Catalog unavailable" -> tr("Offline — using saved providers", "دون اتصال — استخدام المصادر المحفوظة")
        report.message == "Up to date" -> tr("All providers are up to date", "جميع المصادر محدّثة")
        report.message.startsWith("Catalog ") && report.message.endsWith(" ready") ->
            tr("All providers are up to date", "جميع المصادر محدّثة")
        report.message == "Saved providers" -> tr("Providers ready", "المصادر جاهزة")
        else -> tr("Could not check updates right now", "تعذر التحقق من التحديثات حالياً")
    }
    Label(status, 14, White, lines = 3)
    Action(tr("Check for updates", "البحث عن تحديثات"), modifier, onClick = refresh)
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

@Composable
internal fun BroadcastPanel(
    game: Fixture,
    current: Broadcast?,
    dismiss: () -> Unit,
    selection: Selection? = null,
    channelsLoading: Boolean = false,
    choose: (Broadcast, Variant?) -> Unit
) {
    val ar = LocalArabic.current
    val prefs = LocalContext.current.preferences
    // Deduplicate to one clean row per provider, selecting each provider's highest quality broadcast.
    val providerOptions = remember(game.broadcasts) {
        game.broadcasts
            .groupBy { it.source.entry.id }
            .values
            .map { group -> group.maxBy { it.qualityRank } }
    }
    val activeProviderId = current?.source?.entry?.id
        ?: prefs.getString("provider", null)?.takeIf { pid -> providerOptions.any { it.source.entry.id == pid } }
        ?: providerOptions.firstOrNull()?.source?.entry?.id
    val focus = remember { FocusRequester() }
    Sheet(tr("Choose provider", "اختر المصدر"), dismiss) {
        if (!game.isChannel && (game.home(ar).isNotBlank() || !game.broadcastChannel.isNullOrBlank())) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Navy,
                border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (game.home(ar).isNotBlank() && game.away(ar).isNotBlank()) {
                        Label("${game.home(ar)}  ${game.score(ar)}  ${game.away(ar)}", 14, White, FontWeight.Bold)
                    }
                    val meta = listOfNotNull(
                        if (!game.live) game.match.kickoffUtc?.let { timeString(it, "HH:mm", ar) } else null,
                        game.broadcastChannel,
                        game.commentary
                    ).joinToString("  ·  ")
                    if (meta.isNotBlank()) Label(meta, 12, Lime)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(
                tr("Providers (${providerOptions.size})", "المصادر (${providerOptions.size})"),
                13,
                Muted,
                modifier = Modifier.weight(1f)
            )
            if (channelsLoading) {
                Label(tr("Finding more…", "جارٍ البحث…"), 12, Lime)
            }
        }
        for (option in providerOptions) {
            val selected = option.source.entry.id == activeProviderId
            val buttonLabel = listOfNotNull(option.source.entry.name, option.qualityLabel).joinToString(" · ")
            Action(
                text = buttonLabel,
                modifier = Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(focus) else Modifier),
                primary = selected,
                icon = if (selected) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = it) }) else null
            ) {
                prefs.edit().putString("provider", option.source.entry.id).apply()
                choose(option, null)
            }
        }
        if (LocalTv.current) LaunchedEffect(activeProviderId) { runCatching { focus.requestFocus() } }
    }
}

internal fun Variant.title() = listOfNotNull(quality, commentary).filter(String::isNotBlank).joinToString("  ·  ")
