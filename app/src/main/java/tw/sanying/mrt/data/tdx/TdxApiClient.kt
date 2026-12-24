package tw.sanying.mrt.data.tdx

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import tw.sanying.mrt.data.SanyingStaticData
import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.MrtLineConfig
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import java.io.IOException
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * 交通部 TDX（運輸資料流通服務平臺）API 客戶端（支援任意捷運路線設定 [MrtLineConfig]）。
 * - OIDC Client Credentials 自動換發與快取 Access Token
 * - 內建請求節流保護（避免觸發免費會員 HTTP 429 限制）
 * - 支援 LiveBoard、StationTimeTable（含跨午夜營運日正規化）、Station、Shape 與雙向順序相容的 S2STravelTime
 */
class TdxApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val tokenMutex = Mutex()
    private val requestMutex = Mutex()
    private var lastRequestAtMillis: Long = 0L

    private var cachedToken: String? = null
    private var cachedTokenKey: String? = null
    private var tokenExpiresAtMillis: Long = 0L

    /**
     * 取得並快取 TDX Access Token。
     */
    suspend fun getAccessToken(clientId: String, clientSecret: String): String = tokenMutex.withLock {
        val now = System.currentTimeMillis()
        val key = "$clientId:$clientSecret"
        val currentToken = cachedToken
        if (currentToken != null && cachedTokenKey == key && now < tokenExpiresAtMillis - 60_000L) {
            return currentToken
        }

        val tokenResp = withContext(Dispatchers.IO) {
            val formBody = FormBody.Builder()
                .add("grant_type", "client_credentials")
                .add("client_id", clientId.trim())
                .add("client_secret", clientSecret.trim())
                .build()

            val request = Request.Builder()
                .url(TOKEN_URL)
                .post(formBody)
                .header("Accept", "application/json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("TDX 認證失敗 (HTTP ${response.code})，請確認 Client ID 與 Client Secret 是否正確。")
                }
                json.decodeFromString<TdxTokenResponse>(bodyStr)
            }
        }

        cachedToken = tokenResp.accessToken
        cachedTokenKey = key
        tokenExpiresAtMillis = now + tokenResp.expiresIn * 1000L
        return tokenResp.accessToken
    }

    /**
     * 取得指定路線的即時電子看板資料（LiveBoard）。
     */
    suspend fun fetchLiveBoard(
        clientId: String,
        clientSecret: String,
        line: MrtLineConfig = SanyingStaticData.lineConfig
    ): Map<String, List<StationArrival>> {
        val token = getAccessToken(clientId, clientSecret)
        val url = "$BASE_API_URL/api/basic/v2/Rail/Metro/LiveBoard/${line.operatorCode}?\$format=JSON"
        val body = executeAuthorizedGet(url, token)
        val items = json.decodeFromString<List<TdxLiveBoardItem>>(body)
        val now = System.currentTimeMillis()
        val targetLineId = line.lineId.uppercase()

        val lineItems = items.filter { item ->
            val itemLineId = (item.lineId ?: item.lineNo).orEmpty().uppercase()
            val stationId = item.stationId.uppercase()
            itemLineId == targetLineId || stationId.startsWith(targetLineId)
        }

        val arrivals = lineItems.mapNotNull { item ->
            val estSeconds = item.resolvedEstimateSeconds() ?: return@mapNotNull null
            val stationId = item.stationId.uppercase()
            val destName = item.destinationStationName?.zhTw
                ?.takeIf { it.isNotBlank() }
                ?: item.tripHeadSign
                ?: ""
            val direction = line.resolveDirection(
                stationId = stationId,
                destinationStationId = item.resolvedDestinationId(),
                destinationName = destName
            )
            StationArrival(
                stationId = stationId,
                lineId = line.lineId,
                direction = direction,
                destinationName = destName.ifBlank { line.terminalName(direction) },
                estimateSeconds = estSeconds.coerceAtLeast(0),
                serviceStatus = item.serviceStatus ?: 0,
                updatedAtMillis = now
            )
        }

        return arrivals
            .groupBy { it.stationId }
            .mapValues { (_, list) -> list.sortedBy { it.estimateSeconds } }
    }

    /**
     * 取得指定路線的官方全線車站時刻表（StationTimeTable）。
     */
    suspend fun fetchStationTimeTables(
        clientId: String,
        clientSecret: String,
        line: MrtLineConfig = SanyingStaticData.lineConfig
    ): List<TdxStationTimeTableItem> {
        val token = getAccessToken(clientId, clientSecret)
        val url = "$BASE_API_URL/api/basic/v2/Rail/Metro/StationTimeTable/${line.operatorCode}?\$filter=LineID%20eq%20'${line.lineId}'&\$format=JSON"
        val body = executeAuthorizedGet(url, token)
        return json.decodeFromString<List<TdxStationTimeTableItem>>(body)
    }

    /**
     * 取得指定路線的官方高精度軌道幾何折線（Shape API，支援多段 MULTILINESTRING 自動接龍）。
     */
    suspend fun fetchLineShape(
        clientId: String,
        clientSecret: String,
        line: MrtLineConfig = SanyingStaticData.lineConfig
    ): List<GeoCoordinate> {
        val token = getAccessToken(clientId, clientSecret)
        val url = "$BASE_API_URL/api/basic/v2/Rail/Metro/Shape/${line.operatorCode}?\$format=JSON"
        val body = executeAuthorizedGet(url, token)
        val items = json.decodeFromString<List<TdxShapeItem>>(body)
        val targetLineId = line.lineId.uppercase()
        val targetLineUid = line.lineUid.uppercase()

        val target = items.firstOrNull { item ->
            val itemLineId = (item.lineId ?: item.lineNo).orEmpty().uppercase()
            val itemLineUid = item.lineUid.orEmpty().uppercase()
            itemLineId == targetLineId || itemLineUid == targetLineUid
        } ?: return emptyList()

        return TrackGeometry.parseWktLineString(target.geometry)
    }

    /**
     * 取得指定路線最新官方車站經緯度與站間行駛秒數，並與內建站點中繼資料合併。
     * 支援順行（如 LB01->LB02）或逆行（如 BL23->BL22）排列的 S2STravelTime 回傳結構。
     */
    suspend fun fetchMergedStations(
        clientId: String,
        clientSecret: String,
        line: MrtLineConfig = SanyingStaticData.lineConfig,
        fallbackStations: List<Station> = SanyingStaticData.stations
    ): List<Station> {
        val token = getAccessToken(clientId, clientSecret)
        val stUrl = "$BASE_API_URL/api/basic/v2/Rail/Metro/Station/${line.operatorCode}?\$format=JSON"
        val stBody = executeAuthorizedGet(stUrl, token)
        val stItems = json.decodeFromString<List<TdxStationItem>>(stBody)
        val apiById = stItems.associateBy { it.stationId.uppercase() }

        // 同步取得官方站間行駛秒數（失敗不影響主流程）
        val runTimeByLowerStation: Map<String, Int> = runCatching {
            val s2sUrl = "$BASE_API_URL/api/basic/v2/Rail/Metro/S2STravelTime/${line.operatorCode}?\$filter=LineID%20eq%20'${line.lineId}'&\$format=JSON"
            val s2sBody = executeAuthorizedGet(s2sUrl, token)
            val s2sItems = json.decodeFromString<List<TdxS2STravelTimeItem>>(s2sBody)
            resolveRunTimesByLowerStation(
                travelSegments = s2sItems.flatMap { it.travelTimes },
                stations = fallbackStations
            )
        }.getOrDefault(emptyMap())

        return fallbackStations.map { base ->
            val remote = apiById[base.id.uppercase()]
            val pos = remote?.stationPosition
            val coord = if (pos != null && pos.lat in 24.0..26.0 && pos.lon in 120.5..122.0) {
                GeoCoordinate(latitude = pos.lat, longitude = pos.lon)
            } else {
                base.coordinate
            }
            val officialRunTime = runTimeByLowerStation[base.id.uppercase()] ?: base.travelSecondsToNext
            base.copy(
                coordinate = coord,
                travelSecondsToNext = officialRunTime
            )
        }
    }

    /**
     * 測試 TDX 金鑰是否有效，並回報目標路線各 API 端點狀態。
     */
    suspend fun testConnection(
        clientId: String,
        clientSecret: String,
        line: MrtLineConfig = SanyingStaticData.lineConfig
    ): Result<String> {
        return runCatching {
            val liveBoard = fetchLiveBoard(clientId, clientSecret, line)
            val liveCount = liveBoard.values.sumOf { it.size }
            if (liveCount > 0) {
                "連線成功！已取得 ${liveBoard.size} 站、共 $liveCount 筆${line.nameZh}即時電子看板資料。"
            } else {
                val timetables = fetchStationTimeTables(clientId, clientSecret, line)
                if (timetables.isNotEmpty()) {
                    "連線成功！TDX 金鑰有效（目前 TDX 尚未釋出${line.nameZh}即時看板，已自動載入 ${timetables.size} 份官方時刻表即時推估）。"
                } else {
                    "連線成功！TDX 金鑰有效，但目前無${line.nameZh}營運班次資料。"
                }
            }
        }
    }

    private suspend fun executeAuthorizedGet(url: String, token: String): String = requestMutex.withLock {
        // 避免短時間連發觸發 TDX 免費會員 HTTP 429 速率限制
        val elapsed = System.currentTimeMillis() - lastRequestAtMillis
        if (elapsed < MIN_REQUEST_INTERVAL_MS) {
            delay(MIN_REQUEST_INTERVAL_MS - elapsed)
        }
        lastRequestAtMillis = System.currentTimeMillis()

        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                // 不手動設定 Accept-Encoding，讓 OkHttp 內建 BridgeInterceptor 自動處理 gzip 壓縮與解壓縮
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.code == 429) {
                    throw IOException("TDX 請求過於頻繁 (HTTP 429)，請稍候幾秒再重試。")
                }
                if (!response.isSuccessful) {
                    throw IOException("TDX API 回應錯誤 (HTTP ${response.code})")
                }
                bodyStr
            }
        }
    }

    companion object {
        private const val TOKEN_URL =
            "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"
        private const val BASE_API_URL = "https://tdx.transportdata.tw"
        private const val MIN_REQUEST_INTERVAL_MS = 380L
        private const val SECONDS_PER_DAY = 86_400
        private const val SERVICE_DAY_CUTOFF_HOUR = 4
        private val TAIPEI_ZONE: ZoneId = ZoneId.of("Asia/Taipei")

        /**
         * 將 TDX S2STravelTime 區間秒數對齊至「較小站序站點」的 [Station.travelSecondsToNext]，
         * 無論 TDX 回傳順行（LB01->LB02）或逆行（BL23->BL22）都能正確對應。
         */
        internal fun resolveRunTimesByLowerStation(
            travelSegments: List<TdxTravelSegment>,
            stations: List<Station>
        ): Map<String, Int> {
            val stationById = stations.associateBy { it.id.uppercase() }
            val result = mutableMapOf<String, Int>()
            for (seg in travelSegments) {
                if (seg.runTime <= 0) continue
                val from = stationById[seg.fromStationId.uppercase()] ?: continue
                val to = stationById[seg.toStationId.uppercase()] ?: continue
                if (abs(from.sequence - to.sequence) != 1) continue
                val lowerId = if (from.sequence < to.sequence) from.id.uppercase() else to.id.uppercase()
                result.putIfAbsent(lowerId, seg.runTime)
            }
            return result
        }

        /**
         * 根據 TDX 官方 StationTimeTable 與當下台北時間，算出各站雙向最近 2 班車的預估倒數秒數。
         *
         * 營運日正規化（以凌晨 04:00 為界）：
         * - 00:00~03:59 的跨午夜末班車（無論 TDX 寫成 00:15 或 24:15）均映射至 24:00~27:59，
         *   避免 23:50 時漏算跨夜班次，或 05:30 時誤將凌晨末班車排到首班車之前。
         * - 當下時間若在 00:00~03:59，會自動比對「前一個營運日（昨日星期）」的班表。
         */
        fun computeArrivalsFromTimetables(
            timetables: List<TdxStationTimeTableItem>,
            line: MrtLineConfig = SanyingStaticData.lineConfig,
            nowMillis: Long = System.currentTimeMillis()
        ): Map<String, List<StationArrival>> {
            if (timetables.isEmpty()) return emptyMap()
            val zonedNow = Instant.ofEpochMilli(nowMillis).atZone(TAIPEI_ZONE)
            val isPostMidnightService = zonedNow.hour < SERVICE_DAY_CUTOFF_HOUR
            val serviceDayOfWeek = if (isPostMidnightService) {
                zonedNow.dayOfWeek.minus(1)
            } else {
                zonedNow.dayOfWeek
            }
            val rawNowSec = zonedNow.hour * 3600 + zonedNow.minute * 60 + zonedNow.second
            val serviceNowSec = rawNowSec + if (isPostMidnightService) SECONDS_PER_DAY else 0

            val result = mutableMapOf<String, MutableList<StationArrival>>()

            val groupedByStationAndDir = timetables.groupBy { item ->
                val stationId = item.stationId.uppercase()
                val destName = item.destinationStationName?.zhTw.orEmpty()
                val dir = line.resolveDirection(
                    stationId = stationId,
                    destinationStationId = item.resolvedDestinationId(),
                    destinationName = destName
                )
                stationId to dir
            }

            for ((key, candidates) in groupedByStationAndDir) {
                val (stationId, direction) = key
                // 優先挑選所有符合當下營運日（星期幾）的班表（支援同方向全程車＋區間車）
                val matchedTables = candidates.filter { matchesDayOfWeek(it.serviceDay, serviceDayOfWeek) }
                    .ifEmpty { listOf(candidates.first()) }

                val scheduledTrains = matchedTables.flatMap { table ->
                    val destName = table.destinationStationName?.zhTw
                        ?.takeIf { it.isNotBlank() }
                        ?: line.terminalName(direction)
                    table.timetables.mapNotNull { entry ->
                        val timeStr = entry.arrivalTime ?: entry.departureTime ?: return@mapNotNull null
                        val sec = parseServiceDaySeconds(timeStr) ?: return@mapNotNull null
                        sec to destName
                    }
                }.sortedBy { it.first }

                if (scheduledTrains.isEmpty()) continue

                // 找出即將到站（允許剛到站 25 秒內視為進站中）的最近 2 班
                val nextTwo = scheduledTrains
                    .filter { (arrivalSec, _) -> arrivalSec >= serviceNowSec - 25 }
                    .take(2)

                val list = result.getOrPut(stationId) { mutableListOf() }
                if (nextTwo.isNotEmpty()) {
                    nextTwo.forEach { (arrivalSec, destName) ->
                        list += StationArrival(
                            stationId = stationId,
                            lineId = line.lineId,
                            direction = direction,
                            destinationName = destName,
                            estimateSeconds = (arrivalSec - serviceNowSec).coerceAtLeast(0),
                            serviceStatus = 0,
                            updatedAtMillis = nowMillis
                        )
                    }
                } else {
                    // 末班車已過（例如凌晨 00:30 ~ 03:59）
                    list += StationArrival(
                        stationId = stationId,
                        lineId = line.lineId,
                        direction = direction,
                        destinationName = line.terminalName(direction),
                        estimateSeconds = 0,
                        serviceStatus = 3,
                        updatedAtMillis = nowMillis
                    )
                }
            }

            return result.mapValues { (_, list) -> list.sortedBy { it.estimateSeconds } }
        }

        private fun matchesDayOfWeek(serviceDay: TdxServiceDay?, dayOfWeek: DayOfWeek): Boolean {
            if (serviceDay == null) return true
            return when (dayOfWeek) {
                DayOfWeek.MONDAY -> serviceDay.monday
                DayOfWeek.TUESDAY -> serviceDay.tuesday
                DayOfWeek.WEDNESDAY -> serviceDay.wednesday
                DayOfWeek.THURSDAY -> serviceDay.thursday
                DayOfWeek.FRIDAY -> serviceDay.friday
                DayOfWeek.SATURDAY -> serviceDay.saturday
                DayOfWeek.SUNDAY -> serviceDay.sunday
            }
        }

        internal fun parseServiceDaySeconds(hhmm: String): Int? {
            val parts = hhmm.trim().split(":")
            if (parts.size < 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            val s = parts.getOrNull(2)?.toIntOrNull() ?: 0
            if (h < 0 || m !in 0..59 || s !in 0..59) return null
            val rawSec = h * 3600 + m * 60 + s
            return if (h < SERVICE_DAY_CUTOFF_HOUR) rawSec + SECONDS_PER_DAY else rawSec
        }
    }
}
