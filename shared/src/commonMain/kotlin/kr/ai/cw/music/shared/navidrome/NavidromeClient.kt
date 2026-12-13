package kr.ai.cw.music.shared.navidrome

import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.ServerInfo

/** Outcome of a Navidrome API call. Errors carry no credentials. */
sealed interface NavidromeResult<out T> {
    data class Success<T>(val value: T) : NavidromeResult<T>

    data class Failure(
        val message: String,
        /** Subsonic error code when the server reported one, else null. */
        val code: Int? = null,
    ) : NavidromeResult<Nothing>
}

/**
 * Navidrome (Subsonic / OpenSubsonic) API client.
 *
 * Phase 1 covers server ping, which doubles as login validation: the
 * Subsonic `ping` method only succeeds with valid credentials.
 * Library, playlist, streaming and download methods arrive in later phases.
 */
interface NavidromeClient {
    suspend fun ping(server: MusicServer, credentials: Credentials): NavidromeResult<ServerInfo>

    fun close()
}

/** Platform factory (OkHttp engine on Android and JVM). */
expect fun createNavidromeClient(): NavidromeClient

/**
 * Normalizes a user-entered server address.
 * Adds `https://` when no scheme is present and strips trailing slashes.
 * Returns null when the input cannot be a server address.
 */
fun normalizeBaseUrl(input: String): String? {
    val trimmed = input.trim().trimEnd('/')
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val withScheme = when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) -> trimmed
        "://" in trimmed -> return null
        else -> "https://$trimmed"
    }
    val host = withScheme.substringAfter("://").substringBefore('/').substringBefore(':')
    if (host.isEmpty() || '.' !in host && host != "localhost") return null
    return withScheme
}

/** True when [baseUrl] would send credentials over plain HTTP. */
fun isCleartextUrl(baseUrl: String): Boolean =
    baseUrl.startsWith("http://", ignoreCase = true)
