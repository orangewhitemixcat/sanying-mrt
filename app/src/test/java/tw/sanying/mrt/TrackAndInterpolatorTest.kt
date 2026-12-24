package tw.sanying.mrt

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.sanying.mrt.data.SanyingStaticData
import tw.sanying.mrt.data.SimulatedTransitProvider
import tw.sanying.mrt.data.TransitRepository
import tw.sanying.mrt.data.UserPreferences
import tw.sanying.mrt.data.tdx.TdxApiClient
import tw.sanying.mrt.data.tdx.TdxNameType
import tw.sanying.mrt.data.tdx.TdxServiceDay
import tw.sanying.mrt.data.tdx.TdxStationTimeTableItem
import tw.sanying.mrt.data.tdx.TdxTimetableEntry
import tw.sanying.mrt.data.tdx.TdxTravelSegment
import tw.sanying.mrt.domain.TrackGeometry
import tw.sanying.mrt.domain.TrainPositionInterpolator
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.MrtLineConfig
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TrainDirection
import tw.sanying.mrt.ui.map.MapMarkerDrawables
import java.time.ZoneId
import java.time.ZonedDateTime

class TrackAndInterpolatorTest {

    private val taipeiZone = ZoneId.of("Asia/Taipei")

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
        // 下游 LB04 還有 60 + 135 = 195 秒（大於 LB03->LB04 的 112 秒），因此不該被重複算成第二班車
        val arrivals = mapOf(
            "LB03" to listOf(
                StationArrival("LB03", SanyingStaticData.LINE_ID, TrainDirection.FORWARD, "鶯桃福德", 60, 0, now)
            ),
            "LB04" to listOf(
                StationArrival("LB04", SanyingStaticData.LINE_ID, TrainDirection.FORWARD, "鶯桃福德", 195, 0, now)
            )
        )

        val trains = TrainPositionInterpolator.inferTrainsFromLiveBoard(
            line = SanyingStaticData.lineConfig,
            stations = SanyingStaticData.stations,
            trackGeometry = geometry,
            arrivalsByStation = arrivals
        )

        assertEquals(1, trains.size)
        val train = trains.first()
        assertEquals("LB02", train.previousStationId)
        assertEquals("LB03", train.nextStationId)
        assertEquals(SanyingStaticData.LINE_ID, train.lineId)
        assertFalse(train.isAtStation)
        assertTrue(train.segmentProgress in 0.4..0.6)
    }

    @Test
    fun simulatedProvider_generatesSixBidirectionalTrainsAndAllStations() {
        val provider = SimulatedTransitProvider()
        val snapshot = provider.generateSnapshot(nowMillis = 1_700_000_123_000L)

        assertEquals(1, snapshot.lines.size)
        assertEquals(12, snapshot.stations.size)
        assertEquals(6, snapshot.trains.size)
        assertEquals(3, snapshot.trains.count { it.direction == TrainDirection.FORWARD })
        assertEquals(3, snapshot.trains.count { it.direction == TrainDirection.REVERSE })
        assertEquals(12, snapshot.arrivalsByStation.size)
    }

    @Test
    fun transitRepository_reusesTrackGeometryInSimulatedMode() = runTest {
        val repo = TransitRepository()
        val prefs = UserPreferences(dataSourceMode = DataSourceMode.SIMULATED)

        repo.fetchSnapshot(prefs)
        val firstGeometry = repo.currentTrackGeometries()[SanyingStaticData.LINE_ID]

        repo.fetchSnapshot(prefs)
        val secondGeometry = repo.currentTrackGeometries()[SanyingStaticData.LINE_ID]

        assertSame("模擬模式下應重複使用快取的 TrackGeometry 實例", firstGeometry, secondGeometry)
    }

    @Test
    fun quantizeBearing_groupsAnglesIntoFiveDegreeBucketsAndWraps360() {
        assertEquals(0, MapMarkerDrawables.quantizeBearing(0f))
        assertEquals(0, MapMarkerDrawables.quantizeBearing(2.4f))
        assertEquals(5, MapMarkerDrawables.quantizeBearing(2.6f))
        assertEquals(0, MapMarkerDrawables.quantizeBearing(358f))
        assertEquals(0, MapMarkerDrawables.quantizeBearing(360f))
        assertEquals(350, MapMarkerDrawables.quantizeBearing(-10f))
    }

    @Test
    fun computeArrivalsFromTimetables_handlesMidnightCrossingAndServiceDayBoundary() {
        val weekdayOnly = TdxServiceDay(
            monday = true,
            tuesday = true,
            wednesday = true,
            thursday = true,
            friday = true,
            saturday = false,
            sunday = false
        )
        val weekendOnly = TdxServiceDay(
            saturday = true,
            sunday = true
        )

        val tables = listOf(
            // 週五（平日）有 00:15 末班車
            TdxStationTimeTableItem(
                lineId = "LB",
                stationId = "LB01",
                destinationStationId = "LB12",
                destinationStationName = TdxNameType(zhTw = "鶯桃福德"),
                serviceDay = weekdayOnly,
                timetables = listOf(
                    TdxTimetableEntry(1, "06:00", "06:00"),
                    TdxTimetableEntry(2, "23:50", "23:50"),
                    TdxTimetableEntry(3, "00:15", "00:15")
                )
            ),
            // 週六（假日）首班 06:05，無 00:15
            TdxStationTimeTableItem(
                lineId = "LB",
                stationId = "LB01",
                destinationStationId = "LB12",
                destinationStationName = TdxNameType(zhTw = "鶯桃福德"),
                serviceDay = weekendOnly,
                timetables = listOf(
                    TdxTimetableEntry(1, "06:05", "06:05"),
                    TdxTimetableEntry(2, "23:40", "23:40")
                )
            )
        )

        // 1. 週五 23:55：應正確抓到 00:15（20 分 = 1200 秒），不應誤判末班車已過
        val fri2355 = ZonedDateTime.of(2026, 12, 25, 23, 55, 0, 0, taipeiZone).toInstant().toEpochMilli()
        val at2355 = TdxApiClient.computeArrivalsFromTimetables(tables, SanyingStaticData.lineConfig, fri2355)
        val first2355 = at2355["LB01"]?.first()!!
        assertEquals(0, first2355.serviceStatus)
        assertEquals(1200, first2355.estimateSeconds)

        // 2. 週六 00:10：屬週五跨夜營運日，應沿用週五班表抓到 00:15（5 分 = 300 秒）
        val sat0010 = ZonedDateTime.of(2026, 12, 26, 0, 10, 0, 0, taipeiZone).toInstant().toEpochMilli()
        val at0010 = TdxApiClient.computeArrivalsFromTimetables(tables, SanyingStaticData.lineConfig, sat0010)
        val first0010 = at0010["LB01"]?.first()!!
        assertEquals(0, first0010.serviceStatus)
        assertEquals(300, first0010.estimateSeconds)

        // 3. 週六 01:30：末班車已過（serviceStatus == 3）
        val sat0130 = ZonedDateTime.of(2026, 12, 26, 1, 30, 0, 0, taipeiZone).toInstant().toEpochMilli()
        val at0130 = TdxApiClient.computeArrivalsFromTimetables(tables, SanyingStaticData.lineConfig, sat0130)
        assertEquals(3, at0130["LB01"]?.first()?.serviceStatus)

        // 4. 週六 05:30：已進入週六營運日，應排到 06:05（35 分 = 2100 秒），不會把 00:15 排在首班車前
        val sat0530 = ZonedDateTime.of(2026, 12, 26, 5, 30, 0, 0, taipeiZone).toInstant().toEpochMilli()
        val at0530 = TdxApiClient.computeArrivalsFromTimetables(tables, SanyingStaticData.lineConfig, sat0530)
        val first0530 = at0530["LB01"]?.first()!!
        assertEquals(0, first0530.serviceStatus)
        assertEquals(2100, first0530.estimateSeconds)
    }

    @Test
    fun resolveRunTimesByLowerStation_handlesBothAscendingAndDescendingSegments() {
        val sampleStations = listOf(
            Station("BL01", "BL", 0, "頂埔", null, "Dingpu", "土城區", "", null, GeoCoordinate(24.959, 121.418), 180),
            Station("BL02", "BL", 1, "永寧", null, "Yongning", "土城區", "", null, GeoCoordinate(24.966, 121.436), 95),
            Station("BL03", "BL", 2, "土城", null, "Tucheng", "土城區", "", null, GeoCoordinate(24.973, 121.444), 0)
        )
        // 模擬 TDX TRTC 板南線由大站號往小站號逆序回傳（BL03 -> BL02 -> BL01）
        val descendingSegments = listOf(
            TdxTravelSegment(fromStationId = "BL03", toStationId = "BL02", runTime = 98),
            TdxTravelSegment(fromStationId = "BL02", toStationId = "BL01", runTime = 175)
        )

        val resolved = TdxApiClient.resolveRunTimesByLowerStation(descendingSegments, sampleStations)
        assertEquals(175, resolved["BL01"])
        assertEquals(98, resolved["BL02"])
        assertFalse(resolved.containsKey("BL03"))
    }

    @Test
    fun lineConfig_resolveDirection_handlesShortTurnTrainsByStationNumber() {
        val sampleLine = MrtLineConfig(
            lineId = "BL",
            operatorCode = "TRTC",
            lineUid = "TRTC-BL",
            nameZh = "板南線",
            colorHex = 0xFF0070BD.toInt(),
            darkColorHex = 0xFF004C8C.toInt(),
            forwardColorHex = 0xFF1565C0.toInt(),
            reverseColorHex = 0xFFD84315.toInt(),
            forwardTerminalId = "BL23",
            forwardTerminalName = "南港展覽館",
            forwardLabel = "往 南港展覽館",
            forwardShortLabel = "往南港",
            reverseTerminalId = "BL01",
            reverseTerminalName = "頂埔",
            reverseLabel = "往 頂埔",
            reverseShortLabel = "往頂埔",
            defaultCenter = GeoCoordinate(25.02, 121.52),
            defaultZoom = 12.0
        )

        // 在 BL12 台北車站往 BL05 亞東醫院區間車 -> 逆行
        assertEquals(
            TrainDirection.REVERSE,
            sampleLine.resolveDirection(stationId = "BL12", destinationStationId = "BL05", destinationName = "亞東醫院")
        )
        // 在 BL05 亞東醫院往 BL21 昆陽區間車 -> 順行
        assertEquals(
            TrainDirection.FORWARD,
            sampleLine.resolveDirection(stationId = "BL05", destinationStationId = "BL21", destinationName = "昆陽")
        )
    }
}
