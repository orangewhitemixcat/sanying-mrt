package tw.sanying.mrt.data

import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.LiveTrain
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TrainDirection
import tw.sanying.mrt.domain.model.TransitSnapshot

/**
 * 三鶯線高擬真物理列車模擬器（開箱即用，免 TDX API Key）。
 *
 * 模擬全線雙向共 6 班列車（每方向 3 班，班距約 5 分鐘）：
 * - 依據真實站間行駛秒數運行、到站停靠 22 秒
 * - 同步產生精確的各站雙向電子看板倒數（前 2 班車），與地圖上的列車座標 100% 吻合
 */
class SimulatedTransitProvider(
    private val stations: List<Station> = SanyingStaticData.stations,
    private val trackPolyline: List<GeoCoordinate> = SanyingStaticData.fallbackTrackPolyline
) {
    private val trackGeometry = TrackGeometry(trackPolyline, stations)
    private val dwellSeconds = 22.0

    // 預先建立單程（LB01 -> LB12）各站抵達與離站的累積時間軸
    private val forwardArrivalTimes: DoubleArray
    private val forwardDepartureTimes: DoubleArray
    private val oneWayDurationSeconds: Double

    init {
        val n = stations.size
        forwardArrivalTimes = DoubleArray(n)
        forwardDepartureTimes = DoubleArray(n)
        var t = 0.0
        for (i in 0 until n) {
            forwardArrivalTimes[i] = t
            t += dwellSeconds
            forwardDepartureTimes[i] = t
            if (i < n - 1) {
                t += stations[i].travelSecondsToNext.toDouble()
            }
        }
        oneWayDurationSeconds = t
    }

    /**
     * 依據系統時間產生當前瞬時的列車位置與全線 12 站電子看板快照。
     */
    fun generateSnapshot(nowMillis: Long = System.currentTimeMillis()): TransitSnapshot {
        val nowSec = nowMillis / 1000.0
        val trainsPerDirection = 3
        val headwaySeconds = oneWayDurationSeconds / trainsPerDirection

        val trains = mutableListOf<LiveTrain>()
        val arrivalsMap = stations.associate { it.id to mutableListOf<StationArrival>() }

        // 順行：LB01 頂埔 -> LB12 鶯桃福德
        val forwardOffsets = List(trainsPerDirection) { idx ->
            (nowSec + idx * headwaySeconds) % oneWayDurationSeconds
        }
        forwardOffsets.forEachIndexed { idx, elapsed ->
            trains += buildTrainState(
                id = "SIM_F_${idx + 1}",
                direction = TrainDirection.TO_YINGTAO_FUDE,
                elapsedInDirection = elapsed
            )
            // 計算這班車距離下游每一站的預估到站秒數
            for (stationIdx in stations.indices) {
                var eta = forwardArrivalTimes[stationIdx] - elapsed
                if (eta < -dwellSeconds) {
                    eta += oneWayDurationSeconds
                }
                val clampedEta = eta.coerceAtLeast(0.0).toInt()
                arrivalsMap[stations[stationIdx].id]?.add(
                    StationArrival(
                        stationId = stations[stationIdx].id,
                        direction = TrainDirection.TO_YINGTAO_FUDE,
                        destinationName = TrainDirection.TO_YINGTAO_FUDE.destinationName,
                        estimateSeconds = clampedEta,
                        updatedAtMillis = nowMillis
                    )
                )
            }
        }

        // 逆行：LB12 鶯桃福德 -> LB01 頂埔（錯開半個班距更自然）
        val reverseOffsets = List(trainsPerDirection) { idx ->
            (nowSec + idx * headwaySeconds + headwaySeconds * 0.45) % oneWayDurationSeconds
        }
        reverseOffsets.forEachIndexed { idx, elapsed ->
            trains += buildTrainState(
                id = "SIM_R_${idx + 1}",
                direction = TrainDirection.TO_DINGPU,
                elapsedInDirection = elapsed
            )
            val reversedStations = stations.reversed()
            for (revIdx in reversedStations.indices) {
                val arrivalTimeInRev = reverseArrivalTime(revIdx)
                var eta = arrivalTimeInRev - elapsed
                if (eta < -dwellSeconds) {
                    eta += oneWayDurationSeconds
                }
                val clampedEta = eta.coerceAtLeast(0.0).toInt()
                arrivalsMap[reversedStations[revIdx].id]?.add(
                    StationArrival(
                        stationId = reversedStations[revIdx].id,
                        direction = TrainDirection.TO_DINGPU,
                        destinationName = TrainDirection.TO_DINGPU.destinationName,
                        estimateSeconds = clampedEta,
                        updatedAtMillis = nowMillis
                    )
                )
            }
        }

        val sortedArrivals = arrivalsMap.mapValues { (_, list) ->
            list.sortedBy { it.estimateSeconds }
        }

        return TransitSnapshot(
            stations = stations,
            trackPolyline = trackGeometry.points,
            arrivalsByStation = sortedArrivals,
            trains = trains,
            updatedAtMillis = nowMillis,
            sourceMode = DataSourceMode.SIMULATED
        )
    }

    private fun reverseArrivalTime(revIndex: Int): Double {
        val reversed = stations.reversed()
        var t = 0.0
        for (i in 0 until revIndex) {
            t += dwellSeconds
            // reversed[i] -> reversed[i+1] 的行駛時間為較小 sequence 站點的 travelSecondsToNext
            val nextStation = reversed[i + 1]
            t += nextStation.travelSecondsToNext.toDouble()
        }
        return t
    }

    private fun buildTrainState(
        id: String,
        direction: TrainDirection,
        elapsedInDirection: Double
    ): LiveTrain {
        val ordered = if (direction == TrainDirection.TO_YINGTAO_FUDE) stations else stations.reversed()
        var cursor = 0.0

        for (i in ordered.indices) {
            val arrivalAtI = cursor
            val departFromI = cursor + dwellSeconds

            // 正在第 i 站停靠中
            if (elapsedInDirection <= departFromI || i == ordered.lastIndex) {
                val st = ordered[i]
                val prevId = if (i > 0) ordered[i - 1].id else st.id
                val dist = trackGeometry.stationDistances[st.id] ?: 0.0
                val sampled = trackGeometry.sampleAtDistance(dist, direction)
                return LiveTrain(
                    id = id,
                    direction = direction,
                    coordinate = sampled.coordinate,
                    bearingDegrees = sampled.bearingDegrees,
                    previousStationId = prevId,
                    nextStationId = st.id,
                    nextStationName = st.nameZh,
                    secondsToNextStation = 0,
                    segmentProgress = 1.0,
                    isAtStation = true,
                    trackDistanceMeters = dist
                )
            }

            // 正在第 i 站前往第 i+1 站的區間中
            val nextStation = ordered[i + 1]
            val segTravel = if (direction == TrainDirection.TO_YINGTAO_FUDE) {
                ordered[i].travelSecondsToNext.toDouble()
            } else {
                nextStation.travelSecondsToNext.toDouble()
            }
            val arrivalAtNext = departFromI + segTravel
            if (elapsedInDirection < arrivalAtNext) {
                val progress = ((elapsedInDirection - departFromI) / segTravel).coerceIn(0.0, 1.0)
                val dist = trackGeometry.distanceBetweenStations(ordered[i].id, nextStation.id, progress)
                val sampled = trackGeometry.sampleAtDistance(dist, direction)
                return LiveTrain(
                    id = id,
                    direction = direction,
                    coordinate = sampled.coordinate,
                    bearingDegrees = sampled.bearingDegrees,
                    previousStationId = ordered[i].id,
                    nextStationId = nextStation.id,
                    nextStationName = nextStation.nameZh,
                    secondsToNextStation = (arrivalAtNext - elapsedInDirection).toInt().coerceAtLeast(1),
                    segmentProgress = progress,
                    isAtStation = false,
                    trackDistanceMeters = dist
                )
            }

            cursor = arrivalAtNext
        }

        // Fallback（理論上不會到達）
        val last = ordered.last()
        val dist = trackGeometry.stationDistances[last.id] ?: 0.0
        val sampled = trackGeometry.sampleAtDistance(dist, direction)
        return LiveTrain(
            id = id,
            direction = direction,
            coordinate = sampled.coordinate,
            bearingDegrees = sampled.bearingDegrees,
            previousStationId = last.id,
            nextStationId = last.id,
            nextStationName = last.nameZh,
            secondsToNextStation = 0,
            segmentProgress = 1.0,
            isAtStation = true,
            trackDistanceMeters = dist
        )
    }
}
