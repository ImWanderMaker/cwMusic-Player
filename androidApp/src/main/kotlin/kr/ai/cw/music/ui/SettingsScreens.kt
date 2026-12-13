package kr.ai.cw.music.ui

import androidx.annotation.StringRes
import kr.ai.cw.music.R
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kr.ai.cw.music.data.AccentPreset
import kr.ai.cw.music.data.AudioSettings
import kr.ai.cw.music.data.EQ_BAND_FREQUENCIES_HZ
import kr.ai.cw.music.data.EQ_BUILT_IN_PRESETS
import kr.ai.cw.music.data.EQ_PRESET_CUSTOM
import kr.ai.cw.music.data.EQ_PRESET_FLAT
import kr.ai.cw.music.data.UserEqPreset
import kr.ai.cw.music.data.eqBandLabel
import kr.ai.cw.music.shared.model.ReplayGainMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.ai.cw.music.data.DownloadLocation
import kr.ai.cw.music.data.ExternalLyricsStore
import kr.ai.cw.music.data.HomeSectionConfig
import kr.ai.cw.music.data.SavedAccount
import kr.ai.cw.music.playback.StreamCache
import kr.ai.cw.music.data.ThemeMode

/** Settings categories that actually work in this phase (spec 9.1). */
private enum class SettingsCategory(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    @StringRes val keywordsRes: Int,
) {
    ACCOUNT(
        R.string.settings_cat_account_title,
        R.string.settings_cat_account_summary,
        R.string.settings_cat_account_keywords,
    ),
    PLAYBACK(
        R.string.settings_cat_playback_title,
        R.string.settings_cat_playback_summary,
        R.string.settings_cat_playback_keywords,
    ),
    AUDIO(
        R.string.settings_cat_audio_title,
        R.string.settings_cat_audio_summary,
        R.string.settings_cat_audio_keywords,
    ),
    OFFLINE(
        R.string.settings_cat_offline_title,
        R.string.settings_cat_offline_summary,
        R.string.settings_cat_offline_keywords,
    ),
    STORAGE(
        R.string.settings_cat_storage_title,
        R.string.settings_cat_storage_summary,
        R.string.settings_cat_storage_keywords,
    ),
    BACKUP(
        R.string.settings_cat_backup_title,
        R.string.settings_cat_backup_summary,
        R.string.settings_cat_backup_keywords,
    ),
    THEME(
        R.string.settings_cat_theme_title,
        R.string.settings_cat_theme_summary,
        R.string.settings_cat_theme_keywords,
    ),
    HOME(
        R.string.settings_cat_home_title,
        R.string.settings_cat_home_summary,
        R.string.settings_cat_home_keywords,
    ),
    LYRICS(
        R.string.settings_cat_lyrics_title,
        R.string.settings_cat_lyrics_summary,
        R.string.settings_cat_lyrics_keywords,
    ),
    DEVELOPER(
        R.string.settings_cat_developer_title,
        R.string.settings_cat_developer_summary,
        R.string.settings_cat_developer_keywords,
    ),
    INFO(
        R.string.settings_cat_info_title,
        R.string.settings_cat_info_summary,
        R.string.settings_cat_info_keywords,
    ),
}

/**
 * Settings (spec 9.1): searchable category list, only categories
 * whose items actually work, each with per-category reset to
 * defaults (phase 8). Reset touches settings only, never
 * accounts, downloads or server data (spec 9.1/9.12). The
 * developer category stays hidden until developer mode is on
 * (spec 9.6). The full 17 categories are still a later phase.
 */
@Composable
fun SettingsScreen(
    accounts: List<SavedAccount>,
    activeAccount: SavedAccount,
    offlineMode: Boolean,
    onOfflineModeChange: (Boolean) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentPreset: AccentPreset,
    onAccentPresetChange: (AccentPreset) -> Unit,
    streamQualityKbps: Int,
    onStreamQualityChange: (Int) -> Unit,
    audioSettings: AudioSettings,
    onAudioSettingsChange: (AudioSettings) -> Unit,
    userEqPresets: List<UserEqPreset>,
    onSaveUserEqPreset: (UserEqPreset) -> Unit,
    onDeleteUserEqPreset: (String) -> Unit,
    onSwitchAccount: (SavedAccount) -> Unit,
    onAddAccount: () -> Unit,
    onDeleteAccount: (SavedAccount) -> Unit,
    downloadLocation: DownloadLocation,
    onDownloadLocationChange: (DownloadLocation) -> Unit,
    cacheEnabled: Boolean,
    onCacheEnabledChange: (Boolean) -> Unit,
    cacheLimitGb: Int,
    onCacheLimitGbChange: (Int) -> Unit,
    onExportBackup: () -> String,
    onImportBackup: (String) -> String,
    homeSections: List<HomeSectionConfig>,
    onHomeSectionsChange: (List<HomeSectionConfig>) -> Unit,
    autoSelectEnabled: Boolean,
    onAutoSelectChange: (Boolean) -> Unit,
    externalLyricsChoice: Boolean?,
    onExternalLyricsChoiceChange: (Boolean) -> Unit,
    developerMode: Boolean,
    onDeveloperModeChange: (Boolean) -> Unit,
    detailedLogEnabled: Boolean,
    onDetailedLogChange: (Boolean) -> Unit,
    diagnostics: String,
    onResetCategory: (String) -> Unit,
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<SettingsCategory?>(null) }
    val context = LocalContext.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = {
                    if (category != null) category = null else onBack()
                },
            ) { Text(stringResource(R.string.common_back)) }
            val headerCategory = category
            Text(
                text = if (headerCategory != null) {
                    stringResource(headerCategory.titleRes)
                } else {
                    stringResource(R.string.settings_title)
                },
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Box(modifier = Modifier.weight(1f)) {
        when (category) {
            null -> {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.settings_search_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val needle = query.trim().lowercase()
                val visible = SettingsCategory.entries.filter { item ->
                    // Developer options hidden until enabled (9.6),
                    // including from search results.
                    (item != SettingsCategory.DEVELOPER || developerMode) &&
                        (needle.isEmpty() ||
                        context.getString(item.titleRes)
                            .lowercase().contains(needle) ||
                        context.getString(item.summaryRes)
                            .lowercase().contains(needle) ||
                        context.getString(item.keywordsRes)
                            .lowercase().contains(needle))
                }
                if (visible.isEmpty()) {
                    MessageBox(stringResource(R.string.search_no_results))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(visible, key = { it.name }) { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { category = item }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = stringResource(item.titleRes),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(item.summaryRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            SettingsCategory.ACCOUNT -> AccountSettings(
                accounts = accounts,
                activeAccount = activeAccount,
                onSwitchAccount = onSwitchAccount,
                onAddAccount = onAddAccount,
                onDeleteAccount = onDeleteAccount,
            )
            SettingsCategory.PLAYBACK -> QualitySettings(
                streamQualityKbps = streamQualityKbps,
                onStreamQualityChange = onStreamQualityChange,
                autoSelectEnabled = autoSelectEnabled,
                onAutoSelectChange = onAutoSelectChange,
            )
            SettingsCategory.AUDIO -> AudioEffectSettings(
                audioSettings = audioSettings,
                onAudioSettingsChange = onAudioSettingsChange,
                userEqPresets = userEqPresets,
                onSaveUserEqPreset = onSaveUserEqPreset,
                onDeleteUserEqPreset = onDeleteUserEqPreset,
            )
            SettingsCategory.OFFLINE -> OfflineSettings(
                offlineMode = offlineMode,
                onOfflineModeChange = onOfflineModeChange,
                downloadLocation = downloadLocation,
                onDownloadLocationChange = onDownloadLocationChange,
            )
            SettingsCategory.STORAGE -> StorageSettings(
                cacheEnabled = cacheEnabled,
                onCacheEnabledChange = onCacheEnabledChange,
                cacheLimitGb = cacheLimitGb,
                onCacheLimitGbChange = onCacheLimitGbChange,
            )
            SettingsCategory.BACKUP -> BackupSettings(
                onExportBackup = onExportBackup,
                onImportBackup = onImportBackup,
            )
            SettingsCategory.THEME -> ThemeSettings(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                accentPreset = accentPreset,
                onAccentPresetChange = onAccentPresetChange,
            )
            SettingsCategory.HOME -> HomeSettings(
                homeSections = homeSections,
                onHomeSectionsChange = onHomeSectionsChange,
            )
            SettingsCategory.LYRICS -> LyricsSettings(
                externalLyricsChoice = externalLyricsChoice,
                onExternalLyricsChoiceChange = onExternalLyricsChoiceChange,
            )
            SettingsCategory.DEVELOPER -> DeveloperSettings(
                detailedLogEnabled = detailedLogEnabled,
                onDetailedLogChange = onDetailedLogChange,
                diagnostics = diagnostics,
                onDisableDeveloperMode = {
                    onDeveloperModeChange(false)
                    category = null
                },
            )
            SettingsCategory.INFO -> AppInfoSettings(
                developerMode = developerMode,
                onEnableDeveloperMode = { onDeveloperModeChange(true) },
            )
        }
        }
        val currentCategory = category
        if (currentCategory != null &&
            currentCategory != SettingsCategory.ACCOUNT &&
            currentCategory != SettingsCategory.BACKUP &&
            currentCategory != SettingsCategory.INFO
        ) {
            CategoryResetButton(
                categoryTitle = stringResource(currentCategory.titleRes),
                onReset = { onResetCategory(currentCategory.name) },
            )
        }
    }
}

/** Per-category reset to defaults with confirmation (spec 9.1). */
@Composable
private fun CategoryResetButton(
    categoryTitle: String,
    onReset: () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.settings_reset_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_reset_confirm,
                        categoryTitle,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        onReset()
                    },
                ) { Text(stringResource(R.string.settings_reset_button)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
    TextButton(
        onClick = { confirm = true },
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
    ) { Text(stringResource(R.string.settings_reset_category_button)) }
}

/**
 * Home sections (spec category 10, phase 8): show/hide and
 * reorder with up/down buttons; applied immediately.
 */
@Composable
private fun HomeSettings(
    homeSections: List<HomeSectionConfig>,
    onHomeSectionsChange: (List<HomeSectionConfig>) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "home-title") {
            SectionTitle(stringResource(R.string.settings_home_section_title))
        }
        item(key = "home-note") {
            Text(
                text = stringResource(R.string.settings_home_section_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(homeSections, key = { it.section.name }) { entry ->
            val index = homeSections.indexOf(entry)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(entry.section.titleRes),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                val moveUpLabel = stringResource(R.string.a11y_move_up)
                val moveDownLabel =
                    stringResource(R.string.a11y_move_down)
                TextButton(
                    enabled = index > 0,
                    modifier = Modifier.semantics {
                        contentDescription = moveUpLabel
                    },
                    onClick = {
                        val updated = homeSections.toMutableList()
                        updated.removeAt(index)
                        updated.add(index - 1, entry)
                        onHomeSectionsChange(updated)
                    },
                ) { Text("↑") }
                TextButton(
                    enabled = index < homeSections.lastIndex,
                    modifier = Modifier.semantics {
                        contentDescription = moveDownLabel
                    },
                    onClick = {
                        val updated = homeSections.toMutableList()
                        updated.removeAt(index)
                        updated.add(index + 1, entry)
                        onHomeSectionsChange(updated)
                    },
                ) { Text("↓") }
                Switch(
                    checked = entry.visible,
                    onCheckedChange = { visible ->
                        onHomeSectionsChange(
                            homeSections.map {
                                if (it.section == entry.section) {
                                    it.copy(visible = visible)
                                } else {
                                    it
                                }
                            },
                        )
                    },
                )
            }
        }
    }
}

/**
 * Lyrics settings (spec 9.9, phase 8): external search opt-in
 * with provider/privacy notice, cache and hidden-track reset.
 */
@Composable
private fun LyricsSettings(
    externalLyricsChoice: Boolean?,
    onExternalLyricsChoiceChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val store = remember { ExternalLyricsStore(context) }
    var blockedCount by remember { mutableStateOf(store.blockedCount()) }
    var message by remember { mutableStateOf<String?>(null) }

    Column {
        SectionTitle(stringResource(R.string.settings_lyrics_title))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_lyrics_external_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(
                        R.string.settings_lyrics_external_note,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = externalLyricsChoice == true,
                onCheckedChange = onExternalLyricsChoiceChange,
            )
        }
        Text(
            text = stringResource(R.string.settings_lyrics_order_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TextButton(
            onClick = {
                store.clearCache()
                message = context.getString(
                    R.string.settings_lyrics_cache_cleared,
                )
            },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(stringResource(R.string.settings_lyrics_cache_clear_button)) }
        if (blockedCount > 0) {
            TextButton(
                onClick = {
                    store.clearBlocked()
                    blockedCount = 0
                    message = context.getString(
                        R.string.settings_lyrics_unblocked,
                    )
                },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                Text(
                    stringResource(
                        R.string.settings_lyrics_unblock_button,
                        blockedCount,
                    ),
                )
            }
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

/**
 * Developer options (spec 9.6, phase 8 minimum): diagnostics
 * without secrets, detailed-log toggle, turn developer mode off.
 * ZIP report export is a later phase (TODO).
 */
@Composable
private fun DeveloperSettings(
    detailedLogEnabled: Boolean,
    onDetailedLogChange: (Boolean) -> Unit,
    diagnostics: String,
    onDisableDeveloperMode: () -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "dev-title") {
            SectionTitle(stringResource(R.string.settings_dev_title))
        }
        item(key = "dev-log-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_dev_detailed_log_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(
                            R.string.settings_dev_detailed_log_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = detailedLogEnabled,
                    onCheckedChange = onDetailedLogChange,
                )
            }
        }
        item(key = "dev-diagnostics-title") {
            SectionTitle(stringResource(R.string.settings_dev_diagnostics_title))
        }
        item(key = "dev-diagnostics") {
            Text(
                text = diagnostics,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        item(key = "dev-disable") {
            TextButton(
                onClick = onDisableDeveloperMode,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.settings_dev_disable_button)) }
        }
    }
}

@Composable
private fun AccountSettings(
    accounts: List<SavedAccount>,
    activeAccount: SavedAccount,
    onSwitchAccount: (SavedAccount) -> Unit,
    onAddAccount: () -> Unit,
    onDeleteAccount: (SavedAccount) -> Unit,
) {
    var deleteTarget by remember { mutableStateOf<SavedAccount?>(null) }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.settings_account_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_account_delete_confirm,
                        target.server.name,
                        target.credentials.username,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        onDeleteAccount(target)
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "account-title") {
            SectionTitle(stringResource(R.string.settings_account_title))
        }
        items(accounts, key = { it.id }) { account ->
            val isActive = account.id == activeAccount.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isActive) { onSwitchAccount(account) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.server.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text(
                        text = if (isActive) {
                            stringResource(
                                R.string.settings_account_in_use,
                                account.credentials.username,
                            )
                        } else {
                            account.credentials.username
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { deleteTarget = account }) {
                    Text(stringResource(R.string.common_delete))
                }
            }
        }
        item(key = "account-add") {
            TextButton(
                onClick = onAddAccount,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.settings_account_add_button)) }
        }
    }
}

/**
 * Account switch panel (spec section 2): opened from the home top
 * bar server/account, current account highlighted, add/manage
 * entries. Switching stops local playback first (caller handles).
 */
@Composable
fun AccountPanel(
    accounts: List<SavedAccount>,
    activeAccount: SavedAccount,
    onSwitchAccount: (SavedAccount) -> Unit,
    onAddAccount: () -> Unit,
    onManageAccounts: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_account_switch_title)) },
        text = {
            Column {
                accounts.forEach { account ->
                    val isActive = account.id == activeAccount.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isActive) {
                                onSwitchAccount(account)
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = account.server.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Text(
                                text = if (isActive) {
                                    stringResource(
                                        R.string.settings_account_in_use,
                                        account.credentials.username,
                                    )
                                } else {
                                    account.credentials.username
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (isActive) {
                            Text(
                                text = "✓",
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                TextButton(onClick = onAddAccount) { Text(stringResource(R.string.settings_account_add_button)) }
                TextButton(onClick = onManageAccounts) {
                    Text(stringResource(R.string.settings_account_manage_button))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}

@Composable
private fun QualitySettings(
    streamQualityKbps: Int,
    onStreamQualityChange: (Int) -> Unit,
    autoSelectEnabled: Boolean,
    onAutoSelectChange: (Boolean) -> Unit,
) {
    // Spec 3.1 options; 0 = original. Wi-Fi/mobile split is TODO.
    val options = listOf(0, 320, 256, 192, 128, 96, 64)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "quality-title") {
            SectionTitle(stringResource(R.string.settings_quality_title))
        }
        item(key = "auto-select-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            R.string.settings_auto_select_title,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(
                            R.string.settings_auto_select_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoSelectEnabled,
                    onCheckedChange = onAutoSelectChange,
                )
            }
        }
        item(key = "quality-note") {
            Text(
                text = stringResource(R.string.settings_quality_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(options, key = { it }) { kbps ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onStreamQualityChange(kbps) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = streamQualityKbps == kbps,
                    onClick = { onStreamQualityChange(kbps) },
                )
                Text(
                    text = if (kbps == 0) {
                        stringResource(R.string.settings_quality_original)
                    } else {
                        stringResource(R.string.settings_quality_kbps, kbps)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun OfflineSettings(
    offlineMode: Boolean,
    onOfflineModeChange: (Boolean) -> Unit,
    downloadLocation: DownloadLocation,
    onDownloadLocationChange: (DownloadLocation) -> Unit,
) {
    // Resolved before the LazyColumn DSL block, which is not a
    // composable context.
    val appPrivateTitle =
        stringResource(R.string.settings_download_location_app_private_title)
    val appPrivateNote =
        stringResource(R.string.settings_download_location_app_private_note)
    val sharedTitle =
        stringResource(R.string.settings_download_location_shared_title)
    val sharedNote =
        stringResource(R.string.settings_download_location_shared_note)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "offline-title") {
            SectionTitle(stringResource(R.string.settings_offline_title))
        }
        item(key = "offline-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            R.string.settings_offline_mode_title,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(
                            R.string.settings_offline_mode_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = offlineMode, onCheckedChange = onOfflineModeChange)
            }
        }
        item(key = "location-title") {
            SectionTitle(
                stringResource(R.string.settings_download_location_title),
            )
        }
        item(key = "location-note") {
            Text(
                text = stringResource(
                    R.string.settings_download_location_note,
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(
            listOf(
                DownloadLocation.APP_PRIVATE to
                    (appPrivateTitle to appPrivateNote),
                DownloadLocation.SHARED_MUSIC to
                    (sharedTitle to sharedNote),
            ),
            key = { "location-" + it.first.name },
        ) { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onDownloadLocationChange(option.first) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = downloadLocation == option.first,
                    onClick = { onDownloadLocationChange(option.first) },
                )
                Column(modifier = Modifier.padding(start = 8.dp)) {
                    Text(
                        text = option.second.first,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = option.second.second,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Storage & streaming cache (spec 9.4, phase 7): on/off, cap
 * presets, usage and clear. Changes apply from the next playback
 * service start; clearing never touches manual downloads.
 */
@Composable
private fun StorageSettings(
    cacheEnabled: Boolean,
    onCacheEnabledChange: (Boolean) -> Unit,
    cacheLimitGb: Int,
    onCacheLimitGbChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var usageBytes by remember { mutableStateOf(StreamCache.usageBytes(context)) }
    var confirmClear by remember { mutableStateOf(false) }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.settings_cache_clear_label)) },
            text = {
                Text(stringResource(R.string.settings_cache_clear_confirm))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                StreamCache.clear(context)
                            }
                            usageBytes = StreamCache.usageBytes(context)
                        }
                    },
                ) { Text(stringResource(R.string.settings_cache_clear_button)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "cache-title") {
            SectionTitle(stringResource(R.string.settings_cache_title))
        }
        item(key = "cache-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_cache_auto_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.settings_cache_auto_note),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = cacheEnabled, onCheckedChange = onCacheEnabledChange)
            }
        }
        item(key = "cache-usage") {
            Text(
                text = stringResource(
                    R.string.settings_cache_usage,
                    formatCacheBytes(usageBytes),
                    cacheLimitGb,
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        item(key = "cache-limit-title") {
            SectionTitle(stringResource(R.string.settings_cache_limit_title))
        }
        items(listOf(1, 2, 5, 10, 20, 50), key = { "cache-limit-$it" }) { gb ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onCacheLimitGbChange(gb) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = cacheLimitGb == gb,
                    onClick = { onCacheLimitGbChange(gb) },
                )
                Text(
                    text = if (gb == 5) {
                        stringResource(
                            R.string.settings_cache_limit_gb_default,
                            gb,
                        )
                    } else {
                        stringResource(R.string.settings_cache_limit_gb, gb)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        item(key = "cache-clear") {
            TextButton(
                onClick = { confirmClear = true },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.settings_cache_clear_label)) }
        }
    }
}

private fun formatCacheBytes(bytes: Long): String {
    if (bytes < 1024L) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1fKB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1fMB", mb)
    return String.format("%.2fGB", mb / 1024.0)
}

/**
 * Backup & restore (spec 9.2, phase 7): JSON export/import through
 * the system file picker. Export warns that server addresses and
 * usernames are included; passwords are never exported.
 */
@Composable
private fun BackupSettings(
    onExportBackup: () -> String,
    onImportBackup: (String) -> String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmExport by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            resultMessage = try {
                val text = onExportBackup()
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException(
                            context.getString(
                                R.string.settings_backup_open_failed,
                            ),
                        )
                    output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                context.getString(R.string.settings_backup_exported)
            } catch (e: Exception) {
                e.message ?: context.getString(
                    R.string.settings_backup_export_failed,
                )
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            resultMessage = try {
                val text = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException(
                            context.getString(
                                R.string.settings_backup_open_failed,
                            ),
                        )
                    input.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                onImportBackup(text)
            } catch (e: Exception) {
                e.message ?: context.getString(
                    R.string.settings_backup_import_failed,
                )
            }
        }
    }

    if (confirmExport) {
        AlertDialog(
            onDismissRequest = { confirmExport = false },
            title = { Text(stringResource(R.string.settings_backup_export_label)) },
            text = {
                Text(stringResource(R.string.settings_backup_export_warning))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmExport = false
                        exportLauncher.launch("cwmusic-backup.json")
                    },
                ) { Text(stringResource(R.string.settings_backup_export_button)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmExport = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    Column {
        SectionTitle(stringResource(R.string.settings_backup_title))
        Text(
            text = stringResource(R.string.settings_backup_note),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TextButton(
            onClick = { confirmExport = true },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(stringResource(R.string.settings_backup_export_label)) }
        TextButton(
            onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(stringResource(R.string.settings_backup_import_label)) }
        resultMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * App info (spec 9.1 category 16): version, GitHub, license.
 * Tapping the version 7 times enables developer mode (spec 9.6);
 * fewer taps keep it hidden.
 */
@Composable
private fun AppInfoSettings(
    developerMode: Boolean,
    onEnableDeveloperMode: () -> Unit,
) {
    var versionTaps by remember { mutableStateOf(0) }
    var devMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val versionName = remember {
        try {
            context.packageManager
                .getPackageInfo(context.packageName, 0).versionName ?: "0.1.0"
        } catch (e: Exception) {
            "0.1.0"
        }
    }
    // Resolved here so the clickable callback below never calls
    // stringResource outside a composable context.
    val devEnabledMessage =
        stringResource(R.string.settings_info_dev_enabled)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "info-title") {
            SectionTitle(stringResource(R.string.settings_info_title))
        }
        item(key = "info-version") {
            Column(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clickable {
                        if (!developerMode) {
                            versionTaps++
                            if (versionTaps >= 7) {
                                versionTaps = 0
                                onEnableDeveloperMode()
                                devMessage = devEnabledMessage
                            }
                        }
                    },
            ) {
                Text(
                    text = stringResource(
                        R.string.settings_info_version,
                        versionName,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.settings_info_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                )
                val note = devMessage ?: if (developerMode) {
                    stringResource(R.string.settings_info_dev_mode_on)
                } else {
                    null
                }
                if (note != null) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        item(key = "info-github") {
            TextButton(
                onClick = {
                    uriHandler.openUri(
                        "https://github.com/ImWanderMaker/cwMusic-Player",
                    )
                },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.settings_info_github_button)) }
        }
        item(key = "info-license-title") {
            SectionTitle(stringResource(R.string.settings_info_license_title))
        }
        item(key = "info-license") {
            Text(
                text = stringResource(R.string.settings_info_license_text),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun ThemeSettings(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentPreset: AccentPreset,
    onAccentPresetChange: (AccentPreset) -> Unit,
) {
    val blackLabel = stringResource(R.string.settings_theme_black)
    val whiteLabel = stringResource(R.string.settings_theme_white)
    val systemLabel = stringResource(R.string.settings_theme_system)
    // AccentPreset.label is the stored Korean name; display text
    // comes from resources instead.
    val accentLabel = when (accentPreset) {
        AccentPreset.ORANGE -> stringResource(R.string.settings_accent_orange)
        AccentPreset.RED -> stringResource(R.string.settings_accent_red)
        AccentPreset.PINK -> stringResource(R.string.settings_accent_pink)
        AccentPreset.PURPLE -> stringResource(R.string.settings_accent_purple)
        AccentPreset.BLUE -> stringResource(R.string.settings_accent_blue)
        AccentPreset.TEAL -> stringResource(R.string.settings_accent_teal)
        AccentPreset.GREEN -> stringResource(R.string.settings_accent_green)
    }
    Column {
        SectionTitle(stringResource(R.string.settings_theme_title))
        listOf(
            ThemeMode.BLACK to blackLabel,
            ThemeMode.WHITE to whiteLabel,
            ThemeMode.SYSTEM to systemLabel,
        ).forEach { (mode, label) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onThemeModeChange(mode) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = themeMode == mode,
                    onClick = { onThemeModeChange(mode) },
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        SectionTitle(stringResource(R.string.settings_accent_title))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AccentPreset.entries.forEach { preset ->
                val selected = accentPreset == preset
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(preset.argb))
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            shape = CircleShape,
                        )
                        .clickable { onAccentPresetChange(preset) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Text(text = "✓", color = Color.White)
                    }
                }
            }
        }
        Text(
            text = stringResource(
                R.string.settings_accent_selected,
                accentLabel,
            ),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/**
 * Audio effects (spec 3.1, phase 6): own 10-band EQ (+/-12 dB,
 * preamp, built-in + user presets) and ReplayGain mode. Changes
 * persist and apply to current playback immediately via the
 * caller. Output-device-specific presets are TODO.
 */
@Composable
private fun AudioEffectSettings(
    audioSettings: AudioSettings,
    onAudioSettingsChange: (AudioSettings) -> Unit,
    userEqPresets: List<UserEqPreset>,
    onSaveUserEqPreset: (UserEqPreset) -> Unit,
    onDeleteUserEqPreset: (String) -> Unit,
) {
    var showSavePreset by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    val eq = audioSettings.eq
    // Resolved before the LazyColumn DSL block, which is not a
    // composable context.
    val rgAutoLabel = stringResource(R.string.settings_rg_auto)
    val rgTrackLabel = stringResource(R.string.settings_rg_track)
    val rgAlbumLabel = stringResource(R.string.settings_rg_album)
    val rgOffLabel = stringResource(R.string.settings_rg_off)

    if (showSavePreset) {
        AlertDialog(
            onDismissRequest = { showSavePreset = false },
            title = { Text(stringResource(R.string.settings_eq_preset_save_title)) },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text(stringResource(R.string.settings_eq_preset_name_label)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = presetName.trim()
                        if (name.isNotEmpty()) {
                            onSaveUserEqPreset(
                                UserEqPreset(
                                    name = name,
                                    bandGainsDb = eq.bandGainsDb,
                                    preampDb = eq.preampDb,
                                ),
                            )
                            onAudioSettingsChange(
                                audioSettings.copy(
                                    eq = eq.copy(presetName = name),
                                ),
                            )
                        }
                        showSavePreset = false
                        presetName = ""
                    },
                ) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showSavePreset = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "eq-title") {
            SectionTitle(stringResource(R.string.settings_eq_title))
        }
        item(key = "eq-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_eq_enable_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(
                            R.string.settings_eq_enable_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = eq.enabled,
                    onCheckedChange = { enabled ->
                        onAudioSettingsChange(
                            audioSettings.copy(eq = eq.copy(enabled = enabled)),
                        )
                    },
                )
            }
        }
        item(key = "eq-presets-title") {
            SectionTitle(stringResource(R.string.settings_eq_presets_title))
        }
        items(EQ_BUILT_IN_PRESETS, key = { "builtin-" + it.first }) { preset ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onAudioSettingsChange(
                            audioSettings.copy(
                                eq = eq.copy(
                                    enabled = true,
                                    bandGainsDb = preset.second,
                                    presetName = preset.first,
                                ),
                            ),
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = eqPresetDisplayName(preset.first),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (eq.presetName == preset.first) {
                    Text(
                        text = "✓",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        items(userEqPresets, key = { "user-" + it.name }) { preset ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onAudioSettingsChange(
                            audioSettings.copy(
                                eq = eq.copy(
                                    enabled = true,
                                    bandGainsDb = preset.bandGainsDb,
                                    preampDb = preset.preampDb,
                                    presetName = preset.name,
                                ),
                            ),
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = preset.name,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (eq.presetName == preset.name) {
                    Text(
                        text = "✓",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                TextButton(onClick = { onDeleteUserEqPreset(preset.name) }) {
                    Text(stringResource(R.string.common_delete))
                }
            }
        }
        item(key = "eq-save-preset") {
            TextButton(
                onClick = { showSavePreset = true },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.settings_eq_save_current_button)) }
        }
        item(key = "eq-bands-title") {
            SectionTitle(stringResource(R.string.settings_eq_bands_title))
        }
        items(
            EQ_BAND_FREQUENCIES_HZ.indices.toList(),
            key = { "band-$it" },
        ) { index ->
            val gain = eq.bandGainsDb.getOrNull(index) ?: 0f
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.settings_eq_band_hz,
                        eqBandLabel(EQ_BAND_FREQUENCIES_HZ[index]),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(0.22f),
                )
                Slider(
                    value = gain,
                    onValueChange = { value ->
                        val bands = eq.bandGainsDb.toMutableList()
                        while (bands.size <= index) bands.add(0f)
                        bands[index] = value
                        onAudioSettingsChange(
                            audioSettings.copy(
                                eq = eq.copy(
                                    enabled = true,
                                    bandGainsDb = bands,
                                    presetName = EQ_PRESET_CUSTOM,
                                ),
                            ),
                        )
                    },
                    valueRange = -12f..12f,
                    modifier = Modifier.weight(0.58f),
                )
                Text(
                    text = String.format("%+.0fdB", gain),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(0.2f),
                )
            }
        }
        item(key = "eq-preamp") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_eq_preamp_label),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(0.22f),
                )
                Slider(
                    value = eq.preampDb,
                    onValueChange = { value ->
                        onAudioSettingsChange(
                            audioSettings.copy(
                                eq = eq.copy(
                                    enabled = true,
                                    preampDb = value,
                                    presetName = EQ_PRESET_CUSTOM,
                                ),
                            ),
                        )
                    },
                    valueRange = -12f..12f,
                    modifier = Modifier.weight(0.58f),
                )
                Text(
                    text = String.format("%+.0fdB", eq.preampDb),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(0.2f),
                )
            }
        }
        item(key = "rg-title") {
            SectionTitle(stringResource(R.string.settings_rg_title))
        }
        item(key = "rg-note") {
            Text(
                text = stringResource(R.string.settings_rg_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(
            listOf(
                ReplayGainMode.AUTO to rgAutoLabel,
                ReplayGainMode.TRACK to rgTrackLabel,
                ReplayGainMode.ALBUM to rgAlbumLabel,
                ReplayGainMode.OFF to rgOffLabel,
            ),
            key = { "rg-" + it.first.name },
        ) { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onAudioSettingsChange(
                            audioSettings.copy(replayGainMode = option.first),
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = audioSettings.replayGainMode == option.first,
                    onClick = {
                        onAudioSettingsChange(
                            audioSettings.copy(replayGainMode = option.first),
                        )
                    },
                )
                Text(
                    text = option.second,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

/**
 * Display name for a built-in EQ preset. The stored presetName
 * values (AudioSettings) stay unchanged; only the shown text is
 * localized. User preset names pass through as entered.
 */
@Composable
private fun eqPresetDisplayName(name: String): String = when (name) {
    EQ_PRESET_FLAT -> stringResource(R.string.settings_eq_preset_flat)
    "베이스" -> stringResource(R.string.settings_eq_preset_bass)
    "고음" -> stringResource(R.string.settings_eq_preset_treble)
    "보컬" -> stringResource(R.string.settings_eq_preset_vocal)
    "록" -> stringResource(R.string.settings_eq_preset_rock)
    "재즈" -> stringResource(R.string.settings_eq_preset_jazz)
    "클래식" -> stringResource(R.string.settings_eq_preset_classical)
    "팝" -> stringResource(R.string.settings_eq_preset_pop)
    else -> name
}
