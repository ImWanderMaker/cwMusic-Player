package kr.ai.cw.music.shared.navidrome

import kr.ai.cw.music.shared.model.Credentials
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavidromeClientTest {

    @Test
    fun normalizeBaseUrlAddsHttpsAndStripsTrailingSlash() {
        assertEquals("https://music.example.com", normalizeBaseUrl("music.example.com/"))
        assertEquals("https://music.example.com", normalizeBaseUrl(" https://music.example.com/// "))
        assertEquals("http://192.168.0.10:4533", normalizeBaseUrl("http://192.168.0.10:4533/"))
        assertEquals("https://example.com/navidrome", normalizeBaseUrl("example.com/navidrome"))
    }

    @Test
    fun normalizeBaseUrlRejectsInvalidInput() {
        assertNull(normalizeBaseUrl(""))
        assertNull(normalizeBaseUrl("not a url"))
        assertNull(normalizeBaseUrl("ftp://example.com"))
        assertNull(normalizeBaseUrl("https://"))
    }

    @Test
    fun cleartextDetection() {
        assertTrue(isCleartextUrl("http://example.com"))
        assertFalse(isCleartextUrl("https://example.com"))
    }

    @Test
    fun md5MatchesKnownVector() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5Hex("abc"))
    }

    @Test
    fun authParametersNeverContainPassword() {
        val params = authParameters(Credentials("user", "secret-password"), salt = "testsalt")
        assertEquals("user", params["u"])
        assertEquals("testsalt", params["s"])
        assertEquals(md5Hex("secret-passwordtestsalt"), params["t"])
        assertFalse(params.values.any { it.contains("secret-password") })
    }

    @Test
    fun parsePingOk() {
        val body = """
            {"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome",
            "serverVersion":"0.65.0","openSubsonic":true}}
        """.trimIndent()
        val result = assertIs<NavidromeResult.Success<*>>(parsePingResponse(body))
        val info = result.value as kr.ai.cw.music.shared.model.ServerInfo
        assertEquals("navidrome", info.serverType)
        assertEquals("0.65.0", info.serverVersion)
        assertTrue(info.openSubsonic)
    }

    @Test
    fun parsePingFailed() {
        val body = """
            {"subsonic-response":{"status":"failed","version":"1.16.1",
            "error":{"code":40,"message":"Wrong username or password"}}}
        """.trimIndent()
        val result = assertIs<NavidromeResult.Failure>(parsePingResponse(body))
        assertEquals(40, result.code)
    }

    @Test
    fun parsePingGarbage() {
        assertIs<NavidromeResult.Failure>(parsePingResponse("not json"))
        assertIs<NavidromeResult.Failure>(parsePingResponse("{}"))
    }
}
