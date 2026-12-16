package tw.sanying.mrt.domain.model

/**
 * WGS84 地理經緯度座標。
 */
data class GeoCoordinate(
    val latitude: Double,
    val longitude: Double
)

/**
 * 三鶯線列車行駛方向。
 * - [TO_YINGTAO_FUDE]：順行（LB01 頂埔 -> LB12 鶯桃福德）
 * - [TO_DINGPU]：逆行（LB12 鶯桃福德 -> LB01 頂埔）
 */
enum class TrainDirection(
    val code: Int,
    val label: String,
    val destinationName: String,
    val destinationStationId: String
) {
    TO_YINGTAO_FUDE(
        code = 0,
        label = "往 鶯桃福德",
        destinationName = "鶯桃福德",
        destinationStationId = "LB12"
    ),
    TO_DINGPU(
        code = 1,
        label = "往 頂埔",
        destinationName = "頂埔",
        destinationStationId = "LB01"
    );

    companion object {
        fun fromDestinationOrCode(destinationStationId: String?, destinationName: String?, fallbackCode: Int = 0): TrainDirection {
            val id = destinationStationId?.uppercase().orEmpty()
            val name = destinationName.orEmpty()
            return when {
                id.contains("LB12") || name.contains("鶯桃") || name.contains("福德") -> TO_YINGTAO_FUDE
                id.contains("LB01") || name.contains("頂埔") -> TO_DINGPU
                fallbackCode == 1 -> TO_DINGPU
                else -> TO_YINGTAO_FUDE
            }
        }
    }
}

/**
 * 三鶯線車站資訊。
 */
data class Station(
    val id: String,               // 例如 LB01
    val sequence: Int,            // 0..11（LB01 為 0，LB12 為 11）
    val nameZh: String,           // 中文站名
    val subNameZh: String? = null,// 副站名（例如：恩主公醫院）
    val nameEn: String,           // 英文站名
    val district: String,         // 行政區
    val address: String,          // 參考位置
    val transferInfo: String? = null, // 轉乘資訊（板南線、臺鐵）
    val coordinate: GeoCoordinate,
    val travelSecondsToNext: Int  // 前往下一站的標準行駛時間（秒），終點站為 0
)

/**
 * 單一車站電子看板（LiveBoard）預估到站資訊。
 */
data class StationArrival(
    val stationId: String,
    val direction: TrainDirection,
    val destinationName: String,
    val estimateSeconds: Int,     // 預估到站秒數（0 表示進站中／停靠中）
    val serviceStatus: Int = 0,   // 0=正常, 1=尚未發車, 2=交管不停靠, 3=末班車已過
    val updatedAtMillis: Long
) {
    /**
     * 顯示給使用者的倒數文字。
     */
    fun formattedCountdown(): String = when {
        serviceStatus == 1 -> "尚未發車"
        serviceStatus == 3 -> "末班車已過"
        estimateSeconds <= 15 -> "進站中"
        estimateSeconds <= 45 -> "將到站"
        else -> {
            val mins = estimateSeconds / 60
            val secs = estimateSeconds % 60
            if (mins > 0) "${mins} 分 ${secs.toString().padStart(2, '0')} 秒" else "${secs} 秒"
        }
    }
}

/**
 * 渲染於 OpenStreetMap 軌道上的即時列車。
 */
data class LiveTrain(
    val id: String,
    val direction: TrainDirection,
    val coordinate: GeoCoordinate,
    val bearingDegrees: Float,          // 車頭航向角（0=正北，順時針）
    val previousStationId: String,
    val nextStationId: String,
    val nextStationName: String,
    val secondsToNextStation: Int,
    val segmentProgress: Double,        // 0.0 (前站) ~ 1.0 (下站)
    val isAtStation: Boolean,
    val trackDistanceMeters: Double     // 距離 LB01 沿軌道累積距離（供平滑內插用）
) {
    fun statusSummary(): String = if (isAtStation) {
        "停靠 $nextStationName"
    } else if (secondsToNextStation <= 20) {
        "即將抵達 $nextStationName"
    } else {
        "駛向 $nextStationName（約 ${(secondsToNextStation + 30) / 60} 分）"
    }
}

/**
 * 資料來源模式。
 */
enum class DataSourceMode {
    SIMULATED, // 開箱即用擬真動態（免金鑰）
    TDX_LIVE   // 串接交通部 TDX 即時動態 API
}

/**
 * OpenStreetMap 底圖顯示風格（均免 API Key）。
 */
enum class MapTileStyle(val displayName: String) {
    STANDARD("標準街道"),
    DARK_MUTED("深色夜間")
}

/**
 * 一次完整資料同步回傳的快照。
 */
data class TransitSnapshot(
    val stations: List<Station>,
    val trackPolyline: List<GeoCoordinate>,
    val arrivalsByStation: Map<String, List<StationArrival>>,
    val trains: List<LiveTrain>,
    val updatedAtMillis: Long,
    val sourceMode: DataSourceMode,
    val warningMessage: String? = null
)
