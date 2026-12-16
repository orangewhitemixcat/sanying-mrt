package tw.sanying.mrt.domain

import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.TrainDirection
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 軌道幾何工具：
 * - 解析 TDX WKT (LINESTRING / MULTILINESTRING) 軌道圖資
 * - 將車站與列車弧長距離投影至軌道折線
 * - 根據沿線距離精確內插地理座標與車頭航向角（Bearing）
 */
class TrackGeometry(
    rawPolyline: List<GeoCoordinate>,
    stations: List<Station>
) {
    val points: List<GeoCoordinate>
    val cumulativeDistances: DoubleArray
    val totalLengthMeters: Double
    val stationDistances: Map<String, Double>

    init {
        val basePoints = if (rawPolyline.size >= 2) rawPolyline else stations.map { it.coordinate }
        // 確保折線起點靠近 LB01 頂埔、終點靠近 LB12 鶯桃福德
        val firstStation = stations.firstOrNull()?.coordinate
        points = if (firstStation != null) {
            val dStart = haversineMeters(basePoints.first(), firstStation)
            val dEnd = haversineMeters(basePoints.last(), firstStation)
            if (dEnd < dStart) basePoints.reversed() else basePoints
        } else {
            basePoints
        }

        cumulativeDistances = DoubleArray(points.size)
        var acc = 0.0
        for (i in 1 until points.size) {
            acc += haversineMeters(points[i - 1], points[i])
            cumulativeDistances[i] = acc
        }
        totalLengthMeters = acc

        // 將每個車站投影到軌道上，並保證依站序單調遞增
        val projected = mutableMapOf<String, Double>()
        var lastDist = 0.0
        for (station in stations.sortedBy { it.sequence }) {
            val rawDist = projectCoordinateDistance(station.coordinate)
            val monotonicDist = rawDist.coerceAtLeast(lastDist)
            projected[station.id] = monotonicDist
            lastDist = monotonicDist
        }
        stationDistances = projected
    }

    /**
     * 找出某個地理點在軌道折線上的最近投影點，回傳該點沿軌道的累積距離（公尺）。
     */
    fun projectCoordinateDistance(target: GeoCoordinate): Double {
        if (points.size < 2) return 0.0
        var bestDistSq = Double.MAX_VALUE
        var bestTrackDist = 0.0
        val cosLat = cos(Math.toRadians(target.latitude))

        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            val ax = a.longitude * cosLat
            val ay = a.latitude
            val bx = b.longitude * cosLat
            val by = b.latitude
            val px = target.longitude * cosLat
            val py = target.latitude

            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq <= 1e-18) {
                0.0
            } else {
                (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            }

            val projX = ax + t * dx
            val projY = ay + t * dy
            val errX = px - projX
            val errY = py - projY
            val distSq = errX * errX + errY * errY

            if (distSq < bestDistSq) {
                bestDistSq = distSq
                val segLen = cumulativeDistances[i + 1] - cumulativeDistances[i]
                bestTrackDist = cumulativeDistances[i] + t * segLen
            }
        }
        return bestTrackDist
    }

    /**
     * 依沿軌道累積距離（公尺）與行駛方向，內插出精確座標與車頭航向角。
     */
    fun sampleAtDistance(distanceMeters: Double, direction: TrainDirection): SampledTrackPoint {
        if (points.isEmpty()) {
            return SampledTrackPoint(GeoCoordinate(24.9515, 121.3750), 0f)
        }
        if (points.size == 1 || totalLengthMeters <= 0.0) {
            return SampledTrackPoint(points.first(), 0f)
        }

        val clamped = distanceMeters.coerceIn(0.0, totalLengthMeters)
        var segIndex = 0
        for (i in 0 until points.lastIndex) {
            if (clamped <= cumulativeDistances[i + 1] || i == points.lastIndex - 1) {
                segIndex = i
                break
            }
        }

        val segStartDist = cumulativeDistances[segIndex]
        val segEndDist = cumulativeDistances[segIndex + 1]
        val segLen = (segEndDist - segStartDist).coerceAtLeast(1e-6)
        val t = ((clamped - segStartDist) / segLen).coerceIn(0.0, 1.0)

        val p1 = points[segIndex]
        val p2 = points[segIndex + 1]
        val lat = p1.latitude + (p2.latitude - p1.latitude) * t
        val lon = p1.longitude + (p2.longitude - p1.longitude) * t

        val rawBearing = bearingDegrees(p1, p2)
        val directedBearing = if (direction == TrainDirection.TO_YINGTAO_FUDE) {
            rawBearing
        } else {
            (rawBearing + 180f) % 360f
        }

        return SampledTrackPoint(
            coordinate = GeoCoordinate(lat, lon),
            bearingDegrees = directedBearing
        )
    }

    /**
     * 取得兩站之間的軌道累積距離（依進度 t ∈ [0, 1] 計算）。
     */
    fun distanceBetweenStations(fromStationId: String, toStationId: String, progress: Double): Double {
        val fromDist = stationDistances[fromStationId] ?: 0.0
        val toDist = stationDistances[toStationId] ?: totalLengthMeters
        val clamped = progress.coerceIn(0.0, 1.0)
        return fromDist + (toDist - fromDist) * clamped
    }

    data class SampledTrackPoint(
        val coordinate: GeoCoordinate,
        val bearingDegrees: Float
    )

    companion object {
        private const val EARTH_RADIUS_METERS = 6_371_000.0

        /**
         * 計算兩點 WGS84 經緯度間的球面距離（公尺）。
         */
        fun haversineMeters(a: GeoCoordinate, b: GeoCoordinate): Double {
            val dLat = Math.toRadians(b.latitude - a.latitude)
            val dLon = Math.toRadians(b.longitude - a.longitude)
            val lat1 = Math.toRadians(a.latitude)
            val lat2 = Math.toRadians(b.latitude)
            val h = sin(dLat / 2) * sin(dLat / 2) +
                cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
            return EARTH_RADIUS_METERS * c
        }

        /**
         * 計算從起點到終點的地理方位角（0~360 度，0 表示正北）。
         */
        fun bearingDegrees(from: GeoCoordinate, to: GeoCoordinate): Float {
            val lat1 = Math.toRadians(from.latitude)
            val lat2 = Math.toRadians(to.latitude)
            val dLon = Math.toRadians(to.longitude - from.longitude)
            val y = sin(dLon) * cos(lat2)
            val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
            val theta = atan2(y, x)
            return (((theta * 180.0 / PI) + 360.0) % 360.0).toFloat()
        }

        /**
         * 解析 TDX Shape API 回傳的 WKT 幾何字串（支援 LINESTRING 與多段 MULTILINESTRING）。
         * 針對像三鶯線由多段未依序排列（甚至部分反向）的 MULTILINESTRING 組成之圖資，
         * 會以最近端點貪婪接龍演算法自動拼接為單一條完整連續軌道。
         */
        fun parseWktLineString(wkt: String?): List<GeoCoordinate> {
            if (wkt.isNullOrBlank()) return emptyList()
            val cleaned = wkt.trim()
            val regex = Regex("\\(([^()]+)\\)")
            val groups = regex.findAll(cleaned).map { it.groupValues[1] }.toList()
            if (groups.isEmpty()) return emptyList()

            val segments = groups.map { group ->
                group.split(",").mapNotNull { pair ->
                    val parts = pair.trim().split(Regex("\\s+"))
                    if (parts.size >= 2) {
                        val lon = parts[0].toDoubleOrNull()
                        val lat = parts[1].toDoubleOrNull()
                        if (lat != null && lon != null && lat in 20.0..27.0 && lon in 118.0..124.0) {
                            GeoCoordinate(latitude = lat, longitude = lon)
                        } else null
                    } else null
                }
            }.filter { it.size >= 2 }

            if (segments.isEmpty()) return emptyList()
            if (segments.size == 1) return segments.first()

            return stitchSegments(segments)
        }

        /**
         * 將多段子折線依端點距離自動正反翻轉並首尾相連。
         */
        private fun stitchSegments(segments: List<List<GeoCoordinate>>): List<GeoCoordinate> {
            val remaining = segments.toMutableList()
            // 從點數最多的主段開始向前後兩端延伸拼接
            val longestIdx = remaining.indices.maxByOrNull { remaining[it].size } ?: 0
            val chain = remaining.removeAt(longestIdx).toMutableList()

            while (remaining.isNotEmpty()) {
                var bestIdx = -1
                var bestDist = Double.MAX_VALUE
                var attachToEnd = true
                var shouldReverse = false

                val chainStart = chain.first()
                val chainEnd = chain.last()

                for (i in remaining.indices) {
                    val seg = remaining[i]
                    val segStart = seg.first()
                    val segEnd = seg.last()

                    // 4 種接法：接在尾巴（正向/反向）、接在頭端（正向/反向）
                    val dEndToStart = haversineMeters(chainEnd, segStart)
                    if (dEndToStart < bestDist) {
                        bestDist = dEndToStart
                        bestIdx = i
                        attachToEnd = true
                        shouldReverse = false
                    }
                    val dEndToEnd = haversineMeters(chainEnd, segEnd)
                    if (dEndToEnd < bestDist) {
                        bestDist = dEndToEnd
                        bestIdx = i
                        attachToEnd = true
                        shouldReverse = true
                    }
                    val dStartToEnd = haversineMeters(chainStart, segEnd)
                    if (dStartToEnd < bestDist) {
                        bestDist = dStartToEnd
                        bestIdx = i
                        attachToEnd = false
                        shouldReverse = false
                    }
                    val dStartToStart = haversineMeters(chainStart, segStart)
                    if (dStartToStart < bestDist) {
                        bestDist = dStartToStart
                        bestIdx = i
                        attachToEnd = false
                        shouldReverse = true
                    }
                }

                if (bestIdx < 0) break
                val picked = remaining.removeAt(bestIdx)
                val oriented = if (shouldReverse) picked.reversed() else picked

                if (attachToEnd) {
                    val toAdd = if (haversineMeters(chain.last(), oriented.first()) < 5.0) {
                        oriented.drop(1)
                    } else oriented
                    chain.addAll(toAdd)
                } else {
                    val toPrepend = if (haversineMeters(oriented.last(), chain.first()) < 5.0) {
                        oriented.dropLast(1)
                    } else oriented
                    chain.addAll(0, toPrepend)
                }
            }

            return chain
        }
    }
}
