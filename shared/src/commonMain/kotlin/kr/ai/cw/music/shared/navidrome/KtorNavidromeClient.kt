package kr.ai.cw.music.shared.navidrome

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.ServerInfo

/** MD5 hex digest, needed for Subsonic token authentication. */
internal expect fun md5Hex(input: String): String

/** Fresh random salt for one Subsonic request. */
internal expect fun randomSalt(): String

internal const val SUBSONIC_API_VERSION: String = "1.16.1"
internal const val CLIENT_NAME: String = "cwMusic"

/**
 * Subsonic token-auth parameters (Player spec section 8.2):
 * `u`, `t = md5(password + salt)`, `s`, `v`, `c`, `f=json`.
 * The password itself is never sent and must never be logged.
 */
internal fun authParameters(credentials: Credentials, salt: String): Map<String, String> =
    linkedMapOf(
        "u" to credentials.username,
        "t" to md5Hex(credentials.password + salt),
        "s" to salt,
        "v" to SUBSONIC_API_VERSION,
        "c" to CLIENT_NAME,
        "f" to "json",
    )

/** Parses a Subsonic `ping` response body. Pure function, unit-tested. */
internal fun parsePingResponse(body: String): NavidromeResult<ServerInfo> {
    val root = try {
        Json.parseToJsonElement(body).jsonObject
    } catch (e: Exception) {
        return NavidromeResult.Failure("서버 응답을 해석할 수 없습니다.")
    }
    val response = root["subsonic-response"]?.jsonObject
        ?: return NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")

    return when (response["status"]?.jsonPrimitive?.contentOrNull) {
        "ok" -> NavidromeResult.Success(
            ServerInfo(
                subsonicVersion = response["version"]?.jsonPrimitive?.contentOrNull,
                serverType = response["type"]?.jsonPrimitive?.contentOrNull,
                serverVersion = response["serverVersion"]?.jsonPrimitive?.contentOrNull,
                openSubsonic = response["openSubsonic"]?.jsonPrimitive?.booleanOrNull ?: false,
            ),
        )
        "failed" -> {
            val error = response["error"]?.jsonObject
            NavidromeResult.Failure(
                message = error?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: "서버가 요청을 거부했습니다.",
                code = error?.get("code")?.jsonPrimitive?.intOrNull,
            )
        }
        else -> NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")
    }
}

class KtorNavidromeClient(
    private val httpClient: HttpClient,
) : NavidromeClient {

    override suspend fun ping(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<ServerInfo> {
        val url = "${server.baseUrl.trimEnd('/')}/rest/ping.view"
        return try {
            val response = httpClient.submitForm(
                url = url,
                formParameters = parameters {
                    authParameters(credentials, randomSalt()).forEach { (key, value) ->
                        append(key, value)
                    }
                },
            )
            parsePingResponse(response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Do not include the request URL or parameters here: they carry
            // authentication material (spec section 8.2).
            NavidromeResult.Failure("서버에 연결할 수 없습니다. 주소와 네트워크를 확인해 주세요.")
        }
    }

    override fun close() {
        httpClient.close()
    }
}
