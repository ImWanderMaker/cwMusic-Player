package kr.ai.cw.music.ui

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex

import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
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
import kr.ai.cw.music.data.StartScreen
import kr.ai.cw.music.data.RoamingPolicy
import kr.ai.cw.music.data.OrientationLock
import kr.ai.cw.music.data.NetworkPolicy
import kr.ai.cw.music.data.NetworkKind
import kr.ai.cw.music.data.DownloadNetworkPolicy
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import kr.ai.cw.music.data.AppLanguage
import kr.ai.cw.music.data.EndPolicy
import kr.ai.cw.music.data.LibrarySyncStatus
import kr.ai.cw.music.data.MultiDeviceMode
import kr.ai.cw.music.data.ServerFailurePolicy

/** The 17 settings categories of spec 9.1, in spec order. */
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
    MULTI(
        R.string.settings_cat_multi_title,
        R.string.settings_cat_multi_summary,
        R.string.settings_cat_multi_keywords,
    ),
    PLAYBACK(
        R.string.settings_cat_playback_title,
        R.string.settings_cat_playback_summary,
        R.string.settings_cat_playback_keywords,
    ),
    QUALITY(
        R.string.settings_cat_quality_title,
        R.string.settings_cat_quality_summary,
        R.string.settings_cat_quality_keywords,
    ),
    AUDIO(
        R.string.settings_cat_audio_title,
        R.string.settings_cat_audio_summary,
        R.string.settings_cat_audio_keywords,
    ),
    DOWNLOAD(
        R.string.settings_cat_download_title,
        R.string.settings_cat_download_summary,
        R.string.settings_cat_download_keywords,
    ),
    STORAGE(
        R.string.settings_cat_storage_title,
        R.string.settings_cat_storage_summary,
        R.string.settings_cat_storage_keywords,
    ),
    OFFLINE(
        R.string.settings_cat_offline_title,
        R.string.settings_cat_offline_summary,
        R.string.settings_cat_offline_keywords,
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
    LIBRARY(
        R.string.settings_cat_library_title,
        R.string.settings_cat_library_summary,
        R.string.settings_cat_library_keywords,
    ),
    LANGUAGE(
        R.string.settings_cat_language_title,
        R.string.settings_cat_language_summary,
        R.string.settings_cat_language_keywords,
    ),
    BACKUP(
        R.string.settings_cat_backup_title,
        R.string.settings_cat_backup_summary,
        R.string.settings_cat_backup_keywords,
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
    EXIT(
        R.string.settings_cat_exit_title,
        R.string.settings_cat_exit_summary,
        R.string.settings_cat_exit_keywords,
    ),
}

/**
 * Settings (spec 9.1): all 17 categories in spec order, each
 * with working items and per-category reset to defaults. Reset
 * touches settings only, never accounts, downloads or server
 * data (spec 9.1/9.12). The developer category stays hidden
 * until developer mode is on (spec 9.6), including from search.
 * App exit is category 17 in the list (spec UI-19).
 */
@Composable
fun SettingsScreen(
    downloadBytes: Long = 0L,
    accounts: List<SavedAccount>,
    activeAccount: SavedAccount,
    offlineMode: Boolean,
    onOfflineModeChange: (Boolean) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentPreset: AccentPreset,
    onAccentPresetChange: (AccentPreset) -> Unit,
    wifiQualityKbps: Int,
    onWifiQualityChange: (Int) -> Unit,
    mobileQualityKbps: Int,
    onMobileQualityChange: (Int) -> Unit,
    roamingPolicy: RoamingPolicy,
    onRoamingPolicyChange: (RoamingPolicy) -> Unit,
    downloadNetworkPolicy: DownloadNetworkPolicy,
    onDownloadNetworkPolicyChange: (DownloadNetworkPolicy) -> Unit,
    concurrentDownloads: Int,
    onConcurrentDownloadsChange: (Int) -> Unit,
    downloadSafTreeUri: String?,
    onDownloadSafTreeChange: (String?) -> Unit,
    onMoveExistingDownloads: () -> Unit,
    customAccentArgb: Long,
    onCustomAccentChange: (Long) -> Unit,
    keepScreenOn: Boolean,
    onKeepScreenOnChange: (Boolean) -> Unit,
    orientationLock: OrientationLock,
    onOrientationLockChange: (OrientationLock) -> Unit,
    startScreen: StartScreen,
    onStartScreenChange: (StartScreen) -> Unit,
    doubleTapFavorite: Boolean,
    onDoubleTapFavoriteChange: (Boolean) -> Unit,
    previousAlways: Boolean,
    onPreviousAlwaysChange: (Boolean) -> Unit,
    lyricsFontScale: Float,
    onLyricsFontScaleChange: (Float) -> Unit,
    lyricsSyncOffsetMs: Long,
    onLyricsSyncOffsetChange: (Long) -> Unit,
    onExitApp: () -> Unit,
    audioSettings: AudioSettings,
    onAudioSettingsChange: (AudioSettings) -> Unit,
    userEqPresets: List<UserEqPreset>,
    onSaveUserEqPreset: (UserEqPreset) -> Unit,
    onDeleteUserEqPreset: (String) -> Unit,
    eqDevicePresets: Map<String, String>,
    onAssignEqDevicePreset: (String, String?) -> Unit,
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
    gaplessEnabled: Boolean,
    onGaplessChange: (Boolean) -> Unit,
    endPolicy: EndPolicy,
    onEndPolicyChange: (EndPolicy) -> Unit,
    repeatDefault: String,
    onRepeatDefaultChange: (String) -> Unit,
    shuffleDefault: String,
    onShuffleDefaultChange: (String) -> Unit,
    serverFailurePolicy: ServerFailurePolicy,
    onServerFailureChange: (ServerFailurePolicy) -> Unit,
    appLanguage: AppLanguage,
    onAppLanguageChange: (AppLanguage) -> Unit,
    multiMode: MultiDeviceMode,
    onMultiModeChange: (MultiDeviceMode) -> Unit,
    connectServerUrl: String,
    onConnectServerUrlChange: (String) -> Unit,
    deviceName: String,
    onDeviceNameChange: (String) -> Unit,
    updateNotifyEnabled: Boolean,
    onUpdateNotifyChange: (Boolean) -> Unit,
    tvScreensaverEnabled: Boolean,
    onTvScreensaverChange: (Boolean) -> Unit,
    tvScreensaverMinutes: Int,
    onTvScreensaverMinutesChange: (Int) -> Unit,
    libraryStatus: LibrarySyncStatus,
    libraryScope: String,
    onSyncLibrary: (
        Boolean,
        (Int) -> Unit,
        (LibrarySyncStatus?, String?) -> Unit,
    ) -> Unit,
    onDataAction: (String) -> String,
    onFullReset: (Boolean) -> Unit,
    onExportDiagnosticsZip: () -> ByteArray,
    onResetCategory: (String) -> Unit,
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<SettingsCategory?>(null) }
    var confirmExit by remember { mutableStateOf(false) }
    // Back from a category returns to the settings list first.
    BackHandler(enabled = category != null) { category = null }
    val context = LocalContext.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton {
                if (category != null) category = null else onBack()
            }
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
            null -> Column(modifier = Modifier.fillMaxSize()) {
                MusicSearchField(query, { query = it }, R.string.settings_search_label,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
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
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(visible, key = { it.name }) { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (item == SettingsCategory.EXIT) {
                                            confirmExit = true
                                        } else {
                                            category = item
                                        }
                                    }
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
            SettingsCategory.MULTI -> MultiDeviceSettings(
                multiMode = multiMode,
                onMultiModeChange = onMultiModeChange,
                connectServerUrl = connectServerUrl,
                onConnectServerUrlChange = onConnectServerUrlChange,
                deviceName = deviceName,
                onDeviceNameChange = onDeviceNameChange,
            )
            SettingsCategory.PLAYBACK -> PlaybackSettings(
                gaplessEnabled = gaplessEnabled,
                onGaplessChange = onGaplessChange,
                endPolicy = endPolicy,
                onEndPolicyChange = onEndPolicyChange,
                previousAlways = previousAlways,
                onPreviousAlwaysChange = onPreviousAlwaysChange,
                repeatDefault = repeatDefault,
                onRepeatDefaultChange = onRepeatDefaultChange,
                shuffleDefault = shuffleDefault,
                onShuffleDefaultChange = onShuffleDefaultChange,
            )
            SettingsCategory.QUALITY -> QualitySettings(
                wifiQualityKbps = wifiQualityKbps,
                onWifiQualityChange = onWifiQualityChange,
                mobileQualityKbps = mobileQualityKbps,
                onMobileQualityChange = onMobileQualityChange,
                roamingPolicy = roamingPolicy,
                onRoamingPolicyChange = onRoamingPolicyChange,
            )
            SettingsCategory.AUDIO -> AudioEffectSettings(
                audioSettings = audioSettings,
                onAudioSettingsChange = onAudioSettingsChange,
                userEqPresets = userEqPresets,
                onSaveUserEqPreset = onSaveUserEqPreset,
                onDeleteUserEqPreset = onDeleteUserEqPreset,
                eqDevicePresets = eqDevicePresets,
                onAssignEqDevicePreset = onAssignEqDevicePreset,
            )
            SettingsCategory.DOWNLOAD -> OfflineSettings(
                offlineMode = offlineMode,
                onOfflineModeChange = onOfflineModeChange,
                showOfflineSection = false,
                showDownloadSection = true,
                serverFailurePolicy = serverFailurePolicy,
                onServerFailureChange = onServerFailureChange,
                downloadLocation = downloadLocation,
                onDownloadLocationChange = onDownloadLocationChange,
                downloadNetworkPolicy = downloadNetworkPolicy,
                onDownloadNetworkPolicyChange =
                    onDownloadNetworkPolicyChange,
                concurrentDownloads = concurrentDownloads,
                onConcurrentDownloadsChange =
                    onConcurrentDownloadsChange,
                downloadSafTreeUri = downloadSafTreeUri,
                onDownloadSafTreeChange = onDownloadSafTreeChange,
                onMoveExistingDownloads = onMoveExistingDownloads,
            )
            SettingsCategory.OFFLINE -> OfflineSettings(
                offlineMode = offlineMode,
                onOfflineModeChange = onOfflineModeChange,
                showOfflineSection = true,
                showDownloadSection = false,
                serverFailurePolicy = serverFailurePolicy,
                onServerFailureChange = onServerFailureChange,
                downloadLocation = downloadLocation,
                onDownloadLocationChange = onDownloadLocationChange,
                downloadNetworkPolicy = downloadNetworkPolicy,
                onDownloadNetworkPolicyChange =
                    onDownloadNetworkPolicyChange,
                concurrentDownloads = concurrentDownloads,
                onConcurrentDownloadsChange =
                    onConcurrentDownloadsChange,
                downloadSafTreeUri = downloadSafTreeUri,
                onDownloadSafTreeChange = onDownloadSafTreeChange,
                onMoveExistingDownloads = onMoveExistingDownloads,
            )
            SettingsCategory.STORAGE -> StorageSettings(
                downloadBytes = downloadBytes,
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
                customAccentArgb = customAccentArgb,
                onCustomAccentChange = onCustomAccentChange,
                keepScreenOn = keepScreenOn,
                onKeepScreenOnChange = onKeepScreenOnChange,
                orientationLock = orientationLock,
                onOrientationLockChange = onOrientationLockChange,
                startScreen = startScreen,
                onStartScreenChange = onStartScreenChange,
                doubleTapFavorite = doubleTapFavorite,
                onDoubleTapFavoriteChange = onDoubleTapFavoriteChange,
                tvScreensaverEnabled = tvScreensaverEnabled,
                onTvScreensaverChange = onTvScreensaverChange,
                tvScreensaverMinutes = tvScreensaverMinutes,
                onTvScreensaverMinutesChange =
                    onTvScreensaverMinutesChange,
            )
            SettingsCategory.HOME -> HomeSettings(
                homeSections = homeSections,
                onHomeSectionsChange = onHomeSectionsChange,
            )
            SettingsCategory.LYRICS -> LyricsSettings(
                externalLyricsChoice = externalLyricsChoice,
                onExternalLyricsChoiceChange = onExternalLyricsChoiceChange,
                fontScale = lyricsFontScale,
                onFontScaleChange = onLyricsFontScaleChange,
                syncOffsetMs = lyricsSyncOffsetMs,
                onSyncOffsetChange = onLyricsSyncOffsetChange,
            )
            SettingsCategory.LIBRARY -> LibrarySettings(
                libraryStatus = libraryStatus,
                libraryScope = libraryScope,
                onSyncLibrary = onSyncLibrary,
                onDataAction = onDataAction,
                onFullReset = onFullReset,
            )
            SettingsCategory.LANGUAGE -> LanguageSettings(
                appLanguage = appLanguage,
                onAppLanguageChange = onAppLanguageChange,
            )
            SettingsCategory.DEVELOPER -> DeveloperSettings(
                detailedLogEnabled = detailedLogEnabled,
                onDetailedLogChange = onDetailedLogChange,
                diagnostics = diagnostics,
                onExportDiagnosticsZip = onExportDiagnosticsZip,
                onDisableDeveloperMode = {
                    onDeveloperModeChange(false)
                    category = null
                },
            )
            SettingsCategory.INFO -> AppInfoSettings(
                developerMode = developerMode,
                onEnableDeveloperMode = { onDeveloperModeChange(true) },
                updateNotifyEnabled = updateNotifyEnabled,
                onUpdateNotifyChange = onUpdateNotifyChange,
            )
            SettingsCategory.EXIT -> Column(
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_exit_note),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { confirmExit = true }) {
                    Text(
                        text = stringResource(
                            R.string.settings_exit_button,
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        }
        if (confirmExit) {
            AlertDialog(
                onDismissRequest = { confirmExit = false },
                title = {
                    Text(stringResource(R.string.settings_exit_title))
                },
                text = {
                    Text(
                        stringResource(
                            R.string.settings_exit_confirm,
                        ),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmExit = false
                            onExitApp()
                        },
                    ) {
                        Text(
                            stringResource(
                                R.string.settings_exit_button,
                            ),
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmExit = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                },
            )
        }
        val currentCategory = category
        if (currentCategory != null &&
            currentCategory != SettingsCategory.ACCOUNT &&
            currentCategory != SettingsCategory.BACKUP &&
            currentCategory != SettingsCategory.INFO &&
            currentCategory != SettingsCategory.EXIT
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

@Composable
internal fun SettingsSectionTitle(title: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
            .background(colors.primary.copy(alpha = .10f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(4.dp, 18.dp).background(colors.primary, CircleShape))
        Text(title, Modifier.padding(start = 10.dp), color = colors.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}

@Composable
private fun HomeSettings(
    homeSections: List<HomeSectionConfig>,
    onHomeSectionsChange: (List<HomeSectionConfig>) -> Unit,
) {
    val scroll = rememberScrollState()
    var from by remember { mutableStateOf(-1) }
    var delta by remember { mutableStateOf(0f) }
    var startScroll by remember { mutableStateOf(0) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    var header by remember { mutableStateOf(0) }
    fun heightOf(i: Int) = homeSections.getOrNull(i)?.let { heights[it.section.name] } ?: 0
    fun top(i: Int) = header + (0 until i).sumOf { heightOf(it) }
    fun move(i: Int, j: Int): Boolean {
        if (i !in homeSections.indices || j !in homeSections.indices || i == j) return false
        onHomeSectionsChange(homeSections.toMutableList().apply { add(j, removeAt(i)) })
        return true
    }
    val shift = if (from >= 0) delta + scroll.value - startScroll else 0f
    val rowHeight = heightOf(from)
    val center = top(from) + shift + rowHeight / 2f
    val to = if (from < 0) -1 else homeSections.indices.firstOrNull {
        center < top(it + 1)
    } ?: homeSections.lastIndex
    LaunchedEffect(from) {
        if (from < 0) return@LaunchedEffect
        while (true) {
            val y = top(from) + delta - startScroll + (heightOf(from)) / 2f
            val edge = (heightOf(from)) * .65f
            when {
                y < edge -> scroll.scrollBy(-edge / 8)
                y > scroll.viewportSize - edge -> scroll.scrollBy(edge / 8)
            }
            kotlinx.coroutines.delay(16)
        }
    }
    val up = stringResource(R.string.a11y_move_up)
    val down = stringResource(R.string.a11y_move_down)
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        Column(Modifier.onSizeChanged { header = it.height }) {
            SettingsSectionTitle(stringResource(R.string.settings_home_section_title))
            Text(stringResource(R.string.settings_home_section_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        homeSections.forEachIndexed { i, entry ->
            key(entry.section) {
                val lifted = from == i
                val offset = when {
                    lifted -> shift
                    from < 0 -> 0f
                    i > from && i <= to -> -rowHeight.toFloat()
                    i < from && i >= to -> rowHeight.toFloat()
                    else -> 0f
                }
                Row(
                    Modifier.fillMaxWidth().onSizeChanged { heights[entry.section.name] = it.height }
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer { translationY = offset }
                        .background(if (lifted) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(entry.section.titleRes), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium)
                    Box(Modifier.semantics {
                        customActions = buildList {
                            if (i > 0) add(CustomAccessibilityAction(up) { move(i, i - 1) })
                            if (i < homeSections.lastIndex) add(CustomAccessibilityAction(down) { move(i, i + 1) })
                        }
                    }) {
                        DragHandle(lifted, {}, { distance, _ ->
                            if (from < 0) {
                                startScroll = scroll.value
                                from = i
                            }
                            delta = distance
                        }, {
                            move(from, to)
                            from = -1
                            delta = 0f
                        }, modifier = Modifier.size(48.dp))
                    }
                    Switch(checked = entry.visible, onCheckedChange = { visible ->
                        onHomeSectionsChange(homeSections.map {
                            if (it.section == entry.section) it.copy(visible = visible) else it
                        })
                    })
                }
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
    fontScale: Float,
    onFontScaleChange: (Float) -> Unit,
    syncOffsetMs: Long,
    onSyncOffsetChange: (Long) -> Unit,
) {
    val context = LocalContext.current
    val store = remember { ExternalLyricsStore(context) }
    var blockedCount by remember { mutableStateOf(store.blockedCount()) }
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
    ) {
        SettingsSectionTitle(stringResource(R.string.settings_lyrics_title))
        Text(
            text = stringResource(
                R.string.settings_lyrics_font_size_title,
            ),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Slider(
            value = fontScale,
            onValueChange = onFontScaleChange,
            valueRange = 0.8f..1.6f,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Text(
            text = stringResource(
                R.string.settings_lyrics_sync_offset_title,
            ) + " · " + stringResource(
                R.string.settings_lyrics_sync_offset_value,
                syncOffsetMs.toInt(),
            ),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Slider(
            value = syncOffsetMs.toFloat(),
            onValueChange = { onSyncOffsetChange(it.toLong()) },
            valueRange = -5_000f..5_000f,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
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
 * Developer options (spec 9.6): diagnostics without secrets,
 * detailed-log toggle, ZIP report export through the system
 * file picker, turn developer mode off.
 */
@Composable
private fun DeveloperSettings(
    detailedLogEnabled: Boolean,
    onDetailedLogChange: (Boolean) -> Unit,
    diagnostics: String,
    onExportDiagnosticsZip: () -> ByteArray,
    onDisableDeveloperMode: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var zipMessage by remember { mutableStateOf<String?>(null) }
    val zipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            zipMessage = try {
                val bytes = withContext(Dispatchers.IO) {
                    onExportDiagnosticsZip()
                }
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver
                        .openOutputStream(uri)
                        ?: throw IllegalStateException("open failed")
                    output.use { it.write(bytes) }
                }
                context.getString(R.string.settings_dev_zip_done)
            } catch (e: Exception) {
                context.getString(R.string.settings_dev_zip_failed)
            }
        }
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "dev-title") {
            SettingsSectionTitle(stringResource(R.string.settings_dev_title))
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
            SettingsSectionTitle(stringResource(R.string.settings_dev_diagnostics_title))
        }
        item(key = "dev-diagnostics") {
            Text(
                text = diagnostics,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        item(key = "dev-zip") {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(
                    text = stringResource(R.string.settings_dev_zip_note),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(
                    onClick = {
                        zipLauncher.launch("cwmusic-diagnostics.zip")
                    },
                ) {
                    Text(stringResource(R.string.settings_dev_zip_button))
                }
                TextButton(
                    onClick = {
                        kr.ai.cw.music.data.DiagnosticsLog.clear(context)
                    },
                ) {
                    Text(stringResource(R.string.settings_dev_log_clear))
                }
                zipMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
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
                Column {
                    Text(
                        stringResource(
                            R.string.settings_account_delete_confirm,
                            target.server.name,
                            target.credentials.username,
                        ),
                    )
                    Text(
                        text = stringResource(
                            R.string.account_delete_data_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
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
            SettingsSectionTitle(stringResource(R.string.settings_account_title))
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

/**
 * Streaming quality (spec 3.1): Wi-Fi and mobile caps are
 * separate (defaults original / 320kbps), roaming is blocked by
 * default, and -1 is Auto. Changing a value while playing
 * resumes the current track at the same position (caller).
 */
@Composable
private fun QualitySettings(
    wifiQualityKbps: Int,
    onWifiQualityChange: (Int) -> Unit,
    mobileQualityKbps: Int,
    onMobileQualityChange: (Int) -> Unit,
    roamingPolicy: RoamingPolicy,
    onRoamingPolicyChange: (RoamingPolicy) -> Unit,
) {
    val context = LocalContext.current
    val options = listOf(0, 320, 256, 192, 128, 96, 64, -1)
    val originalLabel = stringResource(R.string.settings_quality_original)
    val autoLabel = stringResource(R.string.settings_quality_auto)
    val networkLabel = stringResource(
        when (NetworkPolicy.currentKind(context)) {
            NetworkKind.WIFI -> R.string.network_wifi
            NetworkKind.MOBILE -> R.string.network_mobile
            NetworkKind.ROAMING -> R.string.network_roaming
            NetworkKind.OFFLINE -> R.string.network_offline
            NetworkKind.OTHER -> R.string.network_other
        },
    )
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "quality-title") {
            SettingsSectionTitle(stringResource(R.string.settings_quality_title))
        }
        item(key = "quality-network") {
            Text(
                text = stringResource(
                    R.string.settings_quality_current_network,
                    networkLabel,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        item(key = "quality-note") {
            Text(
                text = stringResource(R.string.settings_quality_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        item(key = "wifi-title") {
            SettingsSectionTitle(stringResource(R.string.settings_quality_wifi))
        }
        items(options, key = { "wifi-$it" }) { kbps ->
            QualityOptionRow(
                kbps = kbps,
                selected = wifiQualityKbps == kbps,
                originalLabel = originalLabel,
                autoLabel = autoLabel,
            ) { onWifiQualityChange(kbps) }
        }
        item(key = "mobile-title") {
            SettingsSectionTitle(stringResource(R.string.settings_quality_mobile))
        }
        items(options, key = { "mobile-$it" }) { kbps ->
            QualityOptionRow(
                kbps = kbps,
                selected = mobileQualityKbps == kbps,
                originalLabel = originalLabel,
                autoLabel = autoLabel,
            ) { onMobileQualityChange(kbps) }
        }
        item(key = "roaming-title") {
            SettingsSectionTitle(stringResource(R.string.settings_quality_roaming))
        }
        items(
            listOf(
                RoamingPolicy.BLOCK to R.string.settings_roaming_block,
                RoamingPolicy.USE_MOBILE_QUALITY to
                    R.string.settings_roaming_use_mobile,
                RoamingPolicy.USE_WIFI_QUALITY to
                    R.string.settings_roaming_use_wifi,
            ),
            key = { "roaming-" + it.first.name },
        ) { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onRoamingPolicyChange(option.first) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = roamingPolicy == option.first,
                    onClick = { onRoamingPolicyChange(option.first) },
                )
                Text(
                    text = stringResource(option.second),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun QualityOptionRow(
    kbps: Int,
    selected: Boolean,
    originalLabel: String,
    autoLabel: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(
            text = when {
                kbps == 0 -> originalLabel
                kbps < 0 -> autoLabel
                else -> stringResource(
                    R.string.settings_quality_kbps, kbps,
                )
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}


/**
 * Offline mode + downloads (spec 4.1/4.2): storage location
 * (app-private / shared Music / SAF custom folder incl. SD),
 * moving existing files, network policy and concurrency.
 */
@Composable
private fun OfflineSettings(
    offlineMode: Boolean,
    onOfflineModeChange: (Boolean) -> Unit,
    showOfflineSection: Boolean = true,
    showDownloadSection: Boolean = true,
    serverFailurePolicy: ServerFailurePolicy =
        ServerFailurePolicy.STOP,
    onServerFailureChange: (ServerFailurePolicy) -> Unit = {},
    downloadLocation: DownloadLocation,
    onDownloadLocationChange: (DownloadLocation) -> Unit,
    downloadNetworkPolicy: DownloadNetworkPolicy,
    onDownloadNetworkPolicyChange: (DownloadNetworkPolicy) -> Unit,
    concurrentDownloads: Int,
    onConcurrentDownloadsChange: (Int) -> Unit,
    downloadSafTreeUri: String?,
    onDownloadSafTreeChange: (String?) -> Unit,
    onMoveExistingDownloads: () -> Unit,
) {
    val context = LocalContext.current
    var confirmMove by remember { mutableStateOf(false) }
    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            // Persist read/write so downloads survive reboot and
            // SD-card reinsertion (spec 4.1).
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent
                            .FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (e: Exception) {
                // Permission may already be held.
            }
            onDownloadSafTreeChange(uri.toString())
            onDownloadLocationChange(DownloadLocation.CUSTOM_SAF)
        }
    }
    if (confirmMove) {
        AlertDialog(
            onDismissRequest = { confirmMove = false },
            title = {
                Text(
                    stringResource(
                        R.string.settings_move_existing_button,
                    ),
                )
            },
            text = {
                Text(stringResource(R.string.settings_move_confirm))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmMove = false
                        onMoveExistingDownloads()
                    },
                ) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmMove = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
    val appPrivateTitle =
        stringResource(R.string.settings_download_location_app_private_title)
    val appPrivateNote =
        stringResource(R.string.settings_download_location_app_private_note)
    val sharedTitle =
        stringResource(R.string.settings_download_location_shared_title)
    val sharedNote =
        stringResource(R.string.settings_download_location_shared_note)
    val customTitle =
        stringResource(R.string.settings_download_location_custom_title)
    val customNote =
        stringResource(R.string.settings_download_location_custom_note)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (showOfflineSection) {
        item(key = "offline-title") {
            SettingsSectionTitle(stringResource(R.string.settings_offline_title))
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
        item(key = "failure-title") {
            SettingsSectionTitle(
                stringResource(R.string.settings_offline_failure_title),
            )
        }
        items(
            listOf(
                ServerFailurePolicy.AUTO_OFFLINE to
                    R.string.settings_offline_failure_auto,
                ServerFailurePolicy.STOP to
                    R.string.settings_offline_failure_stop,
                ServerFailurePolicy.ASK to
                    R.string.settings_offline_failure_ask,
            ),
            key = { "failure-" + it.first.name },
        ) { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onServerFailureChange(option.first) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = serverFailurePolicy == option.first,
                    onClick = { onServerFailureChange(option.first) },
                )
                Text(
                    text = stringResource(option.second),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        }
        if (showDownloadSection) {
        item(key = "location-title") {
            SettingsSectionTitle(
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
                DownloadLocation.CUSTOM_SAF to
                    (customTitle to customNote),
            ),
            key = { "location-" + it.first.name },
        ) { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (option.first ==
                            DownloadLocation.CUSTOM_SAF &&
                            downloadSafTreeUri == null
                        ) {
                            safLauncher.launch(null)
                        } else {
                            onDownloadLocationChange(option.first)
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = downloadLocation == option.first,
                    onClick = {
                        if (option.first ==
                            DownloadLocation.CUSTOM_SAF &&
                            downloadSafTreeUri == null
                        ) {
                            safLauncher.launch(null)
                        } else {
                            onDownloadLocationChange(option.first)
                        }
                    },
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
        item(key = "saf-pick") {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(
                    text = if (downloadSafTreeUri != null) {
                        stringResource(
                            R.string.settings_saf_picked,
                            Uri.parse(downloadSafTreeUri)
                                .lastPathSegment ?: downloadSafTreeUri,
                        )
                    } else {
                        stringResource(R.string.settings_saf_none)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { safLauncher.launch(null) }) {
                    Text(stringResource(R.string.settings_saf_pick_button))
                }
                TextButton(onClick = { confirmMove = true }) {
                    Text(
                        stringResource(
                            R.string.settings_move_existing_button,
                        ),
                    )
                }
            }
        }
        item(key = "download-network-title") {
            SettingsSectionTitle(
                stringResource(
                    R.string.settings_download_network_title,
                ),
            )
        }
        item(key = "download-network-note") {
            Text(
                text = stringResource(
                    R.string.settings_download_network_note,
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(
            listOf(
                DownloadNetworkPolicy.WIFI_ONLY to
                    R.string.settings_download_policy_wifi_only,
                DownloadNetworkPolicy.WIFI_OR_MOBILE to
                    R.string.settings_download_policy_wifi_mobile,
                DownloadNetworkPolicy.ANY to
                    R.string.settings_download_policy_any,
            ),
            key = { "dlnet-" + it.first.name },
        ) { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDownloadNetworkPolicyChange(option.first)
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = downloadNetworkPolicy == option.first,
                    onClick = {
                        onDownloadNetworkPolicyChange(option.first)
                    },
                )
                Text(
                    text = stringResource(option.second),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        item(key = "concurrent-title") {
            SettingsSectionTitle(
                stringResource(
                    R.string.settings_concurrent_downloads_title,
                ),
            )
        }
        item(key = "concurrent-row") {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                (1..5).forEach { count ->
                    TextButton(
                        onClick = {
                            onConcurrentDownloadsChange(count)
                        },
                    ) {
                        Text(
                            text = count.toString(),
                            color = if (concurrentDownloads == count) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme
                                    .onSurfaceVariant
                            },
                        )
                    }
                }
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
    downloadBytes: Long,
    cacheEnabled: Boolean,
    onCacheEnabledChange: (Boolean) -> Unit,
    cacheLimitGb: Int,
    onCacheLimitGbChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var usageBytes by remember { mutableStateOf(StreamCache.usageBytes(context)) }
    var confirmClear by remember { mutableStateOf(false) }
    val settings = remember(context) { kr.ai.cw.music.data.SettingsStore(context) }
    val covers = kr.ai.cw.music.data.CoverCache
    var limit by remember { mutableStateOf(settings.coverLimitMb) }
    var refreshDays by remember { mutableStateOf(settings.coverRefreshDays) }
    var coverBytes by remember { mutableStateOf<Long?>(null) }
    var confirmCovers by remember { mutableStateOf(false) }
    LaunchedEffect(limit) {
        coverBytes = withContext(Dispatchers.IO) { covers.usage(context) }
    }
    if (confirmCovers) {
        AlertDialog(
            onDismissRequest = { confirmCovers = false },
            title = { Text(stringResource(R.string.cover_clear)) },
            text = { Text(stringResource(R.string.cover_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmCovers = false
                    scope.launch {
                        coverBytes = withContext(Dispatchers.IO) {
                            covers.clear(context)
                            covers.usage(context)
                        }
                    }
                }) { Text(stringResource(R.string.settings_cache_clear_button)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCovers = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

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
        item(key = "storage-summary") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.tab_downloads) + "  " + formatCacheBytes(downloadBytes))
                Text(stringResource(R.string.settings_cache_title) + "  " + formatCacheBytes(usageBytes))
                Text(stringResource(R.string.cover_title) + "  " + (coverBytes?.let(::formatCacheBytes) ?: "…"))
            }
        }
        item(key = "cache-title") {
            SettingsSectionTitle(stringResource(R.string.settings_cache_title))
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
            SettingsSectionTitle(stringResource(R.string.settings_cache_limit_title))
        }
        item(key = "cache-limits") {
            CacheLimitOptions(cacheLimitGb, onCacheLimitGbChange)
        }
        item(key = "cache-free") {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                val freeBytes = remember {
                    try {
                        context.filesDir.usableSpace
                    } catch (e: Exception) {
                        -1L
                    }
                }
                if (freeBytes >= 0L) {
                    Text(
                        text = stringResource(
                            R.string.settings_storage_free,
                            formatCacheBytes(freeBytes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (freeBytes < 1024L * 1024L * 1024L) {
                        Text(
                            text = stringResource(
                                R.string.settings_storage_low_warning,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
        item(key = "cache-clear") {
            TextButton(
                onClick = { confirmClear = true },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(stringResource(R.string.settings_cache_clear_label)) }
        }
        item(key = "covers") {
            SettingsSectionTitle(stringResource(R.string.cover_title))
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.saved_cover_count, covers.count),
                    style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.cover_usage, coverBytes?.let(::formatCacheBytes) ?: "…"),
                    style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.cover_note), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(128, 256, 512, 1024, 2048, 4096).forEach { mb ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            settings.coverLimitMb = mb
                            limit = mb
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = limit == mb, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(if (mb < 1024) "$mb MB" else "${mb / 1024} GB")
                    }
                }
                Text(stringResource(R.string.cover_refresh_title),
                    modifier = Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleMedium)
                listOf(0, 1, 7, 30).forEach { days ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            settings.coverRefreshDays = days
                            refreshDays = days
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = refreshDays == days, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(when (days) {
                            0 -> stringResource(R.string.cover_refresh_unlimited)
                            1 -> stringResource(R.string.cover_refresh_one_day)
                            else -> stringResource(R.string.cover_refresh_days, days)
                        })
                    }
                }
                TextButton(onClick = { confirmCovers = true }) {
                    Text(stringResource(R.string.cover_clear))
                }
            }
        }
    }
}

@Composable
private fun CacheLimitOptions(limit: Int, onChange: (Int) -> Unit) {
    val presets = remember { listOf(1, 2, 5, 10, 20, 50) }
    var custom by rememberSaveable(limit) { mutableStateOf(limit !in presets) }
    var draft by rememberSaveable(limit) {
        mutableStateOf(if (limit in presets) "" else limit.toString())
    }
    val focus = LocalFocusManager.current
    val value = draft.toIntOrNull()?.takeIf { it in 1..500 }
    val requester = remember { androidx.compose.ui.focus.FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    fun finishEditing() {
        if (!editing) return
        editing = false
        if (!custom) return
        val gb = draft.toIntOrNull()?.takeIf { it in 1..500 }
        if (gb == null) {
            custom = limit !in presets
            draft = if (custom) limit.toString() else ""
        } else {
            custom = gb !in presets
            draft = if (custom) gb.toString() else ""
            if (gb != limit) onChange(gb)
        }
    }
    androidx.compose.runtime.DisposableEffect(limit) {
        onDispose { finishEditing() }
    }
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        for (gb in presets) {
            val selected = !custom && gb == limit
            Row(
                modifier = Modifier.fillMaxWidth()
                    .selectable(selected = selected, role = Role.RadioButton) {
                        custom = false
                        editing = false
                        draft = ""
                        focus.clearFocus()
                        onChange(gb)
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
                Text(
                    text = stringResource(
                        if (gb == 5) R.string.settings_cache_limit_gb_default
                        else R.string.settings_cache_limit_gb, gb,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.selectable(selected = custom, role = Role.RadioButton) { requester.requestFocus() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = custom, onClick = null, modifier = Modifier.padding(12.dp))
                Text(
                    text = stringResource(R.string.settings_cache_custom_title),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    if (it.all { ch -> ch in '0'..'9' }) {
                        custom = true
                        draft = it
                    }
                },
                label = { Text("1–500 GB") },
                isError = custom && draft.isNotEmpty() && value == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                singleLine = true,
                modifier = Modifier.weight(1f).focusRequester(requester).onFocusChanged {
                    if (it.isFocused) {
                        editing = true
                        custom = true
                    } else {
                        finishEditing()
                    }
                },
            )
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
        SettingsSectionTitle(stringResource(R.string.settings_backup_title))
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
    updateNotifyEnabled: Boolean,
    onUpdateNotifyChange: (Boolean) -> Unit,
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
            SettingsSectionTitle(stringResource(R.string.settings_info_title))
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
        item(key = "info-update") {
            val scope = rememberCoroutineScope()
            var checking by remember { mutableStateOf(false) }
            var updateMessage by remember { mutableStateOf<String?>(null) }
            var releaseUrl by remember { mutableStateOf<String?>(null) }
            var releaseNotes by remember { mutableStateOf<String?>(null) }
            val channelLabel = stringResource(
                if (kr.ai.cw.music.data.UpdateChecker.isBeta(versionName)) {
                    R.string.settings_info_channel_beta
                } else {
                    R.string.settings_info_channel_stable
                },
            )
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                SettingsSectionTitle(
                    stringResource(R.string.settings_info_update_title),
                )
                Text(
                    text = stringResource(
                        R.string.settings_info_version_channel,
                        versionName, channelLabel,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(
                            R.string.settings_info_update_notify,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = updateNotifyEnabled,
                        onCheckedChange = onUpdateNotifyChange,
                    )
                }
                TextButton(
                    enabled = !checking,
                    onClick = {
                        checking = true
                        updateMessage = null
                        releaseUrl = null
                        releaseNotes = null
                        scope.launch {
                            when (
                                val result = kr.ai.cw.music.data
                                    .UpdateChecker.check(versionName)
                            ) {
                                is kr.ai.cw.music.data
                                    .UpdateCheckResult.UpToDate ->
                                    updateMessage = context.getString(
                                        R.string
                                            .settings_info_update_latest,
                                        versionName,
                                    )
                                is kr.ai.cw.music.data
                                    .UpdateCheckResult.Available -> {
                                    updateMessage = context.getString(
                                        R.string
                                            .settings_info_update_available,
                                        result.release.version,
                                    )
                                    releaseUrl = result.release.pageUrl
                                        .takeIf { it.isNotEmpty() }
                                    releaseNotes = result.release.notes
                                        .takeIf { it.isNotBlank() }
                                }
                                is kr.ai.cw.music.data
                                    .UpdateCheckResult.Failed ->
                                    updateMessage = context.getString(
                                        R.string
                                            .settings_info_update_failed,
                                    )
                            }
                            checking = false
                        }
                    },
                ) {
                    Text(
                        stringResource(
                            if (checking) {
                                R.string.settings_info_update_checking
                            } else {
                                R.string.settings_info_update_check
                            },
                        ),
                    )
                }
                updateMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                releaseNotes?.let { notes ->
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                releaseUrl?.let { url ->
                    TextButton(onClick = { uriHandler.openUri(url) }) {
                        Text(
                            stringResource(
                                R.string.settings_info_update_open,
                            ),
                        )
                    }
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
            SettingsSectionTitle(stringResource(R.string.settings_info_license_title))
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

/**
 * Theme & screen (spec UI-17/UI-18, 9.1 category 9): black /
 * white / system, accent presets plus a custom color picker
 * (last applied wins), keep-screen-on, orientation lock, start
 * screen, double-tap favorite and previous-track rule.
 */
@Composable
private fun ThemeSettings(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentPreset: AccentPreset,
    onAccentPresetChange: (AccentPreset) -> Unit,
    customAccentArgb: Long,
    onCustomAccentChange: (Long) -> Unit,
    keepScreenOn: Boolean,
    onKeepScreenOnChange: (Boolean) -> Unit,
    orientationLock: OrientationLock,
    onOrientationLockChange: (OrientationLock) -> Unit,
    startScreen: StartScreen,
    onStartScreenChange: (StartScreen) -> Unit,
    doubleTapFavorite: Boolean,
    onDoubleTapFavoriteChange: (Boolean) -> Unit,
    tvScreensaverEnabled: Boolean,
    onTvScreensaverChange: (Boolean) -> Unit,
    tvScreensaverMinutes: Int,
    onTvScreensaverMinutesChange: (Int) -> Unit,
) {
    val blackLabel = stringResource(R.string.settings_theme_black)
    val whiteLabel = stringResource(R.string.settings_theme_white)
    val systemLabel = stringResource(R.string.settings_theme_system)
    val accentLabel = when (accentPreset) {
        AccentPreset.ORANGE -> stringResource(R.string.settings_accent_orange)
        AccentPreset.RED -> stringResource(R.string.settings_accent_red)
        AccentPreset.PINK -> stringResource(R.string.settings_accent_pink)
        AccentPreset.PURPLE -> stringResource(R.string.settings_accent_purple)
        AccentPreset.BLUE -> stringResource(R.string.settings_accent_blue)
        AccentPreset.TEAL -> stringResource(R.string.settings_accent_teal)
        AccentPreset.GREEN -> stringResource(R.string.settings_accent_green)
    }
    var showCustomPicker by remember { mutableStateOf(false) }
    val customSelected = customAccentArgb != -1L

    if (showCustomPicker) {
        CustomAccentDialog(
            initialArgb = if (customSelected) {
                customAccentArgb
            } else {
                accentPreset.argb
            },
            onDismiss = { showCustomPicker = false },
            onPick = { argb ->
                onCustomAccentChange(argb)
                showCustomPicker = false
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SettingsSectionTitle(stringResource(R.string.settings_theme_title))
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
        SettingsSectionTitle(stringResource(R.string.settings_accent_title))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AccentPreset.entries.forEach { preset ->
                val selected = !customSelected && accentPreset == preset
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
            // Direct selection sits next to the presets (UI-17).
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (customSelected) {
                            Color(customAccentArgb)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    )
                    .border(
                        width = if (customSelected) 3.dp else 1.dp,
                        color = if (customSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                        shape = CircleShape,
                    )
                    .clickable { showCustomPicker = true },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (customSelected) "✓" else "+",
                    color = if (customSelected) {
                        Color.White
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
        TextButton(
            onClick = { showCustomPicker = true },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(stringResource(R.string.settings_accent_custom_pick)) }
        Text(
            text = if (customSelected) {
                stringResource(R.string.settings_accent_custom_selected)
            } else {
                stringResource(
                    R.string.settings_accent_selected,
                    accentLabel,
                )
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        SettingsSectionTitle(stringResource(R.string.settings_start_screen_title))
        listOf(
            StartScreen.LAST to R.string.settings_start_last,
            StartScreen.HOME to R.string.tab_home,
            StartScreen.SEARCH to R.string.tab_search,
            StartScreen.LIBRARY to R.string.tab_library,
            StartScreen.PLAYLISTS to R.string.tab_playlists,
            StartScreen.DOWNLOADS to R.string.tab_downloads,
        ).forEach { (value, labelRes) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onStartScreenChange(value) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = startScreen == value,
                    onClick = { onStartScreenChange(value) },
                )
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        SettingsSectionTitle(stringResource(R.string.settings_orientation_title))
        listOf(
            OrientationLock.AUTO to R.string.settings_orientation_auto,
            OrientationLock.PORTRAIT to
                R.string.settings_orientation_portrait,
            OrientationLock.LANDSCAPE to
                R.string.settings_orientation_landscape,
        ).forEach { (value, labelRes) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOrientationLockChange(value) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = orientationLock == value,
                    onClick = { onOrientationLockChange(value) },
                )
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        SettingsToggleRow(
            titleRes = R.string.settings_keep_screen_on_title,
            noteRes = R.string.settings_keep_screen_on_note,
            checked = keepScreenOn,
            onCheckedChange = onKeepScreenOnChange,
        )
        SettingsToggleRow(
            titleRes = R.string.settings_double_tap_favorite_title,
            noteRes = R.string.settings_double_tap_favorite_note,
            checked = doubleTapFavorite,
            onCheckedChange = onDoubleTapFavoriteChange,
        )
        SettingsToggleRow(
            titleRes = R.string.settings_tv_screensaver_title,
            noteRes = R.string.settings_tv_screensaver_note,
            checked = tvScreensaverEnabled,
            onCheckedChange = onTvScreensaverChange,
        )
        if (tvScreensaverEnabled) {
            Text(
                text = stringResource(
                    R.string.settings_tv_screensaver_minutes,
                    tvScreensaverMinutes,
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Slider(
                value = tvScreensaverMinutes.toFloat(),
                onValueChange = {
                    onTvScreensaverMinutesChange(it.toInt().coerceIn(1, 60))
                },
                valueRange = 1f..30f,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    titleRes: Int,
    noteRes: Int,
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

/**
 * Custom accent picker (spec UI-17): HSV sliders with a live
 * preview. Applying stores one ARGB value; presets remain
 * available and whichever was applied last is used.
 */
@Composable
private fun CustomAccentDialog(
    initialArgb: Long,
    onDismiss: () -> Unit,
    onPick: (Long) -> Unit,
) {
    val initial = remember(initialArgb) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(
            initialArgb.toInt(), hsv,
        )
        hsv
    }
    var hue by remember { mutableStateOf(initial[0]) }
    var saturation by remember { mutableStateOf(initial[1]) }
    var brightness by remember { mutableStateOf(initial[2]) }
    val pickedArgb = android.graphics.Color.HSVToColor(
        floatArrayOf(hue, saturation, brightness),
    ).toLong() and 0xFFFFFFFFL
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.settings_accent_custom_pick))
        },
        text = {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color(pickedArgb)),
                )
                Text(
                    text = stringResource(R.string.settings_accent_hue),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Slider(
                    value = hue,
                    onValueChange = { hue = it },
                    valueRange = 0f..360f,
                )
                Text(
                    text = stringResource(
                        R.string.settings_accent_saturation,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = saturation,
                    onValueChange = { saturation = it },
                    valueRange = 0f..1f,
                )
                Text(
                    text = stringResource(
                        R.string.settings_accent_brightness,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = brightness,
                    onValueChange = { brightness = it },
                    valueRange = 0.2f..1f,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(pickedArgb) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}


/**
 * Audio effects (spec 3.1, phase 6): own 10-band EQ (+/-12 dB,
 * preamp, built-in + user presets) and ReplayGain mode. Changes
 * persist and apply to current playback immediately via the
 * caller. Output-device presets apply automatically (3.1).
 */
@Composable
private fun AudioEffectSettings(
    audioSettings: AudioSettings,
    onAudioSettingsChange: (AudioSettings) -> Unit,
    userEqPresets: List<UserEqPreset>,
    onSaveUserEqPreset: (UserEqPreset) -> Unit,
    onDeleteUserEqPreset: (String) -> Unit,
    eqDevicePresets: Map<String, String>,
    onAssignEqDevicePreset: (String, String?) -> Unit,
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
            SettingsSectionTitle(stringResource(R.string.settings_eq_title))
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
            SettingsSectionTitle(stringResource(R.string.settings_eq_presets_title))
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
            SettingsSectionTitle(stringResource(R.string.settings_eq_bands_title))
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
        item(key = "eq-device-title") {
            SettingsSectionTitle(
                stringResource(R.string.settings_eq_device_title),
            )
        }
        item(key = "eq-device-note") {
            Text(
                text = stringResource(
                    R.string.settings_eq_device_note,
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(
                    horizontal = 16.dp, vertical = 4.dp,
                ),
            )
        }
        items(
            listOf(
                "speaker" to R.string.settings_eq_device_speaker,
                "bluetooth" to R.string.settings_eq_device_bluetooth,
                "wired" to R.string.settings_eq_device_wired,
                "usb" to R.string.settings_eq_device_usb,
            ),
            key = { "eq-device-" + it.first },
        ) { device ->
            val assigned = eqDevicePresets[device.first]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(device.second),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = assigned ?: stringResource(
                            R.string.settings_eq_device_none,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = {
                        onAssignEqDevicePreset(
                            device.first, eq.presetName,
                        )
                    },
                ) {
                    Text(
                        stringResource(
                            R.string
                                .settings_eq_device_assign_current,
                        ),
                    )
                }
                if (assigned != null) {
                    TextButton(
                        onClick = {
                            onAssignEqDevicePreset(device.first, null)
                        },
                    ) {
                        Text(
                            stringResource(
                                R.string.settings_eq_device_clear,
                            ),
                        )
                    }
                }
            }
        }
        item(key = "rg-title") {
            SettingsSectionTitle(stringResource(R.string.settings_rg_title))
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
