package kr.ai.cw.music.ui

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
    val title: String,
    val summary: String,
    val keywords: String,
) {
    ACCOUNT("서버 및 계정", "계정 전환·추가·삭제", "서버 계정 로그인 전환 추가 삭제 로그아웃"),
    PLAYBACK("재생 · 음질", "스트리밍 음질", "재생 음질 스트리밍 비트레이트 원본"),
    AUDIO("음향 효과", "EQ·ReplayGain", "음향 효과 EQ 이퀄라이저 프리셋 프리앰프 ReplayGain 리플레이게인 음량"),
    OFFLINE("다운로드 · 오프라인", "저장 위치·오프라인 모드", "다운로드 오프라인 모드 저장 위치 공유 폴더 Music"),
    STORAGE("저장 공간 및 캐시", "스트리밍 캐시 용량·삭제", "저장 공간 캐시 용량 상한 삭제 비우기 스트리밍"),
    BACKUP("백업 및 복원", "설정 JSON 내보내기·가져오기", "백업 복원 내보내기 가져오기 JSON 설정"),
    THEME("화면 및 테마", "테마·강조색", "화면 테마 블랙 화이트 시스템 강조색 포인트 색상"),
    HOME("홈 화면", "섹션 표시·순서", "홈 화면 섹션 표시 숨김 순서 최근 추가 재생 랜덤 즐겨찾기"),
    LYRICS("가사", "외부 가사 검색", "가사 외부 검색 동기 LRCLIB"),
    DEVELOPER("개발자 옵션", "진단 정보", "개발자 옵션 진단 로그 디버그"),
    INFO("앱 정보", "버전·라이선스", "앱 정보 버전 라이선스 GPL GitHub cwMusic Player"),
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

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = {
                    if (category != null) category = null else onBack()
                },
            ) { Text("← 뒤로") }
            Text(
                text = category?.title ?: "설정",
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Box(modifier = Modifier.weight(1f)) {
        when (category) {
            null -> {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("설정 검색") },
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
                        item.title.lowercase().contains(needle) ||
                        item.summary.lowercase().contains(needle) ||
                        item.keywords.lowercase().contains(needle))
                }
                if (visible.isEmpty()) {
                    MessageBox("검색 결과가 없습니다.")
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
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = item.summary,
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
                categoryTitle = currentCategory.title,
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
            title = { Text("기본값으로 초기화") },
            text = {
                Text(
                    categoryTitle + " 설정을 기본값으로 되돌릴까요? " +
                        "계정·다운로드 파일·서버 데이터는 삭제되지 않습니다.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        onReset()
                    },
                ) { Text("초기화") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("취소") }
            },
        )
    }
    TextButton(
        onClick = { confirm = true },
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
    ) { Text("이 분류 기본값으로 초기화") }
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
        item(key = "home-title") { SectionTitle("홈 섹션") }
        item(key = "home-note") {
            Text(
                text = "표시할 섹션과 순서를 정합니다. 변경은 홈에 " +
                    "바로 적용됩니다.",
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
        SectionTitle("가사")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "외부 가사 검색",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "서버에 동기 가사가 없을 때 LRCLIB에서 " +
                        "찾습니다. 곡 제목·아티스트·앨범·길이만 " +
                        "전송되며, 계정 정보는 보내지 않습니다. " +
                        "결과는 30일간 기기에만 캐시됩니다. 끄면 " +
                        "캐시된 외부 가사도 표시하지 않습니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = externalLyricsChoice == true,
                onCheckedChange = onExternalLyricsChoiceChange,
            )
        }
        Text(
            text = "선택 순서: 서버 동기 가사 → 외부 동기 가사 → " +
                "서버 일반 가사 → 외부 일반 가사. 오프라인에서는 " +
                "외부 조회를 하지 않습니다.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TextButton(
            onClick = {
                store.clearCache()
                message = "외부 가사 캐시를 삭제했습니다."
            },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text("외부 가사 캐시 삭제") }
        if (blockedCount > 0) {
            TextButton(
                onClick = {
                    store.clearBlocked()
                    blockedCount = 0
                    message = "숨긴 곡의 외부 가사 차단을 해제했습니다."
                },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("잘못된 가사로 숨긴 곡 ${blockedCount}개 차단 해제") }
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
        item(key = "dev-title") { SectionTitle("개발자 옵션") }
        item(key = "dev-log-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "상세 기록",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "진단용 상세 기록을 켭니다. 비밀번호와 " +
                            "인증 토큰은 기록하지 않습니다.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = detailedLogEnabled,
                    onCheckedChange = onDetailedLogChange,
                )
            }
        }
        item(key = "dev-diagnostics-title") { SectionTitle("진단 정보") }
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
            ) { Text("개발자 모드 끄기") }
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
            title = { Text("계정 삭제") },
            text = {
                Text(
                    "${target.server.name} · ${target.credentials.username} " +
                        "계정을 삭제할까요? 저장된 로그인 정보도 함께 삭제됩니다.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        onDeleteAccount(target)
                    },
                ) { Text("삭제") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("취소") }
            },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "account-title") { SectionTitle("계정") }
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
                        text = account.credentials.username +
                            if (isActive) " · 사용 중" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { deleteTarget = account }) {
                    Text("삭제")
                }
            }
        }
        item(key = "account-add") {
            TextButton(
                onClick = onAddAccount,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("+ 계정 추가") }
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
        title = { Text("계정 전환") },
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
                                text = account.credentials.username +
                                    if (isActive) " · 사용 중" else "",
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
                TextButton(onClick = onAddAccount) { Text("+ 계정 추가") }
                TextButton(onClick = onManageAccounts) { Text("계정 관리") }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("닫기") }
        },
    )
}

@Composable
private fun QualitySettings(
    streamQualityKbps: Int,
    onStreamQualityChange: (Int) -> Unit,
) {
    // Spec 3.1 options; 0 = original. Wi-Fi/mobile split is TODO.
    val options = listOf(0, 320, 256, 192, 128, 96, 64)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "quality-title") { SectionTitle("스트리밍 음질") }
        item(key = "quality-note") {
            Text(
                text = "다운로드한 원본은 음질 설정과 관계없이 로컬 파일을 " +
                    "재생합니다. Wi-Fi·모바일 구분은 후속 단계입니다.",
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
                    text = if (kbps == 0) "원본" else "${kbps}kbps",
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
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "offline-title") { SectionTitle("오프라인") }
        item(key = "offline-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "오프라인 모드", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "서버 통신을 중단하고 다운로드한 곡만 표시·재생합니다. " +
                            "재실행 후에도 유지됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = offlineMode, onCheckedChange = onOfflineModeChange)
            }
        }
        item(key = "location-title") { SectionTitle("다운로드 저장 위치") }
        item(key = "location-note") {
            Text(
                text = "변경은 이후 다운로드에만 적용됩니다. 기존 파일 이동과 " +
                    "SD카드·사용자 지정 위치는 후속 단계입니다.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(
            listOf(
                DownloadLocation.APP_PRIVATE to
                    ("앱 전용 저장소" to "앱을 삭제하면 다운로드 파일도 함께 삭제됩니다."),
                DownloadLocation.SHARED_MUSIC to
                    ("공유 음악 폴더" to
                        "Music/cwMusic/{서버명}/{앨범 아티스트}/{앨범명}에 " +
                        "저장하며 앱을 삭제해도 파일이 남습니다."),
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
            title = { Text("캐시 비우기") },
            text = {
                Text(
                    "스트리밍 캐시를 모두 삭제할까요? 수동으로 다운로드한 " +
                        "곡은 삭제되지 않습니다.",
                )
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
                ) { Text("비우기") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("취소") }
            },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "cache-title") { SectionTitle("스트리밍 캐시") }
        item(key = "cache-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "자동 캐시 사용", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "스트리밍한 곡을 임시 저장해 다시 들을 때 " +
                            "네트워크 사용을 줄입니다. 켜기·용량 변경은 " +
                            "앱을 다시 시작한 뒤 적용됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = cacheEnabled, onCheckedChange = onCacheEnabledChange)
            }
        }
        item(key = "cache-usage") {
            Text(
                text = "사용량 ${formatCacheBytes(usageBytes)} / 상한 ${cacheLimitGb}GB",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        item(key = "cache-limit-title") { SectionTitle("용량 상한") }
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
                    text = if (gb == 5) "${gb}GB (기본)" else "${gb}GB",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        item(key = "cache-clear") {
            TextButton(
                onClick = { confirmClear = true },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("캐시 비우기") }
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
                        ?: throw IllegalStateException("파일을 열지 못했습니다.")
                    output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                "백업을 내보냈습니다."
            } catch (e: Exception) {
                e.message ?: "백업 내보내기에 실패했습니다."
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
                        ?: throw IllegalStateException("파일을 열지 못했습니다.")
                    input.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                onImportBackup(text)
            } catch (e: Exception) {
                e.message ?: "백업 가져오기에 실패했습니다."
            }
        }
    }

    if (confirmExport) {
        AlertDialog(
            onDismissRequest = { confirmExport = false },
            title = { Text("백업 내보내기") },
            text = {
                Text(
                    "백업 파일에는 서버 주소와 사용자 아이디가 포함됩니다. " +
                        "비밀번호와 인증 토큰, 음원 파일은 포함되지 않습니다.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmExport = false
                        exportLauncher.launch("cwmusic-backup.json")
                    },
                ) { Text("내보내기") }
            },
            dismissButton = {
                TextButton(onClick = { confirmExport = false }) { Text("취소") }
            },
        )
    }

    Column {
        SectionTitle("백업 및 복원")
        Text(
            text = "서버·계정 목록, 설정, 다운로드한 곡 목록을 JSON 파일로 " +
                "내보내고 가져옵니다. 복원한 계정은 다시 로그인이 필요하고, " +
                "실제 파일이 있는 다운로드만 등록됩니다.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TextButton(
            onClick = { confirmExport = true },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text("백업 내보내기") }
        TextButton(
            onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text("백업 가져오기") }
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
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "info-title") { SectionTitle("앱 정보") }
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
                                devMessage =
                                    "개발자 옵션이 설정 목록에 표시됩니다."
                            }
                        }
                    },
            ) {
                Text(
                    text = "cwMusic Player $versionName",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Navidrome 클라이언트 음악 플레이어",
                    style = MaterialTheme.typography.bodySmall,
                )
                val note = devMessage ?: if (developerMode) {
                    "개발자 모드가 켜져 있습니다."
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
            ) { Text("GitHub 저장소") }
        }
        item(key = "info-license-title") { SectionTitle("라이선스") }
        item(key = "info-license") {
            Text(
                text = "이 앱은 GNU General Public License v3.0 only " +
                    "(GPL-3.0-only)로 배포됩니다. 전문은 저장소의 " +
                    "LICENSE 파일을 참조하세요.\n\n" +
                    "사용한 오픈소스: Jetpack Compose, Media3, " +
                    "Kotlin Multiplatform, Ktor, Coil (각 Apache License 2.0).",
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
    Column {
        SectionTitle("테마")
        listOf(
            ThemeMode.BLACK to "블랙",
            ThemeMode.WHITE to "화이트",
            ThemeMode.SYSTEM to "시스템 설정 따르기",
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
        SectionTitle("강조색")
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
            text = "선택: ${accentPreset.label} (기본 오렌지)",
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

    if (showSavePreset) {
        AlertDialog(
            onDismissRequest = { showSavePreset = false },
            title = { Text("프리셋 저장") },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text("프리셋 이름") },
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
                ) { Text("저장") }
            },
            dismissButton = {
                TextButton(onClick = { showSavePreset = false }) {
                    Text("취소")
                }
            },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "eq-title") { SectionTitle("이퀄라이저 (10밴드)") }
        item(key = "eq-toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "EQ 사용",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "기본 꺼짐. 밴드별 ±12dB, 클리핑 방지를 " +
                            "적용합니다. 출력 기기별 자동 적용은 후속 단계입니다.",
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
        item(key = "eq-presets-title") { SectionTitle("프리셋") }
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
                    text = preset.first,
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
                    Text("삭제")
                }
            }
        }
        item(key = "eq-save-preset") {
            TextButton(
                onClick = { showSavePreset = true },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("현재 설정을 프리셋으로 저장") }
        }
        item(key = "eq-bands-title") { SectionTitle("밴드 조절") }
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
                    text = eqBandLabel(EQ_BAND_FREQUENCIES_HZ[index]) + "Hz",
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
                    text = "프리앰프",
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
        item(key = "rg-title") { SectionTitle("ReplayGain") }
        item(key = "rg-note") {
            Text(
                text = "자동이 기본입니다. 앨범 순차 재생은 앨범 단위, " +
                    "그 외에는 트랙 단위로 음량을 맞춥니다. 정보가 " +
                    "없으면 원래 음량으로 재생합니다.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(
            listOf(
                ReplayGainMode.AUTO to "자동",
                ReplayGainMode.TRACK to "트랙",
                ReplayGainMode.ALBUM to "앨범",
                ReplayGainMode.OFF to "끄기",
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
