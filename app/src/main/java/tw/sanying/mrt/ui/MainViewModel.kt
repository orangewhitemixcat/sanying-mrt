package tw.sanying.mrt.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tw.sanying.mrt.data.SanyingStaticData
import tw.sanying.mrt.data.TransitRepository
import tw.sanying.mrt.data.UserPreferences
import tw.sanying.mrt.data.UserPreferencesRepository
import tw.sanying.mrt.domain.TrainPositionInterpolator
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.LineTrack
import tw.sanying.mrt.domain.model.LiveTrain
import tw.sanying.mrt.domain.model.MapTileStyle
import tw.sanying.mrt.domain.model.MrtLineConfig
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TransitSnapshot
import tw.sanying.mrt.ui.map.MapCameraCommand

enum class MainTab {
    MAP,
    LINE_LIST
}

data class MainUiState(
    val lines: List<MrtLineConfig> = listOf(SanyingStaticData.lineConfig),
    val stations: List<Station> = SanyingStaticData.stations,
    val tracks: List<LineTrack> = listOf(
        LineTrack(SanyingStaticData.lineConfig, SanyingStaticData.fallbackTrackPolyline)
    ),
    val arrivalsByStation: Map<String, List<StationArrival>> = emptyMap(),
    val trains: List<LiveTrain> = emptyList(),
    val selectedStationId: String? = null,
    val selectedTrain: LiveTrain? = null,
    val activeTab: MainTab = MainTab.MAP,
    val preferences: UserPreferences = UserPreferences(),
    val isRefreshing: Boolean = false,
    val lastUpdatedMillis: Long = 0L,
    val warningMessage: String? = null,
    val showSettingsDialog: Boolean = false,
    val isTestingConnection: Boolean = false,
    val connectionTestMessage: String? = null,
    val cameraCommand: Pair<Long, MapCameraCommand>? = null
) {
    val primaryLine: MrtLineConfig
        get() = lines.firstOrNull() ?: SanyingStaticData.lineConfig

    val linesById: Map<String, MrtLineConfig>
        get() = lines.associateBy { it.lineId }

    val selectedStation: Station?
        get() = stations.firstOrNull { it.id == selectedStationId }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsRepo = UserPreferencesRepository(application.applicationContext)
    private val transitRepo = TransitRepository()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var animationJob: Job? = null

    init {
        observePreferences()
        startSmoothTickLoop()
    }

    private fun observePreferences() {
        viewModelScope.launch {
            prefsRepo.preferencesFlow.collect { prefs ->
                val previousPrefs = _uiState.value.preferences
                _uiState.update { it.copy(preferences = prefs) }

                val shouldRestartPolling = pollingJob == null ||
                    previousPrefs.dataSourceMode != prefs.dataSourceMode ||
                    previousPrefs.tdxClientId != prefs.tdxClientId ||
                    previousPrefs.tdxClientSecret != prefs.tdxClientSecret ||
                    previousPrefs.pollingIntervalSeconds != prefs.pollingIntervalSeconds

                if (shouldRestartPolling) {
                    restartPollingLoop(prefs)
                }
            }
        }
    }

    private fun restartPollingLoop(prefs: UserPreferences) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                refreshNowInternal(prefs)
                val intervalMs = if (prefs.dataSourceMode == DataSourceMode.SIMULATED) {
                    // 模擬模式由平滑幀迴圈每秒更新，這裡每 15 秒同步檢查即可
                    15_000L
                } else {
                    prefs.pollingIntervalSeconds * 1000L
                }
                delay(intervalMs)
            }
        }
    }

    /**
     * 每秒平滑更新迴圈：
     * - 模擬模式：重用快取軌道幾何即時重算物理位置與各站倒數秒數
     * - TDX 即時模式：在兩次 API 輪詢之間沿各線軌道折線順暢推進列車並倒數秒數
     */
    private fun startSmoothTickLoop() {
        animationJob?.cancel()
        animationJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                val current = _uiState.value
                if (current.preferences.dataSourceMode == DataSourceMode.SIMULATED) {
                    val snapshot = transitRepo.fetchSnapshot(current.preferences)
                    applySnapshot(snapshot, keepSelection = true)
                } else if (current.trains.isNotEmpty()) {
                    val geometriesByLine = transitRepo.currentTrackGeometries()
                    val advancedTrains = TrainPositionInterpolator.advanceTrainsSmoothly(
                        trains = current.trains,
                        stations = current.stations,
                        geometriesByLine = geometriesByLine,
                        deltaSeconds = 1.0
                    )
                    val tickedArrivals = current.arrivalsByStation.mapValues { (_, list) ->
                        list.map { item ->
                            if (item.serviceStatus == 0 && item.estimateSeconds > 0) {
                                item.copy(estimateSeconds = (item.estimateSeconds - 1).coerceAtLeast(0))
                            } else item
                        }
                    }
                    val updatedSelectedTrain = current.selectedTrain?.let { sel ->
                        advancedTrains.firstOrNull { it.id == sel.id }
                    }
                    _uiState.update {
                        it.copy(
                            trains = advancedTrains,
                            arrivalsByStation = tickedArrivals,
                            selectedTrain = updatedSelectedTrain
                        )
                    }
                }
            }
        }
    }

    fun refreshNow() {
        viewModelScope.launch {
            refreshNowInternal(_uiState.value.preferences)
        }
    }

    private suspend fun refreshNowInternal(prefs: UserPreferences) {
        _uiState.update { it.copy(isRefreshing = true) }
        val snapshot = transitRepo.fetchSnapshot(prefs)
        applySnapshot(snapshot, keepSelection = true)
        _uiState.update { it.copy(isRefreshing = false) }
    }

    private fun applySnapshot(
        snapshot: TransitSnapshot,
        keepSelection: Boolean
    ) {
        _uiState.update { current ->
            val nextSelectedTrain = if (keepSelection) {
                current.selectedTrain?.let { sel -> snapshot.trains.firstOrNull { it.id == sel.id } }
            } else null
            current.copy(
                lines = snapshot.lines,
                stations = snapshot.stations,
                tracks = snapshot.tracks,
                arrivalsByStation = snapshot.arrivalsByStation,
                trains = snapshot.trains,
                lastUpdatedMillis = snapshot.updatedAtMillis,
                warningMessage = snapshot.warningMessage,
                selectedTrain = nextSelectedTrain
            )
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectStation(station: Station, switchToMap: Boolean = false) {
        _uiState.update {
            it.copy(
                selectedStationId = station.id,
                selectedTrain = null,
                activeTab = if (switchToMap) MainTab.MAP else it.activeTab,
                cameraCommand = System.nanoTime() to MapCameraCommand.FocusCoordinate(station.coordinate)
            )
        }
    }

    fun selectTrain(train: LiveTrain) {
        _uiState.update {
            it.copy(
                selectedTrain = train,
                selectedStationId = null,
                cameraCommand = System.nanoTime() to MapCameraCommand.FocusCoordinate(train.coordinate, zoom = 15.0)
            )
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedStationId = null, selectedTrain = null) }
    }

    fun fitWholeLine() {
        _uiState.update {
            it.copy(cameraCommand = System.nanoTime() to MapCameraCommand.FitWholeLine)
        }
    }

    fun centerOnUserLocation() {
        _uiState.update {
            it.copy(cameraCommand = System.nanoTime() to MapCameraCommand.CenterOnUser)
        }
    }

    fun toggleMapTileStyle() {
        val next = if (_uiState.value.preferences.mapTileStyle == MapTileStyle.STANDARD) {
            MapTileStyle.DARK_MUTED
        } else {
            MapTileStyle.STANDARD
        }
        viewModelScope.launch {
            prefsRepo.setMapTileStyle(next)
        }
    }

    fun toggleFavoriteStation(stationId: String) {
        viewModelScope.launch {
            prefsRepo.toggleFavoriteStation(stationId)
        }
    }

    fun openSettings() {
        _uiState.update { it.copy(showSettingsDialog = true, connectionTestMessage = null) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettingsDialog = false, connectionTestMessage = null) }
    }

    fun saveSettings(
        mode: DataSourceMode,
        clientId: String,
        clientSecret: String,
        pollingIntervalSeconds: Int
    ) {
        viewModelScope.launch {
            prefsRepo.saveSettings(mode, clientId, clientSecret, pollingIntervalSeconds)
            _uiState.update { it.copy(showSettingsDialog = false, connectionTestMessage = null) }
        }
    }

    fun testTdxConnection(clientId: String, clientSecret: String) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            _uiState.update { it.copy(connectionTestMessage = "請先填入 Client ID 與 Client Secret。") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingConnection = true, connectionTestMessage = null) }
            val result = transitRepo.testTdxConnection(clientId, clientSecret)
            _uiState.update {
                it.copy(
                    isTestingConnection = false,
                    connectionTestMessage = result.fold(
                        onSuccess = { msg -> msg },
                        onFailure = { err -> "測試失敗：${err.message ?: "請檢查金鑰與網路狀態"}" }
                    )
                )
            }
        }
    }
}
