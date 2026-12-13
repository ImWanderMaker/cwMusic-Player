package kr.ai.cw.music.data

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** One GitHub release of cwMusic Player (spec 9.7). */
data class ReleaseInfo(
    val version: String,
    val prerelease: Boolean,
    val notes: String,
    val pageUrl: String,
    val publishedAt: String?,
)

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Available(val release: ReleaseInfo) : UpdateCheckResult
    data class Failed(val error: AppError) : UpdateCheckResult
}

/**
 * GitHub Releases update check (spec 9.7): the GitHub APK channel
 * checks its own releases and only *informs* - it never downloads
 * or installs anything. A stable build is never offered a beta
 * (prerelease); a beta build may be offered either channel.
 * Google Play installs keep using Play's own update flow.
 */
object UpdateChecker {
    private const val RELEASES_URL =
        "https://api.github.com/repos/ImWanderMaker/cwMusic-Player" +
            "/releases?per_page=20"

    /** True when [versionName] is a beta build (e.g. 0.2.0-beta.1). */
    fun isBeta(versionName: String): Boolean =
        versionName.contains("-")

    suspend fun check(currentVersion: String): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            try {
                val releases = fetchReleases()
                val channel = releases.filter { release ->
                    isBeta(currentVersion) || !release.prerelease
                }
                val newest = channel.maxWithOrNull { a, b ->
                    compareVersions(a.version, b.version)
                }
                if (newest != null &&
                    compareVersions(newest.version, currentVersion) > 0
                ) {
                    UpdateCheckResult.Available(newest)
                } else {
                    UpdateCheckResult.UpToDate(currentVersion)
                }
            } catch (e: Exception) {
                UpdateCheckResult.Failed(e.toAppError())
            }
        }

    private fun fetchReleases(): List<ReleaseInfo> {
        val connection = URL(RELEASES_URL).openConnection()
            as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "cwMusic-Player")
        try {
            val code = connection.responseCode
            if (code == 429 || code == 403) {
                throw java.io.IOException("HTTP $code rate limited")
            }
            if (code !in 200..299) {
                throw java.io.IOException("HTTP $code")
            }
            val body = connection.inputStream.bufferedReader()
                .use { it.readText() }
            val array = JSONArray(body)
            return (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                if (obj.optBoolean("draft")) return@mapNotNull null
                val tag = obj.optString("tag_name")
                    .removePrefix("v").trim()
                if (tag.isEmpty()) return@mapNotNull null
                ReleaseInfo(
                    version = tag,
                    prerelease = obj.optBoolean("prerelease"),
                    notes = obj.optString("body"),
                    pageUrl = obj.optString("html_url"),
                    publishedAt = obj.optString("published_at")
                        .takeIf { it.isNotEmpty() },
                )
            }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Numeric dotted-version comparison; a release outranks its
     * own prereleases (1.0.0 > 1.0.0-beta.1).
     */
    fun compareVersions(a: String, b: String): Int {
        fun parts(version: String): Pair<List<Int>, String> {
            val core = version.substringBefore("-")
            val suffix = version.substringAfter("-", "")
            return core.split(".").map { it.toIntOrNull() ?: 0 } to suffix
        }
        val (coreA, suffixA) = parts(a)
        val (coreB, suffixB) = parts(b)
        for (i in 0 until maxOf(coreA.size, coreB.size)) {
            val diff = (coreA.getOrElse(i) { 0 }) -
                (coreB.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        if (suffixA.isEmpty() && suffixB.isNotEmpty()) return 1
        if (suffixA.isNotEmpty() && suffixB.isEmpty()) return -1
        return suffixA.compareTo(suffixB)
    }
}
