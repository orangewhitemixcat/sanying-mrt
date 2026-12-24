package tw.sanying.mrt.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.MapTileStyle
import tw.sanying.mrt.ui.components.LineScheduleList
import tw.sanying.mrt.ui.components.SettingsDialog
import tw.sanying.mrt.ui.components.StationDetailCard
import tw.sanying.mrt.ui.components.TrainDetailCard
import tw.sanying.mrt.ui.map.OsmTrainMap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MainScreen(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val primaryLine = uiState.primaryLine
    val linesById = remember(uiState.lines) { uiState.linesById }

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
        if (granted) {
            viewModel.centerOnUserLocation()
        }
    }

    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.TAIWAN) }
    val updatedLabel = if (uiState.lastUpdatedMillis > 0L) {
        timeFormatter.format(Date(uiState.lastUpdatedMillis))
    } else {
        "--:--:--"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. 主要內容區：OpenStreetMap 即時地圖 或 全線車站列表
        if (uiState.activeTab == MainTab.MAP) {
            OsmTrainMap(
                lines = uiState.lines,
                stations = uiState.stations,
                tracks = uiState.tracks,
                trains = uiState.trains,
                selectedStationId = uiState.selectedStationId,
                favoriteStationIds = uiState.preferences.favoriteStationIds,
                mapTileStyle = uiState.preferences.mapTileStyle,
                hasLocationPermission = hasLocationPermission,
                cameraCommand = uiState.cameraCommand,
                onStationClick = { station -> viewModel.selectStation(station) },
                onTrainClick = { train -> viewModel.selectTrain(train) },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            LineScheduleList(
                linesById = linesById,
                stations = uiState.stations,
                arrivalsByStation = uiState.arrivalsByStation,
                trains = uiState.trains,
                favoriteStationIds = uiState.preferences.favoriteStationIds,
                onStationClick = { station -> viewModel.selectStation(station, switchToMap = true) },
                onToggleFavorite = { stationId -> viewModel.toggleFavoriteStation(stationId) },
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .padding(top = 74.dp)
            )
        }

        // 2. 頂部浮動標題與狀態列
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .align(Alignment.TopCenter),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 路線識別徽章（依設定動態呈現）
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(primaryLine.colorHex)
                    ) {
                        Text(
                            text = primaryLine.lineId,
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${primaryLine.nameZh}即時動態",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            ModeChip(mode = uiState.preferences.dataSourceMode)
                        }
                        Text(
                            text = "線上 ${uiState.trains.size} 班列車 · 更新 $updatedLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // 切換地圖 / 路線列表
                    IconButton(
                        onClick = {
                            val next = if (uiState.activeTab == MainTab.MAP) MainTab.LINE_LIST else MainTab.MAP
                            viewModel.selectTab(next)
                        }
                    ) {
                        Icon(
                            imageVector = if (uiState.activeTab == MainTab.MAP) {
                                Icons.Filled.FormatListBulleted
                            } else {
                                Icons.Filled.Map
                            },
                            contentDescription = "切換地圖與車站清單"
                        )
                    }

                    // 開啟 TDX / 資料來源設定
                    IconButton(onClick = { viewModel.openSettings() }) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "設定"
                        )
                    }
                }
            }

            // 地圖模式下顯示方向圖例（依路線設定動態呈現）
            if (uiState.activeTab == MainTab.MAP) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shadowElevation = 3.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LegendDot(
                                color = Color(primaryLine.forwardColorHex),
                                label = primaryLine.forwardLabel.replace(" ", "")
                            )
                            LegendDot(
                                color = Color(primaryLine.reverseColorHex),
                                label = primaryLine.reverseLabel.replace(" ", "")
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                    ) {
                        Text(
                            text = "© OpenStreetMap",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // 若有警告或 TDX 連線提示則顯示橫幅
            if (!uiState.warningMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFFFF3CD),
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = Color(0xFF997404),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = uiState.warningMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF664D03)
                        )
                    }
                }
            }
        }

        // 3. 地圖右側浮動快捷按鈕
        if (uiState.activeTab == MainTab.MAP) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = { viewModel.fitWholeLine() },
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    Icon(Icons.Filled.CenterFocusStrong, contentDescription = "全線總覽")
                }

                SmallFloatingActionButton(
                    onClick = { viewModel.toggleMapTileStyle() },
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    Icon(
                        imageVector = if (uiState.preferences.mapTileStyle == MapTileStyle.STANDARD) {
                            Icons.Filled.DarkMode
                        } else {
                            Icons.Filled.LightMode
                        },
                        contentDescription = "切換底圖風格"
                    )
                }

                SmallFloatingActionButton(
                    onClick = {
                        if (hasLocationPermission) {
                            viewModel.centerOnUserLocation()
                        } else {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    Icon(Icons.Filled.MyLocation, contentDescription = "我的位置")
                }

                SmallFloatingActionButton(
                    onClick = { viewModel.refreshNow() },
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                ) {
                    if (uiState.isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Filled.Refresh, contentDescription = "立即更新")
                    }
                }
            }
        }

        // 4. 底部車站電子看板 / 列車即時狀態卡片
        val selectedStation = uiState.selectedStation
        val selectedTrain = uiState.selectedTrain

        AnimatedVisibility(
            visible = uiState.activeTab == MainTab.MAP && (selectedStation != null || selectedTrain != null),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 16.dp)
        ) {
            when {
                selectedStation != null -> {
                    val stationLine = linesById[selectedStation.lineId] ?: primaryLine
                    StationDetailCard(
                        line = stationLine,
                        station = selectedStation,
                        arrivals = uiState.arrivalsByStation[selectedStation.id].orEmpty(),
                        isFavorite = selectedStation.id in uiState.preferences.favoriteStationIds,
                        onToggleFavorite = { viewModel.toggleFavoriteStation(selectedStation.id) },
                        onDismiss = { viewModel.clearSelection() }
                    )
                }
                selectedTrain != null -> {
                    val trainLine = linesById[selectedTrain.lineId] ?: primaryLine
                    TrainDetailCard(
                        line = trainLine,
                        train = selectedTrain,
                        onJumpToNextStation = {
                            uiState.stations.firstOrNull { it.id == selectedTrain.nextStationId }
                                ?.let { viewModel.selectStation(it) }
                        },
                        onDismiss = { viewModel.clearSelection() }
                    )
                }
            }
        }
    }

    // 5. 設定對話框
    if (uiState.showSettingsDialog) {
        SettingsDialog(
            lines = uiState.lines,
            preferences = uiState.preferences,
            isTestingConnection = uiState.isTestingConnection,
            connectionTestMessage = uiState.connectionTestMessage,
            onTestConnection = { id, secret -> viewModel.testTdxConnection(id, secret) },
            onSave = { mode, id, secret, interval ->
                viewModel.saveSettings(mode, id, secret, interval)
            },
            onDismiss = { viewModel.closeSettings() }
        )
    }
}

@Composable
private fun ModeChip(mode: DataSourceMode) {
    val isLive = mode == DataSourceMode.TDX_LIVE
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (isLive) Color(0xFFD1FAE5) else Color(0xFFE0F2FE)
    ) {
        Text(
            text = if (isLive) "TDX 即時" else "模擬模式",
            style = MaterialTheme.typography.labelSmall,
            color = if (isLive) Color(0xFF065F46) else Color(0xFF0369A1),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium
        )
    }
}
