package kr.ai.cw.music.ui

import kr.ai.cw.music.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import kr.ai.cw.music.shared.navidrome.NavidromeClient
import kr.ai.cw.music.shared.navidrome.NavidromeResult
import kr.ai.cw.music.shared.navidrome.isCleartextUrl
import kr.ai.cw.music.shared.navidrome.normalizeBaseUrl

/**
 * First-run server selection + login (spec section 2).
 *
 * Validates credentials with a Subsonic `ping`; on success the caller
 * persists the account (Keystore-encrypted) and enters the library.
 * Also reused for adding another server/account (spec section 2);
 * [onCancel] is shown only in that case.
 */
@Composable
fun LoginScreen(
    client: NavidromeClient,
    onLoginSuccess: (MusicServer, Credentials) -> Unit,
    onCancel: (() -> Unit)? = null,
) {
    var kind by remember { mutableStateOf(ServerKind.CW_MUSIC) }
    var serverName by remember { mutableStateOf("") }
    var serverAddress by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var httpConsent by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val errorServerName = stringResource(R.string.login_error_server_name)
    val errorServerAddress =
        stringResource(R.string.login_error_server_address)
    val errorCredentials = stringResource(R.string.login_error_credentials)
    val errorHttpConsent =
        stringResource(R.string.login_error_http_consent)

    val normalizedAddress = remember(kind, serverAddress) {
        if (kind == ServerKind.CW_MUSIC) MusicServer.CW_MUSIC_BASE_URL
        else normalizeBaseUrl(serverAddress)
    }
    val needsHttpConsent = normalizedAddress != null && isCleartextUrl(normalizedAddress)

    fun login() {
        if (kind == ServerKind.GENERIC_NAVIDROME && serverName.isBlank()) {
            statusMessage = errorServerName
            statusIsError = true
            return
        }
        val baseUrl = normalizedAddress
        if (baseUrl == null) {
            statusMessage = errorServerAddress
            statusIsError = true
            return
        }
        if (username.isBlank() || password.isEmpty()) {
            statusMessage = errorCredentials
            statusIsError = true
            return
        }
        if (needsHttpConsent && !httpConsent) {
            statusMessage = errorHttpConsent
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
            val credentials = Credentials(username.trim(), password)
            when (val result = client.ping(server, credentials)) {
                is NavidromeResult.Success -> {
                    onLoginSuccess(server, credentials)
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
        if (onCancel != null) {
            PlayerBackButton(onCancel)
            Spacer(modifier = Modifier.height(8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RecordLogo()
            Text(text = stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.login_title_hint),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(modifier = Modifier.height(24.dp))

        ServerKindRow(
            selected = kind == ServerKind.CW_MUSIC,
            title = MusicServer.CW_MUSIC_NAME,
            subtitle = null,
            onClick = { kind = ServerKind.CW_MUSIC },
        )
        ServerKindRow(
            selected = kind == ServerKind.GENERIC_NAVIDROME,
            title = stringResource(R.string.login_generic_server),
            subtitle = stringResource(R.string.login_generic_server_sub),
            onClick = { kind = ServerKind.GENERIC_NAVIDROME },
        )

        if (kind == ServerKind.GENERIC_NAVIDROME) {
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = serverName,
                onValueChange = { serverName = it },
                label = { Text(stringResource(R.string.login_server_name)) },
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
                label = { Text(stringResource(R.string.login_server_address)) },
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
text = stringResource(R.string.login_http_warning),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(stringResource(R.string.login_username)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.login_password)) },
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
                Text(stringResource(R.string.login_button))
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
    subtitle: String?,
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
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
