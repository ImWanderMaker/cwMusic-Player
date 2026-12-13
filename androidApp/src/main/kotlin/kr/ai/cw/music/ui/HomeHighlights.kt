package kr.ai.cw.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kr.ai.cw.music.R
import kr.ai.cw.music.data.HomeSnapshot
import kr.ai.cw.music.data.LibrarySyncStore
import kr.ai.cw.music.data.selectAutoTracks
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult

@Composable
internal fun MusicSearchField(
    value: String, change: (String) -> Unit, title: Int, modifier: Modifier,
    hint: Int? = null, compact: Boolean = false,
) {
    OutlinedTextField(
        value = value, onValueChange = change, modifier = modifier,
        singleLine = true, shape = RoundedCornerShape(14.dp),
        leadingIcon = { Glyph(Mark.Search, size = 21.dp) },
        label = { Text(stringResource(title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = if (hint != null) {
            { Text(stringResource(hint), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else null,
        trailingIcon = if (value.isNotEmpty() && !compact) {
            { DeckButton(Mark.Clear, stringResource(R.string.a11y_search_clear)) { change("") } }
        } else null,
    )
}

@Composable
internal fun rememberHomeSnapshot(
    session: Session, store: LibrarySyncStore, version: Long, reload: Int,
): HomeSnapshot? {
    var data by remember(session) { mutableStateOf<HomeSnapshot?>(null) }
    LaunchedEffect(session, version, reload) {
        data = try {
            withContext(Dispatchers.IO) { store.homeSnapshot(session.scope) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    return data
}

@Composable
internal fun rememberSmartMix(
    session: Session, snapshot: HomeSnapshot?, active: Track?, reload: Int,
): List<Track> {
    // Freeze the seed for this visit. Playing a suggestion must not reorder the shelf.
    val seed = remember(session, reload) { active }
    var mix by remember(session) { mutableStateOf<List<Track>>(emptyList()) }
    LaunchedEffect(session, snapshot, reload) {
        if (snapshot == null && reload == 0) return@LaunchedEffect
        val seeds = (snapshot?.recent.orEmpty().filterNot { it.id == seed?.id } +
            listOfNotNull(seed)).takeLast(5)
        val excluded = seeds.map { it.id }.toSet()
        val pool = snapshot?.sample.orEmpty()
        fun rank(extra: List<Track>): List<Track> {
            val all = extra + pool
            val picked = selectAutoTracks(seeds, all, excluded, count = 5)
            return picked.ifEmpty { all.distinctBy { it.id }.take(5) }
        }
        val local = rank(emptyList())
        if (local.isNotEmpty()) mix = local
        try {
            val last = seeds.lastOrNull()
            val similar = if (last != null) {
                (session.client.getSimilarSongs(session.server, session.credentials, last.id, count = 30)
                    as? NavidromeResult.Success)?.value.orEmpty()
            } else emptyList()
            val random = if (similar.size < 5) {
                (session.client.getRandomSongs(session.server, session.credentials,
                    count = 30, genre = null) as? NavidromeResult.Success)?.value.orEmpty()
            } else emptyList()
            mix = rank(similar + random)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mix = local
        }
    }
    return mix
}

@Composable
internal fun SmartPlayShelf(
    session: Session, mix: List<Track>, refresh: () -> Unit, play: (List<Track>, Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.home_smart_mix), Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge)
        DeckButton(Mark.Refresh, stringResource(R.string.common_refresh), click = refresh)
        if (mix.isNotEmpty()) {
            Button(onClick = { play(mix, 0) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Glyph(Mark.Play, size = 16.dp)
                Text(stringResource(R.string.common_play_all), Modifier.padding(start = 4.dp))
            }
        }
    }
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 12.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(mix, key = { _, track -> track.id }) { index, track ->
            Column(Modifier.width(112.dp).clickable { play(mix, index) }) {
                Box {
                    CoverImage(session.coverUrl(track.coverArtId), track.title, size = 112.dp)
                    Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).size(28.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
                        contentAlignment = Alignment.Center) {
                        Glyph(Mark.Play, color = MaterialTheme.colorScheme.onPrimary, size = 16.dp)
                    }
                }
                Text(track.title, Modifier.padding(top = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall)
                Text(track.artist.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun LibraryCards(data: HomeSnapshot) {
    val counts = data.counts
    if (counts.lastSyncMs == 0L) return
    val number = NumberFormat.getIntegerInstance()
    val cards = listOf(
        R.string.home_stat_tracks to number.format(counts.trackCount),
        R.string.home_stat_albums to number.format(counts.albumCount),
        R.string.home_stat_artists to number.format(counts.artistCount),
        R.string.home_stat_folders to (data.folderCount?.let { number.format(it) } ?: "—"),
        R.string.home_stat_size to (data.bytes?.let { formatBytes(it) } ?: "—"),
        R.string.home_stat_duration to when (val t = data.seconds) {
            null -> "—"
            in 0L..3599L -> stringResource(R.string.home_stat_minutes, t / 60)
            else -> stringResource(R.string.home_stat_hours, t / 3600)
        },
    )
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.home_last_sync), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        cards.chunked(3).forEach { line ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { (label, value) ->
                    Column(Modifier.weight(1f).fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surfaceVariant, shape)
                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .12f), shape)
                        .padding(horizontal = 3.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(value, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(label), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
