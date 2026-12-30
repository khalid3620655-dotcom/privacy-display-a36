package com.a36.privacydisplay.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.a36.privacydisplay.data.IntruderAction
import com.a36.privacydisplay.data.IntruderSensitivity
import com.a36.privacydisplay.data.PatternType
import com.a36.privacydisplay.data.PrivacyConfig
import com.a36.privacydisplay.data.PrivacyMode
import com.a36.privacydisplay.data.TintTone

/**
 * Renders the AMOLED privacy filter, vertical/horizontal louvers, micro-grid,
 * vignette edge darkening (Maximum Privacy), or reading curtain band.
 * Shared between the live preview card and the system overlay window.
 */
class PrivacyFilterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var config: PrivacyConfig = PrivacyConfig(
        enabled = true,
        mode = PrivacyMode.FILTER,
        pattern = PatternType.VERTICAL_LOUVERS,
        tone = TintTone.PURE_BLACK,
        opacityPercent = 52,
        patternDensity = 3,
        curtainHeightPercent = 24,
        curtainDimPercent = 88,
        curtainCenterRatio = 0.50f,
        autoAppEnabled = true,
        autoPasswordEnabled = true,
        notificationShieldEnabled = false,
        notificationMaskSeconds = 4,
        pauseOnLockScreen = true,
        protectedApps = emptySet(),
        cameraGuardEnabled = true,
        intruderAction = IntruderAction.BOTH,
        intruderSensitivity = IntruderSensitivity.NORMAL,
        intruderHoldSeconds = 3,
        showGuardAlertPill = true
    )

    private var isPreview: Boolean = false
    private var overrideCenterRatio: Float? = null

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }

    private var cachedPatternKey: String = ""
    private var cachedBitmap: Bitmap? = null
    private var cachedWidth: Int = 0
    private var cachedHeight: Int = 0
    private var cachedVignetteMode: Boolean = false
    private val tempRect = RectF()

    fun setPreviewMode(preview: Boolean) {
        isPreview = preview
        invalidate()
    }

    fun updateConfig(newConfig: PrivacyConfig) {
        config = newConfig
        ensurePatternShader()
        invalidate()
    }

    fun updateCurtainCenter(ratio: Float) {
        overrideCenterRatio = ratio.coerceIn(0.12f, 0.88f)
        invalidate()
    }

    fun clearCurtainCenterOverride() {
        overrideCenterRatio = null
        invalidate()
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun colorWithAlpha(rgb: Int, alphaFraction: Float): Int {
        val alpha = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
        return Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
    }

    private fun effectiveMode(): PrivacyMode = config.mode

    private fun effectivePattern(): PatternType = when (effectiveMode()) {
        PrivacyMode.MAXIMUM -> PatternType.VERTICAL_LOUVERS
        else -> config.pattern
    }

    private fun effectiveDensity(): Int = when (effectiveMode()) {
        PrivacyMode.MAXIMUM -> (config.patternDensity + 1).coerceAtMost(5)
        else -> config.patternDensity
    }

    private fun effectiveOpacityFraction(): Float {
        val raw = config.opacityPercent / 100f
        return when (effectiveMode()) {
            // Maximum Privacy adds stronger contrast while keeping touch-safe cap in system overlay
            PrivacyMode.MAXIMUM -> if (isPreview) (raw + 0.16f).coerceAtMost(0.86f) else (raw + 0.12f).coerceAtMost(0.76f)
            else -> if (isPreview) raw.coerceAtMost(0.82f) else raw.coerceAtMost(0.76f)
        }
    }

    private fun ensurePatternShader() {
        val pattern = effectivePattern()
        if (pattern == PatternType.NONE) {
            cachedPatternKey = "none"
            patternPaint.shader = null
            cachedBitmap?.recycle()
            cachedBitmap = null
            return
        }

        val density = effectiveDensity()
        val toneRgb = config.tone.rgb
        val key = "${pattern.id}_${density}_${toneRgb}_$isPreview"
        if (key == cachedPatternKey && patternPaint.shader != null) return

        val spacingPx = when (density) {
            1 -> dp(7.0f).toInt().coerceAtLeast(8)
            2 -> dp(5.5f).toInt().coerceAtLeast(6)
            3 -> dp(4.2f).toInt().coerceAtLeast(5)
            4 -> dp(3.0f).toInt().coerceAtLeast(4)
            else -> dp(2.2f).toInt().coerceAtLeast(3)
        }

        val lineWidthPx = (spacingPx * 0.48f).coerceAtLeast(1.2f)
        val lineAlpha = when (effectiveMode()) {
            PrivacyMode.MAXIMUM -> 0.56f
            PrivacyMode.CURTAIN -> 0.36f
            PrivacyMode.FILTER -> 0.42f
        }

        val bitmap = Bitmap.createBitmap(spacingPx, spacingPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val p = Paint().apply {
            color = colorWithAlpha(toneRgb, lineAlpha)
            isAntiAlias = false
        }

        when (pattern) {
            PatternType.VERTICAL_LOUVERS -> {
                canvas.drawRect(0f, 0f, lineWidthPx, spacingPx.toFloat(), p)
            }
            PatternType.HORIZONTAL_LINES -> {
                canvas.drawRect(0f, 0f, spacingPx.toFloat(), lineWidthPx, p)
            }
            PatternType.MICRO_GRID -> {
                canvas.drawRect(0f, 0f, lineWidthPx * 0.85f, spacingPx.toFloat(), p)
                canvas.drawRect(0f, 0f, spacingPx.toFloat(), lineWidthPx * 0.85f, p)
            }
            PatternType.NONE -> Unit
        }

        cachedBitmap?.recycle()
        cachedBitmap = bitmap
        cachedPatternKey = key
        patternPaint.shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun ensureEdgeVignette(w: Int, h: Int) {
        val wantMax = effectiveMode() == PrivacyMode.MAXIMUM
        if (w == cachedWidth && h == cachedHeight && wantMax == cachedVignetteMode && vignettePaint.shader != null) {
            return
        }
        cachedWidth = w
        cachedHeight = h
        cachedVignetteMode = wantMax
        if (!wantMax || w <= 0 || h <= 0) {
            vignettePaint.shader = null
            return
        }
        val rgb = config.tone.rgb
        // Darken left & right screen edges to imitate narrow side-angle falloff
        vignettePaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(
                colorWithAlpha(rgb, 0.72f),
                colorWithAlpha(rgb, 0.20f),
                Color.TRANSPARENT,
                colorWithAlpha(rgb, 0.20f),
                colorWithAlpha(rgb, 0.72f)
            ),
            floatArrayOf(0f, 0.20f, 0.50f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        ensurePatternShader()
        ensureEdgeVignette(width, height)

        val toneRgb = config.tone.rgb
        when (effectiveMode()) {
            PrivacyMode.CURTAIN -> drawCurtainMode(canvas, w, h, toneRgb)
            PrivacyMode.FILTER -> drawFilterMode(canvas, w, h, toneRgb, drawVignette = false)
            PrivacyMode.MAXIMUM -> drawFilterMode(canvas, w, h, toneRgb, drawVignette = true)
        }
    }

    private fun drawFilterMode(
        canvas: Canvas,
        w: Float,
        h: Float,
        toneRgb: Int,
        drawVignette: Boolean
    ) {
        val baseAlpha = effectiveOpacityFraction()
        val hasPattern = effectivePattern() != PatternType.NONE
        // Keep base slightly softer when louvers are active so readability head-on remains crisp
        val tintAlpha = if (hasPattern) (baseAlpha * 0.72f) else baseAlpha

        basePaint.color = colorWithAlpha(toneRgb, tintAlpha)
        canvas.drawRect(0f, 0f, w, h, basePaint)

        if (hasPattern && patternPaint.shader != null) {
            patternPaint.alpha = (255 * (0.45f + baseAlpha * 0.55f).coerceIn(0f, 1f)).toInt()
            canvas.drawRect(0f, 0f, w, h, patternPaint)
        }

        if (drawVignette && vignettePaint.shader != null) {
            canvas.drawRect(0f, 0f, w, h, vignettePaint)
        }
    }

    private fun drawCurtainMode(canvas: Canvas, w: Float, h: Float, toneRgb: Int) {
        val center = (overrideCenterRatio ?: config.curtainCenterRatio).coerceIn(0.12f, 0.88f)
        val windowHeight = h * (config.curtainHeightPercent / 100f)
        val topEdge = (h * center - windowHeight / 2f).coerceIn(0f, h - windowHeight)
        val bottomEdge = (topEdge + windowHeight).coerceIn(0f, h)

        val dimAlpha = if (isPreview) {
            (config.curtainDimPercent / 100f).coerceIn(0.55f, 0.96f)
        } else {
            // Keep pass-through overlay safe for Android 12+ touch dispatch
            (config.curtainDimPercent / 100f).coerceIn(0.55f, 0.77f)
        }

        basePaint.color = colorWithAlpha(toneRgb, dimAlpha)
        if (topEdge > 0f) {
            canvas.drawRect(0f, 0f, w, topEdge, basePaint)
        }
        if (bottomEdge < h) {
            canvas.drawRect(0f, bottomEdge, w, h, basePaint)
        }

        // Optional subtle louver pattern on the shaded bands
        if (effectivePattern() != PatternType.NONE && patternPaint.shader != null) {
            patternPaint.alpha = 180
            if (topEdge > 0f) canvas.drawRect(0f, 0f, w, topEdge, patternPaint)
            if (bottomEdge < h) canvas.drawRect(0f, bottomEdge, w, h, patternPaint)
        }

        // Thin One UI blue hairline marking the clear reading window
        edgeGlowPaint.color = Color.argb(120, 92, 162, 255)
        canvas.drawLine(0f, topEdge, w, topEdge, edgeGlowPaint)
        canvas.drawLine(0f, bottomEdge, w, bottomEdge, edgeGlowPaint)

        // Subtle dark corner vignette inside preview so user sees band edges clearly
        if (isPreview) {
            tempRect.set(0f, 0f, w, h)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cachedBitmap?.recycle()
        cachedBitmap = null
        cachedPatternKey = ""
        patternPaint.shader = null
    }
}
