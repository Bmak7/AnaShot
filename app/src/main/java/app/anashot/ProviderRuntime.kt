package app.anashot

import android.content.Context
import app.anashot.api.MatchProvider
import app.anashot.api.StatefulProvider
import dalvik.system.DexClassLoader
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class Report(
    val message: String,
    val installed: List<Installed>,
    val retry: Boolean = false,
    val revision: Long = 0L,
    val updated: Boolean = false
)

/**
 * One writer for foreground refresh and WorkManager. Provider handles already handed
 * to a player remain valid after a registry change. Never execute unsigned code.
 */
internal class ProviderRuntime private constructor(private val context: Context) {
    companion object {
        internal const val REFRESH_INTERVAL_MS = 6L * 60 * 60 * 1000L
        @Volatile private var instance: ProviderRuntime? = null
        fun get(context: Context): ProviderRuntime = instance ?: synchronized(this) {
            instance ?: ProviderRuntime(context.applicationContext).also { instance = it }
        }
    }

    private val store = context.getSharedPreferences(if (BuildConfig.LAB) "registry-v2" else "registry-public-v2", Context.MODE_PRIVATE)
    private val directory = File(context.noBackupFilesDir, "providers-v2").apply { mkdirs() }
    private val stateDirectory = File(context.noBackupFilesDir, "provider-state").apply { mkdirs() }
    private val loaded = linkedMapOf<String, Installed>()
    private var restored = false
    private var bundledRevision = 0L
    private fun file(entry: Entry) = File(directory, "${entry.digest}.jar")
    private fun saved(slot: String, id: String): Entry? {
        val envelope = store.getString("$slot:$id", null) ?: return null
        // Expiry limits acceptance of new releases. Previously verified installs work offline.
        return runCatching {
            Catalog.verify(envelope).entries.single { it.id == id && !it.revoked && it.compatible }
        }.getOrNull()
    }

    private fun report(message: String, retry: Boolean = false, updated: Boolean = false) =
        Report(
            message = message,
            installed = loaded.values.sortedBy { it.entry.id },
            retry = retry,
            revision = store.getLong("revision", 0L),
            updated = updated
        )

    @Synchronized
    fun restore(): Report {
        if (restored) return report("Saved providers")
        // An incomplete load after a process crash must never cause a startup loop.
        store.getString("loading", null)?.let {
            check(store.edit().putBoolean("bad:$it", true).remove("loading").commit())
        }
        val ids = store.all.keys.filter { it.startsWith("active:") }.map { it.substringAfter(':') }
        for (id in ids) {
            for (slot in listOf("active", "backup")) {
                val entry = saved(slot, id) ?: continue
                if (store.getBoolean("bad:${entry.digest}", false)) continue
                val handle = runCatching { open(entry) }.getOrNull() ?: continue
                if (slot == "backup") {
                    check(store.edit().putString("active:$id", store.getString("backup:$id", null))
                        .remove("backup:$id").commit())
                }
                loaded[id] = handle
                break
            }
        }
        restored = true
        if (!BuildConfig.LAB) {
            val bundled = context.assets.open("catalog/providers.json").bufferedReader().use { it.readText() }
            bundledRevision = runCatching { Catalog.verify(bundled).revision }.getOrDefault(0L)
            if ((loaded.isEmpty() && store.getLong("revision", 0) == 0L) || bundledRevision > store.getLong("revision", 0)) {
                install(bundled, bundled = true)
            }
        }
        return report("Saved providers")
    }

    @Synchronized
    fun refresh(force: Boolean, ignoreInterval: Boolean = false): Report {
        restore()
        val now = System.currentTimeMillis()
        if (!force && !ignoreInterval && loaded.isNotEmpty() && now - store.getLong("lastSuccess", 0) in 0 until REFRESH_INTERVAL_MS)
            return report("Up to date")
        val envelope = try {
            download(BuildConfig.CATALOG, MAX_CATALOG).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            return report("Catalog unavailable", true)
        }
        return install(envelope, bundled = false)
    }

    private fun install(envelope: String, bundled: Boolean): Report {
        val now = System.currentTimeMillis()
        val catalog = try {
            Catalog.verify(envelope).also {
                require(it.expires > System.currentTimeMillis())
                val last = store.getLong("revision", 0)
                // A local APK may ship ahead of the public release. Reject the older
                // catalog without reporting a network error or changing installed state.
                if (!bundled && it.revision < last && last == bundledRevision && loaded.isNotEmpty()) {
                    return report("Newer bundled catalog")
                }
                require(it.revision > last ||
                    (it.revision == last && it.hash == store.getString("hash", null)))
            }
        } catch (_: Exception) {
            return report("Catalog rejected")
        }

        val previousRevision = store.getLong("revision", 0L)
        // Explicit revocations and the replay barrier are committed in the same transaction.
        val edit = store.edit().putLong("revision", catalog.revision).putString("hash", catalog.hash)
        for (item in catalog.entries.filter { it.revoked }) {
            edit.remove("active:${item.id}").remove("backup:${item.id}")
                .putInt("revoked:${item.id}", maxOf(item.version, store.getInt("revoked:${item.id}", 0)))
            loaded.remove(item.id)
        }
        check(edit.commit())

        val problems = mutableListOf<String>()
        var retry = false
        var changedAny = catalog.revision > previousRevision
        for (item in catalog.entries.filterNot { it.revoked }) {
            val id = item.id
            val current = loaded[id]?.entry
            val high = store.getInt("highest:$id", 0)
            when {
                !item.compatible -> problems.add("$id incompatible")
                item.version <= store.getInt("revoked:$id", 0) ||
                    item.version < high ||
                    (item.version == high && item.digest != store.getString("digest:$id", null)) ->
                    problems.add("$id downgrade blocked")
                store.getBoolean("bad:${item.digest}", false) -> problems.add("$id quarantined")
                current == item -> continue
                else -> try {
                    stage(item, bundled)
                    val candidate = open(item)
                    val next = store.edit()
                    if (current != null && current.digest != item.digest) {
                        next.putString("backup:$id", store.getString("active:$id", null))
                    }
                    check(next.putString("active:$id", envelope)
                        .putInt("highest:$id", item.version).putString("digest:$id", item.digest).commit())
                    loaded[id] = candidate
                    changedAny = true
                } catch (_: Exception) {
                    problems.add("$id update failed")
                    retry = true
                }
            }
        }
        val keep = loaded.values.flatMap { listOfNotNull(it.entry.digest, saved("backup", it.entry.id)?.digest) }.toSet()
        directory.listFiles()?.filter { it.nameWithoutExtension !in keep }?.forEach { it.delete() }
        pruneCodeCache(keep)
        if (!retry && !bundled) store.edit().putLong("lastSuccess", now).apply()
        return report(
            message = problems.joinToString(", ").ifEmpty { "Catalog ${catalog.revision} ready" },
            retry = retry,
            updated = changedAny && !bundled && problems.isEmpty()
        )
    }

    private fun pruneCodeCache(keepDigests: Set<String>) {
        val digestRegex = Regex("^[0-9a-f]{64}$")
        fun sweep(dir: File) {
            dir.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    sweep(child)
                } else {
                    val base = child.name.substringBefore('.')
                    if (digestRegex.matches(base) && base !in keepDigests) {
                        child.delete()
                    }
                }
            }
        }
        runCatching { sweep(context.codeCacheDir) }
    }

    private fun stage(entry: Entry, bundled: Boolean) {
        val target = file(entry)
        if (verified(entry)) return
        val data = if (bundled) context.assets.open("catalog/${entry.id}.jar").use { it.readBytes() }
            else download(entry.url, MAX_MODULE)
        require(data.sha256() == entry.digest)
        val temp = File.createTempFile("incoming", ".tmp", directory)
        try {
            temp.outputStream().use {
                // Required by Android 14+. Only this already-open descriptor can write.
                check(temp.setReadOnly())
                it.write(data)
                it.fd.sync()
            }
            check(temp.renameTo(target))
        } finally {
            temp.delete()
        }
    }

    private fun verified(entry: Entry): Boolean {
        val jar = file(entry)
        return jar.isFile && !jar.canWrite() && jar.length() in 1..MAX_MODULE.toLong() &&
            jar.readBytes().sha256() == entry.digest
    }

    private fun open(entry: Entry): Installed {
        require(verified(entry))
        check(store.edit().putString("loading", entry.digest).commit())
        val executor = Executors.newSingleThreadExecutor()
        val task = executor.submit<Installed> {
            val loader = DexClassLoader(file(entry).path, context.codeCacheDir.path, null, context.classLoader)
            val clazz = loader.loadClass(entry.className).asSubclass(MatchProvider::class.java)
            check(clazz.classLoader === loader)
            val provider = clazz.getDeclaredConstructor().newInstance()
            check(provider.id == entry.id && provider.version == entry.version)
            if (provider is StatefulProvider) {
                provider.initStorage(File(stateDirectory, entry.id).apply { mkdirs() })
            }
            provider.selfTest()
            Installed(entry, provider)
        }
        try {
            return task.get(8, TimeUnit.SECONDS)
        } catch (e: Exception) {
            task.cancel(true)
            store.edit().putBoolean("bad:${entry.digest}", true).commit()
            throw e
        } finally {
            executor.shutdownNow()
            store.edit().remove("loading").commit()
        }
    }
}
