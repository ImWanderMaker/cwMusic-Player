package kr.ai.cw.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kr.ai.cw.music.data.CoverCache
import kr.ai.cw.music.shared.model.Album

internal val LocalCoverOffline = compositionLocalOf { false }

internal fun upcomingAlbumIndexes(first: Int, last: Int, forward: Boolean, count: Int): List<Int> =
    if (first < 0 || last < first) emptyList()
    else (1..4).map { if (forward) last + it else first - it }.filter { it in 0 until count }

@Composable
internal fun AlbumPrefetch(
    session: Session,
    albums: List<Album>,
    pixels: Int,
    state: Any,
    visible: () -> Triple<Int, Int, Boolean>,
) {
    val context = LocalContext.current.applicationContext
    if (LocalCoverOffline.current) return
    LaunchedEffect(session, albums, state, pixels) {
        snapshotFlow(visible).collectLatest { (first, last, forward) ->
            delay(160)
            for (index in upcomingAlbumIndexes(first, last, forward, albums.size)) {
                val url = session.coverUrl(albums[index].coverArtId, pixels) ?: continue
                CoverCache.load(context, url, false)
            }
        }
    }
}
