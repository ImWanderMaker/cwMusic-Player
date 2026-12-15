package kr.ai.cw.music.ui

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kr.ai.cw.music.R
import kr.ai.cw.music.data.AppLanguage
import kr.ai.cw.music.data.EndPolicy
import kr.ai.cw.music.data.LibraryPrefs
import kr.ai.cw.music.data.LibrarySyncStatus
import kr.ai.cw.music.data.MultiDeviceMode
import kr.ai.cw.music.data.SettingsStore
import kr.ai.cw.music.connect.ConnectManager
import kr.ai.cw.music.connect.ConnectStatus
import kr.ai.cw.music.connect.DeviceManageSection
import kr.ai.cw.music.connect.TvPairingApproveDialog
import androidx.compose.material3.Button
import org.json.JSONObject
import kr.ai.cw.music.data.LibrarySyncStore
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun ExtraToggleRow(
    @StringRes titleRes: Int,
    @StringRes noteRes: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(noteRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> ExtraRadioGroup(
    @StringRes titleRes: Int,
    options: List<Pair<T, Int>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    SettingsSectionTitle(stringResource(titleRes))
    options.forEach { (value, labelRes) ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSelect(value) }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected == value,
                onClick = { onSelect(value) },
            )
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/**
 * Playback category (spec 9.1-3): Gapless, queue-end policy
 * (auto-selection default), previous-track rule, repeat/shuffle
 * defaults for new queues.
 */
@Composable
fun PlaybackSettings(
    gaplessEnabled: Boolean,
    onGaplessChange: (Boolean) -> Unit,
    endPolicy: EndPolicy,
    onEndPolicyChange: (EndPolicy) -> Unit,
    previousAlways: Boolean,
    onPreviousAlwaysChange: (Boolean) -> Unit,
    repeatDefault: String,
    onRepeatDefaultChange: (String) -> Unit,
    shuffleDefault: String,
    onShuffleDefaultChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SettingsSectionTitle(stringResource(R.string.settings_playback_title))
        ExtraToggleRow(
            titleRes = R.string.settings_gapless_title,
            noteRes = R.string.settings_gapless_note,
            checked = gaplessEnabled,
            onCheckedChange = onGaplessChange,
        )
        ExtraRadioGroup(
            titleRes = R.string.settings_end_policy_title,
            options = listOf(
                EndPolicy.AUTO_SELECT to R.string.settings_end_policy_auto,
                EndPolicy.STOP to R.string.settings_end_policy_stop,
                EndPolicy.RESTART to R.string.settings_end_policy_restart,
            ),
            selected = endPolicy,
            onSelect = onEndPolicyChange,
        )
        ExtraToggleRow(
            titleRes = R.string.settings_previous_always_title,
            noteRes = R.string.settings_previous_always_note,
            checked = previousAlways,
            onCheckedChange = onPreviousAlwaysChange,
        )
        ExtraRadioGroup(
            titleRes = R.string.settings_repeat_default_title,
            options = listOf(
                "OFF" to R.string.settings_repeat_off,
                "ALL" to R.string.settings_repeat_all,
                "ONE" to R.string.settings_repeat_one,
            ),
            selected = repeatDefault,
            onSelect = onRepeatDefaultChange,
        )
        ExtraRadioGroup(
            titleRes = R.string.settings_shuffle_default_title,
            options = listOf(
                "OFF" to R.string.settings_shuffle_off,
                "NORMAL" to R.string.settings_shuffle_normal,
                "SMART" to R.string.settings_shuffle_smart,
            ),
            selected = shuffleDefault,
            onSelect = onShuffleDefaultChange,
        )
    }
}

/**
 * Multi-device category (spec 9.1-2 / 5.1): linked/independent
 * mode, self-hosted connect server address and this device's
 * name, stored on this device. Actual device linking needs
 * cwMusic Connect and is not faked here.
 */
@Composable
fun MultiDeviceSettings(
    multiMode: MultiDeviceMode,
    onMultiModeChange: (MultiDeviceMode) -> Unit,
    connectServerUrl: String,
    onConnectServerUrlChange: (String) -> Unit,
    deviceName: String,
    onDeviceNameChange: (String) -> Unit,
) {
    var urlText by remember(connectServerUrl) {
        mutableStateOf(connectServerUrl)
    }
    var nameText by remember(deviceName) { mutableStateOf(deviceName) }
    var saved by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ExtraRadioGroup(
            titleRes = R.string.settings_multi_mode_title,
            options = listOf(
                MultiDeviceMode.LINKED to R.string.settings_multi_linked,
                MultiDeviceMode.INDEPENDENT to
                    R.string.settings_multi_independent,
            ),
            selected = multiMode,
            onSelect = onMultiModeChange,
        )
        Text(
            text = stringResource(R.string.settings_multi_mode_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        SettingsSectionTitle(stringResource(R.string.settings_multi_server_title))
        Text(
            text = stringResource(R.string.settings_multi_server_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        OutlinedTextField(
            value = urlText,
            onValueChange = { urlText = it },
            label = {
                Text(stringResource(R.string.settings_multi_server_hint))
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SettingsSectionTitle(
            stringResource(R.string.settings_multi_device_name_title),
        )
        Text(
            text = stringResource(
                R.string.settings_multi_current_device,
                deviceName.ifBlank { Build.MODEL ?: "" },
            ),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        OutlinedTextField(
            value = nameText,
            onValueChange = { nameText = it },
            label = {
                Text(
                    stringResource(
                        R.string.settings_multi_device_name_hint,
                    ),
                )
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        TextButton(
            onClick = {
                onConnectServerUrlChange(urlText)
                onDeviceNameChange(nameText)
                saved = true
            },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(stringResource(R.string.settings_multi_save_button)) }
        if (saved) {
            Text(
                text = stringResource(R.string.settings_multi_saved),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        // 연동 상태와 등록 기기 관리, 설정 동기화, TV 승인이다.
        val context = LocalContext.current
        val settingsStore = remember { SettingsStore(context) }
        var syncEnabled by remember {
            mutableStateOf(settingsStore.settingsSyncEnabled)
        }
        var showTvApprove by remember { mutableStateOf(false) }
        var scannedCode by remember { mutableStateOf("") }
        val connectState = ConnectManager.state.value
        LaunchedEffect(Unit) { ConnectManager.refreshDevices() }
        SettingsSectionTitle(stringResource(R.string.connect_title))
        Text(
            text = stringResource(
                when (connectState.status) {
                    ConnectStatus.OUTPUT ->
                        R.string.connect_status_output
                    ConnectStatus.REMOTE ->
                        R.string.connect_status_remote
                    ConnectStatus.CONNECTED ->
                        R.string.connect_status_connected
                    ConnectStatus.CONNECTING ->
                        R.string.connect_status_connecting
                    ConnectStatus.REVOKED ->
                        R.string.connect_status_revoked
                    ConnectStatus.ERROR -> R.string.connect_status_error
                    ConnectStatus.DISABLED ->
                        R.string.connect_status_disabled
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        connectState.errorCode?.let { code ->
            Text(
                text = stringResource(R.string.connect_error_with_code, code),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        ExtraToggleRow(
            titleRes = R.string.connect_settings_sync_title,
            noteRes = R.string.connect_settings_sync_note,
            checked = syncEnabled,
            onCheckedChange = { enabled ->
                syncEnabled = enabled
                settingsStore.settingsSyncEnabled = enabled
                if (enabled) ConnectManager.pullSettings()
            },
        )
        if (connectState.status != ConnectStatus.DISABLED) {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                DeviceManageSection(
                    devices = ConnectManager.registeredDevices.value,
                    myDeviceId = ConnectManager.myDeviceId,
                    onRename = { device, name ->
                        ConnectManager.renameDevice(device.deviceId, name)
                    },
                    onLogout = { device ->
                        ConnectManager.logoutDevice(device.deviceId)
                    },
                    onDelete = { device ->
                        ConnectManager.deleteDevice(device.deviceId)
                    },
                    onLogoutOthers = { ConnectManager.logoutOthers() },
                )
            }
            Row(modifier = Modifier.padding(horizontal = 16.dp)) {
                Button(onClick = {
                    // QR 스캔으로 페어링 코드를 읽는다.
                    try {
                        val scanner = com.google.mlkit.vision.codescanner
                            .GmsBarcodeScanning.getClient(context)
                        scanner.startScan()
                            .addOnSuccessListener { barcode ->
                                val raw = barcode.rawValue ?: ""
                                scannedCode = try {
                                    JSONObject(raw).optString("pairingId")
                                } catch (e: Exception) {
                                    raw
                                }
                                showTvApprove = true
                                if (scannedCode.isNotEmpty()) {
                                    ConnectManager.lookupPairing(scannedCode)
                                }
                            }
                            .addOnFailureListener {
                                showTvApprove = true
                            }
                    } catch (e: Exception) {
                        showTvApprove = true
                    }
                }) {
                    Text(stringResource(R.string.connect_tv_scan_qr))
                }
                TextButton(onClick = { showTvApprove = true }) {
                    Text(stringResource(R.string.connect_tv_pairing_title))
                }
            }
        }
        if (showTvApprove) {
            TvPairingApproveDialog(
                tvPairingSupported = connectState.tvPairingSupported,
                pairing = ConnectManager.pairingInfo.value,
                errorCode = connectState.errorCode,
                initialCode = scannedCode,
                onLookup = { code ->
                    scannedCode = code
                    ConnectManager.lookupPairing(
                        try {
                            JSONObject(code).optString("pairingId")
                                .ifEmpty { code }
                        } catch (e: Exception) {
                            code
                        },
                    )
                },
                onApprove = { apiKey ->
                    ConnectManager.approvePairing(apiKey)
                },
                onDeny = { ConnectManager.denyPairing() },
                onClose = { showTvApprove = false },
            )
        }
    }
}

/** Language category (spec 9.1-13): Korean / English / system. */
@Composable
fun LanguageSettings(
    appLanguage: AppLanguage,
    onAppLanguageChange: (AppLanguage) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ExtraRadioGroup(
            titleRes = R.string.settings_language_title,
            options = listOf(
                AppLanguage.SYSTEM to R.string.settings_language_system,
                AppLanguage.KOREAN to R.string.settings_language_korean,
                AppLanguage.ENGLISH to R.string.settings_language_english,
            ),
            selected = appLanguage,
            onSelect = onAppLanguageChange,
        )
        Text(
            text = stringResource(R.string.settings_language_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/**
 * Library category (spec 9.1-12 / 9.5 / 9.12): local sync with
 * progress and last-sync status, search settings/history, and
 * data management (settings/cache/library/download-registry/
 * full reset). Full reset asks separately about download files.
 */
@Composable
fun LibrarySettings(
    libraryStatus: LibrarySyncStatus,
    libraryScope: String,
    onSyncLibrary: (
        Boolean,
        (Int) -> Unit,
        (LibrarySyncStatus?, String?) -> Unit,
    ) -> Unit,
    onDataAction: (String) -> String,
    onFullReset: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { LibraryPrefs(context) }
    var recentEnabled by remember {
        mutableStateOf(prefs.recentSearchEnabled)
    }
    var syncing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var status by remember(libraryStatus) { mutableStateOf(libraryStatus) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var confirmFullReset by remember { mutableStateOf(false) }
    var deleteDownloads by remember { mutableStateOf(false) }

    fun startSync(full: Boolean) {
        syncing = true
        progress = 0
        message = null
        onSyncLibrary(full, { count -> progress = count }) { result, error ->
            syncing = false
            if (result != null) {
                status = result
                message = context.getString(
                    R.string.settings_library_sync_done,
                    result.trackCount,
                    result.albumCount,
                    result.artistCount,
                )
            } else {
                message = error ?: context.getString(
                    R.string.settings_library_sync_failed,
                )
            }
        }
    }

    confirmAction?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(stringResource(R.string.settings_data_title)) },
            text = {
                Text(
                    stringResource(
                        when (action) {
                            "settings" ->
                                R.string.settings_data_settings_reset_note
                            "cache" -> R.string.settings_data_cache_note
                            "library" ->
                                R.string.settings_data_library_note
                            else -> R.string.settings_data_download_note
                        },
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmAction = null
                        message = onDataAction(action)
                    },
                ) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
    if (confirmFullReset) {
        AlertDialog(
            onDismissRequest = { confirmFullReset = false },
            title = {
                Text(stringResource(R.string.settings_data_full_reset))
            },
            text = {
                Column {
                    Text(
                        stringResource(R.string.settings_data_full_confirm),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Switch(
                            checked = deleteDownloads,
                            onCheckedChange = { deleteDownloads = it },
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_data_delete_downloads,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmFullReset = false
                        onFullReset(deleteDownloads)
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmFullReset = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SettingsSectionTitle(stringResource(R.string.settings_library_sync_title))
        Text(
            text = stringResource(R.string.settings_library_sync_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Text(
            text = if (status.lastSyncMs > 0L) {
                stringResource(
                    R.string.settings_library_last_sync,
                    DateFormat.getDateTimeInstance()
                        .format(Date(status.lastSyncMs)),
                ) + " · " + stringResource(
                    R.string.settings_library_sync_done,
                    status.trackCount,
                    status.albumCount,
                    status.artistCount,
                )
            } else {
                stringResource(R.string.settings_library_never_synced)
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (syncing) {
            Text(
                text = stringResource(
                    R.string.settings_library_syncing, progress,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Row(modifier = Modifier.padding(horizontal = 8.dp)) {
            TextButton(
                onClick = { startSync(false) },
                enabled = !syncing,
            ) { Text(stringResource(R.string.settings_library_sync_now)) }
            TextButton(
                onClick = { startSync(true) },
                enabled = !syncing,
            ) { Text(stringResource(R.string.settings_library_resync)) }
        }

        // Statistics from the local index only (spec section 7):
        // counts, total plays, genre share, most-played track.
        SettingsSectionTitle(
            stringResource(R.string.settings_library_stats_title),
        )
        var statsLines by remember(libraryScope, status.lastSyncMs) {
            mutableStateOf<List<String>>(emptyList())
        }
        LaunchedEffect(libraryScope, status.lastSyncMs) {
            statsLines = withContext(Dispatchers.IO) {
                val store = LibrarySyncStore(context)
                if (!store.hasData(libraryScope)) {
                    emptyList()
                } else {
                    val tracks = store.tracks(libraryScope)
                    val totalPlays = tracks.sumOf { it.playCount ?: 0 }
                    val genreShare = tracks.mapNotNull { it.genre }
                        .groupingBy { it }.eachCount().entries
                        .sortedByDescending { it.value }.take(5)
                        .joinToString(", ") { entry ->
                            val percent = if (tracks.isEmpty()) {
                                0
                            } else {
                                entry.value * 100 / tracks.size
                            }
                            entry.key + " " + percent + "%"
                        }
                    val top = tracks.maxByOrNull { it.playCount ?: 0 }
                    listOfNotNull(
                        context.getString(
                            R.string.settings_library_stats_line,
                            tracks.size,
                            store.albums(libraryScope).size,
                            store.artists(libraryScope).size,
                            totalPlays,
                        ),
                        genreShare.takeIf { it.isNotEmpty() }?.let {
                            context.getString(
                                R.string
                                    .settings_library_stats_top_genre,
                                it,
                            )
                        },
                        top?.takeIf { (it.playCount ?: 0) > 0 }?.let {
                            context.getString(
                                R.string
                                    .settings_library_stats_top_track,
                                it.title,
                                it.playCount ?: 0,
                            )
                        },
                        context.getString(
                            R.string.settings_library_stats_favorites,
                            tracks.count { it.starred },
                            tracks.count { (it.rating ?: 0) > 0 },
                        ),
                    )
                }
            }
        }
        if (statsLines.isEmpty()) {
            Text(
                text = stringResource(
                    R.string.settings_library_stats_empty,
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        } else {
            statsLines.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(
                        horizontal = 16.dp, vertical = 2.dp,
                    ),
                )
            }
        }

        SettingsSectionTitle(stringResource(R.string.settings_library_search_title))
        ExtraToggleRow(
            titleRes = R.string.settings_library_recent_title,
            noteRes = R.string.settings_library_recent_title,
            checked = recentEnabled,
            onCheckedChange = { enabled ->
                recentEnabled = enabled
                prefs.recentSearchEnabled = enabled
            },
        )
        TextButton(
            onClick = { message = onDataAction("search_history") },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            Text(stringResource(R.string.settings_library_recent_clear))
        }

        SettingsSectionTitle(stringResource(R.string.settings_data_title))
        listOf(
            "settings" to R.string.settings_data_settings_reset,
            "cache" to R.string.settings_data_cache_clear,
            "library" to R.string.settings_data_library_reset,
            "downloads" to R.string.settings_data_download_registry,
        ).forEach { (action, labelRes) ->
            TextButton(
                onClick = { confirmAction = action },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(labelRes)) }
        }
        Text(
            text = stringResource(R.string.settings_data_full_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TextButton(
            onClick = { confirmFullReset = true },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_data_full_reset),
                color = MaterialTheme.colorScheme.error,
            )
        }
        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}
