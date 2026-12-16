package tw.sanying.mrt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.sanying.mrt.data.SanyingStaticData
import tw.sanying.mrt.data.SimulatedTransitProvider
import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.TrainPositionInterpolator
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TrainDirection

class TrackAndInterpolatorTest {

    @Test
    fun parseWktLineString_extractsValidCoordinates() {
        val wkt = "LINESTRING(121.4199 24.9593, 121.41235 24.95374, 121.4029 24.9444)"
        val points = TrackGeometry.parseWktLineString(wkt)
        assertEquals(3, points.size)
        assertEquals(24.9593, points[0].latitude, 1e-5)
        assertEquals(121.4199, points[0].longitude, 1e-5)
    }

    @Test
    fun parseWktMultiLineString_stitchesUnorderedAndReversedSegments() {
        // 模擬真實 TDX NTMC Shape LB 的 4 段亂序且第 4 段反向結構
        val wkt = "MULTILINESTRING(" +
            "(121.330 24.966, 121.360 24.950, 121.388 24.938)," +
            "(121.408 24.950, 121.418 24.959)," +
            "(121.388 24.938, 121.408 24.950)," +
            "(121.421 24.961, 121.418 24.959)" +
            ")"
        val points = TrackGeometry.parseWktLineString(wkt)
        // 應完整拼接全部 4 段（去重相鄰接點後共 6 個連續點），不會漏掉任何一段
        assertEquals(6, points.size)
        assertEquals(24.966, points.first().latitude, 1e-5)
        assertEquals(24.961, points.last().latitude, 1e-5)
    }

    @Test
    fun trackGeometry_hasMonotonicStationDistancesAndRealisticLength() {
        val geometry = TrackGeometry(
            rawPolyline = SanyingStaticData.fallbackTrackPolyline,
            stations = SanyingStaticData.stations
        )
        // 三鶯線主線約 14.29 公里，折線應落在 11 ~ 17 公里之間
        assertTrue(
            "預期路線長度約 11~17 公里，實際為 ${geometry.totalLengthMeters}",
            geometry.totalLengthMeters in 11_000.0..17_000.0
        )

        var prev = -1.0
        for (station in SanyingStaticData.stations) {
            val dist = geometry.stationDistances[station.id]!!
            assertTrue("車站 ${station.id} 累積距離應遞增", dist >= prev)
            prev = dist
        }
    }

    @Test
    fun interpolator_detectsSingleTrainWithoutDownstreamDuplicates() {
        val geometry = TrackGeometry(
            rawPolyline = SanyingStaticData.fallbackTrackPolyline,
            stations = SanyingStaticData.stations
        )
        val now = 1_700_000_000_000L

        // 模擬一班往鶯桃福德的列車正行駛在 LB02 -> LB03 中間（距離 LB03 還有 60 秒）
        // 下游 LB04 還有 60 + 135 = 195 秒（大於 LB03->LB04 的 135 秒），因此不該被重複算成第二班車
        val arrivals = mapOf(
            "LB03" to listOf(
                StationArrival("LB03", TrainDirection.TO_YINGTAO_FUDE, "鶯桃福德", 60, 0, now)
            ),
            "LB04" to listOf(
                StationArrival("LB04", TrainDirection.TO_YINGTAO_FUDE, "鶯桃福德", 195, 0, now)
            )
        )

        val trains = TrainPositionInterpolator.inferTrainsFromLiveBoard(
            stations = SanyingStaticData.stations,
            trackGeometry = geometry,
            arrivalsByStation = arrivals
        )

        assertEquals(1, trains.size)
        val train = trains.first()
        assertEquals("LB02", train.previousStationId)
        assertEquals("LB03", train.nextStationId)
        assertFalse(train.isAtStation)
        assertTrue(train.segmentProgress in 0.4..0.6)
    }

    @Test
    fun simulatedProvider_generatesSixBidirectionalTrainsAndAllStations() {
        val provider = SimulatedTransitProvider()
        val snapshot = provider.generateSnapshot(nowMillis = 1_700_000_123_000L)

        assertEquals(12, snapshot.stations.size)
        assertEquals(6, snapshot.trains.size)
        assertEquals(3, snapshot.trains.count { it.direction == TrainDirection.TO_YINGTAO_FUDE })
        assertEquals(3, snapshot.trains.count { it.direction == TrainDirection.TO_DINGPU })
        assertEquals(12, snapshot.arrivalsByStation.size)
    }
}
