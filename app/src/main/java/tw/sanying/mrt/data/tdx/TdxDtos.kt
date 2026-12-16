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
    @SerialName("DestinationStaionID") val destinationStationIdTypo: String? = null, // TDX 欄位拼字相容
    @SerialName("DestinationStationID") val destinationStationId: String? = null,
    @SerialName("DestinationStationName") val destinationStationName: TdxNameType? = null,
    @SerialName("EstimateTime") val estimateTime: Int? = null,
    @SerialName("EstimateTimeInSeconds") val estimateTimeInSeconds: Int? = null,
    @SerialName("ServiceStatus") val serviceStatus: Int? = 0,
    @SerialName("UpdateTime") val updateTime: String? = null
) {
    fun resolvedDestinationId(): String? = destinationStationId ?: destinationStationIdTypo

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

/**
 * TDX 捷運站間運行時間回傳結構 (/v2/Rail/Metro/S2STravelTime/NTMC)
 */
@Serializable
data class TdxS2STravelTimeItem(
    @SerialName("LineID") val lineId: String? = null,
    @SerialName("TravelTimes") val travelTimes: List<TdxTravelSegment> = emptyList()
)

@Serializable
data class TdxTravelSegment(
    @SerialName("FromStationID") val fromStationId: String = "",
    @SerialName("ToStationID") val toStationId: String = "",
    @SerialName("RunTime") val runTime: Int = 0,
    @SerialName("StopTime") val stopTime: Int = 25
)

/**
 * TDX 捷運車站時刻表回傳結構 (/v2/Rail/Metro/StationTimeTable/NTMC)
 * 作為三鶯線 LiveBoard 尚未開通前的官方即時班表推估來源。
 */
@Serializable
data class TdxStationTimeTableItem(
    @SerialName("LineID") val lineId: String? = null,
    @SerialName("StationID") val stationId: String = "",
    @SerialName("DestinationStaionID") val destinationStationIdTypo: String? = null,
    @SerialName("DestinationStationID") val destinationStationId: String? = null,
    @SerialName("DestinationStationName") val destinationStationName: TdxNameType? = null,
    @SerialName("ServiceDay") val serviceDay: TdxServiceDay? = null,
    @SerialName("Timetables") val timetables: List<TdxTimetableEntry> = emptyList()
) {
    fun resolvedDestinationId(): String? = destinationStationId ?: destinationStationIdTypo
}

@Serializable
data class TdxServiceDay(
    @SerialName("ServiceTag") val serviceTag: String? = null,
    @SerialName("Monday") val monday: Boolean = false,
    @SerialName("Tuesday") val tuesday: Boolean = false,
    @SerialName("Wednesday") val wednesday: Boolean = false,
    @SerialName("Thursday") val thursday: Boolean = false,
    @SerialName("Friday") val friday: Boolean = false,
    @SerialName("Saturday") val saturday: Boolean = false,
    @SerialName("Sunday") val sunday: Boolean = false
)

@Serializable
data class TdxTimetableEntry(
    @SerialName("Sequence") val sequence: Int = 0,
    @SerialName("ArrivalTime") val arrivalTime: String? = null,
    @SerialName("DepartureTime") val departureTime: String? = null
)
