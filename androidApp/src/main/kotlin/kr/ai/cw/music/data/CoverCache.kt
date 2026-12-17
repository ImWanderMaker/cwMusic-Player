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
    private data class Entry(val file: File, val pixels: Int, val fetched: Long, val bytes: Long)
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
                used -= entry.bytes
                file.delete()
            }
        }
    }
    private fun dir(context: Context) = File(context.cacheDir, "cw-covers")

    private fun init(context: Context) {
        if (initialized) return
        val files = dir(context).listFiles().orEmpty()
        for ((file, _) in files.map { it to it.lastModified() }.sortedBy { it.second }) {
            val parts = file.name.split('_')
            val pixels = parts.getOrNull(1)?.toIntOrNull()
            val fetched = parts.getOrNull(2)?.toLongOrNull()
            if (parts.size != 3 || pixels == null || fetched == null || parts[0].length != 64) {
                file.delete()
                continue
            }
            put(parts[0], Entry(file, pixels, fetched, file.length()))
        }
        initialized = true
        trim(context)
    }

    private fun put(id: String, entry: Entry) {
        entries.put(id, entry)?.let {
            used -= it.bytes
            if (it.file != entry.file) it.file.delete()
        }
        used += entry.bytes
        recent[id] = entry.file
    }

    private fun trim(context: Context) {
        val limit = SettingsStore(context).coverLimitMb * 1024L * 1024L
        val iterator = entries.values.iterator()
        while (used > limit && iterator.hasNext()) {
            val old = iterator.next()
            if (old.file.delete() || !old.file.exists()) {
                iterator.remove()
                recent.remove(old.file.name.substringBefore('_'))
                used -= old.bytes
            }
        }
    }

    @Synchronized fun usage(context: Context): Long {
        init(context)
        val iterator = entries.values.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!entry.file.exists()) {
                used -= entry.bytes
                recent.remove(entry.file.name.substringBefore('_'))
                iterator.remove()
            }
        }
        trim(context)
        return used
    }

    @Synchronized fun clear(context: Context) {
        generation++
        retryAfter.clear()
        dir(context).deleteRecursively()
        entries.clear()
        recent.clear()
        used = 0L
        initialized = false
    }

    private fun lookup(context: Context, key: CoverKey): Entry? {
        init(context)
        val entry = entries[key.id] ?: return null
        if (!entry.file.exists()) {
            entries.remove(key.id)
            recent.remove(key.id)
            used -= entry.bytes
            return null
        }
        val now = System.currentTimeMillis()
        if (now - entry.file.lastModified() > 60_000L) entry.file.setLastModified(now)
        return entry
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
                    val file = File(directory, "${key.id}_${key.pixels}_$now")
                    if (!temp.renameTo(file)) return null
                    put(key.id, Entry(file, key.pixels, now, file.length()))
                    trim(context)
                    return file
                }
            } finally {
                temp.delete()
            }
        }
    }
}
