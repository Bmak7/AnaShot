package app.anashot.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.anashot.Broadcast
import app.anashot.api.Stream
import app.anashot.cleanStreamQuality
import app.anashot.streamQualityRank
import com.sun.jna.Native
import kotlinx.coroutines.delay
import java.awt.BorderLayout
import java.awt.Canvas
import java.awt.Frame
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.JFrame
import javax.swing.JWindow
import javax.swing.SwingUtilities
import javax.swing.Timer

internal data class ActivePlaybackSession(
    val title: String,
    val subtitle: String,
    val broadcasts: List<Broadcast>,
    val activeBroadcast: Broadcast,
    val resolvedStreams: List<Stream> = emptyList(),
    val activeStream: Stream? = null,
    val statusText: String? = null
)

private fun formatDurationDesktop(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
    else String.format("%d:%02d", m, s)
}

private enum class OpenPlayerSelector { NONE, PROVIDER, QUALITY }

private sealed interface QualityChoice {
    val label: String
    val rank: Int
    val selected: Boolean

    data class FromBroadcast(
        val broadcast: Broadcast,
        override val label: String,
        override val rank: Int,
        override val selected: Boolean
    ) : QualityChoice

    data class FromStream(
        val stream: Stream,
        override val label: String,
        override val rank: Int,
        override val selected: Boolean
    ) : QualityChoice
}

@Composable
internal fun DesktopPlayerOverlay(
    ownerWindow: Window,
    session: ActivePlaybackSession,
    player: DesktopMpvPlayer,
    fullscreen: Boolean,
    arabic: Boolean,
    onSelectBroadcast: (Broadcast) -> Unit,
    onSelectStream: (Stream) -> Unit,
    onAspectModeChanged: (DesktopAspectMode) -> Unit,
    onRetry: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onVolumeChanged: (Int) -> Unit,
    onClose: () -> Unit
) {
    val playerState by player.state.collectAsState()
    val density = LocalDensity.current.density
    var hudVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableStateOf(System.currentTimeMillis()) }
    var openSelector by remember { mutableStateOf(OpenPlayerSelector.NONE) }
    var playerBoxPos by remember { mutableStateOf(Offset.Zero) }
    var playerBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var ownerMinimized by remember { mutableStateOf(false) }

    // Keep latest callbacks/state accessible to ComposePanels inside floating JWindows
    val currentSession by rememberUpdatedState(session)
    val currentPlayerState by rememberUpdatedState(playerState)
    val currentFullscreen by rememberUpdatedState(fullscreen)
    val currentArabic by rememberUpdatedState(arabic)
    val currentOnSelectBroadcast by rememberUpdatedState(onSelectBroadcast)
    val currentOnSelectStream by rememberUpdatedState(onSelectStream)
    val currentOnAspectModeChanged by rememberUpdatedState(onAspectModeChanged)
    val currentOnRetry by rememberUpdatedState(onRetry)
    val currentOnToggleFullscreen by rememberUpdatedState(onToggleFullscreen)
    val currentOnVolumeChanged by rememberUpdatedState(onVolumeChanged)
    val currentOnClose by rememberUpdatedState(onClose)

    fun touchHud() {
        hudVisible = true
        lastInteraction = System.currentTimeMillis()
    }

    fun toggleHudFromVideoClick() {
        if (openSelector != OpenPlayerSelector.NONE) {
            openSelector = OpenPlayerSelector.NONE
            lastInteraction = System.currentTimeMillis()
        } else {
            hudVisible = !hudVisible
            if (hudVisible) lastInteraction = System.currentTimeMillis()
        }
    }

    // 3 coordinated native windows:
    // 1. videoWindow (owned by ownerWindow): 100% edge-to-edge native D3D11VA libmpv Canvas
    // 2. topOverlay (owned by videoWindow): floating translucent Top Bar ON TOP of video
    // 3. bottomOverlay (owned by videoWindow): floating translucent Bottom Bar ON TOP of video
    val nativeWindows = remember(ownerWindow, player) {
        val canvas = Canvas().apply {
            background = java.awt.Color.BLACK
            isFocusable = false
        }
        val videoWin = JWindow(ownerWindow).apply {
            background = java.awt.Color.BLACK
            contentPane.background = java.awt.Color.BLACK
            focusableWindowState = false
            layout = BorderLayout()
            add(canvas, BorderLayout.CENTER)
        }

        val navyAwt = java.awt.Color(7, 12, 18)
        val topPanel = ComposePanel().apply {
            isOpaque = true
            background = navyAwt
            setContent {
                FloatingTopHudBar(
                    session = currentSession,
                    playerState = currentPlayerState,
                    arabic = currentArabic,
                    onClose = { currentOnClose() }
                )
            }
        }
        val topWin = JWindow(videoWin).apply {
            focusableWindowState = false
            background = navyAwt
            contentPane.background = navyAwt
            runCatching { opacity = 0.78f }
            layout = BorderLayout()
            add(topPanel, BorderLayout.CENTER)
        }

        val bottomPanel = ComposePanel().apply {
            isOpaque = true
            background = navyAwt
            setContent {
                FloatingBottomHudBar(
                    session = currentSession,
                    player = player,
                    playerState = currentPlayerState,
                    fullscreen = currentFullscreen,
                    arabic = currentArabic,
                    openSelector = openSelector,
                    onOpenSelectorChange = {
                        touchHud()
                        openSelector = it
                    },
                    onTouch = ::touchHud,
                    onSelectBroadcast = { b ->
                        openSelector = OpenPlayerSelector.NONE
                        touchHud()
                        currentOnSelectBroadcast(b)
                    },
                    onSelectStream = { st ->
                        openSelector = OpenPlayerSelector.NONE
                        touchHud()
                        currentOnSelectStream(st)
                    },
                    onCycleAspect = {
                        touchHud()
                        val next = currentPlayerState.aspectMode.next()
                        player.setAspectMode(next)
                        currentOnAspectModeChanged(next)
                    },
                    onRetry = {
                        touchHud()
                        currentOnRetry()
                    },
                    onVolumeChanged = { v ->
                        touchHud()
                        currentOnVolumeChanged(v)
                    },
                    onToggleFullscreen = {
                        touchHud()
                        currentOnToggleFullscreen()
                    }
                )
            }
        }
        val bottomWin = JWindow(videoWin).apply {
            focusableWindowState = false
            background = navyAwt
            contentPane.background = navyAwt
            runCatching { opacity = 0.82f }
            layout = BorderLayout()
            add(bottomPanel, BorderLayout.CENTER)
        }

        Triple(videoWin to canvas, topWin, bottomWin)
    }

    fun syncAllWindows() {
        val (videoPair, topWin, bottomWin) = nativeWindows
        val (videoWin, canvas) = videoPair
        val shouldShowVideo = playerState.errorMessage == null &&
            !ownerMinimized &&
            ownerWindow.isShowing &&
            playerBoxSize.width > 10 &&
            playerBoxSize.height > 10
        val shouldShowHud = shouldShowVideo && hudVisible
        val bottomHeightLogical = if (openSelector != OpenPlayerSelector.NONE) 162 else 112
        val topHeightLogical = 66

        SwingUtilities.invokeLater {
            if (!shouldShowVideo) {
                if (topWin.isVisible) topWin.isVisible = false
                if (bottomWin.isVisible) bottomWin.isVisible = false
                if (videoWin.isVisible) videoWin.isVisible = false
                return@invokeLater
            }
            val origin = runCatching {
                (ownerWindow as? JFrame)?.contentPane?.locationOnScreen ?: ownerWindow.locationOnScreen
            }.getOrNull() ?: return@invokeLater

            val x = origin.x + (playerBoxPos.x / density).toInt()
            val y = origin.y + (playerBoxPos.y / density).toInt()
            val w = (playerBoxSize.width / density).toInt().coerceAtLeast(1)
            val h = (playerBoxSize.height / density).toInt().coerceAtLeast(1)

            if (videoWin.x != x || videoWin.y != y || videoWin.width != w || videoWin.height != h) {
                videoWin.setBounds(x, y, w, h)
                videoWin.validate()
            }
            if (!videoWin.isVisible) {
                videoWin.isVisible = true
            }
            if (canvas.isDisplayable) {
                val hwnd = runCatching { Native.getComponentID(canvas) }.getOrDefault(0L)
                if (hwnd > 0L) player.attachWindow(hwnd)
            }

            if (shouldShowHud) {
                val topH = topHeightLogical.coerceAtMost(h / 3)
                val botH = bottomHeightLogical.coerceAtMost(h / 2)
                if (topWin.x != x || topWin.y != y || topWin.width != w || topWin.height != topH) {
                    topWin.setBounds(x, y, w, topH)
                    topWin.validate()
                }
                if (bottomWin.x != x || bottomWin.y != (y + h - botH) || bottomWin.width != w || bottomWin.height != botH) {
                    bottomWin.setBounds(x, y + h - botH, w, botH)
                    bottomWin.validate()
                }
                if (!topWin.isVisible) topWin.isVisible = true
                if (!bottomWin.isVisible) bottomWin.isVisible = true
            } else {
                if (topWin.isVisible) topWin.isVisible = false
                if (bottomWin.isVisible) bottomWin.isVisible = false
            }
        }
    }

    DisposableEffect(nativeWindows, ownerWindow) {
        val (videoPair, topWin, bottomWin) = nativeWindows
        val (videoWin, canvas) = videoPair

        // Debounce single-click (210ms) so double-click toggles Fullscreen without toggling HUD
        var singleClickTimer: Timer? = null
        val mouseListener = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.button != MouseEvent.BUTTON1) return
                if (e.clickCount >= 2) {
                    singleClickTimer?.stop()
                    singleClickTimer = null
                    currentOnToggleFullscreen()
                } else {
                    singleClickTimer?.stop()
                    singleClickTimer = Timer(210) {
                        toggleHudFromVideoClick()
                    }.apply {
                        isRepeats = false
                        start()
                    }
                }
            }
        }
        val compListener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent) = syncAllWindows()
            override fun componentResized(e: ComponentEvent) = syncAllWindows()
            override fun componentShown(e: ComponentEvent) = syncAllWindows()
            override fun componentHidden(e: ComponentEvent) {
                SwingUtilities.invokeLater {
                    topWin.isVisible = false
                    bottomWin.isVisible = false
                    videoWin.isVisible = false
                }
            }
        }
        val winListener = object : WindowAdapter() {
            override fun windowIconified(e: WindowEvent) {
                ownerMinimized = true
                SwingUtilities.invokeLater {
                    topWin.isVisible = false
                    bottomWin.isVisible = false
                    videoWin.isVisible = false
                }
            }
            override fun windowDeiconified(e: WindowEvent) {
                ownerMinimized = false
                syncAllWindows()
            }
            override fun windowStateChanged(e: WindowEvent) {
                ownerMinimized = (e.newState and Frame.ICONIFIED) != 0
                syncAllWindows()
            }
        }
        canvas.addMouseListener(mouseListener)
        ownerWindow.addComponentListener(compListener)
        ownerWindow.addWindowListener(winListener)
        ownerWindow.addWindowStateListener(winListener)

        onDispose {
            singleClickTimer?.stop()
            canvas.removeMouseListener(mouseListener)
            ownerWindow.removeComponentListener(compListener)
            ownerWindow.removeWindowListener(winListener)
            ownerWindow.removeWindowStateListener(winListener)
            player.detachWindow()
            SwingUtilities.invokeLater {
                topWin.isVisible = false
                bottomWin.isVisible = false
                videoWin.isVisible = false
                topWin.dispose()
                bottomWin.dispose()
                videoWin.dispose()
            }
        }
    }

    LaunchedEffect(playerBoxPos, playerBoxSize, playerState.errorMessage, ownerMinimized, fullscreen, hudVisible, openSelector) {
        syncAllWindows()
    }

    // Auto-hide HUD after 4s idle while playing (pinned open while paused or selector is open)
    LaunchedEffect(hudVisible, lastInteraction, playerState.isPlaying, openSelector, playerState.errorMessage) {
        if (hudVisible && playerState.isPlaying && openSelector == OpenPlayerSelector.NONE && playerState.errorMessage == null) {
            delay(4_000L)
            hudVisible = false
        }
    }

    // Solid black full-window backing box — tracks exact 100% bounds for native videoWindow
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onGloballyPositioned { coords ->
                playerBoxPos = coords.positionInWindow()
                playerBoxSize = coords.size
            },
        contentAlignment = Alignment.Center
    ) {
        if (playerState.errorMessage != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Panel.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, Coral.copy(alpha = 0.45f))
            ) {
                Column(
                    Modifier.widthIn(max = 460.dp).padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(DesktopIcons.ErrorOutline, contentDescription = null, tint = Coral, modifier = Modifier.size(34.dp))
                    DesktopLabel(playerState.errorMessage!!, 13, White, FontWeight.Medium, lines = 3, center = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = Pill,
                            color = Lime,
                            modifier = Modifier.clickable(onClick = onRetry)
                        ) {
                            Text(
                                if (arabic) "إعادة المحاولة" else "Retry",
                                color = Navy,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                            )
                        }
                        Surface(
                            shape = Pill,
                            color = White.copy(alpha = 0.1f),
                            modifier = Modifier.clickable(onClick = onClose)
                        ) {
                            Text(
                                if (arabic) "إغلاق" else "Close",
                                color = White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingTopHudBar(
    session: ActivePlaybackSession,
    playerState: DesktopPlayerState,
    arabic: Boolean,
    onClose: () -> Unit
) {
    Row(
        Modifier
            .fillMaxSize()
            .background(Navy)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .border(1.dp, White.copy(alpha = 0.14f), CircleShape)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = White, modifier = Modifier.size(19.dp))
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopLabel(session.title, 15, White, FontWeight.Bold)
                    Row(
                        Modifier
                            .clip(Pill)
                            .background(Coral.copy(alpha = 0.26f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        DesktopPulsingDot(Coral, 6.dp)
                        DesktopLabel(if (arabic) "مباشر" else "LIVE", 10, Coral, FontWeight.Bold)
                    }
                }
                if (session.subtitle.isNotBlank()) {
                    DesktopLabel(session.subtitle, 11, Muted)
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (playerState.isBuffering && playerState.errorMessage == null) {
                CircularProgressIndicator(color = Lime, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            }
            if (playerState.videoWidth > 0 && playerState.videoHeight > 0) {
                val badge = buildString {
                    append("${playerState.videoWidth}×${playerState.videoHeight}")
                    if (playerState.videoFps > 0) append(" · ${playerState.videoFps}fps")
                    playerState.hwdecActive?.let { append(" · $it") }
                }
                DesktopBadgePill(badge, highlighted = true)
            }
        }
    }
}

@Composable
private fun FloatingBottomHudBar(
    session: ActivePlaybackSession,
    player: DesktopMpvPlayer,
    playerState: DesktopPlayerState,
    fullscreen: Boolean,
    arabic: Boolean,
    openSelector: OpenPlayerSelector,
    onOpenSelectorChange: (OpenPlayerSelector) -> Unit,
    onTouch: () -> Unit,
    onSelectBroadcast: (Broadcast) -> Unit,
    onSelectStream: (Stream) -> Unit,
    onCycleAspect: () -> Unit,
    onRetry: () -> Unit,
    onVolumeChanged: (Int) -> Unit,
    onToggleFullscreen: () -> Unit
) {
    val providersList = remember(session.broadcasts) {
        session.broadcasts
            .groupBy { it.source.entry.id }
            .values
            .map { group -> group.maxBy { it.qualityRank } }
            .sortedWith(compareBy<Broadcast> { providerSortRank(it.source.entry.id) }.thenBy { it.source.entry.name.lowercase() })
    }
    val activeProviderId = session.activeBroadcast.source.entry.id
    val providerBroadcasts = remember(session.broadcasts, activeProviderId) {
        session.broadcasts.filter { it.source.entry.id == activeProviderId }
    }
    val qualityChoices = remember(providerBroadcasts, session.activeBroadcast, session.resolvedStreams, session.activeStream) {
        val broadcastChoices = providerBroadcasts
            .mapNotNull { b ->
                val lbl = b.qualityLabel?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                QualityChoice.FromBroadcast(
                    broadcast = b,
                    label = lbl,
                    rank = b.qualityRank.takeIf { it > 0 } ?: streamQualityRank(lbl),
                    selected = b.ref == session.activeBroadcast.ref
                )
            }
            .distinctBy { it.label }
            .sortedByDescending { it.rank }

        if (broadcastChoices.size > 1) {
            broadcastChoices
        } else {
            session.resolvedStreams
                .mapIndexedNotNull { idx, st ->
                    val lbl = cleanStreamQuality(st.quality)
                        ?: st.quality?.trim()?.takeIf { it.isNotBlank() }
                        ?: "Mirror ${idx + 1}"
                    QualityChoice.FromStream(
                        stream = st,
                        label = lbl,
                        rank = streamQualityRank(st.quality),
                        selected = session.activeStream?.url == st.url
                    )
                }
                .distinctBy { it.label }
                .sortedByDescending { it.rank }
        }
    }
    val activeQualityLabel = qualityChoices.firstOrNull { it.selected }?.label
        ?: session.activeBroadcast.qualityLabel?.takeIf { it.isNotBlank() }
        ?: cleanStreamQuality(session.activeStream?.quality)
        ?: (if (playerState.videoHeight > 0) "${playerState.videoHeight}p" else if (arabic) "تلقائي" else "Auto")

    val isVod = session.activeBroadcast.source.entry.id.startsWith(app.anashot.FOOTARCHIVES_PROVIDER_ID)
    val rangeStart = if (isVod) 0.0 else playerState.cacheStartSec
    val rangeEnd = if (isVod) {
        maxOf(playerState.durationSec, playerState.cacheEndSec, rangeStart + 1.0)
    } else {
        maxOf(playerState.cacheEndSec, rangeStart + 1.0)
    }
    val span = (rangeEnd - rangeStart).coerceAtLeast(1.0)
    val behindLiveSec = (playerState.cacheEndSec - playerState.positionSec).coerceAtLeast(0.0)
    val isAtLiveEdge = !isVod && behindLiveSec <= 4.5
    val playedFraction = ((playerState.positionSec - rangeStart) / span).toFloat().coerceIn(0f, 1f)
    val bufferedFraction = ((playerState.cacheEndSec - rangeStart) / span).toFloat().coerceIn(playedFraction, 1f)

    Column(
        Modifier
            .fillMaxSize()
            .background(Navy)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Bottom
    ) {
        // Inline Provider or Quality Selector Strip
        if (openSelector == OpenPlayerSelector.PROVIDER && providersList.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Panel.copy(alpha = 0.92f))
                    .border(1.dp, White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DesktopLabel(if (arabic) "المزود:" else "Provider:", 12, Muted, FontWeight.SemiBold)
                providersList.forEach { b ->
                    val isCur = b.source.entry.id == activeProviderId
                    Surface(
                        shape = Pill,
                        color = if (isCur) Lime else PanelAlt,
                        border = BorderStroke(1.dp, if (isCur) Lime else White.copy(alpha = 0.14f)),
                        modifier = Modifier.clickable { if (!isCur) onSelectBroadcast(b) else onOpenSelectorChange(OpenPlayerSelector.NONE) }
                    ) {
                        Text(
                            b.source.entry.name,
                            color = if (isCur) Navy else White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        } else if (openSelector == OpenPlayerSelector.QUALITY && qualityChoices.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Panel.copy(alpha = 0.92f))
                    .border(1.dp, White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DesktopLabel(if (arabic) "الجودة:" else "Quality:", 12, Muted, FontWeight.SemiBold)
                qualityChoices.forEach { choice ->
                    Surface(
                        shape = Pill,
                        color = if (choice.selected) Lime else PanelAlt,
                        border = BorderStroke(1.dp, if (choice.selected) Lime else White.copy(alpha = 0.14f)),
                        modifier = Modifier.clickable {
                            when (choice) {
                                is QualityChoice.FromBroadcast -> onSelectBroadcast(choice.broadcast)
                                is QualityChoice.FromStream -> onSelectStream(choice.stream)
                            }
                        }
                    ) {
                        Text(
                            choice.label,
                            color = if (choice.selected) Navy else White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        // Netflix-style Buffer & Live DVR Scrub Timeline
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.weight(1f).height(24.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(Pill).background(White.copy(alpha = 0.22f)))
                Box(
                    Modifier
                        .fillMaxWidth(bufferedFraction)
                        .height(4.dp)
                        .align(Alignment.CenterStart)
                        .clip(Pill)
                        .background(White.copy(alpha = 0.48f))
                )
                Box(
                    Modifier
                        .fillMaxWidth(playedFraction)
                        .height(4.dp)
                        .align(Alignment.CenterStart)
                        .clip(Pill)
                        .background(Lime)
                )
                Slider(
                    value = playerState.positionSec.toFloat().coerceIn(rangeStart.toFloat(), rangeEnd.toFloat()),
                    onValueChange = { target ->
                        onTouch()
                        player.seekTo(target.toDouble())
                    },
                    valueRange = rangeStart.toFloat()..rangeEnd.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Lime,
                        activeTrackColor = Color.Transparent,
                        inactiveTrackColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (isVod) {
                val curFmt = formatDurationDesktop(playerState.positionSec)
                val totFmt = formatDurationDesktop(rangeEnd)
                DesktopLabel("$curFmt / $totFmt", 11, White, FontWeight.SemiBold)
                Surface(
                    shape = Pill,
                    color = Color(0xFF38BDF8).copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.55f)),
                    modifier = Modifier.clickable {
                        onTouch()
                        player.seekTo(0.0)
                    }
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        DesktopLabel(if (arabic) "إعادة" else "REPLAY", 11, Color(0xFF38BDF8), FontWeight.Bold)
                    }
                }
            } else {
                DesktopLabel("+${playerState.bufferAheadSec.toInt()}s buf", 11, Muted, FontWeight.Medium)

                Surface(
                    shape = Pill,
                    color = if (isAtLiveEdge) Coral.copy(alpha = 0.28f) else White.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, if (isAtLiveEdge) Coral.copy(alpha = 0.6f) else White.copy(alpha = 0.25f)),
                    modifier = Modifier.clickable(enabled = !isAtLiveEdge) {
                        onTouch()
                        player.jumpToLive()
                    }
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        DesktopPulsingDot(if (isAtLiveEdge) Coral else Muted, 6.dp)
                        val liveText = if (isAtLiveEdge) {
                            if (arabic) "مباشر" else "LIVE"
                        } else {
                            val mins = (behindLiveSec.toInt()) / 60
                            val secs = (behindLiveSec.toInt()) % 60
                            String.format("-%d:%02d", mins, secs)
                        }
                        DesktopLabel(liveText, 11, if (isAtLiveEdge) Coral else White, FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Transport + -10/+10 + Volume + Provider + Quality + Stretch/Fit/Zoom + Fullscreen
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Lime)
                        .clickable {
                            onTouch()
                            player.togglePlayPause()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (playerState.isPlaying) DesktopIcons.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Navy,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Surface(
                    shape = Pill,
                    color = White.copy(alpha = 0.14f),
                    modifier = Modifier.clickable {
                        onTouch()
                        player.seekBy(-10.0)
                    }
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(DesktopIcons.Replay10, contentDescription = "-10s", tint = White, modifier = Modifier.size(15.dp))
                        DesktopLabel("-10", 11, White, FontWeight.Bold)
                    }
                }
                Surface(
                    shape = Pill,
                    color = White.copy(alpha = 0.14f),
                    modifier = Modifier.clickable {
                        onTouch()
                        player.seekBy(10.0)
                    }
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DesktopLabel("+10", 11, White, FontWeight.Bold)
                        Icon(DesktopIcons.Forward10, contentDescription = "+10s", tint = White, modifier = Modifier.size(15.dp))
                    }
                }
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(White.copy(alpha = 0.14f))
                        .clickable(onClick = onRetry),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Reload", tint = White, modifier = Modifier.size(17.dp))
                }
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(White.copy(alpha = 0.14f))
                        .clickable {
                            onTouch()
                            player.toggleMute()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (playerState.isMuted || playerState.volume == 0) DesktopIcons.VolumeOff else DesktopIcons.VolumeUp,
                        contentDescription = "Mute",
                        tint = White,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Slider(
                    value = if (playerState.isMuted) 0f else playerState.volume.toFloat(),
                    onValueChange = {
                        val vol = it.toInt()
                        player.setVolume(vol)
                        onVolumeChanged(vol)
                    },
                    valueRange = 0f..150f,
                    colors = SliderDefaults.colors(
                        thumbColor = Lime,
                        activeTrackColor = Lime,
                        inactiveTrackColor = White.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier.width(105.dp)
                )
                DesktopLabel("${if (playerState.isMuted) 0 else playerState.volume}%", 12, Muted)
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                session.statusText?.let { DesktopLabel(it, 12, Muted) }

                // Provider Selector Toggle
                val provOpen = openSelector == OpenPlayerSelector.PROVIDER
                Surface(
                    shape = Pill,
                    color = if (provOpen) Lime.copy(alpha = 0.20f) else Panel.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, if (provOpen) Lime else White.copy(alpha = 0.18f)),
                    modifier = Modifier.clickable(enabled = providersList.size > 1) {
                        onOpenSelectorChange(if (provOpen) OpenPlayerSelector.NONE else OpenPlayerSelector.PROVIDER)
                    }
                ) {
                    Row(
                        Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(DesktopIcons.Tv, contentDescription = null, tint = Lime, modifier = Modifier.size(14.dp))
                        DesktopLabel(session.activeBroadcast.source.entry.name, 12, White, FontWeight.Bold)
                        if (providersList.size > 1) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Muted, modifier = Modifier.size(15.dp))
                        }
                    }
                }

                // Quality Selector Toggle
                val qualOpen = openSelector == OpenPlayerSelector.QUALITY
                Surface(
                    shape = Pill,
                    color = if (qualOpen) Lime.copy(alpha = 0.20f) else Panel.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, if (qualOpen) Lime else White.copy(alpha = 0.18f)),
                    modifier = Modifier.clickable(enabled = qualityChoices.size > 1) {
                        onOpenSelectorChange(if (qualOpen) OpenPlayerSelector.NONE else OpenPlayerSelector.QUALITY)
                    }
                ) {
                    Row(
                        Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(DesktopIcons.Quality, contentDescription = null, tint = Lime, modifier = Modifier.size(14.dp))
                        DesktopLabel(activeQualityLabel, 12, White, FontWeight.Bold)
                        if (qualityChoices.size > 1) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Muted, modifier = Modifier.size(15.dp))
                        }
                    }
                }

                // Aspect Mode Toggle (Stretch / Fit / Zoom)
                Surface(
                    shape = Pill,
                    color = Panel.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, if (playerState.aspectMode == DesktopAspectMode.STRETCH) Lime.copy(alpha = 0.45f) else White.copy(alpha = 0.18f)),
                    modifier = Modifier.clickable(onClick = onCycleAspect)
                ) {
                    DesktopLabel(
                        if (arabic) playerState.aspectMode.labelAr else playerState.aspectMode.labelEn,
                        12,
                        if (playerState.aspectMode == DesktopAspectMode.STRETCH) Lime else White,
                        FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }

                // Fullscreen Toggle
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(White.copy(alpha = 0.14f))
                        .clickable(onClick = onToggleFullscreen),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (fullscreen) DesktopIcons.FullscreenExit else DesktopIcons.Fullscreen,
                        contentDescription = "Fullscreen",
                        tint = White,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}
