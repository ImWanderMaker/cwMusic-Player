package kr.ai.cw.music.data

import android.content.Context
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.LinkedHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val COVER_DAY = 86_400_000L

internal data class CoverKey(val id: String, val pixels: Int)

internal fun coverKey(url: String): CoverKey? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    val id = parsed.queryParameter("id") ?: return null
    val account = parsed.queryParameter("u").orEmpty()
    val scope = parsed.newBuilder().query(null).fragment(null).build()
    val bytes = "$scope\u0000$account\u0000$id".toByteArray()
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = java.math.BigInteger(1, digest).toString(16).padStart(64, '0')
    return CoverKey(hex, parsed.queryParameter("size")?.toIntOrNull() ?: 300)
}

internal fun refreshPixels(requested: Int, cached: Int?) = maxOf(requested, cached ?: 0)

internal fun needsCoverRefresh(age: Long, stored: Int, requested: Int, days: Int = 0) =
    stored < requested || (days > 0 && (age < 0 || age >= days * COVER_DAY))

/** One image per server/account/cover. File name tracks freshness, mtime tracks LRU. */
internal object CoverCache {
    private data class Entry(val file: File, val pixels: Int, val fetched: Long, val bytes: Long, val owner: String? = null) {
        val cacheBytes get() = if (owner == null) bytes else 0L
    }
    private val owners = mutableMapOf<String, String>()
    private var needsOrdering = true
    private fun savedDir(context: Context) = File(context.noBackupFilesDir, "download-covers")
    private val storedCount = androidx.compose.runtime.mutableStateOf(0)
    val count get() = storedCount.value
    private val entries = LinkedHashMap<String, Entry>(128, .75f, true)
    private val recent = java.util.concurrent.ConcurrentHashMap<String, File>()

    // Compose may read this without disk I/O or waiting for the startup scan.
    fun recentFile(url: String): File? {
        if (recent.isEmpty()) return null
        val key = coverKey(url) ?: return null
        return recent[key.id]
    }
    private val client by lazy { OkHttpClient.Builder().build() }
    private val locks = Array(64) { Mutex() }
    private val requests = Semaphore(4)
    private var initialized = false
    private var used = 0L
    private var generation = 0L
    private val retryAfter = LinkedHashMap<String, Long>()

    @Synchronized private fun cooldown(id: String) {
        retryAfter[id] = android.os.SystemClock.elapsedRealtime() + 60_000L
        if (retryAfter.size > 512) retryAfter.remove(retryAfter.keys.first())
    }

    suspend fun discardBroken(url: String, file: File) = withContext(Dispatchers.IO) {
        val key = coverKey(url) ?: return@withContext
        synchronized(this@CoverCache) {
            val entry = entries[key.id]
            if (entry != null && entry.file == file) {
                entries.remove(key.id)
                recent.remove(key.id)
                used -= entry.cacheBytes
                storedCount.value = entries.size
                file.delete()
            }
        }
    }
    private fun dir(context: Context) = File(context.cacheDir, "cw-covers")

    private fun init(context: Context) {
        if (initialized) return
        // Defer reading timestamps and sorting until an eviction is actually necessary.
        val saved = savedDir(context)
        val folders = saved.listFiles().orEmpty().filter { it.isDirectory } + dir(context)
        for (folder in folders) for (file in folder.listFiles().orEmpty()) {
            val owner = if (folder.parentFile == saved) folder.name else null
            val parts = file.name.split('_')
            val pixels = parts.getOrNull(1)?.toIntOrNull()
            val fetched = parts.getOrNull(2)?.toLongOrNull()
            if (parts.size != 3 || pixels == null || fetched == null || parts[0].length != 64) {
                file.delete()
                continue
            }
            if (owner != null) owners[parts[0]] = owner
            if (owner == null && entries[parts[0]]?.owner != null) {
                file.delete()
                continue
            }
            val prior = entries[parts[0]]
            if (prior != null && prior.fetched > fetched) file.delete()
            else put(parts[0], Entry(file, pixels, fetched, file.length(), owner))
        }
        initialized = true
        storedCount.value = entries.size
        trim(context)
    }

    private fun put(id: String, entry: Entry) {
        entries.put(id, entry)?.let {
            used -= it.cacheBytes
            if (it.file != entry.file) it.file.delete()
        }
        used += entry.cacheBytes
        if (initialized) storedCount.value = entries.size
        recent[id] = entry.file
    }

    private fun trim(context: Context) {
        val limit = SettingsStore(context).coverLimitMb * 1024L * 1024L
        if (used <= limit) return
        if (needsOrdering) {
            val sorted = entries.toList().map { it to it.second.file.lastModified() }.sortedBy { it.second }
            entries.clear()
            for ((pair, _) in sorted) entries[pair.first] = pair.second
            needsOrdering = false
        }
        val iterator = entries.values.iterator()
        while (used > limit && iterator.hasNext()) {
            val old = iterator.next()
            if (old.owner != null) continue
            if (old.file.delete() || !old.file.exists()) {
                iterator.remove()
                recent.remove(old.file.name.substringBefore('_'))
                used -= old.bytes
            }
        }
        storedCount.value = entries.size
    }

    @Synchronized fun usage(context: Context): Long {
        init(context)
        val iterator = entries.values.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!entry.file.exists()) {
                used -= entry.cacheBytes
                recent.remove(entry.file.name.substringBefore('_'))
                iterator.remove()
            }
        }
        storedCount.value = entries.size
        trim(context)
        return used
    }

    @Synchronized fun clear(context: Context, includeDownloads: Boolean = false) {
        generation++
        retryAfter.clear()
        dir(context).deleteRecursively()
        if (includeDownloads) {
            owners.clear()
            savedDir(context).deleteRecursively()
        }
        entries.clear()
        recent.clear()
        used = 0L
        storedCount.value = 0
        initialized = false
        needsOrdering = true
        init(context)
    }

    private fun lookup(context: Context, key: CoverKey): Entry? {
        init(context)
        val entry = entries[key.id] ?: return null
        if (!entry.file.exists()) {
            entries.remove(key.id)
            recent.remove(key.id)
            used -= entry.cacheBytes
            storedCount.value = entries.size
            return null
        }
        val now = System.currentTimeMillis()
        if (now - entry.file.lastModified() > 60_000L) entry.file.setLastModified(now)
        return entry
    }

    // Store one cover per album outside the disposable cache while a download references it.
    suspend fun keepDownloads(context: Context, scopeUrl: String, urls: List<String>, canFetch: () -> Boolean) =
        withContext(Dispatchers.IO) {
            val owner = coverKey(scopeUrl)?.id ?: return@withContext
            val wanted = urls.mapNotNull { url -> coverKey(url)?.id?.let { it to url } }.toMap()
            val missing = synchronized(this@CoverCache) {
                init(context)
                for (id in owners.filterValues { it == owner }.keys - wanted.keys) {
                    owners.remove(id)
                    val entry = entries[id] ?: continue
                    if (entry.owner == owner) {
                        entries.remove(id)
                        recent.remove(id)
                        entry.file.delete()
                    }
                }
                val folder = File(savedDir(context), owner)
                if (wanted.isNotEmpty()) folder.mkdirs()
                val absent = mutableListOf<String>()
                for ((id, url) in wanted) {
                    owners[id] = owner
                    val old = entries[id]
                    if (old == null || !old.file.exists()) {
                        absent.add(url)
                    } else if (old.owner == null) {
                        val saved = File(folder, old.file.name)
                        if (old.file.renameTo(saved)) put(id, old.copy(file = saved, owner = owner))
                    }
                }
                storedCount.value = entries.size
                absent
            }
            for (url in missing) {
                currentCoroutineContext().ensureActive()
                if (!canFetch()) break
                load(context, url, false)
            }
        }

    suspend fun load(context: Context, url: String, offline: Boolean, show: (File) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            val key = coverKey(url) ?: return@withContext
            val (epoch, cached) = synchronized(this@CoverCache) { generation to lookup(context, key) }
            cached?.let { show(it.file) }
            if (offline) return@withContext
            val days = SettingsStore(context).coverRefreshDays
            if (cached?.fresh(key, days) == true) return@withContext
            locks[key.id.hashCode() and 63].withLock {
                val current = synchronized(this@CoverCache) { lookup(context, key) }
                if (current?.fresh(key, days) == true) {
                    if (current.file != cached?.file) show(current.file)
                    return@withLock
                }
                requests.withPermit {
                    if (SettingsStore(context).offlineMode ||
                        synchronized(this@CoverCache) {
                            epoch != generation || (retryAfter[key.id] ?: 0L) > android.os.SystemClock.elapsedRealtime()
                        }) return@withPermit
                    val pixels = refreshPixels(key.pixels, current?.pixels)
                    val target = if (pixels == key.pixels) url else
                        url.toHttpUrlOrNull()?.newBuilder()?.setQueryParameter("size", pixels.toString())
                            ?.build()?.toString() ?: return@withPermit
                    val result = try {
                        fetch(context, key.copy(pixels = pixels), target, epoch)
                    } catch (_: IOException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                    currentCoroutineContext().ensureActive()
                    if (result != null) show(result)
                    else synchronized(this@CoverCache) { if (epoch == generation) cooldown(key.id) }
                }
            }
        }

    private fun Entry.fresh(key: CoverKey, days: Int) =
        !needsCoverRefresh(System.currentTimeMillis() - fetched, pixels, key.pixels, days)

    private suspend fun fetch(context: Context, key: CoverKey, url: String, epoch: Long): File? {
        currentCoroutineContext().ensureActive()
        val request = Request.Builder().url(url).build()
        val call = client.newCall(request)
        return coroutineScope {
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                receive(context, key, epoch, call)
            } finally {
                watcher.cancel()
            }
        }
    }

    private suspend fun receive(context: Context, key: CoverKey, epoch: Long, call: okhttp3.Call): File? {
        call.execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val directory = dir(context).apply { mkdirs() }
            val temp = File.createTempFile("incoming", ".tmp", directory)
            try {
                temp.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    val input = body.byteStream()
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > 16L * 1024 * 1024) return null
                        output.write(buffer, 0, n)
                    }
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temp.path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                synchronized(this) {
                    if (generation != epoch) return null
                    val now = System.currentTimeMillis()
                    val owner = owners[key.id]
                    val folder = if (owner == null) directory else File(savedDir(context), owner).apply { mkdirs() }
                    val file = File(folder, "${key.id}_${key.pixels}_$now")
                    if (!temp.renameTo(file)) return null
                    put(key.id, Entry(file, key.pixels, now, file.length(), owner))
                    trim(context)
                    return file
                }
            } finally {
                temp.delete()
            }
        }
    }
}
