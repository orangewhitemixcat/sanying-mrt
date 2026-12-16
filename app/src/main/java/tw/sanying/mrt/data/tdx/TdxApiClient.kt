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
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TrainDirection
import java.io.IOException
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * 交通部 TDX（運輸資料流通服務平臺）API 客戶端。
 * - OIDC Client Credentials 自動換發與快取 Access Token
 * - 內建請求節流保護（避免觸發免費會員 HTTP 429 限制）
 * - 支援三鶯線 LiveBoard、StationTimeTable（官方時刻表降級推估）、Station、Shape 與 S2STravelTime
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
     * 取得三鶯線即時電子看板資料（LiveBoard）。
     */
    suspend fun fetchLiveBoard(
        clientId: String,
        clientSecret: String
    ): Map<String, List<StationArrival>> {
        val token = getAccessToken(clientId, clientSecret)
        val url = "$BASE_API_URL/api/basic/v2/Rail/Metro/LiveBoard/${SanyingStaticData.OPERATOR_CODE}?\$format=JSON"
        val body = executeAuthorizedGet(url, token)
        val items = json.decodeFromString<List<TdxLiveBoardItem>>(body)
        val now = System.currentTimeMillis()

        val sanyingItems = items.filter { item ->
            val lineId = (item.lineId ?: item.lineNo).orEmpty().uppercase()
            val stationId = item.stationId.uppercase()
            lineId == SanyingStaticData.LINE_ID || stationId.startsWith(SanyingStaticData.LINE_ID)
        }

        val arrivals = sanyingItems.mapNotNull { item ->
            val estSeconds = item.resolvedEstimateSeconds() ?: return@mapNotNull null
            val destName = item.destinationStationName?.zhTw
                ?.takeIf { it.isNotBlank() }
                ?: item.tripHeadSign
                ?: ""
            val direction = TrainDirection.fromDestinationOrCode(
                destinationStationId = item.resolvedDestinationId(),
                destinationName = destName
            )
            StationArrival(
                stationId = item.stationId.uppercase(),
                direction = direction,
                destinationName = destName.ifBlank { direction.destinationName },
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
     * 取得三鶯線官方全線車站時刻表（StationTimeTable）。
     */
    suspend fun fetchStationTimeTables(
        clientId: String,
        clientSecret: String
    ): List<TdxStationTimeTableItem> {
        val token = getAccessToken(clientId, clientSecret)
        val url = "$BASE_API_URL/api/basic/v2/Rail/Metro/StationTimeTable/${SanyingStaticData.OPERATOR_CODE}?\$filter=LineID%20eq%20'${SanyingStaticData.LINE_ID}'&\$format=JSON"
        val body = executeAuthorizedGet(url, token)
        return json.decodeFromString<List<TdxStationTimeTableItem>>(body)
    }

    /**
     * 取得三鶯線官方高精度軌道幾何折線（Shape API，支援 4 段 MULTILINESTRING 自動接龍）。
     */
    suspend fun fetchLineShape(
        clientId: String,
        clientSecret: String
    ): List<GeoCoordinate> {
        val token = getAccessToken(clientId, clientSecret)
        val url = "$BASE_API_URL/api/basic/v2/Rail/Metro/Shape/${SanyingStaticData.OPERATOR_CODE}?\$format=JSON"
        val body = executeAuthorizedGet(url, token)
        val items = json.decodeFromString<List<TdxShapeItem>>(body)

        val target = items.firstOrNull { item ->
            val lineId = (item.lineId ?: item.lineNo).orEmpty().uppercase()
            val lineUid = item.lineUid.orEmpty().uppercase()
            lineId == SanyingStaticData.LINE_ID || lineUid == SanyingStaticData.LINE_UID
        } ?: return emptyList()

        return TrackGeometry.parseWktLineString(target.geometry)
    }

    /**
     * 取得最新三鶯線官方車站經緯度與站間行駛秒數，並與內建站點中繼資料合併。
     */
    suspend fun fetchMergedStations(
        clientId: String,
        clientSecret: String,
        fallbackStations: List<Station> = SanyingStaticData.stations
    ): List<Station> {
        val token = getAccessToken(clientId, clientSecret)
        val stUrl = "$BASE_API_URL/api/basic/v2/Rail/Metro/Station/${SanyingStaticData.OPERATOR_CODE}?\$format=JSON"
        val stBody = executeAuthorizedGet(stUrl, token)
        val stItems = json.decodeFromString<List<TdxStationItem>>(stBody)
        val apiById = stItems.associateBy { it.stationId.uppercase() }

        // 同步取得官方站間行駛秒數（失敗不影響主流程）
        val runTimeByFromStation: Map<String, Int> = runCatching {
            val s2sUrl = "$BASE_API_URL/api/basic/v2/Rail/Metro/S2STravelTime/${SanyingStaticData.OPERATOR_CODE}?\$filter=LineID%20eq%20'${SanyingStaticData.LINE_ID}'&\$format=JSON"
            val s2sBody = executeAuthorizedGet(s2sUrl, token)
            val s2sItems = json.decodeFromString<List<TdxS2STravelTimeItem>>(s2sBody)
            s2sItems.firstOrNull()?.travelTimes
                ?.filter { it.runTime > 0 }
                ?.associate { it.fromStationId.uppercase() to it.runTime }
                .orEmpty()
        }.getOrDefault(emptyMap())

        return fallbackStations.map { base ->
            val remote = apiById[base.id]
            val pos = remote?.stationPosition
            val coord = if (pos != null && pos.lat in 24.0..26.0 && pos.lon in 120.5..122.0) {
                GeoCoordinate(latitude = pos.lat, longitude = pos.lon)
            } else {
                base.coordinate
            }
            val officialRunTime = runTimeByFromStation[base.id] ?: base.travelSecondsToNext
            base.copy(
                coordinate = coord,
                travelSecondsToNext = officialRunTime
            )
        }
    }

    /**
     * 測試 TDX 金鑰是否有效，並回報三鶯線各 API 端點狀態。
     */
    suspend fun testConnection(clientId: String, clientSecret: String): Result<String> {
        return runCatching {
            val liveBoard = fetchLiveBoard(clientId, clientSecret)
            val liveCount = liveBoard.values.sumOf { it.size }
            if (liveCount > 0) {
                "連線成功！已取得 ${liveBoard.size} 站、共 $liveCount 筆三鶯線即時電子看板資料。"
            } else {
                val timetables = fetchStationTimeTables(clientId, clientSecret)
                if (timetables.isNotEmpty()) {
                    "連線成功！TDX 金鑰有效（目前 TDX 尚未釋出三鶯線即時看板，已自動載入 ${timetables.size} 份官方時刻表即時推估）。"
                } else {
                    "連線成功！TDX 金鑰有效，但目前無三鶯線營運班次資料。"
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
        private val TAIPEI_ZONE: ZoneId = ZoneId.of("Asia/Taipei")

        /**
         * 根據 TDX 官方 StationTimeTable 與當下台北時間，算出各站雙向最近 2 班車的預估倒數秒數。
         */
        fun computeArrivalsFromTimetables(
            timetables: List<TdxStationTimeTableItem>,
            nowMillis: Long = System.currentTimeMillis()
        ): Map<String, List<StationArrival>> {
            if (timetables.isEmpty()) return emptyMap()
            val zonedNow = Instant.ofEpochMilli(nowMillis).atZone(TAIPEI_ZONE)
            val dayOfWeek = zonedNow.dayOfWeek
            val nowSecOfDay = zonedNow.hour * 3600 + zonedNow.minute * 60 + zonedNow.second

            val result = mutableMapOf<String, MutableList<StationArrival>>()

            val groupedByStationAndDir = timetables.groupBy { item ->
                val destName = item.destinationStationName?.zhTw.orEmpty()
                val dir = TrainDirection.fromDestinationOrCode(
                    destinationStationId = item.resolvedDestinationId(),
                    destinationName = destName
                )
                item.stationId.uppercase() to dir
            }

            for ((key, candidates) in groupedByStationAndDir) {
                val (stationId, direction) = key
                // 優先挑選符合今日星期幾的班表（平日或假日）
                val matchedTable = candidates.firstOrNull { matchesDayOfWeek(it.serviceDay, dayOfWeek) }
                    ?: candidates.first()

                val upcomingSeconds = matchedTable.timetables.mapNotNull { entry ->
                    val timeStr = entry.arrivalTime ?: entry.departureTime ?: return@mapNotNull null
                    parseTimeToSecondsOfDay(timeStr)
                }.sorted()

                if (upcomingSeconds.isEmpty()) continue

                // 找出即將到站（允許剛到站 25 秒內視為進站中）的最近 2 班
                val nextTwo = upcomingSeconds
                    .filter { it >= nowSecOfDay - 25 }
                    .take(2)

                val list = result.getOrPut(stationId) { mutableListOf() }
                if (nextTwo.isNotEmpty()) {
                    nextTwo.forEach { arrivalSec ->
                        list += StationArrival(
                            stationId = stationId,
                            direction = direction,
                            destinationName = direction.destinationName,
                            estimateSeconds = (arrivalSec - nowSecOfDay).coerceAtLeast(0),
                            serviceStatus = 0,
                            updatedAtMillis = nowMillis
                        )
                    }
                } else {
                    // 末班車已過（例如凌晨 00:30 ~ 05:30）
                    list += StationArrival(
                        stationId = stationId,
                        direction = direction,
                        destinationName = direction.destinationName,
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

        private fun parseTimeToSecondsOfDay(hhmm: String): Int? {
            val parts = hhmm.trim().split(":")
            if (parts.size < 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            val s = parts.getOrNull(2)?.toIntOrNull() ?: 0
            return h * 3600 + m * 60 + s
        }
    }
}
