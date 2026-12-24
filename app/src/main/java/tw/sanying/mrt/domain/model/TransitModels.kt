package tw.sanying.mrt.domain.model

/**
 * WGS84 地理經緯度座標。
 */
data class GeoCoordinate(
    val latitude: Double,
    val longitude: Double
)

/**
 * 通用捷運列車行駛方向（與單一路線解耦）：
 * - [FORWARD]：順行（依站序遞增，例如 LB01 -> LB12）
 * - [REVERSE]：逆行（依站序遞減，例如 LB12 -> LB01）
 */
enum class TrainDirection(val code: Int) {
    FORWARD(code = 0),
    REVERSE(code = 1)
}

/**
 * 捷運路線設定與視覺識別，將路線中繼資料與核心演算法／UI 解耦，便於日後擴充多條路線。
 */
data class MrtLineConfig(
    val lineId: String,                 // 例如 "LB"
    val operatorCode: String,           // 例如 "NTMC"
    val lineUid: String,                // 例如 "NTMC-LB"
    val nameZh: String,                 // 例如 "三鶯線"
    val colorHex: Int,                  // 路線主色 ARGB
    val darkColorHex: Int,              // 深色強調色 ARGB
    val forwardColorHex: Int,           // 順行列車標記色 ARGB
    val reverseColorHex: Int,           // 逆行列車標記色 ARGB
    val forwardTerminalId: String,      // 順行終點站 ID（例如 "LB12"）
    val forwardTerminalName: String,    // 順行終點站名（例如 "鶯桃福德"）
    val forwardLabel: String,           // 順行完整標籤（例如 "往 鶯桃福德"）
    val forwardShortLabel: String,      // 順行簡短標籤（例如 "往福德"）
    val reverseTerminalId: String,      // 逆行終點站 ID（例如 "LB01"）
    val reverseTerminalName: String,    // 逆行終點站名（例如 "頂埔"）
    val reverseLabel: String,           // 逆行完整標籤（例如 "往 頂埔"）
    val reverseShortLabel: String,      // 逆行簡短標籤（例如 "往頂埔"）
    val defaultCenter: GeoCoordinate,
    val defaultZoom: Double
) {
    fun directionLabel(direction: TrainDirection): String =
        if (direction == TrainDirection.FORWARD) forwardLabel else reverseLabel

    fun directionShortLabel(direction: TrainDirection): String =
        if (direction == TrainDirection.FORWARD) forwardShortLabel else reverseShortLabel

    fun terminalId(direction: TrainDirection): String =
        if (direction == TrainDirection.FORWARD) forwardTerminalId else reverseTerminalId

    fun terminalName(direction: TrainDirection): String =
        if (direction == TrainDirection.FORWARD) forwardTerminalName else reverseTerminalName

    fun directionColorHex(direction: TrainDirection): Int =
        if (direction == TrainDirection.FORWARD) forwardColorHex else reverseColorHex

    /**
     * 依據本站站號、目的地站號與目的地名稱推斷行駛方向（支援區間車以站號大小判斷方向）。
     */
    fun resolveDirection(
        stationId: String? = null,
        destinationStationId: String?,
        destinationName: String?,
        fallbackCode: Int = TrainDirection.FORWARD.code
    ): TrainDirection {
        val destId = destinationStationId?.trim()?.uppercase().orEmpty()
        val destName = destinationName?.trim().orEmpty()

        if (destId.isNotBlank()) {
            if (destId == forwardTerminalId.uppercase()) return TrainDirection.FORWARD
            if (destId == reverseTerminalId.uppercase()) return TrainDirection.REVERSE
        }

        val stationNum = extractStationNumber(stationId)
        val destNum = extractStationNumber(destId)
        if (stationNum != null && destNum != null && stationNum != destNum) {
            return if (destNum > stationNum) TrainDirection.FORWARD else TrainDirection.REVERSE
        }

        if (destName.isNotBlank()) {
            if (destName.contains(forwardTerminalName)) return TrainDirection.FORWARD
            if (destName.contains(reverseTerminalName)) return TrainDirection.REVERSE
        }

        return if (fallbackCode == TrainDirection.REVERSE.code) {
            TrainDirection.REVERSE
        } else {
            TrainDirection.FORWARD
        }
    }

    companion object {
        private val STATION_NUM_REGEX = Regex("(\\d+)")

        internal fun extractStationNumber(stationId: String?): Int? {
            if (stationId.isNullOrBlank()) return null
            return STATION_NUM_REGEX.find(stationId)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
    }
}

/**
 * 單一路線的軌道折線圖層。
 */
data class LineTrack(
    val line: MrtLineConfig,
    val polyline: List<GeoCoordinate>
)

/**
 * 捷運車站資訊。
 */
data class Station(
    val id: String,               // 例如 LB01
    val lineId: String,           // 所屬路線代碼（例如 LB）
    val sequence: Int,            // 0..N-1（依順行站序遞增）
    val nameZh: String,           // 中文站名
    val subNameZh: String? = null,// 副站名（例如：恩主公醫院）
    val nameEn: String,           // 英文站名
    val district: String,         // 行政區
    val address: String,          // 參考位置
    val transferInfo: String? = null, // 轉乘資訊（板南線、臺鐵）
    val coordinate: GeoCoordinate,
    val travelSecondsToNext: Int  // 前往下一順行站的標準行駛時間（秒），終點站為 0
)

/**
 * 單一車站電子看板（LiveBoard）預估到站資訊。
 */
data class StationArrival(
    val stationId: String,
    val lineId: String,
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
    val lineId: String,
    val direction: TrainDirection,
    val destinationName: String,
    val coordinate: GeoCoordinate,
    val bearingDegrees: Float,          // 車頭航向角（0=正北，順時針）
    val previousStationId: String,
    val nextStationId: String,
    val nextStationName: String,
    val secondsToNextStation: Int,
    val segmentProgress: Double,        // 0.0 (前站) ~ 1.0 (下站)
    val isAtStation: Boolean,
    val trackDistanceMeters: Double     // 距離路線起點站沿軌道累積距離（供平滑內插用）
) {
    fun directionLabel(): String = "往 $destinationName"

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
 * 一次完整資料同步回傳的快照（支援單線或多線圖資）。
 */
data class TransitSnapshot(
    val lines: List<MrtLineConfig>,
    val stations: List<Station>,
    val tracks: List<LineTrack>,
    val arrivalsByStation: Map<String, List<StationArrival>>,
    val trains: List<LiveTrain>,
    val updatedAtMillis: Long,
    val sourceMode: DataSourceMode,
    val warningMessage: String? = null
)
