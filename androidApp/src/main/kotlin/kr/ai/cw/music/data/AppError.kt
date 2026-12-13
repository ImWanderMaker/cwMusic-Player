package kr.ai.cw.music.data

import androidx.annotation.StringRes
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kr.ai.cw.music.R
import kr.ai.cw.music.shared.navidrome.NavidromeResult

/**
 * Unified error codes (spec 11.5). Remote (Connect) failures carry
 * these codes directly; local Navidrome/HTTP/storage failures are
 * mapped onto the same set so the UI shows one translated message
 * plus only the recovery actions that can actually run.
 */
enum class AppErrorCode(
    @StringRes val messageRes: Int,
    /** Automatic retry is allowed (with backoff) for this code. */
    val retryable: Boolean,
) {
    AUTH_EXPIRED(R.string.error_auth_expired, retryable = false),
    FORBIDDEN(R.string.error_forbidden, retryable = false),
    NOT_FOUND(R.string.error_not_found, retryable = false),
    STALE_REV(R.string.error_stale_rev, retryable = false),
    BUSY(R.string.error_busy, retryable = false),
    TRANSFER_TIMEOUT(R.string.error_transfer_timeout, retryable = false),
    RATE_LIMITED(R.string.error_rate_limited, retryable = true),
    CONNECT_UNAVAILABLE(R.string.error_connect_unavailable, retryable = true),
    MUSIC_UNAVAILABLE(R.string.error_music_unavailable, retryable = true),
    STORAGE_DETACHED(R.string.error_storage_detached, retryable = false),
    STORAGE_FULL(R.string.error_storage_full, retryable = false),
    UNSUPPORTED(R.string.error_unsupported, retryable = false),
    UNKNOWN(R.string.error_unknown, retryable = true),
}

/** One mapped failure: code, server detail, retry hint. */
data class AppError(
    val code: AppErrorCode,
    /** Server-provided detail, never containing credentials. */
    val detail: String? = null,
    val retryAfterMs: Long? = null,
) {
    val retryable: Boolean get() = code.retryable
}

/**
 * Maps a Navidrome failure onto spec 11.5. Subsonic error codes:
 * 0 generic, 10 missing parameter, 20/30 client/server version,
 * 40 wrong credentials, 41 token auth not supported, 50 not
 * authorized, 60 trial expired, 70 not found. HTTP status codes
 * arrive in the same field when the transport reported one.
 */
fun NavidromeResult.Failure.toAppError(): AppError {
    val mapped = when (code) {
        40, 41, 401 -> AppErrorCode.AUTH_EXPIRED
        50, 403 -> AppErrorCode.FORBIDDEN
        70, 404 -> AppErrorCode.NOT_FOUND
        409 -> AppErrorCode.STALE_REV
        429 -> AppErrorCode.RATE_LIMITED
        20, 30, 501 -> AppErrorCode.UNSUPPORTED
        502, 503, 504 -> AppErrorCode.MUSIC_UNAVAILABLE
        else -> when {
            message.contains("권한") || message.contains("permission", true) ->
                AppErrorCode.FORBIDDEN
            message.contains("연결할 수 없") ||
                message.contains("connect", true) ->
                AppErrorCode.MUSIC_UNAVAILABLE
            else -> AppErrorCode.UNKNOWN
        }
    }
    return AppError(code = mapped, detail = message)
}

/** Maps a thrown exception (network, storage) onto spec 11.5. */
fun Throwable.toAppError(): AppError = when (this) {
    is CancellationException -> throw this
    is SecurityException -> AppError(AppErrorCode.FORBIDDEN, message)
    is IOException -> {
        val text = message.orEmpty()
        when {
            text.contains("No space", true) ||
                text.contains("ENOSPC", true) ->
                AppError(AppErrorCode.STORAGE_FULL, message)
            text.contains("not mounted", true) ||
                text.contains("detached", true) ->
                AppError(AppErrorCode.STORAGE_DETACHED, message)
            else -> AppError(AppErrorCode.MUSIC_UNAVAILABLE, message)
        }
    }
    else -> AppError(AppErrorCode.UNKNOWN, message)
}

/**
 * Runs [block] with bounded retry for retryable failures only
 * (spec 11.5): 1s/2s/4s backoff, honoring a server-provided
 * retry-after when present. Non-retryable codes (auth, forbidden,
 * not-found, conflict) are returned immediately - never retried.
 */
suspend fun <T> withAppRetry(
    maxAttempts: Int = 3,
    block: suspend () -> NavidromeResult<T>,
): NavidromeResult<T> {
    var attempt = 0
    while (true) {
        attempt++
        val result = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e.toAppError()
            if (!error.retryable || attempt >= maxAttempts) {
                return NavidromeResult.Failure(
                    error.detail ?: error.code.name,
                )
            }
            delay(backoffMs(attempt, error.retryAfterMs))
            continue
        }
        if (result is NavidromeResult.Failure) {
            val error = result.toAppError()
            if (error.retryable && attempt < maxAttempts) {
                delay(backoffMs(attempt, error.retryAfterMs))
                continue
            }
        }
        return result
    }
}

private fun backoffMs(attempt: Int, retryAfterMs: Long?): Long {
    val exponential = 1_000L shl (attempt - 1).coerceIn(0, 4)
    return maxOf(exponential, retryAfterMs ?: 0L).coerceAtMost(30_000L)
}
