package kr.ai.cw.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.ServerKind
import kr.ai.cw.music.shared.navidrome.NavidromeResult
import kr.ai.cw.music.shared.navidrome.createNavidromeClient
import kr.ai.cw.music.shared.navidrome.isCleartextUrl
import kr.ai.cw.music.shared.navidrome.normalizeBaseUrl

/**
 * First-run server selection + login (spec section 2).
 *
 * Phase 1 validates credentials with a Subsonic `ping` only.
 * TODO(phase 2): persist the account with Keystore-backed encryption,
 * auto-login with the last active account, multi-server/account management,
 * and navigation into the library after login.
 */
@Composable
fun LoginScreen() {
    var kind by remember { mutableStateOf(ServerKind.CW_MUSIC) }
    var serverName by remember { mutableStateOf("") }
    var serverAddress by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var httpConsent by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val client = remember { createNavidromeClient() }
    DisposableEffect(client) {
        onDispose { client.close() }
    }
    val scope = rememberCoroutineScope()

    val normalizedAddress = remember(kind, serverAddress) {
        if (kind == ServerKind.CW_MUSIC) MusicServer.CW_MUSIC_BASE_URL
        else normalizeBaseUrl(serverAddress)
    }
    val needsHttpConsent = normalizedAddress != null && isCleartextUrl(normalizedAddress)

    fun login() {
        if (kind == ServerKind.GENERIC_NAVIDROME && serverName.isBlank()) {
            statusMessage = "서버 이름을 입력해 주세요."
            statusIsError = true
            return
        }
        val baseUrl = normalizedAddress
        if (baseUrl == null) {
            statusMessage = "서버 주소를 확인해 주세요. 예: music.example.com"
            statusIsError = true
            return
        }
        if (username.isBlank() || password.isEmpty()) {
            statusMessage = "아이디와 비밀번호를 입력해 주세요."
            statusIsError = true
            return
        }
        if (needsHttpConsent && !httpConsent) {
            statusMessage = "HTTP 접속 위험을 확인하고 동의해 주세요."
            statusIsError = true
            return
        }

        val server = if (kind == ServerKind.CW_MUSIC) {
            MusicServer.cwMusic()
        } else {
            MusicServer(
                name = serverName.trim(),
                baseUrl = baseUrl,
                kind = ServerKind.GENERIC_NAVIDROME,
            )
        }

        loading = true
        statusMessage = null
        scope.launch {
            // Credentials are used for this request only; nothing is stored
            // or logged in phase 1.
            when (val result = client.ping(server, Credentials(username.trim(), password))) {
                is NavidromeResult.Success -> {
                    val info = result.value
                    statusMessage = buildString {
                        append("연결 성공")
                        info.serverType?.let { append(" · $it") }
                        info.serverVersion?.let { append(" $it") }
                        append("\n라이브러리 화면은 다음 단계에서 연결됩니다.")
                    }
                    statusIsError = false
                }
                is NavidromeResult.Failure -> {
                    statusMessage = result.message
                    statusIsError = true
                }
            }
            loading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "cwMusic", style = MaterialTheme.typography.headlineLarge)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "음악 서버를 선택하고 로그인해 주세요.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(modifier = Modifier.height(24.dp))

        ServerKindRow(
            selected = kind == ServerKind.CW_MUSIC,
            title = "CW Music",
            subtitle = MusicServer.CW_MUSIC_BASE_URL,
            onClick = { kind = ServerKind.CW_MUSIC },
        )
        ServerKindRow(
            selected = kind == ServerKind.GENERIC_NAVIDROME,
            title = "일반 Navidrome",
            subtitle = "서버 이름과 주소를 직접 입력",
            onClick = { kind = ServerKind.GENERIC_NAVIDROME },
        )

        if (kind == ServerKind.GENERIC_NAVIDROME) {
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = serverName,
                onValueChange = { serverName = it },
                label = { Text("서버 이름") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = serverAddress,
                onValueChange = {
                    serverAddress = it
                    httpConsent = false
                },
                label = { Text("서버 주소") },
                placeholder = { Text("music.example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (needsHttpConsent) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = httpConsent,
                    onCheckedChange = { httpConsent = it },
                )
                Text(
                    text = "이 주소는 HTTP입니다. 아이디와 인증 정보가 암호화되지 않은 채 " +
                        "전송되어 노출·변조될 수 있습니다. HTTPS 사용을 권장합니다. " +
                        "위험을 이해하고 이 서버에 접속합니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("아이디") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("비밀번호") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = { login() },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (loading) {
                CircularProgressIndicator()
            } else {
                Text("로그인")
            }
        }

        statusMessage?.let { message ->
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = message,
                color = if (statusIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ServerKindRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}
