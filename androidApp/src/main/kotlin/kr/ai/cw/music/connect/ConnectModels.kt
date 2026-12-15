package kr.ai.cw.music.connect

import org.json.JSONArray
import org.json.JSONObject

/** 연동 연결의 로컬 상태이다. REMOTE와 OUTPUT은 이 기기의 역할이다. */
enum class ConnectStatus {
    DISABLED,
    CONNECTING,
    CONNECTED,
    REMOTE,
    OUTPUT,
    ERROR,
    REVOKED,
}

/** 공유 설정 동기화에 대한 계정별 동의 상태이다. */
enum class ConnectSettingsConsent {
    UNKNOWN,
    AGREED,
    DECLINED,
}

/** 서버에 등록된 기기 한 대이다. */
data class ConnectDevice(
    val deviceId: String,
    val name: String,
    val model: String = "",
    val platform: String = "",
    val appVersion: String = "",
    val lastSeenMs: Long = 0L,
    val online: Boolean = false,
    val isOutput: Boolean = false,
)

/**
 * 출력 기기가 보고하는 재생 상태이다.
 * qualityJson, loopJson, timerJson은 서버가 보낸 원본 JSON 문자열이다.
 */
data class ConnectPlayback(
    val entryId: String? = null,
    val songId: String? = null,
    val playId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val observedAtMs: Long = 0L,
    val rate: Double = 1.0,
    val status: String = "idle",
    val volume: Int = 0,
    val muted: Boolean = false,
    val source: String? = null,
    val qualityJson: String? = null,
    val repeatMode: String? = null,
    val shuffleMode: String? = null,
    val loopJson: String? = null,
    val timerJson: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val coverArtId: String? = null,
) {
    /** 서버로 보낼 재생 객체로 바꾼다. 없는 값은 넣지 않는다. */
    fun toJson(): JSONObject {
        val obj = JSONObject()
        entryId?.let { obj.put("entryId", it) }
        songId?.let { obj.put("songId", it) }
        playId?.let { obj.put("playId", it) }
        obj.put("positionMs", positionMs)
        obj.put("durationMs", durationMs)
        obj.put("observedAtMs", observedAtMs)
        obj.put("rate", rate)
        obj.put("status", status)
        obj.put("volume", volume)
        obj.put("muted", muted)
        source?.let { obj.put("source", it) }
        qualityJson?.let { obj.put("quality", JSONObject(it)) }
        repeatMode?.let { obj.put("repeatMode", it) }
        shuffleMode?.let { obj.put("shuffleMode", it) }
        obj.put("loop", loopJson?.let { JSONObject(it) } ?: JSONObject.NULL)
        obj.put("timer", timerJson?.let { JSONObject(it) } ?: JSONObject.NULL)
        title?.let { obj.put("title", it) }
        artist?.let { obj.put("artist", it) }
        album?.let { obj.put("album", it) }
        coverArtId?.let { obj.put("coverArtId", it) }
        return obj
    }
}

/** 공유 대기열 항목 하나이다. 같은 곡도 entryId로 구분한다. */
data class ConnectQueueItem(
    val entryId: String,
    val songId: String,
    val source: String = "manual",
    val originalIndex: Int = 0,
) {
    /** 서버 명령에 넣을 항목 객체로 바꾼다. */
    fun toJson(): JSONObject = JSONObject()
        .put("entryId", entryId)
        .put("songId", songId)
        .put("source", source)
        .put("originalIndex", originalIndex)
}

/** 화면이 관찰하는 연동 전체 상태이다. */
data class ConnectState(
    val status: ConnectStatus = ConnectStatus.DISABLED,
    val devices: List<ConnectDevice> = emptyList(),
    val outputId: String? = null,
    val epoch: Long = 0L,
    val outputRev: Long = 0L,
    val queueRev: Long = 0L,
    val settingsRev: Long = 0L,
    val playback: ConnectPlayback? = null,
    val queue: List<ConnectQueueItem> = emptyList(),
    val errorCode: String? = null,
    val tvPairingSupported: Boolean = false,
    val instanceId: String? = null,
)

/** GET /v1/info 응답이다. */
data class ConnectInfo(
    val instanceId: String,
    val publicMusicUrl: String,
    val protocolMajors: List<Int>,
    val tvPairing: Boolean,
    val settingsSync: Boolean,
    val serverTimeMs: Long,
    val version: String? = null,
    val sourceUrl: String? = null,
)

/** 인증 도전 응답이다. salt는 한 번만 쓰는 값이다. */
data class ConnectChallenge(
    val challengeId: String,
    val salt: String,
    val expiresAtMs: Long,
)

/** Connect 전용 세션 토큰 쌍이다. 로그에 남기지 않는다. */
data class ConnectSession(
    val sessionId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val refreshExpiresAtMs: Long,
    val canonicalName: String,
) {
    /** 토큰 값을 가린 문자열만 돌려준다. */
    override fun toString(): String =
        "ConnectSession(sessionId=$sessionId, canonicalName=$canonicalName, tokens=<가림>)"
}

/** 대기열 한 페이지이다. */
data class ConnectQueuePage(
    val rev: Long,
    val total: Int,
    val items: List<ConnectQueueItem>,
)

/** 공유 설정 조회 결과이다. items는 key, value, changedAtMs, deviceId를 담는다. */
data class ConnectSettings(
    val rev: Long,
    val items: JSONArray,
)

/** 공유 설정 변경 결과이다. */
data class ConnectSettingsPatch(
    val rev: Long,
    val applied: List<String>,
    val conflicts: List<String>,
)

/** TV가 페어링을 만들었을 때 받는 값이다. pollSecret은 TV만 보관한다. */
data class ConnectPairingCreated(
    val pairingId: String,
    val pollSecret: String,
    val expiresAtMs: Long,
    val intervalMs: Long,
) {
    /** 비밀값을 가린 문자열만 돌려준다. */
    override fun toString(): String =
        "ConnectPairingCreated(pairingId=$pairingId, pollSecret=<가림>)"
}

/** 휴대폰이 승인 전에 확인하는 TV 페어링 정보이다. */
data class ConnectPairingInfo(
    val pairingId: String,
    val deviceId: String,
    val deviceName: String,
    val publicKey: String,
    val keyFingerprint: String,
    val confirmCode: String,
    val expiresAtMs: Long,
    val status: String,
)

/** TV가 승인 결과를 수령할 때 받는 값이다. */
data class ConnectPairingClaim(
    val status: String,
    val enc: String? = null,
    val ciphertext: String? = null,
)

/** null이거나 빈 문자열이면 null로 읽는다. */
internal fun JSONObject.optNullableString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).takeIf { it.isNotEmpty() }
}

/** 중첩 객체를 원본 JSON 문자열로 읽는다. */
internal fun JSONObject.optRawJson(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optJSONObject(key)?.toString() ?: optJSONArray(key)?.toString()
}

/** 기기 객체 하나를 파싱한다. */
fun parseConnectDevice(obj: JSONObject): ConnectDevice = ConnectDevice(
    deviceId = obj.optString("deviceId"),
    name = obj.optString("name"),
    model = obj.optString("model"),
    platform = obj.optString("platform"),
    appVersion = obj.optString("appVersion"),
    lastSeenMs = obj.optLong("lastSeenMs"),
    online = obj.optBoolean("online"),
    isOutput = obj.optBoolean("isOutput"),
)

/** 기기 배열을 파싱한다. 식별자가 없는 항목은 버린다. */
fun parseConnectDevices(array: JSONArray?): List<ConnectDevice> {
    if (array == null) return emptyList()
    val devices = mutableListOf<ConnectDevice>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val device = parseConnectDevice(obj)
        if (device.deviceId.isNotEmpty()) devices += device
    }
    return devices
}

/** 재생 객체를 파싱한다. null이면 null을 돌려준다. */
fun parseConnectPlayback(obj: JSONObject?): ConnectPlayback? {
    if (obj == null) return null
    return ConnectPlayback(
        entryId = obj.optNullableString("entryId"),
        songId = obj.optNullableString("songId"),
        playId = obj.optNullableString("playId"),
        positionMs = obj.optLong("positionMs"),
        durationMs = obj.optLong("durationMs"),
        observedAtMs = obj.optLong("observedAtMs"),
        rate = obj.optDouble("rate", 1.0),
        status = obj.optString("status", "idle"),
        volume = obj.optInt("volume"),
        muted = obj.optBoolean("muted"),
        source = obj.optNullableString("source"),
        qualityJson = obj.optRawJson("quality"),
        repeatMode = obj.optNullableString("repeatMode"),
        shuffleMode = obj.optNullableString("shuffleMode"),
        loopJson = obj.optRawJson("loop"),
        timerJson = obj.optRawJson("timer"),
        title = obj.optNullableString("title"),
        artist = obj.optNullableString("artist"),
        album = obj.optNullableString("album"),
        coverArtId = obj.optNullableString("coverArtId"),
    )
}

/** 대기열 항목 하나를 파싱한다. */
fun parseConnectQueueItem(obj: JSONObject): ConnectQueueItem = ConnectQueueItem(
    entryId = obj.optString("entryId"),
    songId = obj.optString("songId"),
    source = obj.optString("source", "manual"),
    originalIndex = obj.optInt("originalIndex"),
)

/** 대기열 배열을 파싱한다. 식별자가 없는 항목은 버린다. */
fun parseConnectQueueItems(array: JSONArray?): List<ConnectQueueItem> {
    if (array == null) return emptyList()
    val items = mutableListOf<ConnectQueueItem>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val item = parseConnectQueueItem(obj)
        if (item.entryId.isNotEmpty() && item.songId.isNotEmpty()) items += item
    }
    return items
}

/**
 * snapshot이나 state 페이로드를 이전 상태에 합친다.
 * 대기열 본문은 별도 조회로 채우므로 이전 값을 유지한다.
 */
fun parseConnectStatePayload(
    payload: JSONObject,
    previous: ConnectState,
    myDeviceId: String?,
): ConnectState {
    val outputId = payload.optNullableString("outputId")
    val status = when {
        outputId != null && outputId == myDeviceId -> ConnectStatus.OUTPUT
        outputId != null -> ConnectStatus.REMOTE
        else -> ConnectStatus.CONNECTED
    }
    return previous.copy(
        status = status,
        devices = if (payload.has("devices")) {
            parseConnectDevices(payload.optJSONArray("devices"))
        } else {
            previous.devices
        },
        outputId = outputId,
        epoch = payload.optLong("epoch", previous.epoch),
        outputRev = payload.optLong("outputRev", previous.outputRev),
        queueRev = payload.optLong("queueRev", previous.queueRev),
        settingsRev = payload.optLong("settingsRev", previous.settingsRev),
        playback = if (payload.has("playback")) {
            parseConnectPlayback(payload.optJSONObject("playback"))
        } else {
            previous.playback
        },
        errorCode = null,
    )
}

/** 세션 객체를 파싱한다. */
internal fun parseConnectSession(obj: JSONObject): ConnectSession = ConnectSession(
    sessionId = obj.optString("sessionId"),
    accessToken = obj.optString("accessToken"),
    refreshToken = obj.optString("refreshToken"),
    expiresAtMs = obj.optLong("expiresAtMs"),
    refreshExpiresAtMs = obj.optLong("refreshExpiresAtMs"),
    canonicalName = obj.optString("canonicalName"),
)

/** 문자열 배열을 목록으로 바꾼다. */
internal fun parseStringList(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    return (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotEmpty() } }
}
