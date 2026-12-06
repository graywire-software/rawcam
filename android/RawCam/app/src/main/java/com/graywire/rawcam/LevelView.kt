package com.graywire.rawcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure orientation math helper for converting gravity vector + display rotation
 * into horizon roll and flat-surface tilt measurements.
 */
object LevelMath {

    data class LevelReading(
        val rollDegrees: Float,
        val screenRightG: Float,
        val screenUpG: Float,
        val isFlatMode: Boolean
    )

    private const val FLAT_HORIZONTAL_THRESHOLD = 2.6f

    /**
     * Maps raw gravity/accelerometer axes (device natural coordinates) to screen-space
     * right/up gravity components and computes the horizon compensation angle in degrees.
     */
    fun computeReading(gx: Float, gy: Float, gz: Float, displayRotation: Int): LevelReading {
        val (screenRight, screenUp) = when (displayRotation) {
            Surface.ROTATION_90 -> -gy to gx
            Surface.ROTATION_180 -> -gx to -gy
            Surface.ROTATION_270 -> gy to -gx
            else -> gx to gy
        }

        val inPlaneNorm = hypot(screenRight, screenUp)
        val isFlat = inPlaneNorm < FLAT_HORIZONTAL_THRESHOLD && abs(gz) > 6.5f
        val rollDegrees = if (inPlaneNorm > 0.01f) {
            Math.toDegrees(atan2(screenRight.toDouble(), screenUp.toDouble())).toFloat()
        } else {
            0f
        }
        return LevelReading(
            rollDegrees = rollDegrees,
            screenRightG = screenRight,
            screenUpG = screenUp,
            isFlatMode = isFlat
        )
    }

    /**
     * Low-pass filters an angle in degrees while correctly handling the +/-180 wraparound.
     */
    fun smoothAngle(current: Float, target: Float, alpha: Float): Float {
        var delta = (target - current) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return current + alpha * delta
    }
}

/**
 * Google Pixel Camera-inspired horizon and flat-surface level overlay.
 */
class LevelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravitySensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val density = resources.displayMetrics.density
    private val alignedColor = ContextCompat.getColor(context, R.color.rawcam_level_aligned)

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 0, 0, 0)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
    }

    private val wingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
    }

    private val flatDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val degreePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11.5f,
            resources.displayMetrics
        )
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(3f * density, 0f, 1f * density, Color.argb(180, 0, 0, 0))
    }

    private var smoothedRoll = 0f
    private var smoothedRightG = 0f
    private var smoothedUpG = 0f
    private var isFlatMode = false
    private var hasSample = false
    private var isAligned = false
    private var wasTiltedAway = true
    private var isRegistered = false

    var hapticsEnabled: Boolean = true

    fun start() {
        if (isRegistered || visibility != VISIBLE) return
        gravitySensor?.let { sensor ->
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            isRegistered = true
        }
    }

    fun stop() {
        if (!isRegistered) return
        sensorManager.unregisterListener(this)
        isRegistered = false
        hasSample = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rotation = display?.rotation ?: Surface.ROTATION_0
        val reading = LevelMath.computeReading(
            event.values[0],
            event.values[1],
            event.values[2],
            rotation
        )

        if (!hasSample) {
            smoothedRoll = reading.rollDegrees
            smoothedRightG = reading.screenRightG
            smoothedUpG = reading.screenUpG
            isFlatMode = reading.isFlatMode
            hasSample = true
        } else {
            smoothedRoll = LevelMath.smoothAngle(smoothedRoll, reading.rollDegrees, SMOOTH_ALPHA)
            smoothedRightG += SMOOTH_ALPHA * (reading.screenRightG - smoothedRightG)
            smoothedUpG += SMOOTH_ALPHA * (reading.screenUpG - smoothedUpG)
            isFlatMode = reading.isFlatMode
        }

        val nowAligned = if (isFlatMode) {
            hypot(smoothedRightG, smoothedUpG) < FLAT_ALIGN_G_THRESHOLD
        } else {
            abs(smoothedRoll) <= HORIZON_ALIGN_DEG
        }

        if (nowAligned && !isAligned && wasTiltedAway && hapticsEnabled) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        if (isFlatMode) {
            if (hypot(smoothedRightG, smoothedUpG) > FLAT_HYSTERESIS_G) wasTiltedAway = true
        } else {
            if (abs(smoothedRoll) > HORIZON_HYSTERESIS_DEG) wasTiltedAway = true
        }
        if (nowAligned) {
            wasTiltedAway = false
        }
        isAligned = nowAligned

        invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasSample) return

        val cx = width / 2f
        val cy = height / 2f

        if (isFlatMode) {
            drawFlatLevel(canvas, cx, cy)
        } else {
            drawHorizonLevel(canvas, cx, cy)
        }
    }

    private fun drawHorizonLevel(canvas: Canvas, cx: Float, cy: Float) {
        val accent = if (isAligned) alignedColor else Color.WHITE
        val barHalfLen = 22f * density
        val wingGap = 31f * density
        val wingLen = 14f * density

        // Static outer reference wings on left and right
        val wingStroke = if (isAligned) alignedColor else Color.argb(200, 255, 255, 255)
        wingPaint.color = wingStroke

        canvas.drawLine(cx - wingGap - wingLen, cy, cx - wingGap, cy, shadowPaint)
        canvas.drawLine(cx + wingGap, cy, cx + wingGap + wingLen, cy, shadowPaint)
        canvas.drawLine(cx - wingGap - wingLen, cy, cx - wingGap, cy, wingPaint)
        canvas.drawLine(cx + wingGap, cy, cx + wingGap + wingLen, cy, wingPaint)

        // Dynamic horizon bar rotated around center
        val displayRoll = if (isAligned) 0f else smoothedRoll
        val rad = Math.toRadians(displayRoll.toDouble()).toFloat()
        val dx = barHalfLen * cos(rad)
        val dy = barHalfLen * sin(rad)

        indicatorPaint.color = accent
        canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, shadowPaint)
        canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, indicatorPaint)

        // Subtle degree readout when within +/- 25 degrees of horizon
        if (abs(smoothedRoll) <= 25f) {
            val roundedDeg = if (isAligned) 0 else smoothedRoll.roundToInt()
            degreePaint.color = accent
            canvas.drawText("${roundedDeg}°", cx, cy + 24f * density, degreePaint)
        }
    }

    private fun drawFlatLevel(canvas: Canvas, cx: Float, cy: Float) {
        val accent = if (isAligned) alignedColor else Color.WHITE
        val ringRadius = 18f * density
        val maxOffset = 22f * density

        wingPaint.color = if (isAligned) alignedColor else Color.argb(190, 255, 255, 255)
        canvas.drawCircle(cx, cy, ringRadius, shadowPaint)
        canvas.drawCircle(cx, cy, ringRadius, wingPaint)

        val offsetX = ((-smoothedRightG / 2.6f) * maxOffset).coerceIn(-maxOffset, maxOffset)
        val offsetY = ((smoothedUpG / 2.6f) * maxOffset).coerceIn(-maxOffset, maxOffset)

        flatDotPaint.color = accent
        canvas.drawCircle(cx + offsetX, cy + offsetY, 4.5f * density, flatDotPaint)
    }

    companion object {
        private const val SMOOTH_ALPHA = 0.22f
        private const val HORIZON_ALIGN_DEG = 1.2f
        private const val HORIZON_HYSTERESIS_DEG = 2.8f
        private const val FLAT_ALIGN_G_THRESHOLD = 0.28f
        private const val FLAT_HYSTERESIS_G = 0.65f
    }
}
