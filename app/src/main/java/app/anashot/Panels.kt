package app.anashot

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import app.anashot.api.ConfigurableFeed
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun Sheet(title: String, dismiss: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    val tv = LocalTv.current
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = if(tv) Alignment.CenterEnd else Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            Column(Modifier.then(if(tv) Modifier.fillMaxHeight().width(370.dp) else
                Modifier.widthIn(max=550.dp).fillMaxWidth().heightIn(min=200.dp))
                .background(Panel, if(tv) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart=24.dp,topEnd=24.dp))
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=20.dp),
                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(title, 22, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Box(Modifier.size(48.dp).action(click = dismiss),contentAlignment=Alignment.Center) {
                        Icon(Icons.Default.Close,tr("Close","إغلاق"),tint=White)
                    }
                }
                body()
            }
        }
    }
}

@Composable
internal fun SettingsPanel(
    report: Report, busy: Boolean, refresh: () -> Unit,
    language: () -> Unit, dismiss: () -> Unit,
    urls: Map<String, String>, save: (String, String) -> Unit,
    disabled: Set<String>, toggle: (String) -> Unit
) {
    val focus = remember { FocusRequester() }
    Sheet(tr("Settings","الإعدادات"), dismiss) {
        Label(tr("Language","اللغة"), 15, Muted)
        Action(tr("العربية", "English"), Modifier.fillMaxWidth().focusRequester(focus), onClick=language)
        if (LocalTv.current) LaunchedEffect(Unit) { focus.requestFocus() }
        Label(tr("Extensions", "الإضافات"), 15, Muted)
        for ((entry, provider) in report.installed) {
            val enabled = entry.id !in disabled
            val url = urls[entry.id].orEmpty()
            val configurable = provider is ConfigurableFeed
            val needsSetup = configurable && url.isBlank() && !BuildConfig.LAB
            Column(Modifier.fillMaxWidth().background(Navy, RoundedCornerShape(16.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label(entry.name, 17, White, FontWeight.Bold)
                        Label(if (needsSetup) tr("Feed URL required", "يلزم رابط المصدر")
                            else "v${entry.version}", 13, if (needsSetup) Coral else Muted)
                    }
                    Action(if (enabled) tr("On", "مفعّل") else tr("Off", "متوقف"), primary = enabled) {
                        toggle(entry.id)
                    }
                }
                if (configurable) {
                    var editing by remember(entry.id) { mutableStateOf(false) }
                    if (!editing) {
                        Action(tr("Configure", "إعداد المصدر"), Modifier.fillMaxWidth()) { editing = true }
                    } else {
                        var text by remember(url) { mutableStateOf(url) }
                        val parsed = text.trim().toHttpUrlOrNull()
                        val valid = parsed != null && parsed.isHttps && parsed.username.isEmpty() &&
                            parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null
                        Label(tr("Enter the HTTPS base URL of a compatible feed. Leave blank to reset.",
                            "أدخل رابط HTTPS الأساسي لمصدر متوافق. اتركه فارغاً لإعادة الضبط."), 14, Muted, lines=4)
                        OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Label("https://", 15, Muted) },
                            isError = text.isNotBlank() && !valid,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = White,
                                unfocusedTextColor = White, cursorColor = Lime, focusedBorderColor = Lime))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (valid || text.isBlank()) Action(tr("Save", "حفظ"), primary = true) {
                                save(entry.id, text.trim().trimEnd('/'))
                                editing = false
                            }
                            Action(tr("Cancel", "إلغاء")) { editing = false }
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
    Label(tr("Provider updates", "تحديثات المصادر"), 15, Muted)
    val status = when {
        busy -> tr("Checking for updates…", "جارٍ البحث عن تحديثات…")
        report.message == "Catalog unavailable" -> tr("Catalog unavailable", "الفهرس غير متاح")
        report.message == "Up to date" -> tr("Up to date", "المصادر محدثة")
        report.message.startsWith("Catalog ") && report.message.endsWith(" ready") ->
            tr(report.message, "الفهرس جاهز")
        else -> tr(report.message, "تعذر تحديث بعض المصادر")
    }
    Label(status, 15, lines=3)
    if (BuildConfig.LAB) report.installed.forEach { Label("${it.entry.name}  ·  v${it.entry.version}", 15, Lime) }
    Action(tr("Check for updates", "البحث عن تحديثات"), modifier, onClick=refresh)
}

@Composable
internal fun ProviderPage(report: Report, busy: Boolean, refresh: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().background(Navy).windowInsetsPadding(WindowInsets.safeDrawing)
        .verticalScroll(rememberScrollState()).padding(36.dp),
        horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(18.dp)) {
        Brand()
        ProviderInfo(report, busy, Modifier.focusRequester(focus), refresh)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
internal fun BroadcastPanel(game: Fixture, current: Broadcast?, dismiss: () -> Unit,
                            selection: Selection? = null, choose: (Broadcast) -> Unit) {
    val prefs = LocalContext.current.preferences
    val active = current ?: game.broadcasts.firstOrNull {
        it.source.entry.id == prefs.getString("provider", null)
    } ?: game.broadcasts.first()
    val focus = remember { FocusRequester() }
    Sheet(tr("Choose source", "اختر المصدر"), dismiss) {
        for (option in game.broadcasts) {
            val selected = active == option
            Action(option.source.entry.name, Modifier.fillMaxWidth().then(
                if (selected) Modifier.focusRequester(focus) else Modifier), primary = selected) {
                prefs.edit().putString("provider", option.source.entry.id).apply()
                choose(option)
            }
        }
        if (selection != null && selection.variants.size > 1 && current != null) {
            Label(tr("Quality and commentary", "الجودة والتعليق"), 15, Muted)
            for (variant in selection.variants) {
                Action(variant.title().ifBlank { tr("Auto", "تلقائي") }, Modifier.fillMaxWidth(),
                    primary = selection.stream.variant == variant) {
                    prefs.edit().putString("quality", variant.quality)
                        .putString("commentary", variant.commentary).apply()
                    choose(current)
                }
            }
        }
        if (LocalTv.current) LaunchedEffect(active) { focus.requestFocus() }
    }
}


internal fun Variant.title() = listOfNotNull(quality, commentary).filter(String::isNotBlank).joinToString("  ·  ")
