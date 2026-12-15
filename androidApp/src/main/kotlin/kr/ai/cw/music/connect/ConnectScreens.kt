package kr.ai.cw.music.connect

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.text.DateFormat
import java.util.Date
import kr.ai.cw.music.R
import org.json.JSONObject

/** 연결 상태에 맞는 문자열 자원을 돌려준다. */
@Composable
private fun connectStatusText(status: ConnectStatus): String = stringResource(
    when (status) {
        ConnectStatus.DISABLED -> R.string.connect_status_disabled
        ConnectStatus.CONNECTING -> R.string.connect_status_connecting
        ConnectStatus.CONNECTED -> R.string.connect_status_connected
        ConnectStatus.REMOTE -> R.string.connect_status_remote
        ConnectStatus.OUTPUT -> R.string.connect_status_output
        ConnectStatus.ERROR -> R.string.connect_status_error
        ConnectStatus.REVOKED -> R.string.connect_status_revoked
    },
)

/** 기기 이름 아래에 붙는 표시 문구를 만든다. */
@Composable
private fun deviceBadgeText(device: ConnectDevice, myDeviceId: String?): String {
    val badges = mutableListOf<String>()
    if (device.deviceId == myDeviceId) {
        badges += stringResource(R.string.connect_this_device)
    }
    if (device.isOutput) {
        badges += stringResource(R.string.connect_output_device)
    }
    badges += stringResource(
        if (device.online) R.string.connect_online else R.string.connect_offline,
    )
    return badges.joinToString(stringResource(R.string.connect_badge_separator))
}

/**
 * 재생 기기 선택 패널이다.
 * 온라인 기기만 선택할 수 있고, 현재 출력 기기는 다시 선택하지 않는다.
 */
@Composable
fun DevicePanelDialog(
    state: ConnectState,
    myDeviceId: String?,
    onSelect: (ConnectDevice) -> Unit,
    onClose: () -> Unit,
    onManage: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.connect_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = connectStatusText(state.status),
                    style = MaterialTheme.typography.bodyMedium,
                )
                state.errorCode?.let { code ->
                    Text(
                        text = stringResource(R.string.connect_error_with_code, code),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    text = stringResource(R.string.connect_select_device_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.devices.isEmpty()) {
                    Text(stringResource(R.string.connect_no_devices))
                }
                state.devices.forEach { device ->
                    val selectable = device.online && !device.isOutput
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = selectable) { onSelect(device) }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = device.name,
                            fontWeight = if (device.isOutput) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                        Text(
                            text = deviceBadgeText(device, myDeviceId),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (device.model.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.connect_device_model,
                                    device.model,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onManage) {
                Text(stringResource(R.string.connect_manage_devices))
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.connect_close))
            }
        },
    )
}

/**
 * 등록 기기 관리 영역이다.
 * 이름 변경과 삭제 확인은 이 화면 안에서 처리하고 결과만 콜백으로 알린다.
 */
@Composable
fun DeviceManageSection(
    devices: List<ConnectDevice>,
    myDeviceId: String?,
    onRename: (ConnectDevice, String) -> Unit,
    onLogout: (ConnectDevice) -> Unit,
    onDelete: (ConnectDevice) -> Unit,
    onLogoutOthers: () -> Unit,
) {
    var renameTarget by remember { mutableStateOf<ConnectDevice?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ConnectDevice?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.connect_manage_devices),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onLogoutOthers) {
                Text(stringResource(R.string.connect_logout_others))
            }
        }
        if (devices.isEmpty()) {
            Text(stringResource(R.string.connect_no_devices))
        }
        devices.forEach { device ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = device.name,
                    fontWeight = if (device.isOutput) FontWeight.Bold else FontWeight.Normal,
                )
                Text(
                    text = deviceBadgeText(device, myDeviceId),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (device.model.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.connect_device_model, device.model),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (device.lastSeenMs > 0L) {
                    val formatted =
                        DateFormat.getDateTimeInstance().format(Date(device.lastSeenMs))
                    Text(
                        text = stringResource(R.string.connect_last_seen, formatted),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            renameTarget = device
                            renameText = device.name
                        },
                    ) {
                        Text(stringResource(R.string.connect_rename))
                    }
                    TextButton(onClick = { onLogout(device) }) {
                        Text(stringResource(R.string.connect_logout))
                    }
                    TextButton(onClick = { deleteTarget = device }) {
                        Text(stringResource(R.string.connect_delete))
                    }
                }
            }
            HorizontalDivider()
        }
    }

    renameTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.connect_rename)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text(stringResource(R.string.connect_device_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        onRename(device, renameText.trim())
                        renameTarget = null
                    },
                ) {
                    Text(stringResource(R.string.connect_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.connect_cancel))
                }
            },
        )
    }

    deleteTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.connect_delete_device_title)) },
            text = {
                Text(
                    stringResource(R.string.connect_delete_device_message, device.name),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(device)
                        deleteTarget = null
                    },
                ) {
                    Text(stringResource(R.string.connect_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.connect_cancel))
                }
            },
        )
    }
}

/**
 * 휴대폰에서 TV 페어링을 승인하거나 거절하는 대화상자이다.
 * 서버가 TV 페어링을 지원하지 않으면 안내만 보여준다.
 */
@Composable
fun TvPairingApproveDialog(
    tvPairingSupported: Boolean,
    pairing: ConnectPairingInfo?,
    errorCode: String?,
    initialCode: String = "",
    onLookup: (String) -> Unit,
    onApprove: (String) -> Unit,
    onDeny: () -> Unit,
    onClose: () -> Unit,
) {
    var code by remember(initialCode) { mutableStateOf(initialCode) }
    var apiKey by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.connect_tv_pairing_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!tvPairingSupported) {
                    Text(stringResource(R.string.connect_tv_pairing_unsupported))
                } else {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = {
                            Text(stringResource(R.string.connect_tv_pairing_code_label))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = code.isNotBlank(),
                        onClick = { onLookup(code.trim()) },
                    ) {
                        Text(stringResource(R.string.connect_tv_pairing_lookup))
                    }
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = {
                            Text(stringResource(R.string.connect_api_key_label))
                        },
                        supportingText = {
                            Text(stringResource(R.string.connect_api_key_hint))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    pairing?.let { info ->
                        Text(
                            text = stringResource(
                                R.string.connect_tv_pairing_device,
                                info.deviceName,
                            ),
                        )
                        Text(
                            text = stringResource(
                                R.string.connect_tv_pairing_confirm_code,
                                info.confirmCode,
                            ),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(
                                R.string.connect_tv_pairing_confirm_hint,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        when (info.status) {
                            "APPROVED" -> Text(
                                stringResource(R.string.connect_tv_pairing_approved),
                            )
                            "DENIED" -> Text(
                                stringResource(R.string.connect_tv_pairing_denied),
                            )
                        }
                    }
                }
                errorCode?.let { error ->
                    Text(
                        text = stringResource(R.string.connect_error_with_code, error),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            if (tvPairingSupported && pairing != null && pairing.status == "PENDING") {
                Row {
                    TextButton(onClick = onDeny) {
                        Text(stringResource(R.string.connect_tv_pairing_deny))
                    }
                    Button(enabled = apiKey.isNotBlank(), onClick = { onApprove(apiKey.trim()) }) {
                        Text(stringResource(R.string.connect_tv_pairing_approve))
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.connect_close))
            }
        },
    )
}

/**
 * TV 화면에 페어링 QR과 확인 코드를 보여준다.
 * QR에는 인스턴스, 페어링 식별자, 공개키 지문만 담는다.
 */
@Composable
fun TvPairingDisplay(
    instanceId: String,
    pairingId: String,
    keyFingerprint: String,
    confirmCode: String,
    onCancel: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
) {
    val content = remember(instanceId, pairingId, keyFingerprint) {
        JSONObject()
            .put("instanceId", instanceId)
            .put("pairingId", pairingId)
            .put("keyFingerprint", keyFingerprint)
            .toString()
    }
    val bitmap = remember(content) { createQrBitmap(content, 512) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.connect_tv_pairing_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(stringResource(R.string.connect_tv_pairing_scan_hint))
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = stringResource(
                    R.string.connect_qr_content_description,
                ),
                modifier = Modifier.size(260.dp),
            )
        }
        Text(
            text = stringResource(
                R.string.connect_tv_pairing_confirm_code,
                confirmCode,
            ),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(stringResource(R.string.connect_tv_pairing_waiting))
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.connect_tv_pairing_retry))
                }
            }
            if (onCancel != null) {
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.connect_cancel))
                }
            }
        }
    }
}

/** ZXing으로 QR 비트맵을 만든다. 실패하면 null이다. */
private fun createQrBitmap(content: String, size: Int): Bitmap? {
    return try {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
            bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
        }
    } catch (e: Exception) {
        null
    }
}
