package app.anashot.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = launchApp()

fun launchApp() = application {
    val settingsStore = remember { DesktopSettingsStore() }
    val runtime = remember { DesktopProviderRuntime() }
    val initialSettings = remember { settingsStore.load() }
    val player = remember {
        DesktopMpvPlayer(
            initialVolume = initialSettings.volume,
            initialAspectMode = initialSettings.aspectMode
        )
    }

    val windowState = rememberWindowState(size = DpSize(1280.dp, 820.dp))
    var playbackActive by remember { mutableStateOf(false) }

    fun toggleFullscreen() {
        windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
            WindowPlacement.Floating
        } else {
            WindowPlacement.Fullscreen
        }
    }

    Window(
        onCloseRequest = {
            player.release()
            exitApplication()
        },
        state = windowState,
        title = "AnaShot",
        icon = painterResource("icons/anashot.png"),
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && playbackActive) {
                when (event.key) {
                    Key.F -> {
                        toggleFullscreen()
                        true
                    }
                    Key.Spacebar -> {
                        player.togglePlayPause()
                        true
                    }
                    Key.M -> {
                        player.toggleMute()
                        true
                    }
                    Key.DirectionLeft -> {
                        player.seekBy(-10.0)
                        true
                    }
                    Key.DirectionRight -> {
                        player.seekBy(10.0)
                        true
                    }
                    Key.Escape -> {
                        if (windowState.placement == WindowPlacement.Fullscreen) {
                            windowState.placement = WindowPlacement.Floating
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            } else {
                false
            }
        }
    ) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Lime,
                onPrimary = Navy,
                background = Navy,
                surface = Panel,
                onSurface = White
            )
        ) {
            DesktopApp(
                ownerWindow = window,
                settingsStore = settingsStore,
                runtime = runtime,
                player = player,
                fullscreen = windowState.placement == WindowPlacement.Fullscreen,
                onToggleFullscreen = ::toggleFullscreen,
                onPlaybackActiveChanged = { active ->
                    playbackActive = active
                    if (!active && windowState.placement == WindowPlacement.Fullscreen) {
                        windowState.placement = WindowPlacement.Floating
                    }
                },
                onRequestExit = {
                    player.release()
                    exitApplication()
                }
            )
        }
    }
}
