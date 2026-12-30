package app.anashot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.*
import java.util.Locale

private data class Choice(val name: String, val group: Tracks.Group, val index: Int)

private fun Tracks.choices(type: Int, locale: Locale) = groups.filter { it.type == type }
    .flatMap { group ->
        (0 until group.length).filter { group.isTrackSupported(it) }.map { index ->
            val format = group.getTrackFormat(index)
            val title = if (type == C.TRACK_TYPE_VIDEO && format.height > 0) {
                listOfNotNull("${format.height}p", format.frameRate.takeIf { it >= 48 }?.let { "${it.toInt()} fps" })
                    .joinToString("  ·  ")
            } else {
                format.label
                    ?: format.language?.let { Locale.forLanguageTag(it).getDisplayLanguage(locale) }
                    ?: "#${index + 1}"
            }
            Choice(title, group, index)
        }
    }.distinctBy { it.name }

@Composable
internal fun PlayerSettings(
    player: Player,
    resize: Int,
    cycleSize: () -> Unit,
    pip: (() -> Unit)?,
    dismiss: () -> Unit
) {
    val focus = remember { FocusRequester() }
    val ar = LocalArabic.current
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(value: Tracks) { tracks = value }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val full = Modifier.fillMaxWidth()
    Sheet(tr("Playback & tracks", "التشغيل والمسارات"), dismiss) {
        val size = when (resize) {
            1 -> tr("Zoom", "تكبير")
            2 -> tr("Stretch", "تمديد")
            else -> tr("Fit", "احتواء")
        }
        Action(
            text = tr("Screen  ·  ", "الشاشة  ·  ") + size,
            modifier = full.focusRequester(focus),
            icon = { Icon(Icons.Default.AspectRatio, null, Modifier.size(18.dp), tint = it) },
            onClick = cycleSize
        )
        if (LocalTv.current) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        if (pip != null) {
            Action(
                text = tr("Picture in picture", "صورة داخل صورة"),
                modifier = full,
                icon = { Icon(Icons.Default.PictureInPictureAlt, null, Modifier.size(18.dp), tint = it) },
                onClick = pip
            )
        }
        for (type in listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_TEXT)) {
            val choices = tracks.choices(type, if (ar) Locale("ar") else Locale.ENGLISH)
            if (choices.isEmpty()) continue
            val params = player.trackSelectionParameters
            fun select(choice: Choice?) {
                val builder = params.buildUpon().clearOverridesOfType(type)
                    .setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT && choice == null)
                if (choice != null) {
                    builder.setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, choice.index))
                }
                player.trackSelectionParameters = builder.build()
                dismiss()
            }
            Label(
                when (type) {
                    C.TRACK_TYPE_VIDEO -> tr("Video rendition", "دقة الفيديو")
                    C.TRACK_TYPE_AUDIO -> tr("Audio commentary", "المسار الصوتي")
                    else -> tr("Captions", "الترجمة")
                },
                12,
                Muted,
                FontWeight.Bold
            )
            val off = type == C.TRACK_TYPE_TEXT
            val automatic = if (off) choices.none { it.group.isTrackSelected(it.index) }
            else choices.none { params.overrides.containsKey(it.group.mediaTrackGroup) }
            if (choices.size > 1 || off) {
                Action(if (off) tr("Off", "إيقاف") else tr("Auto", "تلقائي"), full, primary = automatic, compact = true) {
                    select(null)
                }
            }
            for (choice in choices) {
                val selected = choice.group.isTrackSelected(choice.index)
                if (choices.size == 1 && !off) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, Lime.copy(alpha = 0.25f))
                    ) {
                        Label(
                            choice.name,
                            13,
                            Lime,
                            FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                } else {
                    Action(choice.name, full, primary = !automatic && selected, compact = true) { select(choice) }
                }
            }
        }
        if (!LocalTv.current) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Navy,
                border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
            ) {
                Label(
                    tr(
                        "Gestures: Hold screen for 2×–3× speed · Swipe left side for brightness, right side for volume · Double-tap sides to skip 10s.",
                        "الإيماءات: اضغط مطولاً للتسريع · اسحب يساراً للسطوع ويميناً للصوت · انقر مرتين للتقديم والترجيع ١٠ ثوانٍ."
                    ),
                    12,
                    Muted,
                    lines = 4,
                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                )
            }
        }
    }
}
