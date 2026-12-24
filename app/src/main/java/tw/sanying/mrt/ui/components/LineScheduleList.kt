package tw.sanying.mrt.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import tw.sanying.mrt.data.SanyingStaticData
import tw.sanying.mrt.domain.model.LiveTrain
import tw.sanying.mrt.domain.model.MrtLineConfig
import tw.sanying.mrt.domain.model.Station
import tw.sanying.mrt.domain.model.StationArrival
import tw.sanying.mrt.domain.model.TrainDirection

/**
 * 全線垂直路線動態表視圖（可與 OpenStreetMap 地圖自由切換，支援單線或多線車站）。
 * 點選任一車站可直接切回地圖並聚焦於該站。
 */
@Composable
fun LineScheduleList(
    linesById: Map<String, MrtLineConfig>,
    stations: List<Station>,
    arrivalsByStation: Map<String, List<StationArrival>>,
    trains: List<LiveTrain>,
    favoriteStationIds: Set<String>,
    onStationClick: (Station) -> Unit,
    onToggleFavorite: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var onlyFavorites by remember { mutableStateOf(false) }

    val displayedStations = remember(stations, favoriteStationIds, onlyFavorites) {
        if (onlyFavorites && favoriteStationIds.isNotEmpty()) {
            stations.filter { it.id in favoriteStationIds }
        } else {
            stations
        }
    }

    val fallbackLine = remember(linesById) {
        linesById.values.firstOrNull() ?: SanyingStaticData.lineConfig
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 篩選列
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = !onlyFavorites,
                onClick = { onlyFavorites = false },
                label = { Text("全線 ${stations.size} 站") }
            )
            FilterChip(
                selected = onlyFavorites,
                onClick = { onlyFavorites = true },
                label = { Text("收藏車站 (${favoriteStationIds.size})") },
                enabled = favoriteStationIds.isNotEmpty()
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(displayedStations, key = { _, st -> st.id }) { _, station ->
                val line = linesById[station.lineId] ?: fallbackLine
                val stationArrivals = arrivalsByStation[station.id].orEmpty()
                val forwardArrival = stationArrivals
                    .filter { it.direction == TrainDirection.FORWARD }
                    .minByOrNull { it.estimateSeconds }
                val reverseArrival = stationArrivals
                    .filter { it.direction == TrainDirection.REVERSE }
                    .minByOrNull { it.estimateSeconds }

                // 標示目前停靠或剛接近本站的即時列車
                val nearbyTrains = trains.filter {
                    it.nextStationId == station.id && (it.isAtStation || it.secondsToNextStation <= 40)
                }

                StationLineRow(
                    line = line,
                    station = station,
                    forwardArrival = forwardArrival,
                    reverseArrival = reverseArrival,
                    nearbyTrains = nearbyTrains,
                    isFavorite = station.id in favoriteStationIds,
                    onClick = { onStationClick(station) },
                    onToggleFavorite = { onToggleFavorite(station.id) }
                )
            }
        }
    }
}

@Composable
private fun StationLineRow(
    line: MrtLineConfig,
    station: Station,
    forwardArrival: StationArrival?,
    reverseArrival: StationArrival?,
    nearbyTrains: List<LiveTrain>,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    val lineColor = Color(line.colorHex)
    val forwardColor = Color(line.forwardColorHex)
    val reverseColor = Color(line.reverseColorHex)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左側路線節點與站號
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(50.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = lineColor
                ) {
                    Text(
                        text = station.id,
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                if (nearbyTrains.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        nearbyTrains.forEach { train ->
                            val dotColor = Color(line.directionColorHex(train.direction))
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DirectionsTransit,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // 中間站名與雙向倒數
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = station.nameZh,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (!station.subNameZh.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = station.subNameZh,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!station.transferInfo.isNullOrBlank()) {
                    Text(
                        text = station.transferInfo,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactEtaPill(
                        prefix = line.forwardShortLabel,
                        text = if (station.id == line.forwardTerminalId) "終點" else forwardArrival?.formattedCountdown() ?: "--",
                        color = forwardColor
                    )
                    CompactEtaPill(
                        prefix = line.reverseShortLabel,
                        text = if (station.id == line.reverseTerminalId) "終點" else reverseArrival?.formattedCountdown() ?: "--",
                        color = reverseColor
                    )
                }
            }

            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    contentDescription = "收藏",
                    tint = if (isFavorite) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CompactEtaPill(
    prefix: String,
    text: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.10f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$prefix ",
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
