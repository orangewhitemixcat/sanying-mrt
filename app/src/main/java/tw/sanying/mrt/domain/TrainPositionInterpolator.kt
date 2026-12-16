package tw.sanying.mrt.domain

import tw.sanying.mrt.domain.model.LiveTrain
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TrainDirection

/**
 * 將各站即時到站預估秒數（LiveBoard）轉換為軌道上的即時列車位置。
 *
 * 原理：
 * 針對每一個行駛方向，逐一檢查相鄰站點區間 (prev -> next)：
 * 若目標站 `next` 的最近一班車預估秒數小於該區間標準行駛時間，
 * 即代表該班列車目前位於 `prev` 與 `next` 之間（或正在 `next` 站月台停靠），
 * 再依進度百分比投影到軌道折線上，避免同一班列車被下游多站重複渲染。
 */
object TrainPositionInterpolator {

    private const val AT_STATION_THRESHOLD_SECONDS = 15
    private const val DWELL_TOLERANCE_SECONDS = 18

    fun inferTrainsFromLiveBoard(
        stations: List<Station>,
        trackGeometry: TrackGeometry,
        arrivalsByStation: Map<String, List<StationArrival>>
    ): List<LiveTrain> {
        if (stations.size < 2) return emptyList()
        val ordered = stations.sortedBy { it.sequence }
        val result = mutableListOf<LiveTrain>()

        // 1. 順行：LB01 頂埔 -> LB12 鶯桃福德
        result += inferDirectionTrains(
            orderedStations = ordered,
            direction = TrainDirection.TO_YINGTAO_FUDE,
            trackGeometry = trackGeometry,
            arrivalsByStation = arrivalsByStation
        )

        // 2. 逆行：LB12 鶯桃福德 -> LB01 頂埔
        result += inferDirectionTrains(
            orderedStations = ordered.reversed(),
            direction = TrainDirection.TO_DINGPU,
            trackGeometry = trackGeometry,
            arrivalsByStation = arrivalsByStation
        )

        return result
    }

    private fun inferDirectionTrains(
        orderedStations: List<Station>,
        direction: TrainDirection,
        trackGeometry: TrackGeometry,
        arrivalsByStation: Map<String, List<StationArrival>>
    ): List<LiveTrain> {
        val trains = mutableListOf<LiveTrain>()

        // 檢查起點站是否有即將發車或正停靠月台的列車
        val originStation = orderedStations.first()
        val originArrival = earliestValidArrival(arrivalsByStation[originStation.id], direction)
        if (originArrival != null && originArrival.estimateSeconds <= 40) {
            val originDist = trackGeometry.stationDistances[originStation.id] ?: 0.0
            val sampled = trackGeometry.sampleAtDistance(originDist, direction)
            trains += LiveTrain(
                id = "${direction.code}_${originStation.id}_ORIGIN",
                direction = direction,
                coordinate = sampled.coordinate,
                bearingDegrees = sampled.bearingDegrees,
                previousStationId = originStation.id,
                nextStationId = orderedStations[1].id,
                nextStationName = originStation.nameZh,
                secondsToNextStation = originArrival.estimateSeconds,
                segmentProgress = 0.0,
                isAtStation = true,
                trackDistanceMeters = originDist
            )
        }

        // 逐段檢查後續車站區間 (prev -> curr)
        for (index in 1 until orderedStations.size) {
            val prev = orderedStations[index - 1]
            val curr = orderedStations[index]
            val nextArrival = earliestValidArrival(arrivalsByStation[curr.id], direction) ?: continue
            val eta = nextArrival.estimateSeconds
            val segmentTravelSeconds = segmentTravelSeconds(prev, curr).coerceAtLeast(60)

            // 若預估到站秒數落在本區間行駛時間內，表示列車正行駛於此區間或已進站
            if (eta <= segmentTravelSeconds + DWELL_TOLERANCE_SECONDS) {
                // 避免前一站也在進站中時因時間誤差同時產生兩台車
                val prevArrival = earliestValidArrival(arrivalsByStation[prev.id], direction)
                val isDuplicateOfPrevStation = prevArrival != null &&
                    prevArrival.estimateSeconds <= AT_STATION_THRESHOLD_SECONDS &&
                    eta >= segmentTravelSeconds - 10
                if (isDuplicateOfPrevStation) continue

                val isAtStation = eta <= AT_STATION_THRESHOLD_SECONDS
                val progress = if (isAtStation) {
                    1.0
                } else {
                    (1.0 - (eta.toDouble() / segmentTravelSeconds.toDouble())).coerceIn(0.05, 0.96)
                }

                val trackDist = trackGeometry.distanceBetweenStations(prev.id, curr.id, progress)
                val sampled = trackGeometry.sampleAtDistance(trackDist, direction)

                trains += LiveTrain(
                    id = "${direction.code}_${prev.id}_${curr.id}",
                    direction = direction,
                    coordinate = sampled.coordinate,
                    bearingDegrees = sampled.bearingDegrees,
                    previousStationId = prev.id,
                    nextStationId = curr.id,
                    nextStationName = curr.nameZh,
                    secondsToNextStation = eta,
                    segmentProgress = progress,
                    isAtStation = isAtStation,
                    trackDistanceMeters = trackDist
                )
            }
        }

        return trains
    }

    /**
     * 在兩次 API 輪詢之間，依每秒經過時間平順推進列車位置，讓地圖上的列車如真實運行般滑動。
     */
    fun advanceTrainsSmoothly(
        trains: List<LiveTrain>,
        stations: List<Station>,
        trackGeometry: TrackGeometry,
        deltaSeconds: Double
    ): List<LiveTrain> {
        if (deltaSeconds <= 0.0 || trains.isEmpty()) return trains
        val stationById = stations.associateBy { it.id }

        return trains.map { train ->
            if (train.isAtStation || train.secondsToNextStation <= AT_STATION_THRESHOLD_SECONDS) {
                train.copy(
                    secondsToNextStation = (train.secondsToNextStation - deltaSeconds.toInt()).coerceAtLeast(0),
                    isAtStation = true
                )
            } else {
                val prev = stationById[train.previousStationId]
                val next = stationById[train.nextStationId]
                if (prev == null || next == null) {
                    train
                } else {
                    val segTime = segmentTravelSeconds(prev, next).coerceAtLeast(60).toDouble()
                    val newSeconds = (train.secondsToNextStation - deltaSeconds).coerceAtLeast(0.0)
                    val isNowAtStation = newSeconds <= AT_STATION_THRESHOLD_SECONDS
                    val newProgress = if (isNowAtStation) {
                        1.0
                    } else {
                        (train.segmentProgress + (deltaSeconds / segTime)).coerceIn(0.0, 0.98)
                    }
                    val newDist = trackGeometry.distanceBetweenStations(prev.id, next.id, newProgress)
                    val sampled = trackGeometry.sampleAtDistance(newDist, train.direction)
                    train.copy(
                        coordinate = sampled.coordinate,
                        bearingDegrees = sampled.bearingDegrees,
                        secondsToNextStation = newSeconds.toInt(),
                        segmentProgress = newProgress,
                        isAtStation = isNowAtStation,
                        trackDistanceMeters = newDist
                    )
                }
            }
        }
    }

    private fun earliestValidArrival(
        arrivals: List<StationArrival>?,
        direction: TrainDirection
    ): StationArrival? {
        return arrivals
            ?.filter { it.direction == direction && it.serviceStatus == 0 && it.estimateSeconds >= 0 }
            ?.minByOrNull { it.estimateSeconds }
    }

    private fun segmentTravelSeconds(a: Station, b: Station): Int {
        return if (a.sequence < b.sequence) a.travelSecondsToNext else b.travelSecondsToNext
    }
}
