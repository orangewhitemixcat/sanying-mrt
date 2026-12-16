package tw.sanying.mrt.ui.map

import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import tw.sanying.mrt.data.SanyingStaticData
import tw.sanying.mrt.domain.model.GeoCoordinate
import tw.sanying.mrt.domain.model.LiveTrain
import tw.sanying.mrt.domain.model.MapTileStyle
import tw.sanying.mrt.domain.model.Station

/**
 * 控制 OpenStreetMap 鏡頭移動的一次性指令。
 */
sealed interface MapCameraCommand {
    data object FitWholeLine : MapCameraCommand
    data class FocusCoordinate(val coordinate: GeoCoordinate, val zoom: Double = 15.2) : MapCameraCommand
    data object CenterOnUser : MapCameraCommand
}

/**
 * 免 API Key 的 OpenStreetMap 互動地圖元件（osmdroid）：
 * - 繪製三鶯線水藍色實體軌道（外框光暈 + 主線）
 * - 顯示 12 座車站標記，點擊可查看即時電子看板
 * - 每秒平滑更新雙向即時列車位置與航向箭頭，不重建地圖避免閃爍
 */
@Composable
fun OsmTrainMap(
    stations: List<Station>,
    trackPolyline: List<GeoCoordinate>,
    trains: List<LiveTrain>,
    selectedStationId: String?,
    favoriteStationIds: Set<String>,
    mapTileStyle: MapTileStyle,
    hasLocationPermission: Boolean,
    cameraCommand: Pair<Long, MapCameraCommand>?,
    onStationClick: (Station) -> Unit,
    onTrainClick: (LiveTrain) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // 保存可複用的 Overlay 參考，確保每秒更新列車時不造成閃爍與記憶體浪費
    val holder = remember { MapOverlayHolder() }

    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 11.0
            maxZoomLevel = 19.0
            isTilesScaledToDpi = true
            controller.setZoom(SanyingStaticData.DEFAULT_ZOOM)
            controller.setCenter(
                GeoPoint(
                    SanyingStaticData.defaultCenter.latitude,
                    SanyingStaticData.defaultCenter.longitude
                )
            )
        }
    }

    // 綁定 Activity 生命週期
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.myLocationOverlay?.disableMyLocation()
            mapView.onDetach()
        }
    }

    // 切換標準街道圖 / 深色夜間底圖（透過 ColorFilter，完全免額外 API Key）
    LaunchedEffect(mapTileStyle) {
        val filter = if (mapTileStyle == MapTileStyle.DARK_MUTED) {
            TilesOverlay.INVERT_COLORS
        } else {
            null
        }
        mapView.overlayManager.tilesOverlay.setColorFilter(filter)
        mapView.invalidate()
    }

    // 定位圖層管理（僅在取得權限時開啟）
    LaunchedEffect(hasLocationPermission) {
        if (hasLocationPermission) {
            if (holder.myLocationOverlay == null) {
                val locOverlay = MyLocationNewOverlay(GpsMyLocationProvider(context), mapView).apply {
                    enableMyLocation()
                }
                holder.myLocationOverlay = locOverlay
                mapView.overlays.add(locOverlay)
            } else {
                holder.myLocationOverlay?.enableMyLocation()
            }
        } else {
            holder.myLocationOverlay?.disableMyLocation()
        }
        mapView.invalidate()
    }

    // 更新三鶯線軌道折線
    LaunchedEffect(trackPolyline, mapTileStyle) {
        holder.trackCasing?.let { mapView.overlays.remove(it) }
        holder.trackMain?.let { mapView.overlays.remove(it) }

        val geoPoints = trackPolyline.map { GeoPoint(it.latitude, it.longitude) }
        if (geoPoints.size >= 2) {
            val casing = Polyline(mapView).apply {
                setPoints(geoPoints)
                outlinePaint.color = if (mapTileStyle == MapTileStyle.DARK_MUTED) {
                    0xAA0F172A.toInt()
                } else {
                    0xE6FFFFFF.toInt()
                }
                outlinePaint.strokeWidth = 17f
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
            }
            val mainLine = Polyline(mapView).apply {
                setPoints(geoPoints)
                outlinePaint.color = SanyingStaticData.LINE_COLOR_HEX
                outlinePaint.strokeWidth = 10.5f
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
            }
            holder.trackCasing = casing
            holder.trackMain = mainLine
            // 軌道置於底層（在車站與列車標記之下）
            mapView.overlays.add(0, casing)
            mapView.overlays.add(1, mainLine)
            mapView.invalidate()
        }
    }

    // 更新 12 座車站標記
    LaunchedEffect(stations, selectedStationId, favoriteStationIds, mapTileStyle) {
        holder.stationMarkers.values.forEach { mapView.overlays.remove(it) }
        holder.stationMarkers.clear()

        val isDark = mapTileStyle == MapTileStyle.DARK_MUTED
        stations.forEach { station ->
            val isSelected = station.id == selectedStationId
            val isFav = favoriteStationIds.contains(station.id)
            val marker = Marker(mapView).apply {
                position = GeoPoint(station.coordinate.latitude, station.coordinate.longitude)
                title = "${station.id} ${station.nameZh}"
                icon = MapMarkerDrawables.createStationDrawable(
                    context = context,
                    station = station,
                    isSelected = isSelected,
                    isFavorite = isFav,
                    isDarkMap = isDark
                )
                // 錨點對準底部圓點中心
                setAnchor(Marker.ANCHOR_CENTER, 0.78f)
                setOnMarkerClickListener { _, _ ->
                    onStationClick(station)
                    true
                }
            }
            holder.stationMarkers[station.id] = marker
            // 讓車站標記維持在列車標記之下，避免遮擋移動中的列車
            val insertIndex = (mapView.overlays.size - holder.trainMarkers.size).coerceAtLeast(0)
            mapView.overlays.add(insertIndex, marker)
        }
        mapView.invalidate()
    }

    // 高頻平滑更新即時列車標記（直接複用既有 Marker 實例）
    LaunchedEffect(trains) {
        val activeIds = trains.map { it.id }.toSet()
        // 移除不再存在的列車標記
        val staleIds = holder.trainMarkers.keys.filter { it !in activeIds }
        staleIds.forEach { staleId ->
            holder.trainMarkers.remove(staleId)?.let { mapView.overlays.remove(it) }
        }

        trains.forEach { train ->
            val existing = holder.trainMarkers[train.id]
            val drawable = MapMarkerDrawables.createTrainDrawable(
                context = context,
                direction = train.direction,
                bearingDegrees = train.bearingDegrees,
                isAtStation = train.isAtStation
            )
            if (existing != null) {
                existing.position = GeoPoint(train.coordinate.latitude, train.coordinate.longitude)
                existing.icon = drawable
                existing.title = "${train.direction.label} · ${train.statusSummary()}"
                existing.setOnMarkerClickListener { _, _ ->
                    onTrainClick(train)
                    true
                }
            } else {
                val marker = Marker(mapView).apply {
                    position = GeoPoint(train.coordinate.latitude, train.coordinate.longitude)
                    icon = drawable
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = "${train.direction.label} · ${train.statusSummary()}"
                    setOnMarkerClickListener { _, _ ->
                        onTrainClick(train)
                        true
                    }
                }
                holder.trainMarkers[train.id] = marker
                mapView.overlays.add(marker)
            }
        }
        mapView.invalidate()
    }

    // 處理一次性鏡頭控制指令
    LaunchedEffect(cameraCommand) {
        val cmd = cameraCommand?.second ?: return@LaunchedEffect
        when (cmd) {
            is MapCameraCommand.FitWholeLine -> {
                if (stations.size >= 2) {
                    val north = stations.maxOf { it.coordinate.latitude } + 0.008
                    val south = stations.minOf { it.coordinate.latitude } - 0.008
                    val east = stations.maxOf { it.coordinate.longitude } + 0.010
                    val west = stations.minOf { it.coordinate.longitude } - 0.010
                    mapView.zoomToBoundingBox(BoundingBox(north, east, south, west), true, 64)
                } else {
                    mapView.controller.animateTo(
                        GeoPoint(SanyingStaticData.defaultCenter.latitude, SanyingStaticData.defaultCenter.longitude),
                        SanyingStaticData.DEFAULT_ZOOM,
                        450L
                    )
                }
            }
            is MapCameraCommand.FocusCoordinate -> {
                mapView.controller.animateTo(
                    GeoPoint(cmd.coordinate.latitude, cmd.coordinate.longitude),
                    cmd.zoom,
                    450L
                )
            }
            is MapCameraCommand.CenterOnUser -> {
                val myLoc = holder.myLocationOverlay?.myLocation
                if (myLoc != null) {
                    mapView.controller.animateTo(myLoc, 15.0, 450L)
                }
            }
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier
    )
}

private class MapOverlayHolder {
    var trackCasing: Polyline? = null
    var trackMain: Polyline? = null
    var myLocationOverlay: MyLocationNewOverlay? = null
    val stationMarkers: MutableMap<String, Marker> = mutableMapOf()
    val trainMarkers: MutableMap<String, Marker> = mutableMapOf()
}
