package kr.ai.cw.music.connect

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 서버 오류 코드를 그대로 담는 예외이다. http가 0이면 로컬에서 막은 오류이다. */
class ConnectException(
    val code: String,
    val http: Int,
) : Exception(code)

/**
 * Connect REST 클라이언트이다(명세 8장).
 * 비밀번호 원문은 보내지 않고, 도전 salt와 합친 MD5 증명만 보낸다.
 * 외부 리디렉션은 따르지 않는다.
 */
class ConnectClient(
    baseUrl: String,
    private val http: OkHttpClient = defaultHttpClient(),
) {
    private val base: HttpUrl = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
        ?.takeIf { it.scheme == "https" || it.scheme == "http" }
        ?: throw ConnectException("INVALID_CONNECT_URL", 0)

    /** 인스턴스 정보와 기능 지원 여부를 조회한다. */
    suspend fun info(): ConnectInfo {
        val obj = request("GET", listOf("v1", "info"))
        val majors = mutableListOf<Int>()
        val array = obj.optJSONArray("protocolMajors")
        if (array != null) {
            for (i in 0 until array.length()) majors += array.optInt(i)
        }
        val features = obj.optJSONObject("features")
        return ConnectInfo(
            instanceId = obj.optString("instanceId"),
            publicMusicUrl = obj.optString("publicMusicUrl"),
            protocolMajors = majors,
            tvPairing = features?.optBoolean("tvPairing") ?: false,
            settingsSync = features?.optBoolean("settingsSync") ?: false,
            serverTimeMs = obj.optLong("serverTimeMs"),
            version = obj.optNullableString("version"),
            sourceUrl = obj.optNullableString("sourceUrl"),
        )
    }

    /** 일회용 인증 도전을 받는다. */
    suspend fun challenge(username: String, deviceId: String): ConnectChallenge {
        val obj = request(
            "POST",
            listOf("v1", "auth", "challenges"),
            body = JSONObject().put("username", username).put("deviceId", deviceId),
        )
        return ConnectChallenge(
            challengeId = obj.optString("challengeId"),
            salt = obj.optString("salt"),
            expiresAtMs = obj.optLong("expiresAtMs"),
        )
    }

    /**
     * 도전에 응답해 세션을 받는다.
     * 비밀번호는 이 기기 안에서 MD5 증명을 만드는 데만 쓰고 전송하지 않는다.
     */
    suspend fun session(
        challenge: ConnectChallenge,
        deviceId: String,
        password: String,
    ): ConnectSession {
        val proof = md5Hex(password + challenge.salt)
        return sessionWithProof(challenge.challengeId, deviceId, proof)
    }

    /** 이미 계산한 MD5 증명으로 세션을 받는다. */
    suspend fun sessionWithProof(
        challengeId: String,
        deviceId: String,
        proof: String,
    ): ConnectSession {
        val obj = request(
            "POST",
            listOf("v1", "auth", "sessions"),
            body = JSONObject()
                .put("challengeId", challengeId)
                .put("deviceId", deviceId)
                .put("t", proof),
        )
        return parseConnectSession(obj)
    }

    /** 갱신 토큰을 회전해 새 토큰 쌍을 받는다. 실패한 갱신은 재전송하지 않는다. */
    suspend fun refresh(refreshToken: String, deviceId: String): ConnectSession {
        val obj = request(
            "POST",
            listOf("v1", "auth", "refresh"),
            body = JSONObject().put("refreshToken", refreshToken).put("deviceId", deviceId),
        )
        return parseConnectSession(obj)
    }

    /** 현재 세션과 소켓을 종료한다. */
    suspend fun deleteSession(accessToken: String) {
        request("DELETE", listOf("v1", "auth", "session"), accessToken = accessToken)
    }

    /** 이 기기를 등록하거나 갱신한다. */
    suspend fun putDevice(accessToken: String, device: ConnectDevice): ConnectDevice {
        val obj = request(
            "PUT",
            listOf("v1", "devices", device.deviceId),
            accessToken = accessToken,
            body = JSONObject()
                .put("name", device.name)
                .put("model", device.model)
                .put("platform", device.platform)
                .put("appVersion", device.appVersion)
                .put("capabilities", JSONObject().put("playback", true)),
        )
        return parseConnectDevice(obj)
    }

    /** 기기 목록을 조회한다. scope는 registered 또는 online이다. */
    suspend fun listDevices(
        accessToken: String,
        scope: String = "registered",
    ): List<ConnectDevice> {
        val obj = request(
            "GET",
            listOf("v1", "devices"),
            accessToken = accessToken,
            query = mapOf("scope" to scope),
        )
        return parseConnectDevices(obj.optJSONArray("devices"))
    }

    /** 기기 이름을 바꾼다. */
    suspend fun patchDevice(
        accessToken: String,
        deviceId: String,
        name: String,
    ): ConnectDevice {
        val obj = request(
            "PATCH",
            listOf("v1", "devices", deviceId),
            accessToken = accessToken,
            body = JSONObject().put("name", name),
        )
        return parseConnectDevice(obj)
    }

    /** 대상 기기의 세션을 종료한다. 등록은 남는다. */
    suspend fun logoutDevice(accessToken: String, deviceId: String) {
        request(
            "POST",
            listOf("v1", "devices", deviceId, "logout"),
            accessToken = accessToken,
            body = JSONObject(),
        )
    }

    /** 현재 기기를 제외한 모든 기기의 세션을 종료한다. */
    suspend fun logoutOthers(accessToken: String) {
        request(
            "POST",
            listOf("v1", "devices", "logout-others"),
            accessToken = accessToken,
            body = JSONObject(),
        )
    }

    /** 대상 기기의 등록과 세션을 지운다. 공유 대기열은 남는다. */
    suspend fun deleteDevice(accessToken: String, deviceId: String) {
        request("DELETE", listOf("v1", "devices", deviceId), accessToken = accessToken)
    }

    /** 현재 전체 상태 원본을 조회한다. */
    suspend fun state(accessToken: String): JSONObject =
        request("GET", listOf("v1", "state"), accessToken = accessToken)

    /** 대기열 한 페이지를 조회한다. rev가 다르면 STALE_REV 오류가 난다. */
    suspend fun queue(
        accessToken: String,
        rev: Long,
        offset: Int,
        limit: Int,
    ): ConnectQueuePage {
        val obj = request(
            "GET",
            listOf("v1", "queue"),
            accessToken = accessToken,
            query = mapOf(
                "rev" to rev.toString(),
                "offset" to offset.toString(),
                "limit" to limit.toString(),
            ),
        )
        return ConnectQueuePage(
            rev = obj.optLong("rev"),
            total = obj.optInt("total"),
            items = parseConnectQueueItems(obj.optJSONArray("items")),
        )
    }

    /** 공유 설정을 조회한다. */
    suspend fun settings(accessToken: String): ConnectSettings {
        val obj = request("GET", listOf("v1", "settings"), accessToken = accessToken)
        return ConnectSettings(
            rev = obj.optLong("rev"),
            items = obj.optJSONArray("items") ?: JSONArray(),
        )
    }

    /** 공유 설정 변경분을 보낸다. changes는 key, value, changedAtMs, counter를 담는다. */
    suspend fun patchSettings(
        accessToken: String,
        baseRev: Long,
        changes: JSONArray,
    ): ConnectSettingsPatch {
        val obj = request(
            "PATCH",
            listOf("v1", "settings"),
            accessToken = accessToken,
            body = JSONObject().put("baseRev", baseRev).put("changes", changes),
        )
        return ConnectSettingsPatch(
            rev = obj.optLong("rev"),
            applied = parseStringList(obj.optJSONArray("applied")),
            conflicts = parseStringList(obj.optJSONArray("conflicts")),
        )
    }

    /** TV가 일회용 공개키로 페어링을 만든다. */
    suspend fun pairingCreate(
        deviceId: String,
        deviceName: String,
        publicKey: String,
    ): ConnectPairingCreated {
        val obj = request(
            "POST",
            listOf("v1", "pairings"),
            body = JSONObject()
                .put("deviceId", deviceId)
                .put("deviceName", deviceName)
                .put("publicKey", publicKey),
        )
        return ConnectPairingCreated(
            pairingId = obj.optString("pairingId"),
            pollSecret = obj.optString("pollSecret"),
            expiresAtMs = obj.optLong("expiresAtMs"),
            intervalMs = obj.optLong("intervalMs", 5000L),
        )
    }

    /** 휴대폰이 승인 전에 TV 페어링 정보를 조회한다. */
    suspend fun pairingGet(accessToken: String, pairingId: String): ConnectPairingInfo {
        val obj = request(
            "GET",
            listOf("v1", "pairings", pairingId),
            accessToken = accessToken,
        )
        return ConnectPairingInfo(
            pairingId = obj.optString("pairingId"),
            deviceId = obj.optString("deviceId"),
            deviceName = obj.optString("deviceName"),
            publicKey = obj.optString("publicKey"),
            keyFingerprint = obj.optString("keyFingerprint"),
            confirmCode = obj.optString("confirmCode"),
            expiresAtMs = obj.optLong("expiresAtMs"),
            status = obj.optString("status"),
        )
    }

    /** 휴대폰이 HPKE 암호문으로 TV 페어링을 승인한다. 빈 암호문은 보내지 않는다. */
    suspend fun pairingApprove(
        accessToken: String,
        pairingId: String,
        enc: String,
        ciphertext: String,
        nonceHash: String,
    ) {
        if (enc.isEmpty() || ciphertext.isEmpty() || nonceHash.isEmpty()) {
            throw ConnectException("TV_PAIRING_CRYPTO_REQUIRED", 0)
        }
        request(
            "POST",
            listOf("v1", "pairings", pairingId, "approve"),
            accessToken = accessToken,
            body = JSONObject()
                .put("enc", enc)
                .put("ciphertext", ciphertext)
                .put("nonceHash", nonceHash),
        )
    }

    /** 휴대폰이 TV 페어링을 거절한다. */
    suspend fun pairingDeny(accessToken: String, pairingId: String) {
        request(
            "POST",
            listOf("v1", "pairings", pairingId, "deny"),
            accessToken = accessToken,
            body = JSONObject(),
        )
    }

    /** TV가 자기 페어링을 취소한다. */
    suspend fun pairingCancel(pairingId: String, pollSecret: String) {
        request(
            "DELETE",
            listOf("v1", "pairings", pairingId),
            pairingSecret = pollSecret,
        )
    }

    /** TV가 승인 결과를 한 번 수령한다. 대기 중이면 status가 PENDING이다. */
    suspend fun pairingClaim(pairingId: String, pollSecret: String): ConnectPairingClaim {
        val obj = request(
            "POST",
            listOf("v1", "pairings", pairingId, "claim"),
            pairingSecret = pollSecret,
            body = JSONObject(),
        )
        return ConnectPairingClaim(
            status = obj.optString("status", "APPROVED"),
            enc = obj.optNullableString("enc"),
            ciphertext = obj.optNullableString("ciphertext"),
        )
    }

    /** TV가 수령 증명을 제출해 Connect 세션을 받는다. */
    suspend fun pairingComplete(
        pairingId: String,
        pollSecret: String,
        deviceId: String,
        claimNonce: String,
        canonicalName: String,
    ): ConnectSession {
        val obj = request(
            "POST",
            listOf("v1", "pairings", pairingId, "complete"),
            pairingSecret = pollSecret,
            body = JSONObject()
                .put("deviceId", deviceId)
                .put("claimNonce", claimNonce)
                .put("canonicalName", canonicalName),
        )
        return parseConnectSession(obj)
    }

    /** 공통 요청 실행기이다. 오류 본문의 code를 ConnectException으로 바꾼다. */
    private suspend fun request(
        method: String,
        path: List<String>,
        accessToken: String? = null,
        pairingSecret: String? = null,
        query: Map<String, String> = emptyMap(),
        body: JSONObject? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val urlBuilder = base.newBuilder()
        path.forEach { urlBuilder.addPathSegment(it) }
        query.forEach { (key, value) -> urlBuilder.addQueryParameter(key, value) }
        val requestBuilder = Request.Builder().url(urlBuilder.build())
        if (accessToken != null) {
            requestBuilder.header("Authorization", "Bearer $accessToken")
        }
        if (pairingSecret != null) {
            requestBuilder.header("Authorization", "Pairing $pairingSecret")
        }
        val requestBody = body?.toString()?.toRequestBody(JSON_MEDIA_TYPE)
        when (method) {
            "GET" -> requestBuilder.get()
            "DELETE" -> if (requestBody != null) {
                requestBuilder.delete(requestBody)
            } else {
                requestBuilder.delete()
            }
            "POST" -> requestBuilder.post(requestBody ?: EMPTY_JSON.toRequestBody(JSON_MEDIA_TYPE))
            "PUT" -> requestBuilder.put(requestBody ?: EMPTY_JSON.toRequestBody(JSON_MEDIA_TYPE))
            "PATCH" -> requestBuilder.patch(requestBody ?: EMPTY_JSON.toRequestBody(JSON_MEDIA_TYPE))
            else -> throw ConnectException("UNSUPPORTED", 0)
        }
        http.newCall(requestBuilder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val obj = if (text.isBlank()) JSONObject() else try {
                JSONObject(text)
            } catch (e: Exception) {
                JSONObject()
            }
            if (!response.isSuccessful) {
                val code = obj.optString("code").ifEmpty { "HTTP_${response.code}" }
                throw ConnectException(code, response.code)
            }
            obj
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val EMPTY_JSON = "{}"

        /** 리디렉션을 따르지 않는 기본 HTTP 클라이언트이다. */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        /** UTF-8 문자열의 MD5 소문자 16진수를 만든다. */
        fun md5Hex(text: String): String {
            val digest = MessageDigest.getInstance("MD5")
                .digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * HPKE Base 모드(X25519, HKDF-SHA256, AES-128-GCM) 순수 구현이다(RFC 9180).
 * 외부 라이브러리 없이 X25519 몽고메리 사다리를 직접 계산한다.
 */
object ConnectHpke {

    /** 일회용 키 쌍이다. 바이트 필드는 패딩 없는 Base64url이다. */
    data class KeyPair(val privateKey: String, val publicKey: String)

    /** 봉인 결과이다. enc와 ciphertext 모두 패딩 없는 Base64url이다. */
    data class Sealed(val enc: String, val ciphertext: String)

    private val random = SecureRandom()

    /** TV가 쓸 일회용 X25519 키 쌍을 만든다. */
    fun generateKeyPair(): KeyPair {
        val privateBytes = ByteArray(32).also { random.nextBytes(it) }
        val publicBytes = x25519(privateBytes, BASE_POINT)
        return KeyPair(encode(privateBytes), encode(publicBytes))
    }

    /** 공개키 지문인 원시 공개키의 SHA-256 소문자 16진수를 만든다. */
    fun fingerprint(publicKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(decode(publicKey))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** 바이트의 SHA-256 소문자 16진수를 만든다. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** 무작위 바이트를 패딩 없는 Base64url로 만든다. */
    fun randomBase64Url(length: Int): String =
        encode(ByteArray(length).also { random.nextBytes(it) })

    /** 패딩 없는 Base64url로 인코딩한다. */
    fun encode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** 패딩 없는 Base64url을 디코딩한다. */
    fun decode(text: String): ByteArray = Base64.getUrlDecoder().decode(text)

    /**
     * 수신자 공개키로 평문을 봉인한다.
     * info와 aad는 명세 8.3.1의 값을 호출자가 그대로 넘긴다.
     */
    fun seal(
        recipientPublicKey: String,
        info: ByteArray,
        aad: ByteArray,
        plaintext: ByteArray,
    ): Sealed {
        val recipient = decode(recipientPublicKey)
        require(recipient.size == 32) { "공개키 길이가 올바르지 않다" }
        val ephemeralPrivate = ByteArray(32).also { random.nextBytes(it) }
        val enc = x25519(ephemeralPrivate, BASE_POINT)
        val dh = x25519(ephemeralPrivate, recipient)
        val sharedSecret = extractAndExpand(dh, enc + recipient)
        val (key, nonce) = keySchedule(sharedSecret, info)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return Sealed(encode(enc), encode(ciphertext))
    }

    /** TV 개인키로 봉인된 평문을 연다. */
    fun open(
        privateKey: String,
        enc: String,
        info: ByteArray,
        aad: ByteArray,
        ciphertext: String,
    ): ByteArray {
        val privateBytes = decode(privateKey)
        val encBytes = decode(enc)
        require(privateBytes.size == 32 && encBytes.size == 32) { "키 길이가 올바르지 않다" }
        val recipient = x25519(privateBytes, BASE_POINT)
        val dh = x25519(privateBytes, encBytes)
        val sharedSecret = extractAndExpand(dh, encBytes + recipient)
        val (key, nonce) = keySchedule(sharedSecret, info)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(decode(ciphertext))
    }

    /** DHKEM의 ExtractAndExpand 단계이다. */
    private fun extractAndExpand(dh: ByteArray, kemContext: ByteArray): ByteArray {
        val eaePrk = labeledExtract(ByteArray(0), "eae_prk", dh, KEM_SUITE_ID)
        return labeledExpand(eaePrk, "shared_secret", kemContext, 32, KEM_SUITE_ID)
    }

    /** Base 모드 키 스케줄로 AES 키와 기본 논스를 만든다. */
    private fun keySchedule(sharedSecret: ByteArray, info: ByteArray): Pair<ByteArray, ByteArray> {
        val pskIdHash = labeledExtract(ByteArray(0), "psk_id_hash", ByteArray(0), HPKE_SUITE_ID)
        val infoHash = labeledExtract(ByteArray(0), "info_hash", info, HPKE_SUITE_ID)
        val context = byteArrayOf(0) + pskIdHash + infoHash
        val secret = labeledExtract(sharedSecret, "secret", ByteArray(0), HPKE_SUITE_ID)
        val key = labeledExpand(secret, "key", context, 16, HPKE_SUITE_ID)
        val nonce = labeledExpand(secret, "base_nonce", context, 12, HPKE_SUITE_ID)
        return key to nonce
    }

    /** 이름표가 붙은 HKDF-Extract이다. */
    private fun labeledExtract(
        salt: ByteArray,
        label: String,
        ikm: ByteArray,
        suiteId: ByteArray,
    ): ByteArray {
        val labeledIkm = "HPKE-v1".toByteArray(Charsets.UTF_8) + suiteId +
            label.toByteArray(Charsets.UTF_8) + ikm
        return hkdfExtract(salt, labeledIkm)
    }

    /** 이름표가 붙은 HKDF-Expand이다. */
    private fun labeledExpand(
        prk: ByteArray,
        label: String,
        info: ByteArray,
        length: Int,
        suiteId: ByteArray,
    ): ByteArray {
        val labeledInfo = byteArrayOf((length shr 8).toByte(), length.toByte()) +
            "HPKE-v1".toByteArray(Charsets.UTF_8) + suiteId +
            label.toByteArray(Charsets.UTF_8) + info
        return hkdfExpand(prk, labeledInfo, length)
    }

    /** HKDF-SHA256 Extract이다. 빈 salt는 0으로 채운다. */
    private fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val key = if (salt.isEmpty()) ByteArray(32) else salt
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(ikm)
    }

    /** HKDF-SHA256 Expand이다. */
    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = mutableListOf<Byte>()
        var previous = ByteArray(0)
        var counter = 1
        while (out.size < length) {
            mac.reset()
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            previous.forEach { out += it }
            counter++
        }
        return ByteArray(length) { out[it] }
    }

    /**
     * X25519 스칼라 곱이다(RFC 7748).
     * 결과가 모두 0이면 작은 위수 점이므로 거부한다.
     */
    private fun x25519(scalar: ByteArray, uCoordinate: ByteArray): ByteArray {
        require(scalar.size == 32 && uCoordinate.size == 32) { "키 길이가 올바르지 않다" }
        val clamped = scalar.copyOf()
        clamped[0] = (clamped[0].toInt() and 248).toByte()
        clamped[31] = ((clamped[31].toInt() and 127) or 64).toByte()
        val k = decodeLittleEndian(clamped)
        val maskedU = uCoordinate.copyOf()
        maskedU[31] = (maskedU[31].toInt() and 127).toByte()
        val x1 = decodeLittleEndian(maskedU).mod(P)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0
        for (t in 254 downTo 0) {
            val bit = if (k.testBit(t)) 1 else 0
            swap = swap xor bit
            if (swap == 1) {
                val tmpX = x2; x2 = x3; x3 = tmpX
                val tmpZ = z2; z2 = z3; z3 = tmpZ
            }
            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)
            val daPlusCb = da.add(cb).mod(P)
            val daMinusCb = da.subtract(cb).mod(P)
            x3 = daPlusCb.multiply(daPlusCb).mod(P)
            z3 = x1.multiply(daMinusCb.multiply(daMinusCb)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e))).mod(P)
            swap = bit
        }
        if (swap == 1) {
            val tmpX = x2; x2 = x3; x3 = tmpX
            val tmpZ = z2; z2 = z3; z3 = tmpZ
        }
        val result = x2.multiply(z2.modPow(P.subtract(BigInteger.TWO), P)).mod(P)
        val encoded = encodeLittleEndian(result)
        require(encoded.any { it.toInt() != 0 }) { "작은 위수 점은 쓸 수 없다" }
        return encoded
    }

    /** 리틀 엔디언 바이트를 양의 정수로 읽는다. */
    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        var value = BigInteger.ZERO
        for (i in bytes.indices.reversed()) {
            value = value.shiftLeft(8).add(BigInteger.valueOf(bytes[i].toLong() and 0xffL))
        }
        return value
    }

    /** 정수를 32바이트 리틀 엔디언으로 쓴다. */
    private fun encodeLittleEndian(value: BigInteger): ByteArray {
        val out = ByteArray(32)
        var remaining = value
        for (i in 0 until 32) {
            out[i] = remaining.and(BigInteger.valueOf(0xffL)).toByte()
            remaining = remaining.shiftRight(8)
        }
        return out
    }

    private val P: BigInteger =
        BigInteger.TWO.pow(255).subtract(BigInteger.valueOf(19L))
    private val A24: BigInteger = BigInteger.valueOf(121665L)
    private val BASE_POINT: ByteArray = ByteArray(32).also { it[0] = 9 }
    private val KEM_SUITE_ID: ByteArray =
        "KEM".toByteArray(Charsets.UTF_8) + byteArrayOf(0x00, 0x20)
    private val HPKE_SUITE_ID: ByteArray =
        "HPKE".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0x00, 0x20, 0x00, 0x01, 0x00, 0x01)
}
