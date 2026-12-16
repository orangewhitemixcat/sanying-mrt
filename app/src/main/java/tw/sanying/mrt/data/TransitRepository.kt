package tw.sanying.mrt.data

import tw.sanying.mrt.data.tdx.TdxApiClient
import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.TrainPositionInterpolator
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.TransitSnapshot

/**
 * 整合模擬即時資料與交通部 TDX 真實 API 的資料儲存庫。
 */
class TransitRepository(
    private val tdxApiClient: TdxApiClient = TdxApiClient(),
    private val simulatedProvider: SimulatedTransitProvider = SimulatedTransitProvider()
) {
    // 快取從 TDX 取得的高精度靜態軌道與車站座標（不需每次輪詢重抓）
    private var cachedTdxStations: List<Station>? = null
    private var cachedTdxTrack: List<GeoCoordinate>? = null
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
            // 首次進入 TDX 模式時順便拉取官方車站座標與高精細路線折線（失敗則保留內建圖資）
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

            val arrivals = tdxApiClient.fetchLiveBoard(clientId, clientSecret)
            val trains = TrainPositionInterpolator.inferTrainsFromLiveBoard(
                stations = stations,
                trackGeometry = geometry,
                arrivalsByStation = arrivals
            )

            val warning = if (arrivals.isEmpty()) {
                "TDX 目前回傳 0 筆三鶯線即時看板資料（可能為非營運時段或平臺維護中）。"
            } else null

            TransitSnapshot(
                stations = stations,
                trackPolyline = geometry.points,
                arrivalsByStation = arrivals,
                trains = trains,
                updatedAtMillis = System.currentTimeMillis(),
                sourceMode = DataSourceMode.TDX_LIVE,
                warningMessage = warning
            )
        } catch (e: Exception) {
            // 發生網路或驗證錯誤時，提供友善錯誤說明而非崩潰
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
