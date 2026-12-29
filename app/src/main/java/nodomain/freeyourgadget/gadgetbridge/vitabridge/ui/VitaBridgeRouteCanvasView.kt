/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.maps.MapDataLoader
import nodomain.freeyourgadget.gadgetbridge.util.maps.MapImageRenderer
import nodomain.freeyourgadget.gadgetbridge.util.maps.MapsManager
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSample
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeTrackAnalytics
import org.mapsforge.core.util.MercatorProjection
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * First-class pure-Canvas workout route poster (Direction A).
 *
 * Features:
 * - Aspect-preserving Mercator projection (`cos(midLat)` longitude correction) centered inside `20dp` padding
 * - Minimal directional reference grid + bottom-right metric 1-2-5 scale bar
 * - Pace-gradient polyline (`vb_teal` fast → `vb_sky` avg → `vb_orange` slow, solid `vb_teal` fallback)
 * - Numbered km milestone pins (auto-thinned to avoid crowding within 24dp) + Start (`vb_leaf`) & End (`vb_coral`) markers
 * - Optional Mapsforge offline basemap rendered underneath when user has configured `.map` files
 * - Full Light / Dark / AMOLED theme adaptation
 */
class VitaBridgeRouteCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val numTypeface: Typeface? = runCatching { ResourcesCompat.getFont(context, R.font.vb_num) }.getOrNull()

    private var summary: TrackSummary? = null
    private var optionalBasemap: Bitmap? = null

    private val clipPath = Path()
    private val fullTrackPath = Path()
    private val posterRect = RectF()
    private val scaleBackingRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val basemapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val markerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val markerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val kmTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(numTypeface ?: Typeface.DEFAULT, Typeface.BOLD)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
    }
    private val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val scaleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = numTypeface ?: Typeface.DEFAULT
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
    }
    private val scaleBackingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun setTrackSummary(summary: TrackSummary?, optionalBasemap: Bitmap? = null) {
        this.summary = summary
        this.optionalBasemap = optionalBasemap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (summary != null && summary.totalDistanceMeters > 0.0) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = context.getString(R.string.vb_workout_route_cd, summary.totalDistanceMeters / 1000.0)
        } else {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            contentDescription = null
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultW = (DEFAULT_WIDTH_DP * density).roundToInt()
        val defaultH = (POSTER_HEIGHT_DP * density).roundToInt()
        val w = resolveSize(defaultW, widthMeasureSpec)
        val h = resolveSize(defaultH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cornerRadius = POSTER_CORNER_DP * density
        posterRect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(posterRect, cornerRadius, cornerRadius, Path.Direction.CW)

        val saveCount = canvas.save()
        canvas.clipPath(clipPath)

        val isDark = isDarkTheme()
        val sheetColor = ContextCompat.getColor(context, R.color.vb_sheet)
        val hairColor = ContextCompat.getColor(context, R.color.vb_hair)
        val inkColor = ContextCompat.getColor(context, R.color.vb_ink)
        val ink2Color = ContextCompat.getColor(context, R.color.vb_ink2)
        val ink3Color = ContextCompat.getColor(context, R.color.vb_ink3)
        val tealColor = ContextCompat.getColor(context, R.color.vb_teal)
        val skyColor = ContextCompat.getColor(context, R.color.vb_sky)
        val orangeColor = ContextCompat.getColor(context, R.color.vb_orange)
        val leafColor = ContextCompat.getColor(context, R.color.vb_leaf)
        val coralColor = ContextCompat.getColor(context, R.color.vb_coral)

        bgPaint.color = resolvePosterBackgroundColor()
        canvas.drawRect(posterRect, bgPaint)

        val basemap = optionalBasemap?.takeIf { !it.isRecycled }
        if (basemap != null) {
            canvas.drawBitmap(basemap, null, posterRect, basemapPaint)
        } else {
            drawReferenceGrid(canvas, w, h, hairColor)
        }

        val trackSummary = summary
        if (trackSummary != null && trackSummary.validPoints.isNotEmpty()) {
            val safePad = SAFE_PADDING_DP * density
            val proj = computeProjection(trackSummary, w, h, safePad)

            val drawPoints = if (trackSummary.simplifiedPoints.size >= 2) {
                trackSummary.simplifiedPoints
            } else {
                trackSummary.validPoints
            }

            if (drawPoints.size >= 2) {
                drawPacePolyline(
                    canvas = canvas,
                    points = drawPoints,
                    avgPaceSecPerKm = trackSummary.avgPaceSecPerKm,
                    proj = proj,
                    isDark = isDark,
                    inkColor = inkColor,
                    tealColor = tealColor,
                    skyColor = skyColor,
                    orangeColor = orangeColor,
                )
            }

            val startPt = trackSummary.validPoints.first()
            val endPt = trackSummary.validPoints.last()
            val startX = proj.projectX(startPt.lon)
            val startY = proj.projectY(startPt.lat)
            val endX = proj.projectX(endPt.lon)
            val endY = proj.projectY(endPt.lat)

            if (trackSummary.kmMarkerIndices.isNotEmpty() && !proj.isDegenerate) {
                drawKmMarkers(
                    canvas = canvas,
                    markers = trackSummary.kmMarkerIndices,
                    proj = proj,
                    startX = startX,
                    startY = startY,
                    endX = endX,
                    endY = endY,
                    sheetColor = sheetColor,
                    borderColor = ink2Color,
                    textColor = inkColor,
                )
            }

            drawEndpoints(
                canvas = canvas,
                hasMultiple = trackSummary.validPoints.size > 1,
                startX = startX,
                startY = startY,
                endX = endX,
                endY = endY,
                leafColor = leafColor,
                coralColor = coralColor,
                ringColor = sheetColor,
                shadowColor = ColorUtils.setAlphaComponent(inkColor, if (isDark) 110 else 44),
            )

            if (!proj.isDegenerate && proj.metersPerPx.isFinite() && proj.metersPerPx > 0.0) {
                drawScaleBar(
                    canvas = canvas,
                    w = w,
                    h = h,
                    metersPerPx = proj.metersPerPx,
                    ink3Color = ink3Color,
                    sheetColor = sheetColor,
                    hasBasemap = basemap != null,
                )
            }
        }

        canvas.restoreToCount(saveCount)

        // Draw crisp 1dp border along the rounded clip edge.
        val inset = borderPaint.strokeWidth * 0.5f
        posterRect.set(inset, inset, w - inset, h - inset)
        borderPaint.color = hairColor
        canvas.drawRoundRect(posterRect, cornerRadius, cornerRadius, borderPaint)
    }

    private fun resolvePosterBackgroundColor(): Int = runCatching {
        VitaBridgeUiMode.canvasColor(context)
    }.getOrElse {
        ContextCompat.getColor(context, R.color.vb_paper)
    }

    private fun isDarkTheme(): Boolean = runCatching {
        ThemeEntryPoint.themeRepository(context).themeSettings.value
            .isDark(context.resources.configuration)
    }.getOrElse {
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun drawReferenceGrid(canvas: Canvas, w: Float, h: Float, hairColor: Int) {
        gridPaint.color = ColorUtils.setAlphaComponent(hairColor, 110)
        for (fx in floatArrayOf(0.25f, 0.50f, 0.75f)) {
            val x = w * fx
            canvas.drawLine(x, 0f, x, h, gridPaint)
        }
        for (fy in floatArrayOf(0.33f, 0.67f)) {
            val y = h * fy
            canvas.drawLine(0f, y, w, y, gridPaint)
        }
    }

    private fun drawPacePolyline(
        canvas: Canvas,
        points: List<TrackSample>,
        avgPaceSecPerKm: Int?,
        proj: Projection,
        isDark: Boolean,
        inkColor: Int,
        tealColor: Int,
        skyColor: Int,
        orangeColor: Int,
    ) {
        val xs = FloatArray(points.size)
        val ys = FloatArray(points.size)
        fullTrackPath.reset()
        for (i in points.indices) {
            val x = proj.projectX(points[i].lon)
            val y = proj.projectY(points[i].lat)
            xs[i] = x
            ys[i] = y
            if (i == 0) fullTrackPath.moveTo(x, y) else fullTrackPath.lineTo(x, y)
        }

        shadowPaint.color = if (isDark) {
            ColorUtils.setAlphaComponent(Color.BLACK, 115)
        } else {
            ColorUtils.setAlphaComponent(inkColor, 38)
        }
        canvas.drawPath(fullTrackPath, shadowPaint)

        val segCount = points.size - 1
        val rawPaces = DoubleArray(segCount) { -1.0 }
        var hasPaceData = false
        if (avgPaceSecPerKm != null && avgPaceSecPerKm > 0) {
            for (i in 0 until segCount) {
                val p = estimateSegmentPaceSecPerKm(points[i], points[i + 1])
                if (p != null && p > 0.0) {
                    rawPaces[i] = p
                    hasPaceData = true
                }
            }
        }

        if (!hasPaceData || avgPaceSecPerKm == null || avgPaceSecPerKm <= 0) {
            routePaint.color = tealColor
            canvas.drawPath(fullTrackPath, routePaint)
            return
        }

        // Smooth instantaneous pace over immediate neighbors so GPS jitter doesn't flicker.
        val smoothedPaces = DoubleArray(segCount) { i ->
            val curr = rawPaces[i]
            if (curr <= 0.0) {
                avgPaceSecPerKm.toDouble()
            } else {
                var sum = curr * 2.0
                var weight = 2.0
                if (i > 0 && rawPaces[i - 1] > 0.0) {
                    sum += rawPaces[i - 1]
                    weight += 1.0
                }
                if (i + 1 < segCount && rawPaces[i + 1] > 0.0) {
                    sum += rawPaces[i + 1]
                    weight += 1.0
                }
                sum / weight
            }
        }

        val avg = avgPaceSecPerKm.toDouble()
        for (i in 0 until segCount) {
            val ratio = smoothedPaces[i] / avg
            routePaint.color = paceRatioToColor(ratio, tealColor, skyColor, orangeColor)
            canvas.drawLine(xs[i], ys[i], xs[i + 1], ys[i + 1], routePaint)
        }
    }

    private fun drawKmMarkers(
        canvas: Canvas,
        markers: List<Pair<Int, TrackSample>>,
        proj: Projection,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        sheetColor: Int,
        borderColor: Int,
        textColor: Int,
    ) {
        val minSpacingPx = KM_PIN_MIN_SPACING_DP * density
        val endGuardPx = 18f * density
        val radius = KM_PIN_RADIUS_DP * density

        val projected = markers.map { (km, sample) ->
            Triple(km, proj.projectX(sample.lon), proj.projectY(sample.lat))
        }

        // Choose the smallest readable step (1, 2, 5, 10, 20, 50) that avoids crowding.
        var chosenStep = 50
        for (step in intArrayOf(1, 2, 5, 10, 20, 50)) {
            val filtered = projected.filter { it.first % step == 0 }
            if (filtered.size <= 1) {
                chosenStep = step
                break
            }
            var crowded = false
            for (i in 1 until filtered.size) {
                val dist = hypot(
                    (filtered[i].second - filtered[i - 1].second).toDouble(),
                    (filtered[i].third - filtered[i - 1].third).toDouble(),
                )
                if (dist < minSpacingPx) {
                    crowded = true
                    break
                }
            }
            if (!crowded) {
                chosenStep = step
                break
            }
        }

        markerFillPaint.color = sheetColor
        markerRingPaint.color = borderColor
        markerRingPaint.strokeWidth = 1.5f * density
        kmTextPaint.color = textColor
        val textOffsetY = -(kmTextPaint.ascent() + kmTextPaint.descent()) * 0.5f

        var lastDrawnX = Float.NaN
        var lastDrawnY = Float.NaN
        for ((km, x, y) in projected) {
            if (km % chosenStep != 0) continue
            if (hypot((x - startX).toDouble(), (y - startY).toDouble()) < endGuardPx) continue
            if (hypot((x - endX).toDouble(), (y - endY).toDouble()) < endGuardPx) continue
            if (!lastDrawnX.isNaN() &&
                hypot((x - lastDrawnX).toDouble(), (y - lastDrawnY).toDouble()) < minSpacingPx
            ) {
                continue
            }

            canvas.drawCircle(x, y, radius, markerFillPaint)
            canvas.drawCircle(x, y, radius, markerRingPaint)
            canvas.drawText(km.toString(), x, y + textOffsetY, kmTextPaint)
            lastDrawnX = x
            lastDrawnY = y
        }
    }

    private fun drawEndpoints(
        canvas: Canvas,
        hasMultiple: Boolean,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        leafColor: Int,
        coralColor: Int,
        ringColor: Int,
        shadowColor: Int,
    ) {
        if (!hasMultiple) {
            drawPin(canvas, startX, startY, 6.5f * density, 2f * density, leafColor, ringColor, shadowColor)
            return
        }
        val closeTogether = hypot((endX - startX).toDouble(), (endY - startY).toDouble()) < 14f * density
        if (closeTogether) {
            drawPin(canvas, startX, startY, 7.5f * density, 2f * density, leafColor, ringColor, shadowColor)
            drawPin(canvas, endX, endY, 4.5f * density, 1.5f * density, coralColor, ringColor, shadowColor)
        } else {
            drawPin(canvas, startX, startY, 6f * density, 2f * density, leafColor, ringColor, shadowColor)
            drawPin(canvas, endX, endY, 6f * density, 2f * density, coralColor, ringColor, shadowColor)
        }
    }

    private fun drawPin(
        canvas: Canvas,
        x: Float,
        y: Float,
        radius: Float,
        ringWidth: Float,
        fillColor: Int,
        ringColor: Int,
        shadowColor: Int,
    ) {
        markerShadowPaint.color = shadowColor
        canvas.drawCircle(x, y + 1f * density, radius + ringWidth * 0.6f, markerShadowPaint)

        markerFillPaint.color = fillColor
        canvas.drawCircle(x, y, radius, markerFillPaint)

        markerRingPaint.color = ringColor
        markerRingPaint.strokeWidth = ringWidth
        canvas.drawCircle(x, y, radius, markerRingPaint)
    }

    private fun drawScaleBar(
        canvas: Canvas,
        w: Float,
        h: Float,
        metersPerPx: Double,
        ink3Color: Int,
        sheetColor: Int,
        hasBasemap: Boolean,
    ) {
        val targetBarPx = 56f * density
        val stepMeters = chooseScaleBarStep(metersPerPx, targetBarPx.toDouble()) ?: return
        val minBarPx = 24f * density
        val maxBarPx = w * 0.42f
        if (maxBarPx < minBarPx) return
        val barPx = (stepMeters / metersPerPx).toFloat().coerceIn(minBarPx, maxBarPx)
        val label = formatScaleLabel(stepMeters)

        val right = w - 12f * density
        val left = right - barPx
        val barY = h - 11f * density
        val tickH = 4f * density

        val labelWidth = scaleTextPaint.measureText(label)
        val textCenterX = (left + right) * 0.5f
        val textBaseline = barY - 6f * density

        if (hasBasemap) {
            scaleBackingPaint.color = ColorUtils.setAlphaComponent(sheetColor, 200)
            val padH = 6f * density
            val padV = 3f * density
            val boxLeft = min(left, textCenterX - labelWidth * 0.5f) - padH
            val boxRight = max(right, textCenterX + labelWidth * 0.5f) + padH
            val boxTop = textBaseline + scaleTextPaint.ascent() - padV
            val boxBottom = barY + tickH * 0.3f + padV
            scaleBackingRect.set(boxLeft, boxTop, boxRight, boxBottom)
            canvas.drawRoundRect(scaleBackingRect, 6f * density, 6f * density, scaleBackingPaint)
        }

        scaleTextPaint.color = ink3Color
        canvas.drawText(label, textCenterX, textBaseline, scaleTextPaint)

        scalePaint.color = ink3Color
        canvas.drawLine(left, barY - tickH, left, barY, scalePaint)
        canvas.drawLine(left, barY, right, barY, scalePaint)
        canvas.drawLine(right, barY - tickH, right, barY, scalePaint)
    }

    internal data class Projection(
        val width: Float,
        val height: Float,
        val midLat: Double,
        val midLon: Double,
        val cosMid: Double,
        val scale: Double,
        val metersPerPx: Double,
        val isDegenerate: Boolean,
    ) {
        fun projectX(lon: Double): Float {
            if (isDegenerate || !lon.isFinite()) return width * 0.5f
            return (width * 0.5 + (lon - midLon) * cosMid * scale).toFloat()
        }

        fun projectY(lat: Double): Float {
            if (isDegenerate || !lat.isFinite()) return height * 0.5f
            return (height * 0.5 - (lat - midLat) * scale).toFloat()
        }
    }

    internal data class BasemapSpec(
        val zoomByte: Byte,
        val mapSize: Long,
        val pxWest: Double,
        val pxEast: Double,
        val pxNorth: Double,
        val pxSouth: Double,
        val neededW: Int,
        val neededH: Int,
    )

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeRouteCanvasView::class.java)

        private const val DEFAULT_WIDTH_DP = 320
        private const val POSTER_HEIGHT_DP = 212
        private const val POSTER_CORNER_DP = 14f
        internal const val SAFE_PADDING_DP = 20f
        private const val KM_PIN_RADIUS_DP = 8.5f
        private const val KM_PIN_MIN_SPACING_DP = 24f
        private const val METERS_PER_DEGREE_LAT = 111_194.9266
        private const val PAUSE_GAP_MS = 30_000L
        private const val PAUSE_MAX_DISPLACEMENT_METERS = 15.0
        private const val MAX_BASEMAP_RENDER_DIM_PX = 1024

        private val SCALE_STEPS_METERS = doubleArrayOf(
            10.0, 20.0, 50.0,
            100.0, 200.0, 500.0,
            1000.0, 2000.0, 5000.0,
            10_000.0, 20_000.0, 50_000.0,
        )

        internal fun computeProjection(
            summary: TrackSummary,
            width: Float,
            height: Float,
            paddingPx: Float,
        ): Projection {
            val midLat = (summary.minLat + summary.maxLat) * 0.5
            val midLon = (summary.minLon + summary.maxLon) * 0.5
            if (!midLat.isFinite() || !midLon.isFinite()) {
                return Projection(width, height, 0.0, 0.0, 1.0, 1.0, 0.0, isDegenerate = true)
            }
            val cosMid = cos(Math.toRadians(midLat)).coerceAtLeast(0.05)
            val spanX = (summary.maxLon - summary.minLon) * cosMid
            val spanY = summary.maxLat - summary.minLat
            val isDegenerate = !spanX.isFinite() || !spanY.isFinite() || (spanX <= 1e-9 && spanY <= 1e-9)
            if (isDegenerate) {
                return Projection(width, height, midLat, midLon, cosMid, 1.0, 0.0, isDegenerate = true)
            }
            val availW = max(1f, width - 2f * paddingPx).toDouble()
            val availH = max(1f, height - 2f * paddingPx).toDouble()
            val scaleX = if (spanX > 1e-9) availW / spanX else Double.POSITIVE_INFINITY
            val scaleY = if (spanY > 1e-9) availH / spanY else Double.POSITIVE_INFINITY
            val scale = min(scaleX, scaleY)
            if (!scale.isFinite() || scale <= 0.0) {
                return Projection(width, height, midLat, midLon, cosMid, 1.0, 0.0, isDegenerate = true)
            }
            val metersPerPx = METERS_PER_DEGREE_LAT / scale
            return Projection(width, height, midLat, midLon, cosMid, scale, metersPerPx, isDegenerate = false)
        }

        internal fun estimateSegmentPaceSecPerKm(a: TrackSample, b: TrackSample): Double? {
            val dist = VitaBridgeTrackAnalytics.haversineMeters(a.lat, a.lon, b.lat, b.lon)
            val t1 = a.timestampMs
            val t2 = b.timestampMs
            if (t1 != null && t2 != null && t2 > t1) {
                val dtMs = t2 - t1
                if (dtMs > PAUSE_GAP_MS && dist < PAUSE_MAX_DISPLACEMENT_METERS) {
                    return null
                }
                if (dist >= 1.0) {
                    return (dtMs / 1000.0) / (dist / 1000.0)
                }
            }
            val speed = b.speedMps ?: a.speedMps
            if (speed != null && speed > 0.3f && speed.isFinite()) {
                return 1000.0 / speed.toDouble()
            }
            return null
        }

        internal fun paceRatioToColor(
            ratio: Double,
            fastTeal: Int,
            avgSky: Int,
            slowOrange: Int,
        ): Int {
            return when {
                !ratio.isFinite() -> fastTeal
                ratio <= 0.80 -> fastTeal
                ratio < 1.00 -> {
                    val t = ((ratio - 0.80) / 0.20).toFloat().coerceIn(0f, 1f)
                    ColorUtils.blendARGB(fastTeal, avgSky, t)
                }
                ratio < 1.25 -> {
                    val t = ((ratio - 1.00) / 0.25).toFloat().coerceIn(0f, 1f)
                    ColorUtils.blendARGB(avgSky, slowOrange, t)
                }
                else -> slowOrange
            }
        }

        internal fun chooseScaleBarStep(metersPerPx: Double, targetPx: Double): Double? {
            if (!metersPerPx.isFinite() || metersPerPx <= 0.0) return null
            val targetMeters = metersPerPx * targetPx
            var bestStep = SCALE_STEPS_METERS[0]
            var bestErr = Double.POSITIVE_INFINITY
            for (step in SCALE_STEPS_METERS) {
                val err = abs(ln(step) - ln(targetMeters.coerceAtLeast(1.0)))
                if (err < bestErr) {
                    bestErr = err
                    bestStep = step
                }
            }
            return bestStep
        }

        internal fun formatScaleLabel(stepMeters: Double): String =
            if (stepMeters >= 1000.0) "${(stepMeters / 1000.0).roundToInt()} km" else "${stepMeters.roundToInt()} m"

        /**
         * Lightweight check for whether the user has configured a readable Mapsforge `.map` folder.
         * Never throws; returns false immediately when unconfigured or outside [GBApplication].
         */
        fun hasOfflineMaps(context: Context): Boolean {
            if (GBApplication.appOrNull() == null) return false
            val folderUri = runCatching {
                GBApplication.getPrefs().getString(MapsManager.PREF_MAPS_FOLDER, "").orEmpty()
            }.getOrDefault("")
            if (folderUri.isBlank()) return false
            return runCatching {
                val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri)) ?: return false
                tree.listFiles().any { it.canRead() && it.name?.endsWith(".map", ignoreCase = true) == true }
            }.getOrDefault(false)
        }

        internal fun computeBasemapSpec(
            proj: Projection,
            widthPx: Int,
            heightPx: Int,
            tileSize: Int = MapImageRenderer.DEFAULT_TILE_SIZE,
            maxDimPx: Int = MAX_BASEMAP_RENDER_DIM_PX,
        ): BasemapSpec {
            val desiredZoom = ln((360.0 * proj.cosMid * proj.scale) / tileSize.toDouble()) / ln(2.0)
            var zoomInt = ceil(desiredZoom).toInt().coerceIn(8, 17)

            val westLon = proj.midLon - (widthPx * 0.5) / (proj.cosMid * proj.scale)
            val eastLon = proj.midLon + (widthPx * 0.5) / (proj.cosMid * proj.scale)
            val northLat = (proj.midLat + (heightPx * 0.5) / proj.scale).coerceIn(-85.0, 85.0)
            val southLat = (proj.midLat - (heightPx * 0.5) / proj.scale).coerceIn(-85.0, 85.0)

            var zoomByte = zoomInt.toByte()
            var mapSize = MercatorProjection.getMapSize(zoomByte, tileSize)
            var pxWest = MercatorProjection.longitudeToPixelX(westLon, mapSize)
            var pxEast = MercatorProjection.longitudeToPixelX(eastLon, mapSize)
            var pxNorth = MercatorProjection.latitudeToPixelY(northLat, mapSize)
            var pxSouth = MercatorProjection.latitudeToPixelY(southLat, mapSize)

            while (
                zoomInt > 8 &&
                (abs(pxEast - pxWest) > maxDimPx || abs(pxSouth - pxNorth) > maxDimPx)
            ) {
                zoomInt--
                zoomByte = zoomInt.toByte()
                mapSize = MercatorProjection.getMapSize(zoomByte, tileSize)
                pxWest = MercatorProjection.longitudeToPixelX(westLon, mapSize)
                pxEast = MercatorProjection.longitudeToPixelX(eastLon, mapSize)
                pxNorth = MercatorProjection.latitudeToPixelY(northLat, mapSize)
                pxSouth = MercatorProjection.latitudeToPixelY(southLat, mapSize)
            }

            val neededW = abs(pxEast - pxWest).roundToInt().coerceIn(1, maxDimPx)
            val neededH = abs(pxSouth - pxNorth).roundToInt().coerceIn(1, maxDimPx)
            return BasemapSpec(zoomByte, mapSize, pxWest, pxEast, pxNorth, pxSouth, neededW, neededH)
        }

        /**
         * Renders an aligned Mapsforge offline basemap bitmap asynchronously on [Dispatchers.IO]
         * ONLY when the user has already configured offline `.map` files covering this area.
         * Returns `null` with zero overhead otherwise.
         */
        suspend fun renderOptionalBasemap(
            context: Context,
            summary: TrackSummary,
            widthPx: Int,
            heightPx: Int,
        ): Bitmap? = withContext(Dispatchers.IO) {
            if (widthPx <= 0 || heightPx <= 0 || summary.validPoints.isEmpty()) return@withContext null
            if (!hasOfflineMaps(context)) return@withContext null

            val padPx = SAFE_PADDING_DP * context.resources.displayMetrics.density
            val proj = computeProjection(summary, widthPx.toFloat(), heightPx.toFloat(), padPx)
            if (proj.isDegenerate) return@withContext null

            var renderer: MapImageRenderer? = null
            try {
                val anyLoaded = MapDataLoader(context.applicationContext).loadMultiMapDataStore().let { res ->
                    val loaded = res.anyLoaded
                    runCatching { res.dataStore.close() }
                    loaded
                }
                if (!anyLoaded) return@withContext null

                val tileSize = MapImageRenderer.DEFAULT_TILE_SIZE
                val spec = computeBasemapSpec(proj, widthPx, heightPx, tileSize)
                val zoomByte = spec.zoomByte
                val mapSize = spec.mapSize
                val pxWest = spec.pxWest
                val pxEast = spec.pxEast
                val pxNorth = spec.pxNorth
                val pxSouth = spec.pxSouth
                val neededW = spec.neededW
                val neededH = spec.neededH

                renderer = MapImageRenderer(
                    context = context.applicationContext,
                    widthPx = neededW,
                    heightPx = neededH,
                    zoomLevel = zoomByte,
                    tileSize = tileSize,
                )
                renderer.moveTo(proj.midLat, proj.midLon)
                renderer.setTrack(emptyList())
                val raw = renderer.renderFrame(bearingDegrees = 0f, drawMarkerAtCenter = false)

                val centerPxX = MercatorProjection.longitudeToPixelX(proj.midLon, mapSize)
                val centerPxY = MercatorProjection.latitudeToPixelY(proj.midLat, mapSize)
                val rawOriginX = centerPxX - neededW * 0.5
                val rawOriginY = centerPxY - neededH * 0.5

                val srcLeft = (pxWest - rawOriginX).roundToInt().coerceIn(0, (neededW - 1).coerceAtLeast(0))
                val srcRight = (pxEast - rawOriginX).roundToInt().coerceIn((srcLeft + 1).coerceAtMost(neededW), neededW)
                val srcTop = (pxNorth - rawOriginY).roundToInt().coerceIn(0, (neededH - 1).coerceAtLeast(0))
                val srcBottom = (pxSouth - rawOriginY).roundToInt().coerceIn((srcTop + 1).coerceAtMost(neededH), neededH)

                if (!hasVisibleMapPixels(raw)) return@withContext null

                val aligned = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(aligned)
                canvas.drawBitmap(
                    raw,
                    Rect(srcLeft, srcTop, srcRight, srcBottom),
                    Rect(0, 0, widthPx, heightPx),
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                )
                aligned
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                LOG.warn("Optional Mapsforge basemap skipped", t)
                null
            } finally {
                runCatching { renderer?.close() }
            }
        }

        private fun hasVisibleMapPixels(bitmap: Bitmap): Boolean {
            val stepX = max(1, bitmap.width / 8)
            val stepY = max(1, bitmap.height / 8)
            var y = stepY / 2
            while (y < bitmap.height) {
                var x = stepX / 2
                while (x < bitmap.width) {
                    if (Color.alpha(bitmap.getPixel(x, y)) > 0) return true
                    x += stepX
                }
                y += stepY
            }
            return false
        }
    }
}
