package kr.ai.cw.music.data

import android.content.Context
import java.io.File
import kr.ai.cw.music.playback.StreamCache

/**
 * Initialization and data management (spec 9.12). Each reset
 * touches only its own scope: settings reset keeps accounts and
 * downloads, cache clear keeps manual originals, library reset
 * keeps everything else, and full reset returns this device to
 * first-run state without touching server data or other devices.
 * Download files are deleted only on explicit choice.
 */
object DataReset {

    /** Streaming + image + external-lyrics caches (spec 9.12). */
    fun clearCaches(context: Context) {
        val appContext = context.applicationContext
        StreamCache.clear(appContext)
        CoverCache.clear(appContext)
        ExternalLyricsStore(appContext).clearCache()
        // Coil image cache lives under cacheDir; clear image-like
        // cache directories but never the download partials.
        listOf("image_cache", "coil3_image_cache", "coil_image_cache")
            .forEach { name ->
                File(appContext.cacheDir, name).deleteRecursively()
            }
    }

    /** Search history of one account (spec 9.12). */
    fun clearSearchHistory(context: Context, scope: String) {
        LibraryPrefs(context).clearRecentSearches(scope)
    }

    /** Local library DB of one account (spec 9.12). */
    fun clearLibrary(context: Context, scope: String) {
        LibrarySyncStore(context).clearScope(scope)
    }

    /**
     * Account deletion cleanup (spec 9.8/9.12): local library,
     * search history/pins/view prefs, saved playback state and
     * pending play reports of that account. Downloaded files are
     * shared per server+songId and stay (spec 4.1); the caller
     * removes the stored credentials via AccountStore.
     */
    fun clearAccountData(context: Context, account: SavedAccount) {
        val scope = account.id
        LibrarySyncStore(context).clearScope(scope)
        LibraryPrefs(context).clearScope(scope)
        PlaybackStateStore(context).clear(scope)
        SettingsStore(context).removePendingScrobblesForAccount(scope)
    }

    /**
     * Full reset (spec 9.12): accounts/credentials, settings,
     * library DB, caches, playback state, detailed log and the
     * download registry. Files are deleted only when
     * [deleteDownloadFiles] is explicitly true; otherwise shared
     * files remain on disk unregistered.
     */
    fun fullReset(
        context: Context,
        downloadManager: DownloadManager,
        deleteDownloadFiles: Boolean,
    ) {
        val appContext = context.applicationContext
        if (deleteDownloadFiles) {
            downloadManager.deleteAllDownloadsEverywhere()
        } else {
            downloadManager.clearRegistryOnly()
        }
        AccountStore(appContext).clear()
        SettingsStore(appContext).resetSettingsOnly()
        // resetSettingsOnly keeps pending reports; a full reset
        // must not keep account-linked data at all.
        val settings = SettingsStore(appContext)
        settings.removePendingScrobbles(settings.pendingScrobbles())
        LibraryPrefs(appContext).clearAll()
        LibrarySyncStore(appContext).clearAll()
        PlaybackStateStore(appContext).clearAll()
        DiagnosticsLog.clear(appContext)
        kr.ai.cw.music.connect.ConnectStore(appContext).clearAll()
        kr.ai.cw.music.connect.ConnectManager.stop(clearSession = false)
        clearCaches(appContext)
        CoverCache.clear(appContext, includeDownloads = true)
    }
}
