package tw.sanying.mrt.data

import tw.sanying.mrt.data.tdx.TdxApiClient
import tw.sanying.mrt.data.tdx.TdxStationTimeTableItem
import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.TrainPositionInterpolator
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.LineTrack
import tw.sanying.mrt.domain.model.MrtLineConfig
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TransitSnapshot

/**
 * 整合模擬即時資料與交通部 TDX 真實 API 的資料儲存庫。
 *
 * - 模擬模式：直接重用 [SimulatedTransitProvider.trackGeometry]，避免每秒重複建立幾何投影物件。
 * - TDX 模式：自動下載並快取官方車站座標、站間行駛秒數、高精度軌道與 [TrackGeometry]；
 *   優先採用 TDX LiveBoard，若無即時看板則降級使用官方平／假日 StationTimeTable 即時推估。
 */
class TransitRepository(
    private val lineConfig: MrtLineConfig = SanyingStaticData.lineConfig,
    private val fallbackStations: List<Station> = SanyingStaticData.stations,
    private val fallbackTrackPolyline: List<GeoCoordinate> = SanyingStaticData.fallbackTrackPolyline,
    private val tdxApiClient: TdxApiClient = TdxApiClient(),
    private val simulatedProvider: SimulatedTransitProvider = SimulatedTransitProvider(
        lineConfig = lineConfig,
        stations = fallbackStations,
        trackPolyline = fallbackTrackPolyline
    )
) {
    private var cachedTdxStations: List<Station>? = null
    private var cachedTdxTrack: List<GeoCoordinate>? = null
    private var cachedTdxGeometry: TrackGeometry? = null
    private var cachedTdxTimeTables: List<TdxStationTimeTableItem>? = null

    private var activeGeometriesByLine: Map<String, TrackGeometry> = mapOf(
        lineConfig.lineId to simulatedProvider.trackGeometry
    )

    fun currentTrackGeometries(): Map<String, TrackGeometry> = activeGeometriesByLine

    suspend fun fetchSnapshot(prefs: UserPreferences): TransitSnapshot {
        if (prefs.dataSourceMode == DataSourceMode.SIMULATED) {
            if (activeGeometriesByLine[lineConfig.lineId] !== simulatedProvider.trackGeometry) {
                activeGeometriesByLine = mapOf(lineConfig.lineId to simulatedProvider.trackGeometry)
            }
            return simulatedProvider.generateSnapshot()
        }

        val clientId = prefs.tdxClientId.trim()
        val clientSecret = prefs.tdxClientSecret.trim()
        if (clientId.isBlank() || clientSecret.isBlank()) {
            val fallback = simulatedProvider.generateSnapshot()
            return fallback.copy(
                warningMessage = "尚未輸入 TDX Client ID / Secret，目前暫以模擬動態顯示；請點右上角設定填入。"
            )
        }

        return try {
            val stations = cachedTdxStations ?: runCatching {
                tdxApiClient.fetchMergedStations(
                    clientId = clientId,
                    clientSecret = clientSecret,
                    line = lineConfig,
                    fallbackStations = fallbackStations
                )
            }.getOrDefault(fallbackStations).also {
                cachedTdxStations = it
                cachedTdxGeometry = null
            }

            val track = cachedTdxTrack ?: runCatching {
                tdxApiClient.fetchLineShape(clientId, clientSecret, lineConfig)
            }.getOrDefault(emptyList()).takeIf { it.size >= 10 }
                ?.also {
                    cachedTdxTrack = it
                    cachedTdxGeometry = null
                }
                ?: fallbackTrackPolyline

            val geometry = cachedTdxGeometry ?: TrackGeometry(track, stations).also {
                cachedTdxGeometry = it
            }
            activeGeometriesByLine = mapOf(lineConfig.lineId to geometry)

            val liveArrivals = tdxApiClient.fetchLiveBoard(clientId, clientSecret, lineConfig)
            val now = System.currentTimeMillis()

            val (effectiveArrivals, infoMessage) = if (liveArrivals.isNotEmpty()) {
                liveArrivals to null
            } else {
                val tables = cachedTdxTimeTables ?: runCatching {
                    tdxApiClient.fetchStationTimeTables(clientId, clientSecret, lineConfig)
                }.getOrDefault(emptyList()).also {
                    if (it.isNotEmpty()) cachedTdxTimeTables = it
                }

                if (tables.isNotEmpty()) {
                    val computed = TdxApiClient.computeArrivalsFromTimetables(tables, lineConfig, now)
                    val isAfterHours = computed.values.flatten().all { it.serviceStatus == 3 }
                    val msg = if (isAfterHours) {
                        "目前為非營運時段（末班車已過），已連線 TDX 官方時刻表與高精度軌道。"
                    } else {
                        "TDX 尚未開放${lineConfig.nameZh}即時看板，已自動改用 TDX 官方時刻表與高精度軌道即時推估。"
                    }
                    computed to msg
                } else {
                    emptyMap<String, List<StationArrival>>() to
                        "TDX 目前回傳 0 筆${lineConfig.nameZh}班次資料（可能為平臺維護中）。"
                }
            }

            val trains = TrainPositionInterpolator.inferTrainsFromLiveBoard(
                line = lineConfig,
                stations = stations,
                trackGeometry = geometry,
                arrivalsByStation = effectiveArrivals
            )

            TransitSnapshot(
                lines = listOf(lineConfig),
                stations = stations,
                tracks = listOf(LineTrack(lineConfig, geometry.points)),
                arrivalsByStation = effectiveArrivals,
                trains = trains,
                updatedAtMillis = now,
                sourceMode = DataSourceMode.TDX_LIVE,
                warningMessage = infoMessage
            )
        } catch (e: Exception) {
            TransitSnapshot(
                lines = listOf(lineConfig),
                stations = cachedTdxStations ?: fallbackStations,
                tracks = listOf(LineTrack(lineConfig, cachedTdxTrack ?: fallbackTrackPolyline)),
                arrivalsByStation = emptyMap(),
                trains = emptyList(),
                updatedAtMillis = System.currentTimeMillis(),
                sourceMode = DataSourceMode.TDX_LIVE,
                warningMessage = "TDX 連線失敗：${e.message ?: "請檢查網路或金鑰設定"}"
            )
        }
    }

    suspend fun testTdxConnection(clientId: String, clientSecret: String): Result<String> {
        return tdxApiClient.testConnection(clientId, clientSecret, lineConfig)
    }
}
