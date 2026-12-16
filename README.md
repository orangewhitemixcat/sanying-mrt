# 三鶯線即時動態 Android App（OpenStreetMap 版）

使用 **Kotlin + Jetpack Compose (Material 3) + OpenStreetMap (`osmdroid`)** 製作的新北捷運三鶯線（**LB01 頂埔 ～ LB12 鶯桃福德**）即時列車動態地圖 App。

## 特色功能

- **完全免地圖 API Key**：使用 OpenStreetMap (`osmdroid`) 呈現三鶯線全線水藍色（`#47C1E1`）高架軌道與 12 座車站標記，支援「標準街道 / 深色夜間」一鍵切換。
- **雙向即時列車動畫**：
  - 藍色標記（`往鶯桃福德`）與珊瑚橘標記（`往頂埔`），附依軌道切線自動旋轉的方向箭頭與進站脈衝提示。
  - 每秒於軌道折線上平滑移動，點擊任一列車可查看目前狀態與下一站倒數。
- **車站即時電子看板**：點選任一車站即彈出底部卡片，顯示雙向月台最近兩班車的即時倒數、轉乘資訊（板南線／臺鐵）與常用車站收藏。
- **全線 12 站路線動態表**：可於「地圖」與「車站列表」間一鍵切換，快速篩選收藏車站。
- **雙資料模式（開箱即用 + TDX 真實串接）**：
  - **擬真模擬模式（預設）**：無需任何憑證，開啟 App 立即查看 6 班雙向列車在三鶯線真實軌道上運行與各站同步倒數。
  - **交通部 TDX 即時模式**：內建 OIDC Token 自動換發與快取，串接 TDX `NTMC` 三鶯線 `LiveBoard`、`Shape`（官方高精度 WKT 軌道）與 `Station` API，並在兩次輪詢間以站間內插演算法平滑推進列車。

## 專案結構

```text
sanying-mrt/
├── app/src/main/java/tw/sanying/mrt/
│   ├── MainActivity.kt                      # 進入點
│   ├── SanyingMrtApp.kt                     # osmdroid User-Agent 與快取初始化
│   ├── data/
│   │   ├── SanyingStaticData.kt             # LB01~LB12 座標、轉乘資訊與備援軌道
│   │   ├── SimulatedTransitProvider.kt      # 開箱即用雙向列車物理模擬器
│   │   ├── TransitRepository.kt             # 模擬 / TDX 資料層整合
│   │   ├── UserPreferencesRepository.kt     # DataStore 持久化設定與收藏車站
│   │   └── tdx/
│   │       ├── TdxApiClient.kt              # TDX OIDC 認證與 NTMC API 呼叫
│   │       └── TdxDtos.kt                   # TDX JSON 反序列化模型
│   ├── domain/
│   │   ├── TrackGeometry.kt                 # WKT 解析、Haversine、軌道投影與航向角
│   │   ├── TrainPositionInterpolator.kt     # LiveBoard 推估站間列車位置與平滑推進
│   │   └── model/TransitModels.kt           # 領域資料模型
│   └── ui/
│       ├── MainViewModel.kt                 # 雙迴圈（API 輪詢 + 每秒平滑更新）
│       ├── MainScreen.kt                    # 主畫面（地圖 / 列表 / 工具列）
│       ├── map/
│       │   ├── OsmTrainMap.kt               # OpenStreetMap Compose 元件
│       │   └── MapMarkerDrawables.kt        # Canvas 繪製高解析度車站與列車圖示
│       └── components/
│           ├── StationDetailCard.kt         # 車站電子看板與列車狀態卡片
│           ├── LineScheduleList.kt          # 全線 12 站動態列表
│           └── SettingsDialog.kt            # 資料來源、TDX 金鑰測試與輪詢設定
└── app/src/test/java/tw/sanying/mrt/
    └── TrackAndInterpolatorTest.kt          # 軌道幾何與列車內插單元測試
```

## 如何執行

1. 使用 **Android Studio**（建議 Ladybug 2024.2 以上版本，內建 JDK 17）直接開啟 `sanying-mrt` 資料夾。
2. 等待 Gradle Sync 自動下載依賴後，連接 Android 實體機或啟動模擬器，點擊 **Run** 即可執行。
3. 啟動後預設為「模擬模式」，可直接看到雙向列車沿 OpenStreetMap 三鶯線軌道移動。
4. 若要切換為 **真實即時動態**：
   - 至 [交通部 TDX 運輸資料流通服務平臺](https://tdx.transportdata.tw/) 免費註冊會員並建立 API 金鑰（`Client ID` 與 `Client Secret`）。
   - 在 App 右上角點「⚙️ 設定」→ 選擇「交通部 TDX 即時動態」→ 填入憑證 → 點擊「測試 TDX 連線」確認成功後儲存即可。
