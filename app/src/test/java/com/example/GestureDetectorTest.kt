package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GestureDetectorTest {

    private lateinit var detector: GestureDetector

    @Before
    fun setUp() {
        detector = GestureDetector(GestureConfig())
    }

    @Test
    fun doubleChop_triggersWhenTwoXYSpikesWithinWindow() {
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 20f, y = 4f, z = 1f, timestampMs = 1000L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onLinearAcceleration(x = 19f, y = 2f, z = 1f, timestampMs = 1300L),
        )
    }

    @Test
    fun doubleChop_ignoresSpikesCloserThanMinGap() {
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 1000L),
        )
        // 80ms later is still part of the first chop (< 150ms)
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 21f, y = 0f, z = 0f, timestampMs = 1080L),
        )
        // 250ms after first chop triggers cleanly
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onLinearAcceleration(x = 20f, y = 0f, z = 0f, timestampMs = 1250L),
        )
    }

    @Test
    fun doubleChop_expiresAfterMaxWindow() {
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 1000L),
        )
        // 700ms later (> 650ms) starts a new first chop instead of triggering
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 1700L),
        )
        // 300ms after the new first chop triggers
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 2000L),
        )
    }

    @Test
    fun doubleChop_rejectsZAxisScreenTaps() {
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 2f, y = 1f, z = 25f, timestampMs = 1000L),
        )
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 19f, y = 0f, z = 24f, timestampMs = 1300L),
        )
    }

    @Test
    fun doubleChop_enforces1000msCooldown() {
        detector.onLinearAcceleration(x = 20f, y = 0f, z = 0f, timestampMs = 1000L)
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onLinearAcceleration(x = 20f, y = 0f, z = 0f, timestampMs = 1300L),
        )

        // Within 1000ms cooldown (at 1800ms and 2100ms)
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 1800L),
        )
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 2100L),
        )

        // After 1000ms cooldown (>= 2300ms)
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 2400L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onLinearAcceleration(x = 22f, y = 0f, z = 0f, timestampMs = 2700L),
        )
    }

    @Test
    fun rawAccelerometerFallback_filtersGravityAndDetectsChop() {
        // Seed resting phone with 9.81 m/s^2 gravity on Z axis
        assertEquals(
            DetectedGesture.NONE,
            detector.onRawAccelerometer(x = 0f, y = 0f, z = 9.81f, timestampMs = 1000L),
        )
        // First chop spike on X axis
        assertEquals(
            DetectedGesture.NONE,
            detector.onRawAccelerometer(x = 24f, y = 0f, z = 9.81f, timestampMs = 1100L),
        )
        // Simulate ~50Hz resting samples between the two chops so gravity filter settles
        for (step in 1..10) {
            assertEquals(
                DetectedGesture.NONE,
                detector.onRawAccelerometer(
                    x = 0f,
                    y = 0f,
                    z = 9.81f,
                    timestampMs = 1100L + step * 20L,
                ),
            )
        }
        // Second chop spike on X axis within 150ms..650ms window
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onRawAccelerometer(x = 25f, y = 0f, z = 9.81f, timestampMs = 1360L),
        )
    }

    @Test
    fun doubleTwist_triggersOnPositiveThenNegativeYWithinWindow() {
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0.2f, y = 7.5f, z = 0.1f, timestampMs = 2000L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_TWIST,
            detector.onGyroscope(x = -0.1f, y = -7.2f, z = 0.2f, timestampMs = 2450L),
        )
    }

    @Test
    fun doubleTwist_triggersOnNegativeThenPositiveYWithinWindow() {
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = -6.8f, z = 0f, timestampMs = 2000L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_TWIST,
            detector.onGyroscope(x = 0f, y = 6.9f, z = 0f, timestampMs = 2600L),
        )
    }

    @Test
    fun doubleTwist_ignoresSameDirectionAndEnforcesCooldown() {
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = 8f, z = 0f, timestampMs = 1000L),
        )
        // Same direction does not trigger
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = 8.5f, z = 0f, timestampMs = 1200L),
        )
        // Reversal triggers
        assertEquals(
            DetectedGesture.DOUBLE_TWIST,
            detector.onGyroscope(x = 0f, y = -8f, z = 0f, timestampMs = 1400L),
        )
        // Inside 1500ms cooldown -> ignored
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = 8f, z = 0f, timestampMs = 2000L),
        )
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = -8f, z = 0f, timestampMs = 2300L),
        )
        // After cooldown -> triggers again
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = 8f, z = 0f, timestampMs = 3000L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_TWIST,
            detector.onGyroscope(x = 0f, y = -8f, z = 0f, timestampMs = 3300L),
        )
    }

    @Test
    fun pocketDetection_blocksGesturesWhenCoveredAndResumesWhenUncovered() {
        assertTrue(detector.onProximityChanged(distance = 0f, maxRange = 5f))
        assertTrue(detector.isPocketed)

        // Chop blocked
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 24f, y = 0f, z = 0f, timestampMs = 1000L),
        )
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 24f, y = 0f, z = 0f, timestampMs = 1300L),
        )

        // Twist blocked
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = 8f, z = 0f, timestampMs = 1500L),
        )
        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = -8f, z = 0f, timestampMs = 1750L),
        )

        // Uncover proximity sensor
        assertFalse(detector.onProximityChanged(distance = 5f, maxRange = 5f))
        assertFalse(detector.isPocketed)

        // Now chop succeeds
        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 24f, y = 0f, z = 0f, timestampMs = 2000L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onLinearAcceleration(x = 24f, y = 0f, z = 0f, timestampMs = 2300L),
        )
    }

    @Test
    fun thresholdUpdates_applyImmediately() {
        detector.updateConfig(GestureConfig(chopThreshold = 12f, twistThreshold = 4f))

        assertEquals(
            DetectedGesture.NONE,
            detector.onLinearAcceleration(x = 13f, y = 0f, z = 0f, timestampMs = 1000L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_CHOP,
            detector.onLinearAcceleration(x = 13f, y = 0f, z = 0f, timestampMs = 1250L),
        )

        assertEquals(
            DetectedGesture.NONE,
            detector.onGyroscope(x = 0f, y = 4.5f, z = 0f, timestampMs = 2000L),
        )
        assertEquals(
            DetectedGesture.DOUBLE_TWIST,
            detector.onGyroscope(x = 0f, y = -4.5f, z = 0f, timestampMs = 2250L),
        )
    }
}
