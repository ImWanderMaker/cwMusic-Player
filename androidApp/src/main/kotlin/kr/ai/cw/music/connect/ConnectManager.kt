package kr.ai.cw.music.connect

import android.content.Context
import android.os.Build
import androidx.compose.runtime.mutableStateOf
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kr.ai.cw.music.data.SavedAccount
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/**
 * 재생 엔진 쪽이 구현하는 콜백이다.
 * 모든 콜백은 메인 스레드에서 호출된다.
 */
interface ConnectHandler {
    /** 원격 명령을 실행한다. 성공하면 true를 돌려준다. */
    fun onExecute(payload: JSONObject): Boolean

    /** 전환 대상이 곡과 대기열을 준비한다. 소리는 아직 내지 않는다. */
    fun onPrepare(
        transferId: String,
        entryId: String?,
        queueRev: Long,
        positionMs: Long,
    ): Boolean

    /** 기존 출력이 멈추고 최종 재생 상태를 돌려준다. */
    fun onFreeze(transferId: String): JSONObject?

    /** 전환이 확정되어 이 기기가 출력이 된다. */
    fun onCommit(transferId: String, outputRev: Long, playback: JSONObject?)

    /** 전환이 취소됐다. */
    fun onCancel(transferId: String, code: String)

    /** 서버 공유 설정을 적용한다. items는 key와 value를 담는다. */
    fun onApplySettings(items: JSONArray)

    /** 공유 대기열이 바뀌었다. */
    fun onQueueChanged(queue: List<ConnectQueueItem>, queueRev: Long)

    /** 현재 재생 상태 객체를 돌려준다. 없으면 null이다. */
    fun currentPlayback(): JSONObject?
}

/**
 * Connect 연결 전체를 관리하는 싱글턴이다.
 * 인증, 기기 등록, WSS, 재연결, 명령과 전환, 설정과 페어링을 맡는다.
 */
object ConnectManager {

    /** 화면이 관찰하는 연동 상태이다. */
    val state = mutableStateOf(ConnectState())

    /** 등록된 전체 기기 목록이다. 관리 화면이 쓴다. */
    val registeredDevices = mutableStateOf<List<ConnectDevice>>(emptyList())

    /** 휴대폰 승인 화면이 관찰하는 TV 페어링 정보이다. */
    val pairingInfo = mutableStateOf<ConnectPairingInfo?>(null)

    /** 이 기기의 UUID이다. 시작 전이면 null이다. */
    val myDeviceId: String?
        get() = store?.deviceId()

    /** 이 기기가 현재 출력인지 여부이다. */
    val isOutput: Boolean
        get() = state.value.status == ConnectStatus.OUTPUT &&
            state.value.outputId != null &&
            state.value.outputId == myDeviceId

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val refreshMutex = Mutex()
    private val wsHttp: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(30, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private var store: ConnectStore? = null
    private var client: ConnectClient? = null
    private var account: SavedAccount? = null
    private var handler: ConnectHandler? = null
    private var connectUrl: String = ""
    private var deviceName: String = ""
    private var appVersion: String = ""
    private var accountKey: String = ""
    private var session: ConnectSession? = null
    private var socket: WebSocket? = null
    private var job: Job? = null
    private var generation: Int = 0
    private var reconnectAttempt: Int = 0
    private var fetchedQueueRev: Long? = null
    private var fetchedSettingsRev: Long? = null
    private var settingsCounter: Long = 0L
    private val pendingCommands = mutableSetOf<String>()

    /**
     * 연동을 시작한다. 이미 돌고 있으면 이전 연결을 정리하고 새로 시작한다.
     * 저장된 토큰이 없을 때만 비밀번호 증명으로 새로 인증한다.
     */
    fun start(
        context: Context,
        account: SavedAccount,
        connectUrl: String,
        deviceName: String,
        handler: ConnectHandler,
    ) {
        teardown(clearSession = false)
        val appContext = context.applicationContext
        this.store = ConnectStore(appContext)
        this.connectUrl = connectUrl.trim().trimEnd('/')
        this.client = try {
            ConnectClient(this.connectUrl)
        } catch (e: ConnectException) {
            state.value = ConnectState(
                status = ConnectStatus.ERROR,
                errorCode = e.code,
            )
            return
        }
        this.account = account
        this.handler = handler
        this.deviceName = deviceName
        this.accountKey = this.connectUrl.lowercase() + "|" + account.id
        this.session = store?.loadTokens(accountKey)
        this.appVersion = try {
            appContext.packageManager
                .getPackageInfo(appContext.packageName, 0).versionName.orEmpty()
        } catch (e: Exception) {
            ""
        }
        fetchedQueueRev = null
        fetchedSettingsRev = null
        reconnectAttempt = 0
        state.value = ConnectState(status = ConnectStatus.CONNECTING)
        val gen = ++generation
        job = scope.launch { connectLoop(gen) }
    }

    /**
     * 연동을 멈춘다.
     * clearSession이면 서버 세션을 종료하고 저장 토큰을 지운다.
     */
    fun stop(clearSession: Boolean) {
        teardown(clearSession = clearSession)
        state.value = ConnectState(status = ConnectStatus.DISABLED)
        registeredDevices.value = emptyList()
        pairingInfo.value = null
    }

    /** 연결과 작업을 정리한다. 세션 삭제는 별도 작업으로 보낸다. */
    private fun teardown(clearSession: Boolean) {
        generation++
        job?.cancel()
        job = null
        socket?.close(1000, null)
        socket = null
        pendingCommands.clear()
        val oldClient = client
        val oldSession = session
        val oldStore = store
        val oldAccountKey = accountKey
        if (clearSession) {
            if (oldClient != null && oldSession != null) {
                scope.launch {
                    try {
                        oldClient.deleteSession(oldSession.accessToken)
                    } catch (e: Exception) {
                        // 이미 폐기된 세션이면 지울 것이 없다.
                    }
                }
            }
            oldStore?.clearTokens(oldAccountKey)
            session = null
        }
    }

    /** 재연결 간격을 늘리며 연결을 유지한다. */
    private suspend fun connectLoop(gen: Int) {
        while (gen == generation) {
            var closeInfo: CloseInfo? = null
            try {
                ensureSessionAndDevice()
                if (gen != generation) return
                closeInfo = connectSocket(gen)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConnectException) {
                if (gen != generation) return
                when (e.code) {
                    "SESSION_REVOKED" -> {
                        markRevoked()
                        return
                    }
                    "MUSIC_URL_MISMATCH", "VERSION_UNSUPPORTED", "AUTH_INVALID" -> {
                        state.value = state.value.copy(
                            status = ConnectStatus.ERROR,
                            errorCode = e.code,
                        )
                        return
                    }
                    else -> {
                        state.value = state.value.copy(
                            status = ConnectStatus.CONNECTING,
                            errorCode = e.code,
                        )
                    }
                }
            } catch (e: Exception) {
                if (gen != generation) return
                state.value = state.value.copy(
                    status = ConnectStatus.CONNECTING,
                    errorCode = "NETWORK_ERROR",
                )
            }
            if (gen != generation) return
            when {
                closeInfo?.code == 4403 || closeInfo?.httpCode == 403 -> {
                    markRevoked()
                    return
                }
                closeInfo?.code == 4406 -> {
                    state.value = state.value.copy(
                        status = ConnectStatus.ERROR,
                        errorCode = "VERSION_UNSUPPORTED",
                    )
                    return
                }
                closeInfo?.code == 4401 || closeInfo?.httpCode == 401 -> {
                    try {
                        refreshSession(staleAccessToken = session?.accessToken)
                        reconnectAttempt = 0
                        continue
                    } catch (e: ConnectException) {
                        if (e.code == "SESSION_REVOKED") {
                            markRevoked()
                            return
                        }
                        state.value = state.value.copy(
                            status = ConnectStatus.CONNECTING,
                            errorCode = e.code,
                        )
                    } catch (e: Exception) {
                        state.value = state.value.copy(
                            status = ConnectStatus.CONNECTING,
                            errorCode = "NETWORK_ERROR",
                        )
                    }
                }
            }
            if (gen != generation) return
            val waitSeconds = BACKOFF_SECONDS[
                reconnectAttempt.coerceAtMost(BACKOFF_SECONDS.lastIndex)
            ]
            reconnectAttempt++
            state.value = state.value.copy(status = ConnectStatus.CONNECTING)
            delay(waitSeconds * 1000L)
        }
    }

    /** 소켓 종료 정보를 담는다. */
    private data class CloseInfo(val code: Int, val httpCode: Int?)

    /** WSS를 열고 닫힐 때까지 기다린다. */
    private suspend fun connectSocket(gen: Int): CloseInfo {
        val currentSession = session ?: throw ConnectException("SESSION_REVOKED", 401)
        val wsUrl = when {
            connectUrl.startsWith("https://") -> "wss://" + connectUrl.removePrefix("https://")
            connectUrl.startsWith("http://") -> "ws://" + connectUrl.removePrefix("http://")
            else -> throw ConnectException("INVALID_CONNECT_URL", 0)
        } + "/v1/events"
        val request = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer " + currentSession.accessToken)
            .header("Sec-WebSocket-Protocol", "cwmusic.v1")
            .build()
        val closed = CompletableDeferred<CloseInfo>()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != generation) {
                    webSocket.close(1000, null)
                    return
                }
                socket = webSocket
                if (state.value.status == ConnectStatus.CONNECTING) {
                    state.value = state.value.copy(status = ConnectStatus.CONNECTED)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen == generation) handleMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                if (!closed.isCompleted) closed.complete(CloseInfo(code, null))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!closed.isCompleted) closed.complete(CloseInfo(code, null))
            }

            override fun onFailure(
                webSocket: WebSocket,
                t: Throwable,
                response: Response?,
            ) {
                if (!closed.isCompleted) {
                    closed.complete(CloseInfo(-1, response?.code))
                }
            }
        }
        val webSocket = wsHttp.newWebSocket(request, listener)
        socket = webSocket
        return try {
            closed.await()
        } catch (e: CancellationException) {
            webSocket.close(1000, null)
            throw e
        } finally {
            if (socket === webSocket) socket = null
        }
    }

    /** 인스턴스를 확인하고 세션과 기기 등록을 준비한다. */
    private suspend fun ensureSessionAndDevice() {
        val currentClient = client ?: throw ConnectException("NOT_CONNECTED", 0)
        val currentAccount = account ?: throw ConnectException("NOT_CONNECTED", 0)
        val info = currentClient.info()
        state.value = state.value.copy(
            instanceId = info.instanceId,
            tvPairingSupported = info.tvPairing,
        )
        if (1 !in info.protocolMajors) {
            throw ConnectException("VERSION_UNSUPPORTED", 0)
        }
        if (info.publicMusicUrl.isNotEmpty() &&
            normalizeUrl(info.publicMusicUrl) != normalizeUrl(currentAccount.server.baseUrl)
        ) {
            throw ConnectException("MUSIC_URL_MISMATCH", 0)
        }
        if (session == null) {
            session = store?.loadTokens(accountKey)
        }
        if (session == null) {
            authenticate()
        } else if ((session?.expiresAtMs ?: 0L) < System.currentTimeMillis() + 60_000L) {
            refreshSession(staleAccessToken = session?.accessToken)
        }
        val device = ConnectDevice(
            deviceId = myDeviceId ?: throw ConnectException("NOT_CONNECTED", 0),
            name = deviceName,
            model = Build.MODEL ?: "Android",
            platform = "android",
            appVersion = appVersion,
            online = true,
        )
        withAuth { token -> currentClient.putDevice(token, device) }
        refreshDevicesInternal()
    }

    /** 주소 비교용으로 끝 슬래시와 대소문자를 정리한다. */
    private fun normalizeUrl(url: String): String = url.trim().trimEnd('/').lowercase()

    /** 도전과 MD5 증명으로 새 세션을 받는다. 비밀번호 원문은 보내지 않는다. */
    private suspend fun authenticate() {
        val currentClient = client ?: throw ConnectException("NOT_CONNECTED", 0)
        val currentAccount = account ?: throw ConnectException("NOT_CONNECTED", 0)
        val deviceId = myDeviceId ?: throw ConnectException("NOT_CONNECTED", 0)
        val challenge = currentClient.challenge(
            currentAccount.credentials.username,
            deviceId,
        )
        val created = currentClient.session(
            challenge,
            deviceId,
            currentAccount.credentials.password,
        )
        session = created
        store?.saveTokens(accountKey, created)
    }

    /**
     * 세션을 한 번만 갱신한다.
     * 이미 다른 작업이 갱신했으면 회전된 토큰을 다시 쓰지 않는다.
     */
    private suspend fun refreshSession(staleAccessToken: String?) {
        refreshMutex.withLock {
            val current = session ?: throw ConnectException("SESSION_REVOKED", 401)
            if (staleAccessToken != null && current.accessToken != staleAccessToken) {
                return
            }
            val currentClient = client ?: throw ConnectException("NOT_CONNECTED", 0)
            val deviceId = myDeviceId ?: throw ConnectException("NOT_CONNECTED", 0)
            try {
                val refreshed = currentClient.refresh(current.refreshToken, deviceId)
                session = refreshed
                store?.saveTokens(accountKey, refreshed)
            } catch (e: ConnectException) {
                if (e.code == "SESSION_REVOKED") {
                    store?.clearTokens(accountKey)
                    session = null
                }
                throw e
            }
        }
    }

    /** 접근 토큰 만료 시 한 번 갱신하고 다시 시도한다. */
    private suspend fun <T> withAuth(block: suspend (String) -> T): T {
        val token = session?.accessToken ?: throw ConnectException("SESSION_REVOKED", 401)
        return try {
            block(token)
        } catch (e: ConnectException) {
            if (e.code != "AUTH_EXPIRED") throw e
            refreshSession(staleAccessToken = token)
            val newToken = session?.accessToken
                ?: throw ConnectException("SESSION_REVOKED", 401)
            block(newToken)
        }
    }

    /** 세션이 폐기된 상태로 바꾸고 재연결을 멈춘다. */
    private fun markRevoked() {
        store?.clearTokens(accountKey)
        session = null
        generation++
        socket?.close(1000, null)
        socket = null
        state.value = state.value.copy(
            status = ConnectStatus.REVOKED,
            errorCode = "SESSION_REVOKED",
            outputId = null,
        )
    }

    /** 서버 메시지를 종류별로 처리한다. */
    private fun handleMessage(text: String) {
        val message = try {
            JSONObject(text)
        } catch (e: Exception) {
            return
        }
        if (message.optInt("v") != 1) return
        val type = message.optString("type")
        val id = message.optString("id")
        val replyTo = message.optString("replyTo")
        val payload = message.optJSONObject("payload") ?: JSONObject()
        when (type) {
            "snapshot", "state" -> applySnapshotPayload(payload)
            "ack" -> {
                state.value = state.value.copy(errorCode = null)
            }
            "applied" -> {
                pendingCommands.remove(replyTo)
                val previousQueueRev = state.value.queueRev
                state.value = state.value.copy(
                    outputRev = payload.optLong("outputRev", state.value.outputRev),
                    queueRev = payload.optLong("queueRev", state.value.queueRev),
                    errorCode = null,
                )
                if (state.value.queueRev != previousQueueRev) {
                    scope.launch { fetchQueue(state.value.queueRev) }
                }
            }
            "rejected", "error" -> {
                pendingCommands.remove(replyTo)
                val code = payload.optString("code", "UNKNOWN_ERROR")
                state.value = state.value.copy(errorCode = code)
                when (code) {
                    "STALE_REV", "STALE_EPOCH", "INCOMPLETE_QUEUE" -> {
                        sendEnvelope(
                            "sync.request",
                            JSONObject().put("lastSeq", 0),
                        )
                        scope.launch { fetchStateAndQueue() }
                    }
                    "TARGET_OFFLINE", "FORBIDDEN", "NOT_OUTPUT" -> refreshDevices()
                }
            }
            "execute" -> {
                val ok = try {
                    handler?.onExecute(payload) ?: false
                } catch (e: Exception) {
                    false
                }
                val result = JSONObject().put("ok", ok)
                if (ok) {
                    handler?.currentPlayback()?.let { result.put("playback", it) }
                } else {
                    result.put("code", "OUTPUT_FAILED")
                }
                sendEnvelope("result", result, replyTo = replyTo.ifEmpty { id })
            }
            "prepare" -> {
                val transferId = payload.optString("transferId")
                val ok = try {
                    handler?.onPrepare(
                        transferId,
                        payload.optNullableString("entryId"),
                        payload.optLong("queueRev"),
                        payload.optLong("positionMs"),
                    ) ?: false
                } catch (e: Exception) {
                    false
                }
                val ready = JSONObject()
                    .put("transferId", transferId)
                    .put("ok", ok)
                if (!ok) ready.put("code", "OUTPUT_FAILED")
                sendEnvelope("ready", ready, replyTo = id)
            }
            "freeze" -> {
                val transferId = payload.optString("transferId")
                val finalPlayback = try {
                    handler?.onFreeze(transferId) ?: handler?.currentPlayback()
                } catch (e: Exception) {
                    handler?.currentPlayback()
                }
                val frozen = JSONObject().put("transferId", transferId)
                finalPlayback?.let { frozen.put("playback", it) }
                sendEnvelope("frozen", frozen, replyTo = id)
            }
            "commit" -> {
                val transferId = payload.optString("transferId")
                val outputRev = payload.optLong("outputRev", state.value.outputRev)
                val playback = payload.optJSONObject("playback")
                try {
                    handler?.onCommit(transferId, outputRev, playback)
                } catch (e: Exception) {
                    // 확정 뒤 실패해도 playing 보고로 현재 상태를 알린다.
                }
                state.value = state.value.copy(
                    status = ConnectStatus.OUTPUT,
                    outputId = myDeviceId,
                    outputRev = outputRev,
                    errorCode = null,
                )
                val playing = JSONObject().put("transferId", transferId)
                val current = handler?.currentPlayback() ?: playback
                current?.let { playing.put("playback", it) }
                sendEnvelope("playing", playing, replyTo = id)
            }
            "cancel" -> {
                val code = payload.optString("code", "TRANSFER_CANCELLED")
                try {
                    handler?.onCancel(payload.optString("transferId"), code)
                } catch (e: Exception) {
                    // 취소 통지 실패는 연결을 끊을 이유가 아니다.
                }
                state.value = state.value.copy(errorCode = code)
            }
            else -> {
                // 모르는 선택 메시지는 무시한다.
            }
        }
    }

    /** snapshot과 state를 반영하고 바뀐 대기열과 설정을 조회한다. */
    private fun applySnapshotPayload(payload: JSONObject) {
        val updated = parseConnectStatePayload(payload, state.value, myDeviceId)
        state.value = updated
        reconnectAttempt = 0
        if (updated.queueRev != fetchedQueueRev) {
            scope.launch { fetchQueue(updated.queueRev) }
        }
        if (updated.settingsRev != fetchedSettingsRev) {
            if (settingsConsent() == ConnectSettingsConsent.AGREED) {
                scope.launch { pullSettingsInternal(force = false) }
            } else {
                // 동의 전에는 서버 설정을 적용하지 않고 본 버전만 기억한다.
                fetchedSettingsRev = updated.settingsRev
            }
        }
    }

    /** 상태와 대기열을 다시 조회해 맞춘다. */
    private suspend fun fetchStateAndQueue() {
        try {
            val currentClient = client ?: return
            val payload = withAuth { token -> currentClient.state(token) }
            applySnapshotPayload(payload)
            fetchQueue(state.value.queueRev)
        } catch (e: ConnectException) {
            state.value = state.value.copy(errorCode = e.code)
        } catch (e: Exception) {
            state.value = state.value.copy(errorCode = "NETWORK_ERROR")
        }
    }

    /** 대기열 전체를 페이지 단위로 조회한다. */
    private suspend fun fetchQueue(rev: Long) {
        val currentClient = client ?: return
        var targetRev = rev
        repeat(2) {
            try {
                val items = mutableListOf<ConnectQueueItem>()
                var offset = 0
                var total = Int.MAX_VALUE
                var pageRev = targetRev
                while (offset < total) {
                    val page = withAuth { token ->
                        currentClient.queue(token, targetRev, offset, 1000)
                    }
                    pageRev = page.rev
                    total = page.total
                    items += page.items
                    if (page.items.isEmpty()) break
                    offset += page.items.size
                }
                fetchedQueueRev = pageRev
                state.value = state.value.copy(queue = items, queueRev = pageRev)
                try {
                    handler?.onQueueChanged(items, pageRev)
                } catch (e: Exception) {
                    // 대기열 적용 실패는 상태 오류로만 남긴다.
                    state.value = state.value.copy(errorCode = "QUEUE_APPLY_FAILED")
                }
                return
            } catch (e: ConnectException) {
                if (e.code != "STALE_REV") {
                    state.value = state.value.copy(errorCode = e.code)
                    return
                }
                // 조회 중 버전이 바뀌면 최신 상태를 받아 한 번 더 조회한다.
                try {
                    val payload = withAuth { token -> currentClient.state(token) }
                    val updated = parseConnectStatePayload(payload, state.value, myDeviceId)
                    state.value = updated
                    targetRev = updated.queueRev
                } catch (inner: Exception) {
                    state.value = state.value.copy(errorCode = "NETWORK_ERROR")
                    return
                }
            } catch (e: Exception) {
                state.value = state.value.copy(errorCode = "NETWORK_ERROR")
                return
            }
        }
    }

    /** 봉투를 만들어 소켓으로 보낸다. 보낸 메시지 id를 돌려준다. */
    private fun sendEnvelope(
        type: String,
        payload: JSONObject,
        baseRev: Long? = null,
        replyTo: String? = null,
    ): String? {
        val currentSocket = socket ?: return null
        val id = UUID.randomUUID().toString()
        val message = JSONObject()
            .put("v", 1)
            .put("type", type)
            .put("id", id)
            .put("epoch", state.value.epoch)
            .put("payload", payload)
        if (baseRev != null) message.put("baseRev", baseRev)
        if (replyTo != null) message.put("replyTo", replyTo)
        return if (currentSocket.send(message.toString())) id else null
    }

    /**
     * 재생이나 대기열 명령을 보낸다.
     * 대기열 명령은 queueRev, 나머지는 outputRev를 baseRev로 쓴다.
     * 큰 항목 목록은 조각으로 나눠 보낸다.
     */
    fun sendCommand(op: String, payload: JSONObject): Boolean {
        if (socket == null) {
            state.value = state.value.copy(errorCode = "NOT_CONNECTED")
            return false
        }
        val body = JSONObject(payload.toString()).put("op", op)
        val isQueue = op.startsWith("queue.")
        val baseRev = if (isQueue) state.value.queueRev else state.value.outputRev
        val items = body.optJSONArray("items")
        if (isQueue && items != null && items.length() > CHUNK_SIZE) {
            val transferId = UUID.randomUUID().toString()
            val total = (items.length() + CHUNK_SIZE - 1) / CHUNK_SIZE
            for (index in 0 until total) {
                val chunkItems = JSONArray()
                val start = index * CHUNK_SIZE
                val end = minOf(start + CHUNK_SIZE, items.length())
                for (i in start until end) chunkItems.put(items.optJSONObject(i))
                val sent = sendEnvelope(
                    "queue.chunk",
                    JSONObject()
                        .put("transferId", transferId)
                        .put("index", index)
                        .put("total", total)
                        .put("items", chunkItems),
                    baseRev = baseRev,
                )
                if (sent == null) {
                    state.value = state.value.copy(errorCode = "NOT_CONNECTED")
                    return false
                }
            }
            body.remove("items")
            body.put("transferId", transferId)
        }
        val id = sendEnvelope("command", body, baseRev = baseRev)
        if (id == null) {
            state.value = state.value.copy(errorCode = "NOT_CONNECTED")
            return false
        }
        pendingCommands += id
        return true
    }

    /** 재생 기기를 대상 기기로 전환한다. */
    fun transfer(targetId: String): Boolean =
        sendCommand("transfer", JSONObject().put("targetId", targetId))

    /** 출력일 때만 현재 재생 상태를 보고한다. */
    fun reportPlayback() {
        val playback = handler?.currentPlayback() ?: return
        reportPlayback(playback)
    }

    /** 출력일 때만 주어진 재생 상태를 보고한다. */
    fun reportPlayback(playback: JSONObject) {
        if (!isOutput) return
        sendEnvelope(
            "playback",
            JSONObject()
                .put("outputRev", state.value.outputRev)
                .put("playback", playback),
        )
    }

    /** 등록 기기 목록을 다시 조회한다. */
    fun refreshDevices() {
        scope.launch {
            try {
                refreshDevicesInternal()
            } catch (e: ConnectException) {
                state.value = state.value.copy(errorCode = e.code)
                if (e.code == "SESSION_REVOKED") markRevoked()
            } catch (e: Exception) {
                state.value = state.value.copy(errorCode = "NETWORK_ERROR")
            }
        }
    }

    /** 등록 기기 목록을 조회해 관리 목록과 온라인 목록을 맞춘다. */
    private suspend fun refreshDevicesInternal() {
        val currentClient = client ?: return
        val devices = withAuth { token -> currentClient.listDevices(token, "registered") }
        registeredDevices.value = devices
        val outputId = state.value.outputId
        state.value = state.value.copy(
            devices = devices.filter { it.online }.map {
                it.copy(isOutput = it.deviceId == outputId)
            },
        )
    }

    /** 기기 이름을 바꾼다. */
    fun renameDevice(deviceId: String, name: String) {
        scope.launch {
            runDeviceAction { token ->
                client?.patchDevice(token, deviceId, name)
            }
        }
    }

    /** 대상 기기를 로그아웃한다. 자기 기기면 연동도 멈춘다. */
    fun logoutDevice(deviceId: String) {
        scope.launch {
            val ok = runDeviceAction { token ->
                client?.logoutDevice(token, deviceId)
            }
            if (ok && deviceId == myDeviceId) stop(clearSession = true)
        }
    }

    /** 현재 기기를 제외한 모든 기기를 로그아웃한다. */
    fun logoutOthers() {
        scope.launch {
            runDeviceAction { token -> client?.logoutOthers(token) }
        }
    }

    /** 대상 기기 등록을 지운다. 자기 기기면 연동도 멈춘다. */
    fun deleteDevice(deviceId: String) {
        scope.launch {
            val ok = runDeviceAction { token ->
                client?.deleteDevice(token, deviceId)
            }
            if (ok && deviceId == myDeviceId) stop(clearSession = true)
        }
    }

    /** 기기 관리 요청을 실행하고 목록을 새로고친다. */
    private suspend fun runDeviceAction(block: suspend (String) -> Unit): Boolean {
        return try {
            withAuth(block)
            state.value = state.value.copy(errorCode = null)
            refreshDevicesInternal()
            true
        } catch (e: ConnectException) {
            state.value = state.value.copy(errorCode = e.code)
            if (e.code == "SESSION_REVOKED") markRevoked()
            false
        } catch (e: Exception) {
            state.value = state.value.copy(errorCode = "NETWORK_ERROR")
            false
        }
    }

    /** 현재 계정의 설정 동기화 동의 상태를 돌려준다. */
    fun settingsConsent(): ConnectSettingsConsent =
        store?.settingsConsent(accountKey) ?: ConnectSettingsConsent.UNKNOWN

    /** 동의 상태를 저장한다. 동의하면 서버 설정을 바로 가져온다. */
    fun setSettingsConsent(consent: ConnectSettingsConsent) {
        store?.setSettingsConsent(accountKey, consent)
        if (consent == ConnectSettingsConsent.AGREED) pullSettings()
    }

    /** 서버 공유 설정을 가져와 핸들러에 적용한다. 동의했을 때만 동작한다. */
    fun pullSettings() {
        scope.launch { pullSettingsInternal(force = false) }
    }

    /** 공유 설정을 조회해 적용한다. */
    private suspend fun pullSettingsInternal(force: Boolean) {
        if (!force && settingsConsent() != ConnectSettingsConsent.AGREED) return
        val currentClient = client ?: return
        try {
            val settings = withAuth { token -> currentClient.settings(token) }
            fetchedSettingsRev = settings.rev
            state.value = state.value.copy(settingsRev = settings.rev, errorCode = null)
            handler?.onApplySettings(settings.items)
        } catch (e: ConnectException) {
            state.value = state.value.copy(errorCode = e.code)
            if (e.code == "SESSION_REVOKED") markRevoked()
        } catch (e: Exception) {
            state.value = state.value.copy(errorCode = "NETWORK_ERROR")
        }
    }

    /**
     * 공유 설정 변경분을 서버로 보낸다. 동의했을 때만 동작한다.
     * changes 항목에 changedAtMs와 counter가 없으면 여기서 채운다.
     */
    fun pushSettings(changes: JSONArray) {
        scope.launch {
            if (settingsConsent() != ConnectSettingsConsent.AGREED) {
                state.value = state.value.copy(errorCode = "SETTINGS_CONSENT_REQUIRED")
                return@launch
            }
            val currentClient = client ?: return@launch
            val prepared = JSONArray()
            for (i in 0 until changes.length()) {
                val item = changes.optJSONObject(i) ?: continue
                val copy = JSONObject(item.toString())
                if (!copy.has("changedAtMs")) {
                    copy.put("changedAtMs", System.currentTimeMillis())
                }
                if (!copy.has("counter")) {
                    settingsCounter++
                    copy.put("counter", settingsCounter)
                }
                prepared.put(copy)
            }
            if (prepared.length() == 0) return@launch
            try {
                val result = withAuth { token ->
                    currentClient.patchSettings(token, state.value.settingsRev, prepared)
                }
                fetchedSettingsRev = result.rev
                state.value = state.value.copy(
                    settingsRev = result.rev,
                    errorCode = if (result.conflicts.isEmpty()) null else "SETTINGS_CONFLICT",
                )
                if (result.conflicts.isNotEmpty()) {
                    // 충돌한 항목은 서버 값을 다시 받아 맞춘다.
                    pullSettingsInternal(force = true)
                }
            } catch (e: ConnectException) {
                state.value = state.value.copy(errorCode = e.code)
                if (e.code == "SESSION_REVOKED") markRevoked()
            } catch (e: Exception) {
                state.value = state.value.copy(errorCode = "NETWORK_ERROR")
            }
        }
    }

    /** 휴대폰이 TV 페어링 정보를 조회한다. */
    fun lookupPairing(pairingId: String) {
        scope.launch {
            val currentClient = client ?: return@launch
            try {
                pairingInfo.value = withAuth { token ->
                    currentClient.pairingGet(token, pairingId.trim())
                }
                state.value = state.value.copy(errorCode = null)
            } catch (e: ConnectException) {
                pairingInfo.value = null
                state.value = state.value.copy(errorCode = e.code)
            } catch (e: Exception) {
                pairingInfo.value = null
                state.value = state.value.copy(errorCode = "NETWORK_ERROR")
            }
        }
    }

    /**
     * 휴대폰이 TV 페어링을 승인한다.
     * apiKey는 TV 전용으로 발급받은 폐기 가능한 키여야 한다.
     * 계정 비밀번호나 휴대폰 토큰은 절대 넣지 않는다.
     */
    fun approvePairing(apiKey: String) {
        scope.launch {
            val info = pairingInfo.value
            when {
                !state.value.tvPairingSupported -> {
                    state.value = state.value.copy(errorCode = "TV_PAIRING_UNSUPPORTED")
                    return@launch
                }
                info == null -> {
                    state.value = state.value.copy(errorCode = "PAIRING_NOT_FOUND")
                    return@launch
                }
                apiKey.isBlank() -> {
                    state.value = state.value.copy(errorCode = "TV_API_KEY_REQUIRED")
                    return@launch
                }
            }
            val pairing = info ?: return@launch
            val currentClient = client ?: return@launch
            val instanceId = state.value.instanceId
            if (instanceId.isNullOrEmpty()) {
                state.value = state.value.copy(errorCode = "INSTANCE_UNKNOWN")
                return@launch
            }
            try {
                val claimNonce = ConnectHpke.randomBase64Url(32)
                val nonceHash = ConnectHpke.sha256Hex(ConnectHpke.decode(claimNonce))
                val canonicalName = session?.canonicalName
                    ?: account?.credentials?.username.orEmpty()
                val plaintext = JSONObject()
                    .put("apiKey", apiKey)
                    .put("canonicalName", canonicalName)
                    .put("claimNonce", claimNonce)
                    .toString()
                    .toByteArray(Charsets.UTF_8)
                val aad = "$instanceId.${pairing.pairingId}.${pairing.deviceId}"
                    .toByteArray(Charsets.UTF_8)
                val sealed = ConnectHpke.seal(
                    recipientPublicKey = pairing.publicKey,
                    info = "cwMusic-tv-v1".toByteArray(Charsets.UTF_8),
                    aad = aad,
                    plaintext = plaintext,
                )
                if (sealed.enc.isEmpty() || sealed.ciphertext.isEmpty()) {
                    throw ConnectException("TV_PAIRING_CRYPTO_REQUIRED", 0)
                }
                withAuth { token ->
                    currentClient.pairingApprove(
                        token,
                        pairing.pairingId,
                        sealed.enc,
                        sealed.ciphertext,
                        nonceHash,
                    )
                }
                pairingInfo.value = pairing.copy(status = "APPROVED")
                state.value = state.value.copy(errorCode = null)
            } catch (e: ConnectException) {
                state.value = state.value.copy(errorCode = e.code)
            } catch (e: Exception) {
                state.value = state.value.copy(errorCode = "TV_PAIRING_CRYPTO_FAILED")
            }
        }
    }

    /** 휴대폰이 TV 페어링을 거절한다. */
    fun denyPairing() {
        scope.launch {
            val info = pairingInfo.value ?: return@launch
            val currentClient = client ?: return@launch
            try {
                withAuth { token -> currentClient.pairingDeny(token, info.pairingId) }
                pairingInfo.value = info.copy(status = "DENIED")
                state.value = state.value.copy(errorCode = null)
            } catch (e: ConnectException) {
                state.value = state.value.copy(errorCode = e.code)
            } catch (e: Exception) {
                state.value = state.value.copy(errorCode = "NETWORK_ERROR")
            }
        }
    }

    private val BACKOFF_SECONDS = listOf(1L, 2L, 4L, 8L, 16L, 30L)
    private const val CHUNK_SIZE = 100
}
