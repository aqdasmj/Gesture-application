package com.example

import kotlin.math.abs
import kotlin.math.hypot

enum class DetectedGesture {
    NONE,
    DOUBLE_CHOP,
    DOUBLE_TWIST,
}

data class GestureConfig(
    val chopEnabled: Boolean = true,
    val twistEnabled: Boolean = true,
    val pocketDetectionEnabled: Boolean = true,
    val chopThreshold: Float = DEFAULT_CHOP_THRESHOLD,
    val twistThreshold: Float = DEFAULT_TWIST_THRESHOLD,
    val chopMinGapMs: Long = DEFAULT_CHOP_MIN_GAP_MS,
    val chopMaxWindowMs: Long = DEFAULT_CHOP_MAX_WINDOW_MS,
    val chopCooldownMs: Long = DEFAULT_CHOP_COOLDOWN_MS,
    val twistWindowMs: Long = DEFAULT_TWIST_WINDOW_MS,
    val twistCooldownMs: Long = DEFAULT_TWIST_COOLDOWN_MS,
    val highPassAlpha: Float = DEFAULT_HIGH_PASS_ALPHA,
) {
    companion object {
        const val DEFAULT_CHOP_THRESHOLD = 18.0f
        const val MIN_CHOP_THRESHOLD = 10.0f
        const val MAX_CHOP_THRESHOLD = 30.0f

        const val DEFAULT_TWIST_THRESHOLD = 6.0f
        const val MIN_TWIST_THRESHOLD = 3.0f
        const val MAX_TWIST_THRESHOLD = 12.0f

        const val DEFAULT_CHOP_MIN_GAP_MS = 150L
        const val DEFAULT_CHOP_MAX_WINDOW_MS = 650L
        const val DEFAULT_CHOP_COOLDOWN_MS = 1000L

        const val DEFAULT_TWIST_WINDOW_MS = 800L
        const val DEFAULT_TWIST_COOLDOWN_MS = 1500L

        const val DEFAULT_HIGH_PASS_ALPHA = 0.8f
    }
}

/**
 * Pure-Kotlin gesture detection engine separating sensor math from Android framework classes.
 *
 * Supports:
 * - Proximity pocket gating
 * - Double-chop detection along X/Y axes (linear acceleration or raw accelerometer with high-pass filter)
 * - Double-twist detection around longitudinal Y-axis via gyroscope
 */
class GestureDetector(
    initialConfig: GestureConfig = GestureConfig(),
) {
    @Volatile
    var config: GestureConfig = initialConfig
        private set

    @Volatile
    var isPocketed: Boolean = false
        private set

    // High-pass gravity isolation state for fallback raw TYPE_ACCELEROMETER
    private var gravityInitialized = false
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f

    // Double-chop state
    private var firstChopTimestampMs: Long = NO_TIMESTAMP
    private var lastChopTriggerMs: Long = NO_TIMESTAMP

    // Double-twist state
    private var firstTwistTimestampMs: Long = NO_TIMESTAMP
    private var firstTwistDirection: Int = 0
    private var lastTwistTriggerMs: Long = NO_TIMESTAMP

    fun updateConfig(newConfig: GestureConfig) {
        val previous = config
        config = newConfig
        if (!newConfig.chopEnabled && previous.chopEnabled) {
            resetChopPending()
        }
        if (!newConfig.twistEnabled && previous.twistEnabled) {
            resetTwistPending()
        }
    }

    /**
     * Updates pocket state from proximity sensor readings.
     * Returns true if the device is currently covered / pocketed.
     */
    fun onProximityChanged(distance: Float, maxRange: Float): Boolean {
        isPocketed = distance < maxRange
        if (isPocketed && config.pocketDetectionEnabled) {
            resetPendingGestures()
        }
        return isPocketed
    }

    /**
     * Processes a raw [android.hardware.Sensor.TYPE_ACCELEROMETER] sample by stripping gravity
     * via a first-order high-pass filter, then delegates to [onLinearAcceleration].
     */
    fun onRawAccelerometer(x: Float, y: Float, z: Float, timestampMs: Long): DetectedGesture {
        if (!gravityInitialized) {
            gravityX = x
            gravityY = y
            gravityZ = z
            gravityInitialized = true
            return DetectedGesture.NONE
        }

        val alpha = config.highPassAlpha.coerceIn(0.05f, 0.98f)
        gravityX = alpha * gravityX + (1f - alpha) * x
        gravityY = alpha * gravityY + (1f - alpha) * y
        gravityZ = alpha * gravityZ + (1f - alpha) * z

        val linearX = x - gravityX
        val linearY = y - gravityY
        val linearZ = z - gravityZ

        return onLinearAcceleration(linearX, linearY, linearZ, timestampMs)
    }

    /**
     * Processes a gravity-free [android.hardware.Sensor.TYPE_LINEAR_ACCELERATION] sample.
     * Detects two distinct X/Y acceleration spikes separated by [GestureConfig.chopMinGapMs]
     * to [GestureConfig.chopMaxWindowMs], rejecting Z-axis dominant screen taps.
     */
    fun onLinearAcceleration(x: Float, y: Float, z: Float, timestampMs: Long): DetectedGesture {
        val current = config
        if (!current.chopEnabled) return DetectedGesture.NONE
        if (current.pocketDetectionEnabled && isPocketed) {
            resetChopPending()
            return DetectedGesture.NONE
        }

        if (lastChopTriggerMs != NO_TIMESTAMP &&
            timestampMs - lastChopTriggerMs < current.chopCooldownMs
        ) {
            resetChopPending()
            return DetectedGesture.NONE
        }

        // Expire stale first chop if outside window
        if (firstChopTimestampMs != NO_TIMESTAMP &&
            timestampMs - firstChopTimestampMs > current.chopMaxWindowMs
        ) {
            firstChopTimestampMs = NO_TIMESTAMP
        }

        val xyMagnitude = hypot(x.toDouble(), y.toDouble()).toFloat()
        val absZ = abs(z)

        // Ignore screen taps / table bumps where Z-axis impact dominates X/Y chop motion
        val isValidChopSpike = xyMagnitude >= current.chopThreshold && xyMagnitude > absZ
        if (!isValidChopSpike) {
            return DetectedGesture.NONE
        }

        if (firstChopTimestampMs == NO_TIMESTAMP) {
            firstChopTimestampMs = timestampMs
            return DetectedGesture.NONE
        }

        val elapsed = timestampMs - firstChopTimestampMs
        return when {
            elapsed < current.chopMinGapMs -> {
                // Still part of the first chop impulse; wait for distinct second chop
                DetectedGesture.NONE
            }
            elapsed <= current.chopMaxWindowMs -> {
                lastChopTriggerMs = timestampMs
                resetPendingGestures()
                DetectedGesture.DOUBLE_CHOP
            }
            else -> {
                // Window expired; start tracking from this new spike
                firstChopTimestampMs = timestampMs
                DetectedGesture.NONE
            }
        }
    }

    /**
     * Processes a [android.hardware.Sensor.TYPE_GYROSCOPE] sample (rad/s).
     * Monitors longitudinal Y-axis angular velocity for a rapid back-and-forth wrist twist
     * (positive spike > threshold followed by negative spike < -threshold, or vice versa)
     * within [GestureConfig.twistWindowMs].
     */
    fun onGyroscope(x: Float, y: Float, z: Float, timestampMs: Long): DetectedGesture {
        val current = config
        if (!current.twistEnabled) return DetectedGesture.NONE
        if (current.pocketDetectionEnabled && isPocketed) {
            resetTwistPending()
            return DetectedGesture.NONE
        }

        if (lastTwistTriggerMs != NO_TIMESTAMP &&
            timestampMs - lastTwistTriggerMs < current.twistCooldownMs
        ) {
            resetTwistPending()
            return DetectedGesture.NONE
        }

        // Expire stale first twist if outside window
        if (firstTwistTimestampMs != NO_TIMESTAMP &&
            timestampMs - firstTwistTimestampMs > current.twistWindowMs
        ) {
            resetTwistPending()
        }

        val direction = when {
            y > current.twistThreshold -> 1
            y < -current.twistThreshold -> -1
            else -> 0
        }

        if (direction == 0) {
            return DetectedGesture.NONE
        }

        if (firstTwistTimestampMs == NO_TIMESTAMP) {
            firstTwistTimestampMs = timestampMs
            firstTwistDirection = direction
            return DetectedGesture.NONE
        }

        val elapsed = timestampMs - firstTwistTimestampMs
        if (elapsed > current.twistWindowMs) {
            firstTwistTimestampMs = timestampMs
            firstTwistDirection = direction
            return DetectedGesture.NONE
        }

        if (direction == -firstTwistDirection) {
            lastTwistTriggerMs = timestampMs
            resetPendingGestures()
            return DetectedGesture.DOUBLE_TWIST
        }

        return DetectedGesture.NONE
    }

    fun reset() {
        gravityInitialized = false
        gravityX = 0f
        gravityY = 0f
        gravityZ = 0f
        isPocketed = false
        lastChopTriggerMs = NO_TIMESTAMP
        lastTwistTriggerMs = NO_TIMESTAMP
        resetPendingGestures()
    }

    private fun resetPendingGestures() {
        resetChopPending()
        resetTwistPending()
    }

    private fun resetChopPending() {
        firstChopTimestampMs = NO_TIMESTAMP
    }

    private fun resetTwistPending() {
        firstTwistTimestampMs = NO_TIMESTAMP
        firstTwistDirection = 0
    }

    companion object {
        private const val NO_TIMESTAMP = Long.MIN_VALUE
    }
}
