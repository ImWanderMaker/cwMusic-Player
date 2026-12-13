package kr.ai.cw.music.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kr.ai.cw.music.data.SavedAccount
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
    OFFLINE("다운로드 · 오프라인", "오프라인 모드", "다운로드 오프라인 모드"),
    THEME("화면 및 테마", "테마·강조색", "화면 테마 블랙 화이트 시스템 강조색 포인트 색상"),
    LYRICS("가사", "외부 가사 검색", "가사 외부 검색 동기"),
    INFO("앱 정보", "버전", "앱 정보 버전 cwMusic Player"),
}

/**
 * Settings (spec 9.1, phase 5 subset): searchable category list,
 * only categories whose items actually work. The full 17
 * categories and per-category reset are later phases.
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
                    needle.isEmpty() ||
                        item.title.lowercase().contains(needle) ||
                        item.summary.lowercase().contains(needle) ||
                        item.keywords.lowercase().contains(needle)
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
            )
            SettingsCategory.THEME -> ThemeSettings(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                accentPreset = accentPreset,
                onAccentPresetChange = onAccentPresetChange,
            )
            SettingsCategory.LYRICS -> Column {
                SectionTitle("가사")
                Text(
                    text = "서버 가사(동기 가사 우선)를 전체 플레이어에서 " +
                        "표시합니다. 외부 가사 검색은 사용자 선택 기능이라 " +
                        "아직 제공하지 않습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            SettingsCategory.INFO -> Column {
                SectionTitle("앱 정보")
                Text(
                    text = "cwMusic Player 0.1.0",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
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
) {
    Column {
        SectionTitle("오프라인")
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
