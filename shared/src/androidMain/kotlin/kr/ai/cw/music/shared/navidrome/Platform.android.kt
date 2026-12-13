package kr.ai.cw.music.shared.navidrome

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.security.MessageDigest
import java.util.UUID

internal actual fun md5Hex(input: String): String =
    MessageDigest.getInstance("MD5")
        .digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

internal actual fun randomSalt(): String =
    UUID.randomUUID().toString().replace("-", "")

actual fun createNavidromeClient(): NavidromeClient =
    KtorNavidromeClient(HttpClient(OkHttp))
