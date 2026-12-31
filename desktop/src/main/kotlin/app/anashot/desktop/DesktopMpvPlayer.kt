package app.anashot.desktop

import app.anashot.api.Format
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal interface LibMpvNative : Library {
    fun mpv_client_api_version(): Long
    fun mpv_create(): Pointer?
    fun mpv_initialize(handle: Pointer): Int
    fun mpv_set_option_string(handle: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(handle: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?
    fun mpv_command(handle: Pointer, args: Array<String?>): Int
    fun mpv_free(data: Pointer)
    fun mpv_terminate_destroy(handle: Pointer)
    fun mpv_wait_event(handle: Pointer, timeout: Double): Pointer?
}

internal data class LibMpvLoadResult(
    val native: LibMpvNative?,
    val label: String,
    val errorDetail: String? = null
)

internal object LibMpvLoader {
    private val candidateNames = listOf("libmpv-2", "mpv-2", "mpv", "libmpv")

    private fun cleanDirProp(name: String): File? =
        System.getProperty(name)?.trim()?.trim('\'', '"')?.takeIf { it.isNotBlank() }?.let(::File)

    private fun appResourcesFallbackDirs(): List<File> {
        val out = mutableListOf<File>()
        runCatching {
            val jarFile = File(LibMpvLoader::class.java.protectionDomain.codeSource.location.toURI())
            val appDir = if (jarFile.isFile) jarFile.parentFile else jarFile
            if (appDir != null) {
                out.add(File(appDir, "resources"))
                out.add(appDir)
                appDir.parentFile?.let { out.add(File(it, "app/resources")) }
            }
        }
        System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let { jh ->
            val runtimeDir = File(jh)
            runtimeDir.parentFile?.let { root ->
                out.add(File(root, "app/resources"))
                out.add(File(root, "resources"))
            }
        }
        return out
    }

    fun tryLoad(): LibMpvLoadResult {
        val dirs = (listOfNotNull(
            cleanDirProp("anashot.native.dir"),
            cleanDirProp("compose.application.resources.dir"),
            File(System.getProperty("user.dir"), "desktop/resources/windows-x64"),
            File(System.getProperty("user.dir"), "resources/windows-x64")
        ) + appResourcesFallbackDirs()).distinctBy { it.absolutePath }

        val errors = mutableListOf<String>()
        dirs.filter { it.isDirectory }.forEach { dir ->
            listOf("libmpv-2.dll", "mpv-2.dll", "libmpv.so.2", "libmpv.so", "libmpv.2.dylib", "libmpv.dylib")
                .forEach { fileName ->
                    val f = File(dir, fileName)
                    if (f.isFile) {
                        // Preload bundled vulkan-1.dll if Windows System32 lacks a Vulkan loader
                        val bundledVulkan = File(dir, "vulkan-1.dll")
                        val sysVulkan = File(System.getenv("WINDIR") ?: "C:\\Windows", "System32\\vulkan-1.dll")
                        if (bundledVulkan.isFile && !sysVulkan.isFile) {
                            runCatching { System.load(bundledVulkan.absolutePath) }
                        }
                        val loaded = runCatching { Native.load(f.absolutePath, LibMpvNative::class.java) }
                        loaded.getOrNull()?.let { lib ->
                            return LibMpvLoadResult(lib, f.name)
                        }
                        loaded.exceptionOrNull()?.let { err ->
                            errors.add("${f.absolutePath}: ${err.javaClass.simpleName}: ${err.message}")
                        }
                    }
                }
        }
        for (name in candidateNames) {
            val loaded = runCatching { Native.load(name, LibMpvNative::class.java) }.getOrNull()
            if (loaded != null) return LibMpvLoadResult(loaded, name)
        }
        val detail = if (errors.isNotEmpty()) {
            "Failed to load libmpv: ${errors.first()}"
        } else {
            "libmpv-2.dll not found (checked ${dirs.take(4).joinToString { it.path }})"
        }
        return LibMpvLoadResult(null, detail, detail)
    }
}

internal data class DesktopPlayerState(
    val engineAvailable: Boolean = false,
    val engineLabel: String = "libmpv not found",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isMuted: Boolean = false,
    val volume: Int = 100,
    val aspectMode: DesktopAspectMode = DesktopAspectMode.STRETCH,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoFps: Int = 0,
    val hwdecActive: String? = null,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val cacheStartSec: Double = 0.0,
    val cacheEndSec: Double = 0.0,
    val bufferAheadSec: Double = 0.0,
    val errorMessage: String? = null
)

private data class PendingStream(
    val url: String,
    val headers: Map<String, String>,
    val format: Format
)

/**
 * Hardware-accelerated native GPU `libmpv` player using an embedded OS window handle (`wid`).
 * On Windows, uses Direct3D 11 (`vo=gpu`, `gpu-api=d3d11`, `hwdec=d3d11va,auto-safe`) for
 * zero-copy native 4K 50/60fps decoding and presentation with minimal CPU & RAM usage.
 */
internal class DesktopMpvPlayer(
    initialVolume: Int = 100,
    initialAspectMode: DesktopAspectMode = DesktopAspectMode.STRETCH
) {
    @Volatile
    var onStreamFailed: ((String) -> Unit)? = null

    private val loadResult: LibMpvLoadResult = LibMpvLoader.tryLoad()
    private val native: LibMpvNative? = loadResult.native
    private val relay: LocalStreamRelay? = if (native != null) LocalStreamRelay() else null

    private val _state = MutableStateFlow(
        DesktopPlayerState(
            engineAvailable = native != null,
            engineLabel = formatEngineLabel(loadResult),
            volume = initialVolume.coerceIn(0, 150),
            aspectMode = initialAspectMode
        )
    )
    val state: StateFlow<DesktopPlayerState> = _state.asStateFlow()

    private var handle: Pointer? = null
    private var attachedWindowId: Long = 0L
    private var pendingStream: PendingStream? = null

    private var expectedLoadUrl: String? = null
    private var lastUrl: String? = null
    private var lastHeaders: Map<String, String> = emptyMap()
    private var lastFormat: Format = Format.AUTO
    private var fileLoaded = false
    private var playRequested = false
    private var attemptStartedNs = 0L
    private var failureReported = false
    private var firstObservedPos: Double? = null
    @Volatile private var hasProgressed = false

    private val poller = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "anashot-mpv-poll").apply { isDaemon = true }
    }
    private var pollTask: ScheduledFuture<*>? = null

    private fun formatEngineLabel(res: LibMpvLoadResult): String {
        val lib = res.native ?: return res.errorDetail ?: "libmpv missing"
        val ver = runCatching { lib.mpv_client_api_version() }.getOrDefault(0L)
        val major = (ver ushr 16) and 0xFFFF
        val minor = ver and 0xFFFF
        return if (major > 0L) "libmpv $major.$minor (${res.label} · GPU)" else "libmpv (${res.label} · GPU)"
    }

    @Synchronized
    fun attachWindow(windowId: Long) {
        if (windowId <= 0L) return
        if (attachedWindowId == windowId && handle != null) return
        destroyHandleOnly()
        attachedWindowId = windowId
        val queued = pendingStream
        if (queued != null) {
            pendingStream = null
            playStreamInternal(queued.url, queued.headers, queued.format)
        }
    }

    @Synchronized
    fun detachWindow() {
        pendingStream = null
        attachedWindowId = 0L
        destroyHandleOnly()
        relay?.clearSessions()
        resetPlaybackState()
    }

    @Synchronized
    private fun ensureHandle(): Pointer? {
        val lib = native ?: return null
        val wid = attachedWindowId
        if (wid <= 0L) return null
        handle?.let { return it }

        val ptr = lib.mpv_create() ?: return null
        val isWin = System.getProperty("os.name").orEmpty().lowercase().contains("win")

        lib.mpv_set_option_string(ptr, "wid", wid.toString())
        lib.mpv_set_option_string(ptr, "vo", "gpu")
        if (isWin) {
            lib.mpv_set_option_string(ptr, "gpu-api", "d3d11")
            lib.mpv_set_option_string(ptr, "hwdec", "d3d11va,auto-safe")
            lib.mpv_set_option_string(ptr, "d3d11-exclusive-fs", "no")
        } else {
            lib.mpv_set_option_string(ptr, "hwdec", "auto-safe")
        }
        lib.mpv_set_option_string(ptr, "video-sync", "audio")
        lib.mpv_set_option_string(ptr, "deinterlace", "auto")
        lib.mpv_set_option_string(ptr, "keep-open", "yes")
        lib.mpv_set_option_string(ptr, "osc", "no")
        lib.mpv_set_option_string(ptr, "osd-level", "0")
        lib.mpv_set_option_string(ptr, "input-default-bindings", "no")
        lib.mpv_set_option_string(ptr, "input-vo-keyboard", "no")
        lib.mpv_set_option_string(ptr, "ytdl", "no")
        lib.mpv_set_option_string(ptr, "cache", "yes")
        lib.mpv_set_option_string(ptr, "demuxer-max-bytes", "48MiB")
        lib.mpv_set_option_string(ptr, "demuxer-max-back-bytes", "32MiB")
        lib.mpv_set_option_string(ptr, "network-timeout", "15")
        lib.mpv_set_option_string(ptr, "hls-bitrate", "max")
        lib.mpv_set_option_string(ptr, "demuxer-lavf-o", "allowed_extensions=ALL,http_persistent=0")
        lib.mpv_set_option_string(ptr, "stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=3")
        lib.mpv_set_option_string(ptr, "volume", _state.value.volume.toString())
        lib.mpv_set_option_string(ptr, "mute", if (_state.value.isMuted) "yes" else "no")
        applyAspectOptions(lib, ptr, _state.value.aspectMode)

        val initRc = lib.mpv_initialize(ptr)
        if (initRc < 0) {
            lib.mpv_terminate_destroy(ptr)
            _state.update { it.copy(errorMessage = "libmpv failed to initialize (code $initRc)") }
            return null
        }
        handle = ptr
        if (pollTask == null) {
            pollTask = poller.scheduleAtFixedRate(::pollState, 250L, 250L, TimeUnit.MILLISECONDS)
        }
        return ptr
    }

    @Synchronized
    fun playStream(url: String, headers: Map<String, String>, format: Format = Format.AUTO) {
        if (native == null) {
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = loadResult.errorDetail ?: "libmpv-2.dll is missing."
                )
            }
            return
        }
        lastUrl = url
        lastHeaders = headers
        lastFormat = format
        if (attachedWindowId <= 0L) {
            pendingStream = PendingStream(url, headers, format)
            _state.update { it.copy(isPlaying = true, isBuffering = true, errorMessage = null) }
            return
        }
        playStreamInternal(url, headers, format)
    }

    private fun playStreamInternal(url: String, headers: Map<String, String>, format: Format) {
        val lib = native ?: return
        val ptr = ensureHandle() ?: return
        attemptStartedNs = System.nanoTime()
        failureReported = false
        playRequested = true
        hasProgressed = false
        firstObservedPos = null
        fileLoaded = false
        relay?.clearSessions()

        val loadUrl = if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
            relay?.register(url, headers, forceHls = (format == Format.HLS)) ?: url
        } else {
            url
        }
        expectedLoadUrl = loadUrl
        lib.mpv_set_property_string(ptr, "pause", "no")
        lib.mpv_set_property_string(ptr, "volume", _state.value.volume.toString())
        lib.mpv_set_property_string(ptr, "mute", if (_state.value.isMuted) "yes" else "no")
        val rc = lib.mpv_command(ptr, arrayOf("loadfile", loadUrl, "replace", null))
        if (rc < 0) {
            val msg = "libmpv failed to open stream (code $rc)"
            _state.update { it.copy(isPlaying = false, isBuffering = false, errorMessage = msg) }
            notifyFailureOnce(msg)
            return
        }
        _state.update {
            it.copy(
                isPlaying = true,
                isBuffering = true,
                videoWidth = 0,
                videoHeight = 0,
                videoFps = 0,
                hwdecActive = null,
                errorMessage = null
            )
        }
    }

    @Synchronized
    fun reload() {
        val url = lastUrl ?: return
        playStream(url, lastHeaders, lastFormat)
    }

    @Synchronized
    fun togglePlayPause() {
        val lib = native ?: return
        val ptr = handle ?: return
        val nextPlay = !_state.value.isPlaying
        playRequested = nextPlay
        lib.mpv_set_property_string(ptr, "pause", if (nextPlay) "no" else "yes")
        _state.update { it.copy(isPlaying = nextPlay, isBuffering = nextPlay && !hasProgressed) }
    }

    @Synchronized
    fun setVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 150)
        handle?.let { ptr -> native?.mpv_set_property_string(ptr, "volume", clamped.toString()) }
        _state.update { it.copy(volume = clamped, isMuted = clamped == 0) }
    }

    @Synchronized
    fun toggleMute() {
        val next = !_state.value.isMuted
        handle?.let { ptr -> native?.mpv_set_property_string(ptr, "mute", if (next) "yes" else "no") }
        _state.update { it.copy(isMuted = next) }
    }

    @Synchronized
    fun setAspectMode(mode: DesktopAspectMode) {
        _state.update { it.copy(aspectMode = mode) }
        val lib = native ?: return
        val ptr = handle ?: return
        applyAspectProperties(lib, ptr, mode)
    }

    private fun applyAspectOptions(lib: LibMpvNative, ptr: Pointer, mode: DesktopAspectMode) {
        when (mode) {
            DesktopAspectMode.STRETCH -> {
                lib.mpv_set_option_string(ptr, "keepaspect", "no")
                lib.mpv_set_option_string(ptr, "panscan", "0.0")
            }
            DesktopAspectMode.FIT -> {
                lib.mpv_set_option_string(ptr, "keepaspect", "yes")
                lib.mpv_set_option_string(ptr, "panscan", "0.0")
            }
            DesktopAspectMode.ZOOM -> {
                lib.mpv_set_option_string(ptr, "keepaspect", "yes")
                lib.mpv_set_option_string(ptr, "panscan", "1.0")
            }
        }
    }

    private fun applyAspectProperties(lib: LibMpvNative, ptr: Pointer, mode: DesktopAspectMode) {
        when (mode) {
            DesktopAspectMode.STRETCH -> {
                lib.mpv_set_property_string(ptr, "keepaspect", "no")
                lib.mpv_set_property_string(ptr, "panscan", "0.0")
            }
            DesktopAspectMode.FIT -> {
                lib.mpv_set_property_string(ptr, "keepaspect", "yes")
                lib.mpv_set_property_string(ptr, "panscan", "0.0")
            }
            DesktopAspectMode.ZOOM -> {
                lib.mpv_set_property_string(ptr, "keepaspect", "yes")
                lib.mpv_set_property_string(ptr, "panscan", "1.0")
            }
        }
    }

    @Synchronized
    fun seekBy(deltaSec: Double) {
        val lib = native ?: return
        val ptr = handle ?: return
        if (!fileLoaded) return
        val cur = _state.value
        val lower = if (cur.durationSec > 0.0) 0.0 else cur.cacheStartSec
        val upper = maxOf(cur.durationSec, cur.cacheEndSec, cur.positionSec)
        val target = (cur.positionSec + deltaSec).coerceIn(lower, upper)
        lib.mpv_command(ptr, arrayOf("seek", String.format(Locale.ROOT, "%.2f", target), "absolute", null))
        _state.update { it.copy(positionSec = target) }
    }

    @Synchronized
    fun seekTo(targetSec: Double) {
        val lib = native ?: return
        val ptr = handle ?: return
        if (!fileLoaded) return
        val cur = _state.value
        val lower = if (cur.durationSec > 0.0) 0.0 else cur.cacheStartSec
        val upper = maxOf(cur.durationSec, cur.cacheEndSec, lower)
        val clamped = targetSec.coerceIn(lower, upper)
        lib.mpv_command(ptr, arrayOf("seek", String.format(Locale.ROOT, "%.2f", clamped), "absolute", null))
        _state.update { it.copy(positionSec = clamped) }
    }

    @Synchronized
    fun jumpToLive() {
        val lib = native ?: return
        val ptr = handle ?: return
        if (!fileLoaded) return
        val liveEdge = (_state.value.cacheEndSec - 1.0).coerceAtLeast(_state.value.cacheStartSec)
        lib.mpv_command(ptr, arrayOf("seek", String.format(Locale.ROOT, "%.2f", liveEdge), "absolute", null))
        playRequested = true
        lib.mpv_set_property_string(ptr, "pause", "no")
        _state.update { it.copy(positionSec = liveEdge, isPlaying = true) }
    }

    @Synchronized
    fun stop() {
        pendingStream = null
        destroyHandleOnly()
        relay?.clearSessions()
        resetPlaybackState()
    }

    @Synchronized
    fun release() {
        pendingStream = null
        attachedWindowId = 0L
        destroyHandleOnly()
        poller.shutdownNow()
        runCatching { relay?.close() }
        resetPlaybackState()
    }

    private fun destroyHandleOnly() {
        pollTask?.cancel(true)
        pollTask = null
        expectedLoadUrl = null
        playRequested = false
        fileLoaded = false
        hasProgressed = false
        handle?.let { ptr -> runCatching { native?.mpv_terminate_destroy(ptr) } }
        handle = null
    }

    private fun resetPlaybackState() {
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                videoWidth = 0,
                videoHeight = 0,
                videoFps = 0,
                hwdecActive = null,
                positionSec = 0.0,
                durationSec = 0.0,
                cacheStartSec = 0.0,
                cacheEndSec = 0.0,
                bufferAheadSec = 0.0,
                errorMessage = null
            )
        }
    }

    private fun notifyFailureOnce(reason: String) {
        if (failureReported) return
        failureReported = true
        onStreamFailed?.invoke(reason)
    }

    @Synchronized
    private fun pollState() {
        val lib = native ?: return
        val ptr = handle ?: return
        var drained = 0
        var endFileFailed = false
        while (drained < 64) {
            val ev = runCatching { lib.mpv_wait_event(ptr, 0.0) }.getOrNull() ?: break
            val eventId = runCatching { ev.getInt(0L) }.getOrDefault(0)
            if (eventId == 0) break
            if (eventId == MPV_EVENT_FILE_LOADED && expectedLoadUrl == getStringProp(lib, ptr, "path")) {
                fileLoaded = true
                lib.mpv_set_property_string(ptr, "pause", if (playRequested) "no" else "yes")
            } else if (eventId == MPV_EVENT_END_FILE && playRequested && !hasProgressed && expectedLoadUrl != null) {
                val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - attemptStartedNs)
                if (elapsed >= 400L) endFileFailed = true
            }
            drained++
        }
        if (expectedLoadUrl == null) return
        if (endFileFailed) {
            val detail = relay?.lastErrorDetail ?: "Stream mirror unavailable"
            _state.update { it.copy(isBuffering = false, errorMessage = detail) }
            notifyFailureOnce(detail)
            return
        }

        val pos = if (fileLoaded) getStringProp(lib, ptr, "time-pos")?.toDoubleOrNull() else null
        val totalDur = if (fileLoaded) getStringProp(lib, ptr, "duration")?.toDoubleOrNull()?.takeIf { it > 0.0 } else null
        val cacheEnd = if (fileLoaded) getStringProp(lib, ptr, "demuxer-cache-time")?.toDoubleOrNull() else null
        val cacheDur = if (fileLoaded) getStringProp(lib, ptr, "demuxer-cache-duration")?.toDoubleOrNull() else null
        val paused = getStringProp(lib, ptr, "pause") == "yes"
        val buffering = getStringProp(lib, ptr, "paused-for-cache") == "yes"
        val idleActive = getStringProp(lib, ptr, "idle-active") == "yes"
        val vidW = if (fileLoaded) getStringProp(lib, ptr, "video-params/w")?.toIntOrNull() else null
        val vidH = if (fileLoaded) getStringProp(lib, ptr, "video-params/h")?.toIntOrNull() else null
        val fps = if (fileLoaded) getStringProp(lib, ptr, "estimated-vf-fps")?.toDoubleOrNull()?.toInt() else null
        val hwdec = if (fileLoaded) getStringProp(lib, ptr, "hwdec-current")?.takeIf { it.isNotBlank() && it != "no" } else null

        if (pos != null) {
            val first = firstObservedPos
            if (first == null) firstObservedPos = pos
            else if (pos - first >= 0.2) hasProgressed = true
        }

        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - attemptStartedNs)
        if (playRequested && !hasProgressed && (elapsedMs >= INITIAL_CONNECT_STALL_MS || (idleActive && elapsedMs >= 3_500L))) {
            val detail = relay?.lastErrorDetail ?: "Stream timed out"
            _state.update { it.copy(isBuffering = false, errorMessage = detail) }
            notifyFailureOnce(detail)
            return
        }

        _state.update { cur ->
            val nextPos = pos ?: cur.positionSec
            val nextCacheEnd = maxOf(cacheEnd ?: nextPos, nextPos)
            val nextCacheStart = if (firstObservedPos != null) {
                minOf(cur.cacheStartSec.takeIf { it > 0.0 } ?: firstObservedPos!!, nextPos, firstObservedPos!!)
            } else {
                0.0
            }
            val ahead = (cacheDur ?: (nextCacheEnd - nextPos)).coerceAtLeast(0.0)
            cur.copy(
                isPlaying = playRequested && (!paused && !idleActive || !hasProgressed),
                isBuffering = playRequested && (!hasProgressed || buffering),
                videoWidth = vidW?.takeIf { it > 0 } ?: cur.videoWidth,
                videoHeight = vidH?.takeIf { it > 0 } ?: cur.videoHeight,
                videoFps = fps?.takeIf { it > 0 } ?: cur.videoFps,
                hwdecActive = hwdec ?: cur.hwdecActive,
                positionSec = nextPos,
                durationSec = totalDur ?: cur.durationSec,
                cacheStartSec = nextCacheStart,
                cacheEndSec = nextCacheEnd,
                bufferAheadSec = ahead
            )
        }
    }

    private fun getStringProp(lib: LibMpvNative, ptr: Pointer, name: String): String? {
        val raw = lib.mpv_get_property_string(ptr, name) ?: return null
        return try { raw.getString(0L) } finally { lib.mpv_free(raw) }
    }

    private companion object {
        const val MPV_EVENT_END_FILE = 7
        const val MPV_EVENT_FILE_LOADED = 8
        const val INITIAL_CONNECT_STALL_MS = 16_000L
    }
}
