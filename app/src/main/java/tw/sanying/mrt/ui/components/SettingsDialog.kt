package tw.sanying.mrt.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import tw.sanying.mrt.data.UserPreferences
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.MrtLineConfig

/**
 * 設定視窗：管理資料來源（模擬 / 交通部 TDX 即時 API）、TDX 金鑰與更新頻率。
 */
@Composable
fun SettingsDialog(
    lines: List<MrtLineConfig>,
    preferences: UserPreferences,
    isTestingConnection: Boolean,
    connectionTestMessage: String?,
    onTestConnection: (clientId: String, clientSecret: String) -> Unit,
    onSave: (mode: DataSourceMode, clientId: String, clientSecret: String, pollingSeconds: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedMode by remember(preferences) { mutableStateOf(preferences.dataSourceMode) }
    var clientId by remember(preferences) { mutableStateOf(preferences.tdxClientId) }
    var clientSecret by remember(preferences) { mutableStateOf(preferences.tdxClientSecret) }
    var pollingSeconds by remember(preferences) { mutableIntStateOf(preferences.pollingIntervalSeconds) }
    var showSecret by remember { mutableStateOf(false) }

    val lineNames = remember(lines) {
        lines.joinToString("、") { it.nameZh }.ifBlank { "捷運路線" }
    }
    val operatorSummary = remember(lines) {
        lines.map { it.operatorCode }.distinct().joinToString(" / ").ifBlank { "TDX" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "資料來源與 TDX 設定",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "選擇即時動態資料來源",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    RadioButton(
                        selected = selectedMode == DataSourceMode.SIMULATED,
                        onClick = { selectedMode = DataSourceMode.SIMULATED }
                    )
                    Column {
                        Text("擬真模擬模式（免金鑰）", fontWeight = FontWeight.SemiBold)
                        Text(
                            "開箱即用，依${lineNames}真實站距模擬雙向列車動態。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    RadioButton(
                        selected = selectedMode == DataSourceMode.TDX_LIVE,
                        onClick = { selectedMode = DataSourceMode.TDX_LIVE }
                    )
                    Column {
                        Text("交通部 TDX 即時動態", fontWeight = FontWeight.SemiBold)
                        Text(
                            "串接 TDX $operatorSummary ${lineNames} LiveBoard、Shape 與車站 API。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (selectedMode == DataSourceMode.TDX_LIVE) {
                    HorizontalDivider()

                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text("TDX Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = clientSecret,
                        onValueChange = { clientSecret = it },
                        label = { Text("TDX Client Secret") },
                        singleLine = true,
                        visualTransformation = if (showSecret) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(
                                    imageVector = if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "顯示或隱藏密鑰"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onTestConnection(clientId, clientSecret) },
                            enabled = !isTestingConnection
                        ) {
                            if (isTestingConnection) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("測試 TDX 連線")
                            }
                        }
                    }

                    if (!connectionTestMessage.isNullOrBlank()) {
                        Text(
                            text = connectionTestMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (connectionTestMessage.startsWith("連線成功")) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }

                    Text(
                        text = "自動更新頻率（秒）",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 20, 30, 60).forEach { sec ->
                            FilterChip(
                                selected = pollingSeconds == sec,
                                onClick = { pollingSeconds = sec },
                                label = { Text("${sec}s") }
                            )
                        }
                    }

                    Text(
                        text = "提示：Client Secret 將透過 Android Keystore 加密保存於本機，且不參與雲端備份。可至 tdx.transportdata.tw 免費註冊取得 API 金鑰。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(selectedMode, clientId, clientSecret, pollingSeconds)
                }
            ) {
                Text("儲存套用")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
