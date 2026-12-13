package kr.ai.cw.music.playback

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import kr.ai.cw.music.data.SettingsStore

/**
 * Streaming auto-cache (spec 4.2/9.4, phase 7): Media3 [SimpleCache]
 * with an LRU evictor at the configured cap (default 5 GB, default
 * on). Only http(s) streams go through the cache; downloaded
 * originals (file/content URIs) bypass it, and clearing the cache
 * never touches manual downloads.
 *
 * Stream URLs carry a fresh auth salt per play, so items set a
 * stable custom cache key (see trackToMediaItem); without it the
 * cache would never hit. Quality is part of that key, so a cached
 * lower-quality copy is not served for an original-quality request
 * (spec 9.4 quality rule, simplified).
 *
 * Enabled/limit settings are read when the playback service builds
 * its player; changing them applies from the next service start
 * (app restart). The singleton is shared with the settings screen
 * for usage display and clearing.
 */
object StreamCache {

    @Volatile
    private var cache: SimpleCache? = null

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, "stream-cache")

    /**
     * Data source factory for the player: cached http(s), direct
     * everything else. Plain [DefaultDataSource] when cache is off.
     */
    fun dataSourceFactory(context: Context): DataSource.Factory {
        val appContext = context.applicationContext
        val settings = SettingsStore(appContext)
        val direct = DefaultDataSource.Factory(appContext)
        if (!settings.cacheEnabled) return direct
        val simpleCache = obtain(appContext, settings.cacheLimitGb)
        val cached = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(direct)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return RoutingDataSourceFactory(direct, cached)
    }

    @Synchronized
    private fun obtain(context: Context, limitGb: Int): SimpleCache {
        cache?.let { return it }
        val dir = cacheDir(context)
        dir.mkdirs()
        val created = SimpleCache(
            dir,
            LeastRecentlyUsedCacheEvictor(limitGb.toLong() * 1024L * 1024L * 1024L),
            StandaloneDatabaseProvider(context),
        )
        cache = created
        return created
    }

    /** Current cache usage in bytes (live cache or on-disk size). */
    fun usageBytes(context: Context): Long {
        cache?.let { return it.cacheSpace }
        val dir = cacheDir(context)
        if (!dir.isDirectory) return 0L
        return dir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    /**
     * Empties the cache (spec 9.4). Manual downloads are separate
     * files/rows and are not affected.
     */
    @Synchronized
    fun clear(context: Context) {
        val live: Cache? = cache
        if (live != null) {
            // Copy: removing while iterating the live key set.
            live.keys.toList().forEach { key -> live.removeResource(key) }
        } else {
            cacheDir(context).deleteRecursively()
        }
    }
}

/**
 * Routes by URI scheme: http(s) streams may be cached, local
 * downloads (file/content) and anything else go direct so originals
 * are never copied into the streaming cache.
 */
private class RoutingDataSourceFactory(
    private val direct: DataSource.Factory,
    private val cached: DataSource.Factory,
) : DataSource.Factory {

    override fun createDataSource(): DataSource =
        RoutingDataSource(direct.createDataSource(), cached.createDataSource())

    override fun setTransferListener(
        transferListener: TransferListener?,
    ): DataSource.Factory {
        direct.setTransferListener(transferListener)
        cached.setTransferListener(transferListener)
        return this
    }
}

private class RoutingDataSource(
    private val direct: DataSource,
    private val cached: DataSource,
) : DataSource {

    private var active: DataSource = direct

    override fun addTransferListener(transferListener: TransferListener) {
        direct.addTransferListener(transferListener)
        cached.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val scheme = dataSpec.uri.scheme?.lowercase()
        active = if (scheme == "http" || scheme == "https") cached else direct
        return active.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active.read(buffer, offset, length)

    override fun getUri() = active.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        active.responseHeaders

    override fun close() {
        active.close()
    }
}
