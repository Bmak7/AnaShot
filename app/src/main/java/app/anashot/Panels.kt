package app.anashot

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Icon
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
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Navy.copy(alpha = 0.6f)),
            contentAlignment = if (tv) Alignment.CenterEnd else Alignment.BottomCenter
        ) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            Column(
                Modifier
                    .then(
                        if (tv) Modifier.fillMaxHeight().width(390.dp)
                        else Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 220.dp, max = 660.dp)
                    )
                    .background(
                        Panel,
                        if (tv) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                    )
                    .border(
                        1.dp,
                        White.copy(alpha = 0.09f),
                        if (tv) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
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

@Composable
internal fun SettingsPanel(
    report: Report,
    busy: Boolean,
    refresh: () -> Unit,
    language: () -> Unit,
    dismiss: () -> Unit,
    urls: Map<String, String>,
    save: (String, String) -> Unit,
    disabled: Set<String>,
    toggle: (String) -> Unit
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

        Label(tr("Providers", "المصادر"), 14, Muted)
        for ((entry, provider) in report.installed) {
            val enabled = entry.id !in disabled
            val url = urls[entry.id].orEmpty()
            val configurable = provider is ConfigurableFeed
            val statusText = when {
                !enabled -> tr("Disabled", "متوقف")
                url.isNotBlank() -> tr("Custom endpoint · v${entry.version}", "رابط مخصص · v${entry.version}")
                else -> tr("Auto discovery · v${entry.version}", "تحديث تلقائي · v${entry.version}")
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
                            Label(entry.name, 17, White, FontWeight.Bold)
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
                                if (url.isNotBlank()) tr("Edit endpoint override", "تعديل الرابط المخصص")
                                else tr("Configure", "إعداد متقدم"),
                                Modifier.fillMaxWidth()
                            ) { editing = true }
                        } else {
                            var text by remember(url) { mutableStateOf(url) }
                            val parsed = text.trim().toHttpUrlOrNull()
                            val valid = parsed != null && parsed.isHttps && parsed.username.isEmpty() &&
                                parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null
                            Label(
                                tr(
                                    "Optional: override the automatic API endpoint with a custom HTTPS base URL. Leave blank for automatic discovery.",
                                    "اختياري: استبدال الرابط التلقائي برابط HTTPS مخصص. اتركه فارغاً للاكتشاف التلقائي."
                                ),
                                13,
                                Muted,
                                lines = 4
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
        ProviderInfo(report, busy, Modifier.fillMaxWidth(), refresh)
    }
}

@Composable
private fun ProviderInfo(report: Report, busy: Boolean, modifier: Modifier, refresh: () -> Unit) {
    Label(tr("Automatic updates", "التحديثات التلقائية"), 14, Muted)
    val status = when {
        busy -> tr("Checking for provider updates…", "جارٍ البحث عن تحديثات المصادر…")
        report.message == "Catalog unavailable" -> tr("Using cached providers (GitHub offline)", "استخدام المصادر المخزنة")
        report.message == "Up to date" -> tr("All providers are up to date", "جميع المصادر محدثة")
        report.message.startsWith("Catalog ") && report.message.endsWith(" ready") ->
            tr(report.message, "المصادر جاهزة ومحدثة")
        report.message == "Saved providers" -> tr("Providers loaded", "تم تحميل المصادر")
        else -> tr(report.message, "تعذر تحديث بعض المصادر")
    }
    Label(status, 14, White, lines = 3)
    if (BuildConfig.LAB) report.installed.forEach { Label("${it.entry.name}  ·  v${it.entry.version}", 14, Lime) }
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
    choose: (Broadcast, Variant?) -> Unit
) {
    val prefs = LocalContext.current.preferences
    val active = current ?: game.broadcasts.firstOrNull {
        it.source.entry.id == prefs.getString("provider", null)
    } ?: game.broadcasts.first()
    val focus = remember { FocusRequester() }
    Sheet(tr("Choose source", "اختر المصدر"), dismiss) {
        Label(tr("Providers", "المصادر"), 13, Muted)
        for (option in game.broadcasts) {
            val selected = active == option
            Action(
                text = option.label ?: option.source.entry.name,
                modifier = Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(focus) else Modifier),
                primary = selected,
                icon = if (selected) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = it) }) else null
            ) {
                prefs.edit().putString("provider", option.source.entry.id).apply()
                choose(option, null)
            }
        }
        if (selection != null && selection.variants.size > 1 && current != null) {
            Label(tr("Streams & quality", "الجودة والتعليق"), 13, Muted)
            for (variant in selection.variants) {
                val isSelected = selection.stream.variant == variant
                Action(
                    text = variant.title().ifBlank { tr("Auto", "تلقائي") },
                    modifier = Modifier.fillMaxWidth(),
                    primary = isSelected,
                    icon = if (isSelected) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = it) }) else null
                ) {
                    choose(current, variant)
                }
            }
        }
        if (LocalTv.current) LaunchedEffect(active) { runCatching { focus.requestFocus() } }
    }
}

internal fun Variant.title() = listOfNotNull(quality, commentary).filter(String::isNotBlank).joinToString("  ·  ")
