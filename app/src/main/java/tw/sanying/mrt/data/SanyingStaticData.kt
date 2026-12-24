package tw.sanying.mrt.data

import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.MrtLineConfig
import tw.sanying.mrt.domain.model.Station

/**
 * 新北捷運三鶯線（路線代碼：NTMC-LB，代表色：#47C1E1）靜態車站與軌道圖資。
 *
 * - 當尚未設定 TDX 金鑰或處於離線／模擬模式時直接使用此份資料。
 * - 當切換為 TDX 即時模式時，會自動從 TDX Station/Shape API 下載最新官方座標與高精細軌道折線覆寫。
 */
object SanyingStaticData {

    const val LINE_COLOR_HEX: Int = 0xFF47C1E1.toInt()
    const val LINE_DARK_COLOR_HEX: Int = 0xFF0277BD.toInt()
    const val DIRECTION_FORWARD_COLOR_HEX: Int = 0xFF0288D1.toInt()
    const val DIRECTION_REVERSE_COLOR_HEX: Int = 0xFFE65100.toInt()
    const val OPERATOR_CODE: String = "NTMC"
    const val LINE_ID: String = "LB"
    const val LINE_UID: String = "NTMC-LB"

    /**
     * 全線視野中心點與適當縮放層級。
     */
    val defaultCenter: GeoCoordinate = GeoCoordinate(24.9515, 121.3750)
    const val DEFAULT_ZOOM: Double = 12.8

    /**
     * 三鶯線路線中繼設定。
     */
    val lineConfig: MrtLineConfig = MrtLineConfig(
        lineId = LINE_ID,
        operatorCode = OPERATOR_CODE,
        lineUid = LINE_UID,
        nameZh = "三鶯線",
        colorHex = LINE_COLOR_HEX,
        darkColorHex = LINE_DARK_COLOR_HEX,
        forwardColorHex = DIRECTION_FORWARD_COLOR_HEX,
        reverseColorHex = DIRECTION_REVERSE_COLOR_HEX,
        forwardTerminalId = "LB12",
        forwardTerminalName = "鶯桃福德",
        forwardLabel = "往 鶯桃福德",
        forwardShortLabel = "往福德",
        reverseTerminalId = "LB01",
        reverseTerminalName = "頂埔",
        reverseLabel = "往 頂埔",
        reverseShortLabel = "往頂埔",
        defaultCenter = defaultCenter,
        defaultZoom = DEFAULT_ZOOM
    )

    /**
     * 三鶯線主線全線 12 座車站（LB01 頂埔 ～ LB12 鶯桃福德）。
     */
    val stations: List<Station> = listOf(
        Station(
            id = "LB01",
            lineId = LINE_ID,
            sequence = 0,
            nameZh = "頂埔",
            nameEn = "Dingpu",
            district = "土城區",
            address = "新北市土城區中央路四段",
            transferInfo = "轉乘 台北捷運板南線 (BL01)",
            coordinate = GeoCoordinate(24.959722, 121.419444),
            travelSecondsToNext = 99
        ),
        Station(
            id = "LB02",
            lineId = LINE_ID,
            sequence = 1,
            nameZh = "媽祖田",
            nameEn = "Mazutian",
            district = "土城區",
            address = "新北市土城區中央路四段",
            coordinate = GeoCoordinate(24.953341, 121.411872),
            travelSecondsToNext = 120
        ),
        Station(
            id = "LB03",
            lineId = LINE_ID,
            sequence = 2,
            nameZh = "長壽山",
            nameEn = "Changshoushan",
            district = "三峽區",
            address = "新北市三峽區介壽路三段190號",
            coordinate = GeoCoordinate(24.944376, 121.402946),
            travelSecondsToNext = 112
        ),
        Station(
            id = "LB04",
            lineId = LINE_ID,
            sequence = 3,
            nameZh = "橫溪",
            nameEn = "Hengxi",
            district = "三峽區",
            address = "新北市三峽區環河路近橫溪橋",
            coordinate = GeoCoordinate(24.93718, 121.39041),
            travelSecondsToNext = 115
        ),
        Station(
            id = "LB05",
            lineId = LINE_ID,
            sequence = 4,
            nameZh = "龍埔",
            subNameZh = "三峽廣行宮",
            nameEn = "Longpu",
            district = "三峽區",
            address = "新北市三峽區龍埔路",
            coordinate = GeoCoordinate(24.93987, 121.38467),
            travelSecondsToNext = 145
        ),
        Station(
            id = "LB06",
            lineId = LINE_ID,
            sequence = 5,
            nameZh = "三峽",
            subNameZh = "國家教育研究院",
            nameEn = "Sanxia",
            district = "三峽區",
            address = "新北市三峽區國慶路近三樹路口",
            coordinate = GeoCoordinate(24.93886, 121.37650),
            travelSecondsToNext = 155
        ),
        Station(
            id = "LB07",
            lineId = LINE_ID,
            sequence = 6,
            nameZh = "臺北大學",
            subNameZh = "恩主公醫院",
            nameEn = "National Taipei University",
            district = "三峽區",
            address = "新北市三峽區復興路280號",
            coordinate = GeoCoordinate(24.93971, 121.36689),
            travelSecondsToNext = 222 // 跨越三峽河、大漢溪與三鶯新生地，TDX 官方行駛秒數 222s
        ),
        Station(
            id = "LB08",
            lineId = LINE_ID,
            sequence = 7,
            nameZh = "鶯歌車站",
            subNameZh = "新北市美術館",
            nameEn = "Yingge Station",
            district = "鶯歌區",
            address = "新北市鶯歌區館前路299號",
            transferInfo = "轉乘 臺鐵縱貫線 鶯歌車站",
            coordinate = GeoCoordinate(24.95861, 121.35500),
            travelSecondsToNext = 101
        ),
        Station(
            id = "LB09",
            lineId = LINE_ID,
            sequence = 8,
            nameZh = "陶瓷老街",
            nameEn = "Ceramics Old Street",
            district = "鶯歌區",
            address = "新北市鶯歌區重慶街28之2號",
            coordinate = GeoCoordinate(24.95258, 121.34949),
            travelSecondsToNext = 96
        ),
        Station(
            id = "LB10",
            lineId = LINE_ID,
            sequence = 9,
            nameZh = "國華",
            nameEn = "Guohua",
            district = "鶯歌區",
            address = "新北市鶯歌區國華路66號",
            coordinate = GeoCoordinate(24.95534, 121.34219),
            travelSecondsToNext = 140
        ),
        Station(
            id = "LB11",
            lineId = LINE_ID,
            sequence = 10,
            nameZh = "永吉公園",
            nameEn = "Yongji Park",
            district = "鶯歌區",
            address = "新北市鶯歌區鶯桃路296號",
            coordinate = GeoCoordinate(24.96084, 121.33443),
            travelSecondsToNext = 118
        ),
        Station(
            id = "LB12",
            lineId = LINE_ID,
            sequence = 11,
            nameZh = "鶯桃福德",
            nameEn = "Yingtao Fude",
            district = "鶯歌區",
            address = "新北市鶯歌區福德一路1之1號",
            coordinate = GeoCoordinate(24.96694, 121.33028),
            travelSecondsToNext = 0
        )
    )

    /**
     * 沿三鶯線實際高架橋樑與道路走勢繪製的備援軌道幾何折線（含轉彎控制點）。
     */
    val fallbackTrackPolyline: List<GeoCoordinate> = listOf(
        // LB01 頂埔 -> LB02 媽祖田（沿中央路四段西南行）
        GeoCoordinate(24.95930, 121.41990),
        GeoCoordinate(24.95690, 121.41680),
        GeoCoordinate(24.95374, 121.41235),
        // LB02 -> LB03 長壽山（沿介壽路三段）
        GeoCoordinate(24.95020, 121.40840),
        GeoCoordinate(24.94730, 121.40590),
        GeoCoordinate(24.94440, 121.40290),
        // LB03 -> LB04 橫溪（沿介壽路三段轉三峽河畔）
        GeoCoordinate(24.94120, 121.39880),
        GeoCoordinate(24.93840, 121.39450),
        GeoCoordinate(24.93718, 121.39041),
        // LB04 -> LB05 龍埔（跨橫溪轉龍埔路）
        GeoCoordinate(24.93760, 121.38790),
        GeoCoordinate(24.93987, 121.38467),
        // LB05 -> LB06 三峽（龍埔路轉國慶路）
        GeoCoordinate(24.94030, 121.38120),
        GeoCoordinate(24.93940, 121.37880),
        GeoCoordinate(24.93886, 121.37650),
        // LB06 -> LB07 臺北大學（國慶路轉復興路）
        GeoCoordinate(24.93880, 121.37240),
        GeoCoordinate(24.93920, 121.36940),
        GeoCoordinate(24.93971, 121.36689),
        // LB07 -> LB08 鶯歌車站（經三峽河、隆恩街、跨越大漢溪捷運專用橋至三鶯新生地館前路）
        GeoCoordinate(24.94220, 121.36380),
        GeoCoordinate(24.94610, 121.36120),
        GeoCoordinate(24.95080, 121.35860),
        GeoCoordinate(24.95540, 121.35680),
        GeoCoordinate(24.95861, 121.35500),
        // LB08 -> LB09 陶瓷老街（繞館前路轉鶯歌溪側重慶街）
        GeoCoordinate(24.95620, 121.35260),
        GeoCoordinate(24.95380, 121.35110),
        GeoCoordinate(24.95258, 121.34949),
        // LB09 -> LB10 國華（轉國華路西北行）
        GeoCoordinate(24.95320, 121.34620),
        GeoCoordinate(24.95440, 121.34410),
        GeoCoordinate(24.95534, 121.34219),
        // LB10 -> LB11 永吉公園（轉鶯桃路西北行）
        GeoCoordinate(24.95740, 121.33900),
        GeoCoordinate(24.95920, 121.33660),
        GeoCoordinate(24.96084, 121.33443),
        // LB11 -> LB12 鶯桃福德（沿鶯桃路轉福德一路）
        GeoCoordinate(24.96350, 121.33240),
        GeoCoordinate(24.96560, 121.33110),
        GeoCoordinate(24.96694, 121.33028)
    )
}
