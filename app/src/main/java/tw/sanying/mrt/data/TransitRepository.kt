package tw.sanying.mrt.data

import tw.sanying.mrt.data.tdx.TdxApiClient
import tw.sanying.mrt.data.tdx.TdxStationTimeTableItem
import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.TrainPositionInterpolator
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.TransitSnapshot

/**
 * 整合模擬即時資料與交通部 TDX 真實 API 的資料儲存庫。
 *
 * 在 TDX 模式下：
 * 1. 自動下載快取官方車站精確座標、站間行駛秒數與 749 點高精度軌道折線。
 * 2. 優先採用 TDX LiveBoard 即時電子看板；若 TDX 尚未釋出三鶯線 LB 即時看板，
 *    自動以同一組 TDX 金鑰下載官方平／假日 StationTimeTable 即時推估此刻運行班次與列車位置。
 */
class TransitRepository(
    private val tdxApiClient: TdxApiClient = TdxApiClient(),
    private val simulatedProvider: SimulatedTransitProvider = SimulatedTransitProvider()
) {
    private var cachedTdxStations: List<Station>? = null
    private var cachedTdxTrack: List<GeoCoordinate>? = null
    private var cachedTdxTimeTables: List<TdxStationTimeTableItem>? = null
    private var cachedTrackGeometry: TrackGeometry = TrackGeometry(
        SanyingStaticData.fallbackTrackPolyline,
        SanyingStaticData.stations
    )

    fun currentTrackGeometry(): TrackGeometry = cachedTrackGeometry

    suspend fun fetchSnapshot(prefs: UserPreferences): TransitSnapshot {
        if (prefs.dataSourceMode == DataSourceMode.SIMULATED) {
            cachedTrackGeometry = TrackGeometry(
                SanyingStaticData.fallbackTrackPolyline,
                SanyingStaticData.stations
            )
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
                tdxApiClient.fetchMergedStations(clientId, clientSecret)
            }.getOrDefault(SanyingStaticData.stations).also {
                cachedTdxStations = it
            }

            val track = cachedTdxTrack ?: runCatching {
                tdxApiClient.fetchLineShape(clientId, clientSecret)
            }.getOrDefault(emptyList()).takeIf { it.size >= 10 }
                ?.also { cachedTdxTrack = it }
                ?: SanyingStaticData.fallbackTrackPolyline

            val geometry = TrackGeometry(track, stations)
            cachedTrackGeometry = geometry

            val liveArrivals = tdxApiClient.fetchLiveBoard(clientId, clientSecret)
            val now = System.currentTimeMillis()

            val (effectiveArrivals, infoMessage) = if (liveArrivals.isNotEmpty()) {
                liveArrivals to null
            } else {
                // TDX 目前 LiveBoard/NTMC 僅含環狀線，自動降級使用 TDX 官方三鶯線時刻表即時推估
                val tables = cachedTdxTimeTables ?: runCatching {
                    tdxApiClient.fetchStationTimeTables(clientId, clientSecret)
                }.getOrDefault(emptyList()).also {
                    if (it.isNotEmpty()) cachedTdxTimeTables = it
                }

                if (tables.isNotEmpty()) {
                    val computed = TdxApiClient.computeArrivalsFromTimetables(tables, now)
                    val isAfterHours = computed.values.flatten().all { it.serviceStatus == 3 }
                    val msg = if (isAfterHours) {
                        "目前為非營運時段（末班車已過），已連線 TDX 官方時刻表與高精度軌道。"
                    } else {
                        "TDX 尚未開放三鶯線即時看板，已自動改用 TDX 官方時刻表與高精度軌道即時推估。"
                    }
                    computed to msg
                } else {
                    emptyMap<String, List<tw.sanying.mrt.domain.model.StationArrival>>() to
                        "TDX 目前回傳 0 筆三鶯線班次資料（可能為平臺維護中）。"
                }
            }

            val trains = TrainPositionInterpolator.inferTrainsFromLiveBoard(
                stations = stations,
                trackGeometry = geometry,
                arrivalsByStation = effectiveArrivals
            )

            TransitSnapshot(
                stations = stations,
                trackPolyline = geometry.points,
                arrivalsByStation = effectiveArrivals,
                trains = trains,
                updatedAtMillis = now,
                sourceMode = DataSourceMode.TDX_LIVE,
                warningMessage = infoMessage
            )
        } catch (e: Exception) {
            TransitSnapshot(
                stations = cachedTdxStations ?: SanyingStaticData.stations,
                trackPolyline = cachedTdxTrack ?: SanyingStaticData.fallbackTrackPolyline,
                arrivalsByStation = emptyMap(),
                trains = emptyList(),
                updatedAtMillis = System.currentTimeMillis(),
                sourceMode = DataSourceMode.TDX_LIVE,
                warningMessage = "TDX 連線失敗：${e.message ?: "請檢查網路或金鑰設定"}"
            )
        }
    }

    suspend fun testTdxConnection(clientId: String, clientSecret: String): Result<String> {
        return tdxApiClient.testConnection(clientId, clientSecret)
    }
}
