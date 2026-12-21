package app.anashot

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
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
internal fun Camera.title() = when(this) {
    Camera.WIDE -> tr("Stadium view", "منظر الملعب")
    Camera.CLOSE -> tr("Follow the ball","متابعة الكرة")
}

@Composable
internal fun CameraPanel(current: Camera?, dismiss: () -> Unit, select: (Camera) -> Unit) {
    val prefs = LocalContext.current.preferences
    val active = current ?: Camera.entries.find { it.name == prefs.getString("camera",null) } ?: Camera.WIDE
    val focus = remember { FocusRequester() }
    Sheet(tr("Choose source","اختر المصدر"), dismiss) {
        Label(tr("Simulated match  ·  Local HLS","مباراة تجريبية  ·  بث محلي"), 14, Muted)
        for (camera in Camera.entries) {
            val selected = active == camera
            Row(Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(focus) else Modifier)
                .action(RoundedCornerShape(14.dp), Navy) {
                    prefs.edit().putString("camera", camera.name).apply()
                    select(camera)
                }.padding(18.dp), verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(camera.title(), 17, if (selected) Lime else White, FontWeight.Bold)
                    Label(camera.quality,14, Muted)
                }
                if (selected) Icon(Icons.Default.Check,tr("Selected","المحدد"),tint=Lime)
            }
        }
        if (LocalTv.current) LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
internal fun SettingsPanel(
    mode: Preview, report: Report, busy: Boolean, refresh: () -> Unit,
    language: () -> Unit, dismiss: () -> Unit,
    disabled: Set<String>, toggle: (String) -> Unit, selectMode: (Preview) -> Unit
) {
    val focus = remember { FocusRequester() }
    Sheet(tr("Settings","الإعدادات"), dismiss) {
        Label(tr("Language","اللغة"), 15, Muted)
        Action(tr("العربية", "English"), Modifier.fillMaxWidth().focusRequester(focus), onClick=language)
        if (LocalTv.current) LaunchedEffect(Unit) { focus.requestFocus() }
        if (report.installed.isEmpty() && (BuildConfig.PILOT || BuildConfig.DEBUG)) {
            Label(tr("Preview schedule","معاينة الجدول"), 15, Muted)
            for (item in Preview.entries) {
                Action(when (item) {
                    Preview.MATCHES -> tr("Sample matches", "مباريات تجريبية")
                    Preview.EMPTY -> tr("Empty schedule", "جدول فارغ")
                    Preview.OFFLINE -> tr("Offline", "بدون اتصال")
                }, Modifier.fillMaxWidth(), primary=mode == item) { selectMode(item) }
            }
        }
        if (report.installed.isNotEmpty()) {
            Label(tr("Match providers", "مصادر المباريات"), 15, Muted)
            for ((entry) in report.installed) {
                val enabled = entry.id !in disabled
                Action(entry.name + if (enabled) tr("  ·  On", "  ·  مفعّل") else tr("  ·  Off", "  ·  متوقف"),
                    Modifier.fillMaxWidth(), primary = enabled) { toggle(entry.id) }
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
        report.message == "Catalog unavailable" && BuildConfig.PILOT && report.installed.isEmpty() ->
            tr("Test catalog offline. Sample matches still work.", "الفهرس التجريبي غير متصل. المباريات التجريبية متاحة.")
        report.message == "Catalog unavailable" -> tr("Catalog unavailable", "الفهرس غير متاح")
        report.message == "Up to date" -> tr("Up to date", "المصادر محدثة")
        report.message.startsWith("Catalog ") && report.message.endsWith(" ready") ->
            tr(report.message, "الفهرس جاهز")
        else -> tr(report.message, "تعذر تحديث بعض المصادر")
    }
    Label(status, 15, lines=3)
    report.installed.forEach { Label("${it.entry.name}  ·  v${it.entry.version}", 15, Lime) }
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
