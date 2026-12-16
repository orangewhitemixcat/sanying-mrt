package tw.sanying.mrt.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.sanying.mrt.domain.model.DataSourceMode
import tw.sanying.mrt.domain.model.MapTileStyle

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "sanying_mrt_prefs")

data class UserPreferences(
    val dataSourceMode: DataSourceMode = DataSourceMode.SIMULATED,
    val tdxClientId: String = "",
    val tdxClientSecret: String = "",
    val pollingIntervalSeconds: Int = 20,
    val mapTileStyle: MapTileStyle = MapTileStyle.STANDARD,
    val favoriteStationIds: Set<String> = emptySet()
)

/**
 * 使用 Jetpack DataStore 本機儲存使用者設定與收藏車站。
 */
class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val DATA_SOURCE_MODE = stringPreferencesKey("data_source_mode")
        val TDX_CLIENT_ID = stringPreferencesKey("tdx_client_id")
        val TDX_CLIENT_SECRET = stringPreferencesKey("tdx_client_secret")
        val POLLING_INTERVAL = intPreferencesKey("polling_interval_seconds")
        val MAP_TILE_STYLE = stringPreferencesKey("map_tile_style")
        val FAVORITE_STATIONS = stringSetPreferencesKey("favorite_stations")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val mode = prefs[Keys.DATA_SOURCE_MODE]?.let {
            runCatching { DataSourceMode.valueOf(it) }.getOrNull()
        } ?: DataSourceMode.SIMULATED

        val mapStyle = prefs[Keys.MAP_TILE_STYLE]?.let {
            runCatching { MapTileStyle.valueOf(it) }.getOrNull()
        } ?: MapTileStyle.STANDARD

        UserPreferences(
            dataSourceMode = mode,
            tdxClientId = prefs[Keys.TDX_CLIENT_ID].orEmpty(),
            tdxClientSecret = prefs[Keys.TDX_CLIENT_SECRET].orEmpty(),
            pollingIntervalSeconds = (prefs[Keys.POLLING_INTERVAL] ?: 20).coerceIn(10, 120),
            mapTileStyle = mapStyle,
            favoriteStationIds = prefs[Keys.FAVORITE_STATIONS].orEmpty()
        )
    }

    suspend fun saveSettings(
        mode: DataSourceMode,
        clientId: String,
        clientSecret: String,
        pollingIntervalSeconds: Int
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DATA_SOURCE_MODE] = mode.name
            prefs[Keys.TDX_CLIENT_ID] = clientId.trim()
            prefs[Keys.TDX_CLIENT_SECRET] = clientSecret.trim()
            prefs[Keys.POLLING_INTERVAL] = pollingIntervalSeconds.coerceIn(10, 120)
        }
    }

    suspend fun setMapTileStyle(style: MapTileStyle) {
        context.dataStore.edit { prefs ->
            prefs[Keys.MAP_TILE_STYLE] = style.name
        }
    }

    suspend fun toggleFavoriteStation(stationId: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.FAVORITE_STATIONS].orEmpty().toMutableSet()
            if (current.contains(stationId)) {
                current.remove(stationId)
            } else {
                current.add(stationId)
            }
            prefs[Keys.FAVORITE_STATIONS] = current
        }
    }
}
