package tw.sanying.mrt.data.tdx

import kotlinx.coroutines.Dispatchers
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
import java.util.concurrent.TimeUnit

/**
 * 交通部 TDX（運輸資料流通服務平臺）API 客戶端。
 * 負責 OIDC Client Credentials 自動換發與快取 Access Token，並呼叫新北捷運（NTMC）三鶯線 API。
 */
class TdxApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val tokenMutex = Mutex()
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
     * 取得三鶯線官方高精度軌道幾何折線（Shape API）。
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
     * 取得最新三鶯線官方車站經緯度，並與內建站點中繼資料合併。
     */
    suspend fun fetchMergedStations(
        clientId: String,
        clientSecret: String,
        fallbackStations: List<Station> = SanyingStaticData.stations
    ): List<Station> {
        val token = getAccessToken(clientId, clientSecret)
        val url = "$BASE_API_URL/api/basic/v2/Rail/Metro/Station/${SanyingStaticData.OPERATOR_CODE}?\$format=JSON"
        val body = executeAuthorizedGet(url, token)
        val items = json.decodeFromString<List<TdxStationItem>>(body)
        val apiById = items.associateBy { it.stationId.uppercase() }

        return fallbackStations.map { base ->
            val remote = apiById[base.id]
            val pos = remote?.stationPosition
            if (pos != null && pos.lat in 24.0..26.0 && pos.lon in 120.5..122.0) {
                base.copy(
                    coordinate = GeoCoordinate(latitude = pos.lat, longitude = pos.lon)
                )
            } else {
                base
            }
        }
    }

    /**
     * 測試 TDX 金鑰是否有效並回傳目前抓到的三鶯線看板筆數。
     */
    suspend fun testConnection(clientId: String, clientSecret: String): Result<String> {
        return runCatching {
            val board = fetchLiveBoard(clientId, clientSecret)
            val totalRecords = board.values.sumOf { it.size }
            "連線成功！已取得 ${board.size} 座車站、共 $totalRecords 筆三鶯線即時動態。"
        }
    }

    private suspend fun executeAuthorizedGet(url: String, token: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .header("Accept-Encoding", "gzip")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("TDX API 回應錯誤 (HTTP ${response.code})")
            }
            bodyStr
        }
    }

    companion object {
        private const val TOKEN_URL =
            "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"
        private const val BASE_API_URL = "https://tdx.transportdata.tw"
    }
}
