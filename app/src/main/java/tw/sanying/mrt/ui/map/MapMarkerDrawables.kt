package tw.sanying.mrt.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import tw.sanying.mrt.domain.model.Station
import kotlin.math.roundToInt

/**
 * 使用原生 Canvas 動態繪製高解析度的 OpenStreetMap 車站與即時列車標記。
 *
 * - 車站與列車配色完全由路線設定傳入，無單一路線硬編碼。
 * - 列車標記依航向角 5° 量化並透過 [LruCache] 快取 [Bitmap]，避免每秒輪詢重複配置記憶體與觸發 GC。
 */
object MapMarkerDrawables {

    private const val FAVORITE_GOLD = 0xFFFFB300.toInt()
    private const val BEARING_STEP_DEGREES = 5
    private const val MAX_TRAIN_CACHE_ENTRIES = 180

    private data class TrainIconCacheKey(
        val primaryColor: Int,
        val quantizedBearing: Int,
        val isAtStation: Boolean,
        val densityDpi: Int
    )

    private val trainBitmapCache = LruCache<TrainIconCacheKey, Bitmap>(MAX_TRAIN_CACHE_ENTRIES)

    /**
     * 將任意航向角正規化至 [0, 360) 並量化到最近的 [stepDegrees] 倍數，以提高 Bitmap 快取命中率。
     */
    internal fun quantizeBearing(
        bearingDegrees: Float,
        stepDegrees: Int = BEARING_STEP_DEGREES
    ): Int {
        val step = stepDegrees.coerceAtLeast(1)
        val normalized = ((bearingDegrees % 360f) + 360f) % 360f
        val quantized = ((normalized / step).roundToInt() * step) % 360
        return (quantized + 360) % 360
    }

    /**
     * 繪製車站標記：圓點 + 站名標籤（選取狀態會高亮放大，收藏站顯示金色星點）。
     */
    fun createStationDrawable(
        context: Context,
        station: Station,
        lineColorHex: Int,
        lineDarkColorHex: Int,
        isSelected: Boolean,
        isFavorite: Boolean,
        isDarkMap: Boolean
    ): Drawable {
        val density = context.resources.displayMetrics.density
        val label = "${station.id} ${station.nameZh}"

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isSelected) Color.WHITE else if (isDarkMap) Color.WHITE else 0xFF102A43.toInt()
            textSize = (if (isSelected) 12.5f else 11f) * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        val textWidth = textPaint.measureText(label)
        val badgeHeight = 22f * density
        val badgePaddingH = 8f * density
        val badgeWidth = textWidth + badgePaddingH * 2f + (if (isFavorite) 12f * density else 0f)

        val dotRadius = (if (isSelected) 9.5f else 7f) * density
        val gap = 4f * density
        val totalWidth = maxOf(badgeWidth, dotRadius * 4f).toInt().coerceAtLeast(1)
        val totalHeight = (badgeHeight + gap + dotRadius * 2.6f).toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(totalWidth, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val centerX = totalWidth / 2f

        // 1. 站名膠囊背景
        val badgeLeft = centerX - badgeWidth / 2f
        val badgeRect = RectF(badgeLeft, 1f * density, badgeLeft + badgeWidth, badgeHeight)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                isSelected -> lineDarkColorHex
                isDarkMap -> 0xE61E293B.toInt()
                else -> 0xF2FFFFFF.toInt()
            }
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isSelected) Color.WHITE else lineColorHex
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        canvas.drawRoundRect(badgeRect, badgeHeight / 2f, badgeHeight / 2f, bgPaint)
        canvas.drawRoundRect(badgeRect, badgeHeight / 2f, badgeHeight / 2f, borderPaint)

        // 2. 站名文字（若有收藏則在左側畫金點）
        val textCenterX = if (isFavorite) centerX + 5f * density else centerX
        val fontMetrics = textPaint.fontMetrics
        val textY = badgeRect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f
        canvas.drawText(label, textCenterX, textY, textPaint)

        if (isFavorite) {
            val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = FAVORITE_GOLD
                style = Paint.Style.FILL
            }
            canvas.drawCircle(badgeLeft + 9f * density, badgeRect.centerY(), 3.6f * density, starPaint)
        }

        // 3. 車站軌道圓點（圓點正中心作為 Marker 錨點參考）
        val dotCenterY = badgeHeight + gap + dotRadius
        if (isSelected) {
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = (lineColorHex and 0x00FFFFFF) or 0x55000000
                style = Paint.Style.FILL
            }
            canvas.drawCircle(centerX, dotCenterY, dotRadius * 1.45f, haloPaint)
        }

        val outerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (station.transferInfo != null) lineDarkColorHex else lineColorHex
            style = Paint.Style.FILL
        }
        val innerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(centerX, dotCenterY, dotRadius, outerDotPaint)
        canvas.drawCircle(centerX, dotCenterY, dotRadius * 0.55f, innerDotPaint)

        return BitmapDrawable(context.resources, bitmap)
    }

    /**
     * 繪製即時列車標記：含方向區分色、進站脈衝光環與依軌道切線旋轉的行駛方向箭頭。
     * 透過 5° 角度量化與 [LruCache] 複用 [Bitmap]，顯著降低高頻更新時的記憶體配置。
     */
    fun createTrainDrawable(
        context: Context,
        primaryColor: Int,
        bearingDegrees: Float,
        isAtStation: Boolean
    ): Drawable {
        val metrics = context.resources.displayMetrics
        val quantizedBearing = quantizeBearing(bearingDegrees)
        val cacheKey = TrainIconCacheKey(
            primaryColor = primaryColor,
            quantizedBearing = quantizedBearing,
            isAtStation = isAtStation,
            densityDpi = metrics.densityDpi
        )

        val bitmap = trainBitmapCache.get(cacheKey) ?: renderTrainBitmap(
            density = metrics.density,
            primaryColor = primaryColor,
            bearingDegrees = quantizedBearing.toFloat(),
            isAtStation = isAtStation
        ).also { rendered ->
            trainBitmapCache.put(cacheKey, rendered)
        }

        return BitmapDrawable(context.resources, bitmap)
    }

    private fun renderTrainBitmap(
        density: Float,
        primaryColor: Int,
        bearingDegrees: Float,
        isAtStation: Boolean
    ): Bitmap {
        val sizePx = (44f * density).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        // 外圈光暈（進站停靠時顯示更顯眼的提示環）
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (primaryColor and 0x00FFFFFF) or (if (isAtStation) 0x55000000 else 0x33000000)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, (if (isAtStation) 20f else 17f) * density, glowPaint)

        // 依列車行進航向繪製方向指針三角
        canvas.save()
        canvas.rotate(bearingDegrees, cx, cy)
        val arrowPath = Path().apply {
            moveTo(cx, cy - 19f * density)
            lineTo(cx - 5.5f * density, cy - 10f * density)
            lineTo(cx + 5.5f * density, cy - 10f * density)
            close()
        }
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            style = Paint.Style.FILL
        }
        val arrowStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
        }
        canvas.drawPath(arrowPath, arrowPaint)
        canvas.drawPath(arrowPath, arrowStroke)
        canvas.restore()

        // 列車圓形主體 + 白框
        val bodyRadius = 11.5f * density
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            style = Paint.Style.FILL
        }
        val whiteRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * density
        }
        canvas.drawCircle(cx, cy, bodyRadius, bodyPaint)
        canvas.drawCircle(cx, cy, bodyRadius, whiteRingPaint)

        // 中央簡潔列車車頭圖案
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val trainRect = RectF(
            cx - 4.8f * density,
            cy - 5.5f * density,
            cx + 4.8f * density,
            cy + 4.5f * density
        )
        canvas.drawRoundRect(trainRect, 2.2f * density, 2.2f * density, iconPaint)

        val windowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            style = Paint.Style.FILL
        }
        canvas.drawRect(
            cx - 3.3f * density,
            cy - 3.6f * density,
            cx + 3.3f * density,
            cy - 0.4f * density,
            windowPaint
        )
        // 車燈兩點
        canvas.drawCircle(cx - 2.2f * density, cy + 2.2f * density, 1.1f * density, windowPaint)
        canvas.drawCircle(cx + 2.2f * density, cy + 2.2f * density, 1.1f * density, windowPaint)

        return bitmap
    }
}
