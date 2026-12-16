package tw.sanying.mrt.data.tdx

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TdxTokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("expires_in") val expiresIn: Long = 86400
)

@Serializable
data class TdxNameType(
    @SerialName("Zh_tw") val zhTw: String = "",
    @SerialName("En") val en: String = ""
)

@Serializable
data class TdxPointType(
    @SerialName("PositionLon") val lon: Double = 0.0,
    @SerialName("PositionLat") val lat: Double = 0.0
)

/**
 * TDX 捷運即時到離站電子看板回傳結構 (/v2/Rail/Metro/LiveBoard/NTMC)
 */
@Serializable
data class TdxLiveBoardItem(
    @SerialName("LineNO") val lineNo: String? = null,
    @SerialName("LineID") val lineId: String? = null,
    @SerialName("StationID") val stationId: String = "",
    @SerialName("StationName") val stationName: TdxNameType? = null,
    @SerialName("TripHeadSign") val tripHeadSign: String? = null,
    @SerialName("DestinationStaionID") val destinationStationIdTypo: String? = null, // 部分舊版 TDX 欄位拼字兼容
    @SerialName("DestinationStationID") val destinationStationId: String? = null,
    @SerialName("DestinationStationName") val destinationStationName: TdxNameType? = null,
    @SerialName("EstimateTime") val estimateTime: Int? = null, // 單位：分鐘或秒（部分版本為分鐘，需視回傳判斷）
    @SerialName("EstimateTimeInSeconds") val estimateTimeInSeconds: Int? = null,
    @SerialName("ServiceStatus") val serviceStatus: Int? = 0,
    @SerialName("UpdateTime") val updateTime: String? = null
) {
    fun resolvedDestinationId(): String? = destinationStationId ?: destinationStationIdTypo

    /**
     * TDX Metro LiveBoard v2 的 EstimateTime 預設單位為「分鐘」（有時 v3 或特定系統帶秒數欄位）。
     * 這裡優先讀取 EstimateTimeInSeconds；否則依 TDX v2 規範將 EstimateTime（分鐘）轉為秒數。
     */
    fun resolvedEstimateSeconds(): Int? {
        if (estimateTimeInSeconds != null) return estimateTimeInSeconds
        val minutes = estimateTime ?: return null
        return minutes * 60
    }
}

/**
 * TDX 捷運路線線型回傳結構 (/v2/Rail/Metro/Shape/NTMC)
 */
@Serializable
data class TdxShapeItem(
    @SerialName("LineNo") val lineNo: String? = null,
    @SerialName("LineID") val lineId: String? = null,
    @SerialName("LineUID") val lineUid: String? = null,
    @SerialName("Geometry") val geometry: String? = null
)

/**
 * TDX 捷運車站基本資料回傳結構 (/v2/Rail/Metro/Station/NTMC)
 */
@Serializable
data class TdxStationItem(
    @SerialName("StationUID") val stationUid: String? = null,
    @SerialName("StationID") val stationId: String = "",
    @SerialName("StationName") val stationName: TdxNameType? = null,
    @SerialName("StationPosition") val stationPosition: TdxPointType? = null
)
