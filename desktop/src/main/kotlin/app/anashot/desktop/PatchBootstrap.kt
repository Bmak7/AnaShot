package app.anashot.desktop

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.net.URLClassLoader
import java.security.MessageDigest
import java.util.Enumeration

/**
 * Lightweight launcher entry point for AnaShot Desktop.
 *
 * Checks `%LOCALAPPDATA%\AnaShot\app-patch\active.json` for a verified <1 MB delta patch
 * (`desktop.jar`, `core.jar`, `provider-api.jar`) matching the installed runtime version.
 * When a newer valid patch exists, loads `app.anashot.*` child-first from the patch JARs
 * so normal updates require <1 MB download, zero UAC, and zero installer wizard.
 * Any failure automatically rolls back `active.json` and launches the bundled app.
 */
object PatchBootstrap {
    private const val ENTRY_CLASS = "app.anashot.desktop.MainKt"
    private const val ENTRY_METHOD = "launchApp"

    @JvmStatic
    fun main(args: Array<String>) {
        val patchDir = File(resolveAppDataDir(), "app-patch")
        val bundledVersionCode = DesktopBuildConfig.VERSION_CODE
        val bundledRuntimeVersion = DesktopBuildConfig.RUNTIME_VERSION

        val patchUrls = resolveValidPatchUrls(
            patchDir = patchDir,
            bundledVersionCode = bundledVersionCode,
            bundledRuntimeVersion = bundledRuntimeVersion
        )

        if (patchUrls != null) {
            try {
                val loader = ChildFirstPatchClassLoader(patchUrls, PatchBootstrap::class.java.classLoader)
                Thread.currentThread().contextClassLoader = loader
                val mainClass = loader.loadClass(ENTRY_CLASS)
                mainClass.getMethod(ENTRY_METHOD).invoke(null)
                return
            } catch (t: Throwable) {
                System.err.println("AnaShot patch launch failed, rolling back to bundled app: ${t.message}")
                runCatching { File(patchDir, "active.json").delete() }
            }
        }

        // Launch bundled app directly on the system classloader
        val mainClass = Class.forName(ENTRY_CLASS)
        mainClass.getMethod(ENTRY_METHOD).invoke(null)
    }

    internal fun resolveAppDataDir(): File {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val base = when {
            os.contains("win") -> System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: File(System.getProperty("user.home"), "AppData/Local")
            os.contains("mac") -> File(System.getProperty("user.home"), "Library/Application Support")
            else -> System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: File(System.getProperty("user.home"), ".local/share")
        }
        return File(base, "AnaShot")
    }

    internal fun resolveValidPatchUrls(
        patchDir: File,
        bundledVersionCode: Int,
        bundledRuntimeVersion: Int
    ): Array<URL>? {
        val activeFile = File(patchDir, "active.json")
        if (!activeFile.isFile) return null
        return runCatching {
            val json = JSONObject(activeFile.readText(Charsets.UTF_8))
            val patchVersionCode = json.getInt("versionCode")
            val patchRuntimeVersion = json.getInt("runtimeVersion")
            if (patchRuntimeVersion != bundledRuntimeVersion || patchVersionCode <= bundledVersionCode) {
                // Bundled installation is already equal/newer or runtime changed; retire old patch.
                activeFile.delete()
                return null
            }
            val versionDir = File(patchDir, "v$patchVersionCode")
            val jars = json.getJSONArray("jars")
            val hashes = json.getJSONObject("sha256")
            if (jars.length() == 0) return null

            val urls = ArrayList<URL>(jars.length())
            for (i in 0 until jars.length()) {
                val name = jars.getString(i)
                if (name.contains("/") || name.contains("\\") || name.contains("..") || !name.endsWith(".jar")) {
                    activeFile.delete()
                    return null
                }
                val jarFile = File(versionDir, name)
                val expectedSha = hashes.optString(name, "").lowercase()
                if (!jarFile.isFile || expectedSha.length != 64 || sha256Hex(jarFile) != expectedSha) {
                    activeFile.delete()
                    return null
                }
                urls.add(jarFile.toURI().toURL())
            }
            urls.toTypedArray()
        }.getOrElse {
            runCatching { activeFile.delete() }
            null
        }
    }

    internal fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Loads `app.anashot.*` classes (except bootstrap classes) from the verified patch JARs first,
 * delegating JDK, Compose, Skiko, OkHttp, JNA, and all other dependencies to the parent classloader.
 */
internal class ChildFirstPatchClassLoader(
    urls: Array<URL>,
    parent: ClassLoader
) : URLClassLoader(urls, parent) {

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        synchronized(getClassLoadingLock(name)) {
            findLoadedClass(name)?.let { loaded ->
                if (resolve) resolveClass(loaded)
                return loaded
            }
            val childFirst = name.startsWith("app.anashot.") &&
                name != PatchBootstrap::class.java.name &&
                name != ChildFirstPatchClassLoader::class.java.name &&
                !name.startsWith("${PatchBootstrap::class.java.name}$")
            if (childFirst) {
                try {
                    val found = findClass(name)
                    if (resolve) resolveClass(found)
                    return found
                } catch (_: ClassNotFoundException) {
                    // Fallback to parent
                }
            }
            return super.loadClass(name, resolve)
        }
    }

    override fun getResource(name: String): URL? {
        if (name.startsWith("icons/")) {
            findResource(name)?.let { return it }
        }
        return super.getResource(name)
    }

    override fun getResources(name: String): Enumeration<URL> {
        if (name.startsWith("icons/")) {
            val local = findResources(name)
            if (local.hasMoreElements()) return local
        }
        return super.getResources(name)
    }
}
