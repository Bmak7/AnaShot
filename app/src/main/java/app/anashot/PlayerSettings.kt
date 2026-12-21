package app.anashot

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
    Sheet(tr("Playback", "التشغيل"), dismiss) {
        val size = when (resize) {
            1 -> tr("Zoom", "تكبير")
            2 -> tr("Stretch", "تمديد")
            else -> tr("Fit", "احتواء")
        }
        Action(tr("Screen  ·  ", "الشاشة  ·  ") + size, full.focusRequester(focus), onClick = cycleSize)
        if (LocalTv.current) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        if (pip != null) Action(tr("Picture in picture", "صورة داخل صورة"), full, onClick = pip)
        for (type in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)) {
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
                    C.TRACK_TYPE_VIDEO -> tr("Video quality", "جودة الفيديو")
                    C.TRACK_TYPE_AUDIO -> tr("Audio", "الصوت")
                    else -> tr("Captions", "الترجمة")
                },
                14,
                Muted
            )
            val off = type == C.TRACK_TYPE_TEXT
            val automatic = if (off) choices.none { it.group.isTrackSelected(it.index) }
            else choices.none { params.overrides.containsKey(it.group.mediaTrackGroup) }
            if (choices.size > 1 || off) {
                Action(if (off) tr("Off", "إيقاف") else tr("Auto", "تلقائي"), full, automatic) { select(null) }
            }
            for (choice in choices) {
                val selected = choice.group.isTrackSelected(choice.index)
                if (choices.size == 1 && !off) Label(choice.name, 16, Lime, modifier = Modifier.padding(bottom = 4.dp))
                else Action(choice.name, full, !automatic && selected) { select(choice) }
            }
        }
        if (!LocalTv.current) {
            Label(
                tr(
                    "Hold screen for 2× speed. Swipe vertically on left for brightness or right for volume. Double-tap sides to skip 10s.",
                    "اضغط مطولاً لتسريع ٢×. اسحب عمودياً على اليسار للسطوع أو اليمين للصوت. انقر مرتين للتقديم والترجيع ١٠ ثوانٍ."
                ),
                13,
                Muted,
                lines = 4
            )
        }
    }
}
