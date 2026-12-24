package tw.sanying.mrt.data

import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.LineTrack
import tw.sanying.mrt.domain.model.LiveTrain
import tw.sanying.mrt.domain.model.MrtLineConfig
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TrainDirection
import tw.sanying.mrt.domain.model.TransitSnapshot

/**
 * 捷運高擬真物理列車模擬器（開箱即用，免 TDX API Key，支援任意路線設定）。
 *
 * - 預先建立並快取 [trackGeometry] 與累積時間軸，每秒產生快照時不再重複投影或配置幾何物件
 * - 依據真實站間行駛秒數運行、到站停靠 22 秒
 * - 同步產生精確的各站雙向電子看板倒數，與地圖上的列車座標 100% 吻合
 */
class SimulatedTransitProvider(
    val lineConfig: MrtLineConfig = SanyingStaticData.lineConfig,
    private val stations: List<Station> = SanyingStaticData.stations,
    private val trackPolyline: List<GeoCoordinate> = SanyingStaticData.fallbackTrackPolyline,
    private val trainsPerDirection: Int = 3
) {
    val trackGeometry: TrackGeometry = TrackGeometry(trackPolyline, stations)
    private val dwellSeconds = 22.0

    // 預先建立單程各站抵達與離站的累積時間軸（順行與逆行）
    private val forwardArrivalTimes: DoubleArray
    private val reverseArrivalTimes: DoubleArray
    private val reversedStations: List<Station> = stations.reversed()
    private val oneWayDurationSeconds: Double

    init {
        val n = stations.size
        forwardArrivalTimes = DoubleArray(n)
        var t = 0.0
        for (i in 0 until n) {
            forwardArrivalTimes[i] = t
            t += dwellSeconds
            if (i < n - 1) {
                t += stations[i].travelSecondsToNext.toDouble()
            }
        }
        oneWayDurationSeconds = t

        reverseArrivalTimes = DoubleArray(n)
        var revT = 0.0
        for (i in 0 until n) {
            reverseArrivalTimes[i] = revT
            revT += dwellSeconds
            if (i < n - 1) {
                revT += reversedStations[i + 1].travelSecondsToNext.toDouble()
            }
        }
    }

    /**
     * 依據系統時間產生當前瞬時的列車位置與全線各站電子看板快照。
     */
    fun generateSnapshot(nowMillis: Long = System.currentTimeMillis()): TransitSnapshot {
        val nowSec = nowMillis / 1000.0
        val countPerDir = trainsPerDirection.coerceAtLeast(1)
        val headwaySeconds = oneWayDurationSeconds / countPerDir

        val trains = mutableListOf<LiveTrain>()
        val arrivalsMap = stations.associate { it.id to mutableListOf<StationArrival>() }

        // 順行（站序遞增）
        val forwardDest = lineConfig.forwardTerminalName
        for (idx in 0 until countPerDir) {
            val elapsed = (nowSec + idx * headwaySeconds) % oneWayDurationSeconds
            trains += buildTrainState(
                id = "SIM_${lineConfig.lineId}_F_${idx + 1}",
                direction = TrainDirection.FORWARD,
                destinationName = forwardDest,
                elapsedInDirection = elapsed
            )
            for (stationIdx in stations.indices) {
                var eta = forwardArrivalTimes[stationIdx] - elapsed
                if (eta < -dwellSeconds) {
                    eta += oneWayDurationSeconds
                }
                val clampedEta = eta.coerceAtLeast(0.0).toInt()
                arrivalsMap[stations[stationIdx].id]?.add(
                    StationArrival(
                        stationId = stations[stationIdx].id,
                        lineId = lineConfig.lineId,
                        direction = TrainDirection.FORWARD,
                        destinationName = forwardDest,
                        estimateSeconds = clampedEta,
                        updatedAtMillis = nowMillis
                    )
                )
            }
        }

        // 逆行（站序遞減，錯開約半個班距）
        val reverseDest = lineConfig.reverseTerminalName
        for (idx in 0 until countPerDir) {
            val elapsed = (nowSec + idx * headwaySeconds + headwaySeconds * 0.45) % oneWayDurationSeconds
            trains += buildTrainState(
                id = "SIM_${lineConfig.lineId}_R_${idx + 1}",
                direction = TrainDirection.REVERSE,
                destinationName = reverseDest,
                elapsedInDirection = elapsed
            )
            for (revIdx in reversedStations.indices) {
                var eta = reverseArrivalTimes[revIdx] - elapsed
                if (eta < -dwellSeconds) {
                    eta += oneWayDurationSeconds
                }
                val clampedEta = eta.coerceAtLeast(0.0).toInt()
                arrivalsMap[reversedStations[revIdx].id]?.add(
                    StationArrival(
                        stationId = reversedStations[revIdx].id,
                        lineId = lineConfig.lineId,
                        direction = TrainDirection.REVERSE,
                        destinationName = reverseDest,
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
            lines = listOf(lineConfig),
            stations = stations,
            tracks = listOf(LineTrack(lineConfig, trackGeometry.points)),
            arrivalsByStation = sortedArrivals,
            trains = trains,
            updatedAtMillis = nowMillis,
            sourceMode = DataSourceMode.SIMULATED
        )
    }

    private fun buildTrainState(
        id: String,
        direction: TrainDirection,
        destinationName: String,
        elapsedInDirection: Double
    ): LiveTrain {
        val ordered = if (direction == TrainDirection.FORWARD) stations else reversedStations
        var cursor = 0.0

        for (i in ordered.indices) {
            val departFromI = cursor + dwellSeconds

            // 正在第 i 站停靠中
            if (elapsedInDirection <= departFromI || i == ordered.lastIndex) {
                val st = ordered[i]
                val prevId = if (i > 0) ordered[i - 1].id else st.id
                val dist = trackGeometry.stationDistances[st.id] ?: 0.0
                val sampled = trackGeometry.sampleAtDistance(dist, direction)
                return LiveTrain(
                    id = id,
                    lineId = lineConfig.lineId,
                    direction = direction,
                    destinationName = destinationName,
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
            val segTravel = if (direction == TrainDirection.FORWARD) {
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
                    lineId = lineConfig.lineId,
                    direction = direction,
                    destinationName = destinationName,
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

        val last = ordered.last()
        val dist = trackGeometry.stationDistances[last.id] ?: 0.0
        val sampled = trackGeometry.sampleAtDistance(dist, direction)
        return LiveTrain(
            id = id,
            lineId = lineConfig.lineId,
            direction = direction,
            destinationName = destinationName,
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
