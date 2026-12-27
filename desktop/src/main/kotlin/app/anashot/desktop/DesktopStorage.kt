package app.anashot.desktop

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal enum class DesktopAspectMode(val key: String, val labelEn: String, val labelAr: String) {
    STRETCH("stretch", "Stretch", "تمديد"),
    FIT("fit", "Fit", "ملائمة"),
    ZOOM("zoom", "Zoom", "تكبير");

    fun next(): DesktopAspectMode = when (this) {
        STRETCH -> FIT
        FIT -> ZOOM
        ZOOM -> STRETCH
    }

    companion object {
        fun fromKey(raw: String?): DesktopAspectMode =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: STRETCH
    }
}

internal data class DesktopSettings(
    val arabic: Boolean = false,
    val disabledProviders: Set<String> = emptySet(),
    val scheduleSource: String = "yacine",
    val pinnedChannels: Set<String> = emptySet(),
    val volume: Int = 100,
    val aspectMode: DesktopAspectMode = DesktopAspectMode.STRETCH,
    val lastCatalogCheckMs: Long = 0L,
    val lastAppUpdateCheckMs: Long = 0L
)

internal object DesktopPaths {
    val appDataDir: File by lazy {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val base = when {
            os.contains("win") -> System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: File(System.getProperty("user.home"), "AppData/Local")
            os.contains("mac") -> File(System.getProperty("user.home"), "Library/Application Support")
            else -> System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: File(System.getProperty("user.home"), ".local/share")
        }
        File(base, "AnaShot").apply { mkdirs() }
    }

    val cacheDir: File by lazy { File(appDataDir, "cache").apply { mkdirs() } }
    val providersDir: File by lazy { File(appDataDir, "providers-v2").apply { mkdirs() } }
    val providerStateDir: File by lazy { File(appDataDir, "provider-state").apply { mkdirs() } }
    val settingsFile: File by lazy { File(appDataDir, "settings.json") }
}

internal class DesktopSettingsStore(private val file: File = DesktopPaths.settingsFile) {
    @Synchronized
    fun load(): DesktopSettings {
        if (!file.isFile) return DesktopSettings()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            DesktopSettings(
                arabic = root.optBoolean("arabic", false),
                disabledProviders = root.optJSONArray("disabledProviders").toStringSet(),
                scheduleSource = root.optString("scheduleSource", "yacine").ifBlank { "yacine" },
                pinnedChannels = root.optJSONArray("pinnedChannels").toStringSet(),
                volume = root.optInt("volume", 100).coerceIn(0, 150),
                aspectMode = DesktopAspectMode.fromKey(root.optString("aspectMode", "stretch")),
                lastCatalogCheckMs = root.optLong("lastCatalogCheckMs", 0L),
                lastAppUpdateCheckMs = root.optLong("lastAppUpdateCheckMs", 0L)
            )
        }.getOrDefault(DesktopSettings())
    }

    @Synchronized
    fun save(settings: DesktopSettings) {
        runCatching {
            file.parentFile?.mkdirs()
            val obj = JSONObject()
                .put("arabic", settings.arabic)
                .put("disabledProviders", JSONArray(settings.disabledProviders.sorted()))
                .put("scheduleSource", settings.scheduleSource)
                .put("pinnedChannels", JSONArray(settings.pinnedChannels.sorted()))
                .put("volume", settings.volume)
                .put("aspectMode", settings.aspectMode.key)
                .put("lastCatalogCheckMs", settings.lastCatalogCheckMs)
                .put("lastAppUpdateCheckMs", settings.lastAppUpdateCheckMs)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(obj.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(obj.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        val out = LinkedHashSet<String>(length())
        for (i in 0 until length()) {
            optString(i, "").takeIf { it.isNotBlank() }?.let(out::add)
        }
        return out
    }
}
