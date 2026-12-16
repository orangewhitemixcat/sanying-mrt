package tw.sanying.mrt

import android.app.Application
import org.osmdroid.config.Configuration
import java.io.File

/**
 * 應用程式進入點：初始化 osmdroid OpenStreetMap 設定。
 * 依據 OpenStreetMap Tile Usage Policy，必須設定獨立的 User-Agent 與磁碟圖磚快取目錄。
 */
class SanyingMrtApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val osmConfig = Configuration.getInstance()
        osmConfig.userAgentValue = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}"
        val basePath = File(cacheDir, "osmdroid")
        val tileCache = File(basePath, "tiles")
        basePath.mkdirs()
        tileCache.mkdirs()
        osmConfig.osmdroidBasePath = basePath
        osmConfig.osmdroidTileCache = tileCache
    }
}
