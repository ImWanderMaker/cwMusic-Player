package kr.ai.cw.music.data

import kotlin.random.Random
import kr.ai.cw.music.shared.model.Track

/**
 * Auto-selection (spec 3.2, phase 10): when the queue is about to
 * run out, append 10 similar tracks. Candidates come from the
 * server (`getSimilarSongs2`, random songs, favorites) or, offline,
 * from downloads only; this file only ranks them. The original
 * list/playlist is never modified and no playlist is created.
 *
 * Scoring follows the spec factors that the server data supports:
 * artist/genre similarity to the recent seeds, release-year
 * closeness, favorites, rating, play count (unplayed preferred)
 * and reduced same-track / same-artist repetition. Recent-history
 * weighting beyond the seeds is approximated by the seed list the
 * caller passes (last played tracks + current track).
 */
fun selectAutoTracks(
    seeds: List<Track>,
    candidates: List<Track>,
    excludeIds: Set<String>,
    count: Int = 10,
): List<Track> {
    if (count <= 0) return emptyList()
    val seedArtists = seeds.mapNotNull { it.artistId ?: it.artist }.toSet()
    val seedGenres = seeds.mapNotNull { it.genre }.toSet()
    val seedYears = seeds.mapNotNull { it.year }
    val pool = candidates
        .filter { it.id !in excludeIds }
        .distinctBy { it.id }
        .mapIndexed { index, track -> track to index }
        .toMutableList()
    val selected = mutableListOf<Track>()
    var previous: Track? = seeds.lastOrNull()
    while (selected.size < count && pool.isNotEmpty()) {
        val best = pool.maxByOrNull { (track, index) ->
            autoScore(track, index, seedArtists, seedGenres, seedYears, previous)
        } ?: break
        pool.remove(best)
        selected += best.first
        previous = best.first
    }
    return selected
}

private fun autoScore(
    track: Track,
    candidateIndex: Int,
    seedArtists: Set<String>,
    seedGenres: Set<String>,
    seedYears: List<Int>,
    previous: Track?,
): Double {
    // Earlier candidates (similar-songs order) rank higher.
    var score = (100 - candidateIndex).coerceAtLeast(0).toDouble()
    val artistKey = track.artistId ?: track.artist
    if (artistKey != null && artistKey in seedArtists) score += 30.0
    if (track.genre != null && track.genre in seedGenres) score += 20.0
    if (track.starred) score += 15.0
    score += (track.rating ?: 0) * 4.0
    // Unplayed / rarely played tracks are preferred (spec 3.2).
    val plays = track.playCount
    score += when {
        plays == null -> 4.0
        plays == 0 -> 8.0
        plays <= 3 -> 4.0
        else -> -minOf(plays, 20).toDouble()
    }
    val year = track.year
    if (year != null && seedYears.isNotEmpty()) {
        val closest = seedYears.minOf { kotlin.math.abs(it - year) }
        score += (10 - minOf(closest, 10)).toDouble()
    }
    // Reduce back-to-back repetition of the same artist/album.
    if (previous != null) {
        val previousArtist = previous.artistId ?: previous.artist
        if (artistKey != null && artistKey == previousArtist) score -= 25.0
        if (track.albumId != null && track.albumId == previous.albumId) {
            score -= 20.0
        }
    }
    return score
}

/**
 * Smart shuffle order for the upcoming tracks (spec 3.2): the
 * current track stays, no track outside the queue is added, one
 * cycle has no duplicates (it is a permutation), tracks played in
 * the last 24 hours are deprioritized, and same album/artist
 * back-to-back plays are reduced. [random] is injectable for
 * tests; production passes a fresh random source.
 */
fun smartShuffleOrder(
    upcoming: List<Track>,
    current: Track?,
    lastPlayedAtMs: Map<String, Long>,
    nowMs: Long,
    random: Random = Random.Default,
): List<Track> {
    val pool = upcoming.toMutableList()
    val ordered = mutableListOf<Track>()
    var previous: Track? = current
    while (pool.isNotEmpty()) {
        val best = pool.maxByOrNull { track ->
            var score = random.nextDouble(0.0, 40.0)
            val playedAt = lastPlayedAtMs[track.id]
            if (playedAt != null) {
                val ageMs = nowMs - playedAt
                // Full penalty right after playing, fading to none
                // at 24 hours (spec 3.2).
                if (ageMs in 0 until DAY_MS) {
                    score -= 60.0 * (1.0 - ageMs.toDouble() / DAY_MS)
                }
            }
            if (previous != null) {
                val artistKey = track.artistId ?: track.artist
                val previousArtist = previous.artistId ?: previous.artist
                if (artistKey != null && artistKey == previousArtist) {
                    score -= 45.0
                }
                if (track.albumId != null &&
                    track.albumId == previous.albumId
                ) {
                    score -= 35.0
                }
            }
            score
        } ?: break
        pool.remove(best)
        ordered += best
        previous = best
    }
    return ordered
}

private const val DAY_MS: Long = 24L * 60L * 60L * 1000L
