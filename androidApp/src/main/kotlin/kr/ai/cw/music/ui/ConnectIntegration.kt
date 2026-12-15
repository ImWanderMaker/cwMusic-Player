package kr.ai.cw.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.ai.cw.music.R
import kr.ai.cw.music.connect.ConnectClient
import kr.ai.cw.music.connect.ConnectException
import kr.ai.cw.music.connect.ConnectHandler
import kr.ai.cw.music.connect.ConnectHpke
import kr.ai.cw.music.connect.ConnectManager
import kr.ai.cw.music.connect.ConnectPlayback
import kr.ai.cw.music.connect.ConnectQueueItem
import kr.ai.cw.music.connect.ConnectStatus
import kr.ai.cw.music.connect.ConnectStore
import kr.ai.cw.music.connect.DevicePanelDialog
import kr.ai.cw.music.connect.TvPairingDisplay
import kr.ai.cw.music.data.SavedAccount
import kr.ai.cw.music.playback.PlaybackController
import kr.ai.cw.music.playback.RepeatMode
import kr.ai.cw.music.playback.ShuffleMode
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.ServerKind
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult
import org.json.JSONArray
import org.json.JSONObject

/** CW Music 고정 연결 서버 주소이다. */
const val CW_CONNECT_URL = "https://music-connect.cw.ai.kr"

/**
 * 계정에 맞는 연결 서버 주소를 돌려준다.
 * CW Music은 자동 적용하고, 일반 서버는 등록한 주소가 있을 때만 연동한다.
 */
fun connectUrlFor(account: SavedAccount, registeredUrl: String): String? =
    if (account.server.kind == ServerKind.CW_MUSIC) {
        CW_CONNECT_URL
    } else {
        registeredUrl.trim().trimEnd('/').takeIf { it.isNotEmpty() }
    }

/** 로컬 대기열 항목과 entryId의 대응을 보관한다. */
class ConnectEntryIds {
    var ids: List<String> = emptyList()

    /** 곡 목록에 맞는 entryId를 새로 만든다. */
    fun renew(count: Int): List<String> {
        ids = List(count) { UUID.randomUUID().toString() }
        return ids
    }

    /** 현재 곡의 entryId를 돌려준다. */
    fun current(index: Int): String? = ids.getOrNull(index)
}

/** 현재 로컬 재생 상태를 서버 보고 객체로 만든다. */
fun localPlaybackJson(
    playback: PlaybackController,
    entryIds: ConnectEntryIds,
): JSONObject? {
    val track = playback.currentTrack ?: return null
    playback.refreshPosition()
    val quality = JSONObject()
    playback.actualFormat?.let { format ->
        format.mimeType?.let { quality.put("codec", it) }
        format.sampleRateHz?.let { quality.put("sampleRateHz", it) }
        format.bitrateBps?.let { quality.put("bitrateKbps", it / 1000) }
    }
    track.bitDepth?.let { quality.put("bitDepth", it) }
    val loop = if (playback.abStartMs != null && playback.abEndMs != null) {
        JSONObject()
            .put("startMs", playback.abStartMs)
            .put("endMs", playback.abEndMs)
            .toString()
    } else {
        null
    }
    val timer = when {
        playback.sleepAtTrackEnd ->
            JSONObject().put("mode", "endOfTrack").toString()
        playback.sleepTimerEndsAtMs > 0L -> JSONObject()
            .put("mode", "at")
            .put("endAtMs", playback.sleepTimerEndsAtMs)
            .toString()
        else -> null
    }
    return ConnectPlayback(
        entryId = entryIds.current(playback.currentIndex),
        songId = track.id,
        playId = playback.playSequence.toString(),
        positionMs = playback.positionMs,
        durationMs = if (playback.durationMs > 0L) {
            playback.durationMs
        } else {
            (track.durationSeconds ?: 0L) * 1000L
        },
        observedAtMs = System.currentTimeMillis(),
        rate = playback.playbackSpeed.toDouble(),
        status = when {
            playback.isBuffering -> "buffering"
            playback.isPlaying -> "playing"
            playback.isEnded -> "ended"
            else -> "paused"
        },
        volume = (playback.volume * 100).toInt().coerceIn(0, 100),
        muted = playback.volume <= 0f,
        source = if (playback.actualFormat?.isLocal == true) {
            "download"
        } else {
            "stream"
        },
        qualityJson = if (quality.length() > 0) quality.toString() else null,
        repeatMode = playback.repeatMode.name.lowercase(),
        shuffleMode = playback.shuffleMode.name.lowercase(),
        loopJson = loop,
        timerJson = timer,
        title = track.title,
        artist = track.artist,
        album = track.album,
        coverArtId = track.coverArtId,
    ).toJson()
}

/**
 * 원격 명령을 로컬 재생 엔진에서 실행하는 핸들러를 만든다.
 * 대기열 곡 정보는 Navidrome에서 직접 조회한다.
 */
fun createConnectHandler(
    session: Session,
    playback: PlaybackController,
    entryIds: ConnectEntryIds,
    scope: CoroutineScope,
    streamUrl: (Track) -> String,
    coverUrl: (Track) -> String?,
    onApplySettings: (JSONArray) -> Unit,
    onQueueChanged: (List<ConnectQueueItem>, Long) -> Unit,
): ConnectHandler = object : ConnectHandler {

    /** songId 목록을 곡 목록으로 바꾼다. 못 찾은 곡은 건너뛴다. */
    private suspend fun fetchTracks(
        items: List<ConnectQueueItem>,
    ): Pair<List<Track>, List<String>> {
        val tracks = mutableListOf<Track>()
        val ids = mutableListOf<String>()
        for (item in items) {
            val result = session.client.getSong(
                session.server, session.credentials, item.songId,
            )
            if (result is NavidromeResult.Success) {
                tracks += result.value
                ids += item.entryId
            }
        }
        return tracks to ids
    }

    override fun onExecute(payload: JSONObject): Boolean {
        return when (payload.optString("op")) {
            "play" -> {
                val entryId = payload.optString("entryId")
                val index = entryIds.ids.indexOf(entryId)
                if (index >= 0 && index != playback.currentIndex) {
                    playback.jumpTo(index)
                } else if (!playback.isPlaying) {
                    playback.togglePlayPause()
                }
                true
            }
            "pause" -> { playback.pause(); true }
            "stop" -> { playback.pause(); playback.seekTo(0L); true }
            "next" -> { playback.next(); true }
            "previous" -> { playback.previous(); true }
            "seek" -> {
                playback.seekTo(payload.optLong("positionMs"))
                true
            }
            "volume" -> {
                playback.applyVolume(
                    payload.optInt("percent").coerceIn(0, 100) / 100f,
                )
                true
            }
            "mute" -> {
                if (payload.optBoolean("enabled")) {
                    playback.applyVolume(0f)
                }
                true
            }
            "speed" -> {
                playback.applyPlaybackSpeed(
                    payload.optDouble("rate", 1.0).toFloat(),
                )
                true
            }
            "repeat" -> {
                playback.applyRepeatMode(
                    when (payload.optString("mode")) {
                        "all" -> RepeatMode.ALL
                        "one" -> RepeatMode.ONE
                        else -> RepeatMode.OFF
                    },
                )
                true
            }
            "shuffle" -> {
                playback.applyShuffleMode(
                    when (payload.optString("mode")) {
                        "normal" -> ShuffleMode.NORMAL
                        "smart" -> ShuffleMode.SMART
                        else -> ShuffleMode.OFF
                    },
                )
                true
            }
            "loop" -> {
                if (payload.optBoolean("enabled")) {
                    playback.setAbRepeat(
                        payload.optLong("startMs"),
                        payload.optLong("endMs"),
                    )
                } else {
                    playback.clearAbRepeat()
                }
                true
            }
            "timer" -> {
                when (payload.optString("mode")) {
                    "endOfTrack" ->
                        playback.setSleepTimer(null, atTrackEnd = true)
                    "at" -> {
                        val minutes = (
                            (payload.optLong("endAtMs") -
                                System.currentTimeMillis()) / 60_000L
                            ).toInt().coerceAtLeast(1)
                        playback.setSleepTimer(minutes, atTrackEnd = false)
                    }
                    else -> playback.cancelSleepTimer()
                }
                true
            }
            "queue.replace", "queue.insert", "queue.move",
            "queue.remove", "queue.clear" -> {
                // 서버가 이미 반영한 공유 대기열을 다시 받아 적용한다.
                scope.launch {
                    val queue = ConnectManager.state.value.queue
                    applyRemoteQueue(queue, playEntryId = payload.optString("entryId"))
                }
                true
            }
            else -> false
        }
    }

    /** 공유 대기열을 로컬 대기열로 적용한다. */
    private suspend fun applyRemoteQueue(
        queue: List<ConnectQueueItem>,
        playEntryId: String? = null,
        positionMs: Long = 0L,
        startPlaying: Boolean = false,
    ) {
        if (queue.isEmpty()) {
            entryIds.ids = emptyList()
            playback.clearQueue()
            return
        }
        val (tracks, ids) = fetchTracks(queue)
        if (tracks.isEmpty()) return
        entryIds.ids = ids
        val currentEntry = playEntryId
            ?: ConnectManager.state.value.playback?.entryId
        val start = ids.indexOf(currentEntry).coerceAtLeast(0)
        if (startPlaying) {
            playback.playQueue(tracks, start, streamUrl, coverUrl)
            if (positionMs > 0L) playback.seekTo(positionMs)
        } else {
            playback.restoreQueue(
                tracks = tracks,
                startIndex = start,
                positionMs = positionMs,
                shuffle = playback.shuffleMode != ShuffleMode.OFF,
                repeat = playback.repeatMode,
                speed = playback.playbackSpeed,
                streamUrl = streamUrl,
                coverUrl = coverUrl,
            )
        }
    }

    override fun onPrepare(
        transferId: String,
        entryId: String?,
        queueRev: Long,
        positionMs: Long,
    ): Boolean {
        scope.launch {
            applyRemoteQueue(
                ConnectManager.state.value.queue,
                playEntryId = entryId,
                positionMs = positionMs,
                startPlaying = false,
            )
        }
        return true
    }

    override fun onFreeze(transferId: String): JSONObject? {
        val state = localPlaybackJson(playback, entryIds)
        playback.pause()
        return state
    }

    override fun onCommit(
        transferId: String,
        outputRev: Long,
        playbackJson: JSONObject?,
    ) {
        val position = playbackJson?.optLong("positionMs") ?: 0L
        val wasPlaying = playbackJson?.optString("status") == "playing"
        if (position > 0L) playback.seekTo(position)
        if (wasPlaying && !playback.isPlaying) {
            playback.togglePlayPause()
        }
        ConnectManager.reportPlayback()
    }

    override fun onCancel(transferId: String, code: String) {
        // 전환 취소 시 기존 출력과 로컬 재생을 그대로 둔다.
    }

    override fun onApplySettings(items: JSONArray) {
        onApplySettings(items)
    }

    override fun onQueueChanged(
        queue: List<ConnectQueueItem>,
        queueRev: Long,
    ) {
        onQueueChanged(queue, queueRev)
    }

    override fun currentPlayback(): JSONObject? =
        localPlaybackJson(playback, entryIds)
}

/** 리모컨 모드 전체 플레이어이다. 명령은 출력 기기로 보낸다. */
@Composable
fun RemotePlayerScreen(
    session: Session,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onManageDevices: () -> Unit,
) {
    val state = ConnectManager.state.value
    val remote = state.playback
    var showDevices by remember { mutableStateOf(false) }
    var positionMs by remember(remote?.entryId) {
        mutableStateOf(remote?.positionMs ?: 0L)
    }
    LaunchedEffect(remote?.observedAtMs, remote?.status) {
        positionMs = remote?.positionMs ?: 0L
        while (remote?.status == "playing") {
            delay(500L)
            positionMs += (500L * (remote.rate)).toLong()
            if (remote.durationMs > 0L) {
                positionMs = positionMs.coerceAtMost(remote.durationMs)
            }
        }
    }
    if (showDevices) {
        DevicePanelDialog(
            state = state,
            myDeviceId = ConnectManager.myDeviceId,
            onSelect = { device ->
                showDevices = false
                ConnectManager.transfer(device.deviceId)
            },
            onClose = { showDevices = false },
            onManage = {
                showDevices = false
                onManageDevices()
            },
        )
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.connect_close))
            }
        }
        val outputName = state.devices
            .firstOrNull { it.deviceId == state.outputId }?.name ?: ""
        TextButton(onClick = { showDevices = true }) {
            Text(stringResource(R.string.connect_remote_playing_on, outputName))
        }
        CoverImage(
            coverUrl = session.coverUrl(remote?.coverArtId, sizePx = 800),
            label = remote?.album ?: remote?.title ?: "",
            size = 240.dp,
        )
        Text(
            text = remote?.title ?: stringResource(R.string.player_no_track),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = listOfNotNull(remote?.artist, remote?.album)
                .joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val duration = remote?.durationMs ?: 0L
        Slider(
            value = if (duration > 0L) {
                (positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            },
            onValueChange = { fraction ->
                positionMs = (fraction * duration).toLong()
            },
            onValueChangeFinished = {
                ConnectManager.sendCommand(
                    "seek",
                    JSONObject()
                        .put("entryId", remote?.entryId ?: "")
                        .put("positionMs", positionMs),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = {
                ConnectManager.sendCommand("previous", JSONObject())
            }) { Text("⏮") }
            Button(onClick = {
                ConnectManager.sendCommand(
                    if (remote?.status == "playing") "pause" else "play",
                    JSONObject(),
                )
            }) {
                Text(if (remote?.status == "playing") "⏸" else "▶")
            }
            TextButton(onClick = {
                ConnectManager.sendCommand("next", JSONObject())
            }) { Text("⏭") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = {
                val next = when (remote?.shuffleMode) {
                    "off", null -> "normal"
                    "normal" -> "smart"
                    else -> "off"
                }
                ConnectManager.sendCommand(
                    "shuffle", JSONObject().put("mode", next),
                )
            }) {
                Text(
                    stringResource(R.string.settings_shuffle_default_title) +
                        " " + (remote?.shuffleMode ?: "off"),
                )
            }
            TextButton(onClick = {
                val next = when (remote?.repeatMode) {
                    "off", null -> "all"
                    "all" -> "one"
                    else -> "off"
                }
                ConnectManager.sendCommand(
                    "repeat", JSONObject().put("mode", next),
                )
            }) {
                Text(
                    stringResource(R.string.settings_repeat_default_title) +
                        " " + (remote?.repeatMode ?: "off"),
                )
            }
            TextButton(onClick = onOpenQueue) {
                Text(stringResource(R.string.player_queue))
            }
        }
        // 화면 슬라이더는 출력 기기 음량을 조절한다.
        var volume by remember(remote?.volume) {
            mutableStateOf((remote?.volume ?: 0).toFloat())
        }
        Slider(
            value = volume,
            onValueChange = { volume = it },
            onValueChangeFinished = {
                ConnectManager.sendCommand(
                    "volume",
                    JSONObject().put("percent", volume.toInt()),
                )
            },
            valueRange = 0f..100f,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 리모컨 모드 대기열이다. 곡을 누르면 출력 기기에서 재생한다. */
@Composable
fun RemoteQueueScreen(
    session: Session,
    onBack: () -> Unit,
) {
    val state = ConnectManager.state.value
    var titles by remember { mutableStateOf<Map<String, Track>>(emptyMap()) }
    LaunchedEffect(state.queue) {
        val found = mutableMapOf<String, Track>()
        for (item in state.queue) {
            val result = session.client.getSong(
                session.server, session.credentials, item.songId,
            )
            if (result is NavidromeResult.Success) {
                found[item.entryId] = result.value
            }
        }
        titles = found
    }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.connect_close))
            }
            Text(
                text = stringResource(R.string.player_queue),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(state.queue, key = { _, item -> item.entryId }) {
                _, item ->
                val track = titles[item.entryId]
                val isCurrent = item.entryId == state.playback?.entryId
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track?.title ?: item.songId,
                            fontWeight = if (isCurrent) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = track?.artist ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = {
                        ConnectManager.sendCommand(
                            "play",
                            JSONObject().put("entryId", item.entryId),
                        )
                    }) { Text("▶") }
                    TextButton(onClick = {
                        ConnectManager.sendCommand(
                            "queue.remove",
                            JSONObject().put(
                                "entryIds",
                                JSONArray().put(item.entryId),
                            ),
                        )
                    }) { Text("✕") }
                }
            }
        }
    }
}

/**
 * TV QR 로그인 화면이다.
 * 서버가 TV 페어링을 지원할 때만 QR을 만들고, 승인된 TV 전용 키로 로그인한다.
 */
@Composable
fun TvQrLoginScreen(
    onLogin: (SavedAccount) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var connectUrl by remember { mutableStateOf(CW_CONNECT_URL) }
    var musicUrl by remember { mutableStateOf(MusicServer.CW_MUSIC_BASE_URL) }
    var pairingId by remember { mutableStateOf<String?>(null) }
    var instanceId by remember { mutableStateOf("") }
    var fingerprint by remember { mutableStateOf("") }
    var confirmCode by remember { mutableStateOf("") }
    var errorCode by remember { mutableStateOf<String?>(null) }
    var started by remember { mutableStateOf(false) }

    fun start() {
        started = true
        errorCode = null
        scope.launch {
            try {
                val client = ConnectClient(connectUrl.trim().trimEnd('/'))
                val info = client.info()
                instanceId = info.instanceId
                if (!info.tvPairing) {
                    errorCode = "UNSUPPORTED"
                    return@launch
                }
                val store = ConnectStore(context)
                val keyPair = ConnectHpke.generateKeyPair()
                fingerprint = ConnectHpke.fingerprint(keyPair.publicKey)
                val created = client.pairingCreate(
                    deviceId = store.deviceId(),
                    deviceName = android.os.Build.MODEL ?: "TV",
                    publicKey = keyPair.publicKey,
                )
                pairingId = created.pairingId
                confirmCode = ConnectHpke.sha256Hex(
                    (info.instanceId + "." + created.pairingId + "." +
                        fingerprint).toByteArray(Charsets.UTF_8),
                ).take(6)
                // 승인될 때까지 5초마다 수령을 시도한다.
                while (true) {
                    delay(5_000L)
                    try {
                        val claim = client.pairingClaim(
                            created.pairingId, created.pollSecret,
                        )
                        val plain = ConnectHpke.open(
                            privateKey = keyPair.privateKey,
                            enc = claim.enc ?: throw ConnectException("PAIRING_PENDING", 202),
                            ciphertext = claim.ciphertext ?: throw ConnectException("PAIRING_PENDING", 202),
                            info = "cwMusic-tv-v1".toByteArray(Charsets.UTF_8),
                            aad = (info.instanceId + "." +
                                created.pairingId + "." + store.deviceId())
                                .toByteArray(Charsets.UTF_8),
                        )
                        val payload = JSONObject(String(plain, Charsets.UTF_8))
                        val apiKey = payload.optString("apiKey")
                        val canonicalName = payload.optString("canonicalName")
                        val claimNonce = payload.optString("claimNonce")
                        // TV 전용 키로 음악 서버에 직접 확인한다.
                        val server = MusicServer(
                            name = if (musicUrl.trim().trimEnd('/') ==
                                MusicServer.CW_MUSIC_BASE_URL
                            ) {
                                MusicServer.CW_MUSIC_NAME
                            } else {
                                musicUrl.trim()
                            },
                            baseUrl = musicUrl.trim().trimEnd('/'),
                            kind = if (musicUrl.trim().trimEnd('/') ==
                                MusicServer.CW_MUSIC_BASE_URL
                            ) {
                                ServerKind.CW_MUSIC
                            } else {
                                ServerKind.GENERIC_NAVIDROME
                            },
                        )
                        val credentials = Credentials(
                            username = canonicalName,
                            password = "apiKey:" + apiKey,
                        )
                        val navidrome = kr.ai.cw.music.shared.navidrome
                            .createNavidromeClient()
                        val ping = navidrome.ping(server, credentials)
                        if (ping !is NavidromeResult.Success) {
                            errorCode = "AUTH_INVALID"
                            return@launch
                        }
                        val session = client.pairingComplete(
                            pairingId = created.pairingId,
                            pollSecret = created.pollSecret,
                            deviceId = store.deviceId(),
                            claimNonce = claimNonce,
                            canonicalName = canonicalName,
                        )
                        val account = SavedAccount(server, credentials)
                        store.saveTokens(
                            connectUrl.trim().trimEnd('/').lowercase() +
                                "|" + account.id,
                            session,
                        )
                        onLogin(account)
                        return@launch
                    } catch (e: ConnectException) {
                        if (e.http == 202) continue
                        errorCode = e.code
                        return@launch
                    }
                }
            } catch (e: ConnectException) {
                errorCode = e.code
            } catch (e: Exception) {
                errorCode = "CONNECT_UNAVAILABLE"
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.connect_tv_qr_login),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (!started) {
            OutlinedTextField(
                value = musicUrl,
                onValueChange = { musicUrl = it },
                label = { Text(stringResource(R.string.login_server_address)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = connectUrl,
                onValueChange = { connectUrl = it },
                label = {
                    Text(stringResource(R.string.settings_multi_server_title))
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { start() }) {
                Text(stringResource(R.string.connect_tv_qr_login))
            }
        }
        val currentPairingId = pairingId
        if (currentPairingId != null) {
            TvPairingDisplay(
                instanceId = instanceId,
                pairingId = currentPairingId,
                keyFingerprint = fingerprint,
                confirmCode = confirmCode,
                onCancel = onCancel,
                onRetry = { pairingId = null; start() },
            )
        }
        errorCode?.let { code ->
            Text(
                text = if (code == "UNSUPPORTED") {
                    stringResource(R.string.connect_tv_pairing_unsupported)
                } else {
                    stringResource(R.string.connect_error_with_code, code)
                },
                color = MaterialTheme.colorScheme.error,
            )
            Button(onClick = { started = false; pairingId = null }) {
                Text(stringResource(R.string.connect_tv_pairing_retry))
            }
        }
        TextButton(onClick = onCancel) {
            Text(stringResource(R.string.connect_cancel))
        }
    }
}
