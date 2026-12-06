package com.graywire.rawcam

import androidx.exifinterface.media.ExifInterface
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawCamMathTest {

    @Test
    fun levelMath_uprightAcrossRotations_reportsZeroRoll() {
        // Portrait upright: +Y is up
        val r0 = LevelMath.computeReading(0f, 9.81f, 0f, Surface.ROTATION_0)
        assertEquals(0f, r0.rollDegrees, 0.01f)
        assertFalse(r0.isFlatMode)

        // Landscape (top left): +X is up
        val r90 = LevelMath.computeReading(9.81f, 0f, 0f, Surface.ROTATION_90)
        assertEquals(0f, r90.rollDegrees, 0.01f)
        assertFalse(r90.isFlatMode)

        // Upside-down portrait: -Y is up
        val r180 = LevelMath.computeReading(0f, -9.81f, 0f, Surface.ROTATION_180)
        assertEquals(0f, r180.rollDegrees, 0.01f)
        assertFalse(r180.isFlatMode)

        // Reverse landscape (top right): -X is up
        val r270 = LevelMath.computeReading(-9.81f, 0f, 0f, Surface.ROTATION_270)
        assertEquals(0f, r270.rollDegrees, 0.01f)
        assertFalse(r270.isFlatMode)
    }

    @Test
    fun levelMath_flatOnSurface_entersFlatMode() {
        val flat = LevelMath.computeReading(0f, 0f, 9.81f, Surface.ROTATION_90)
        assertTrue(flat.isFlatMode)
    }

    @Test
    fun levelMath_smoothAngle_wrapsAcross180Boundary() {
        val smoothed = LevelMath.smoothAngle(178f, -178f, 0.5f)
        assertEquals(180f, smoothed, 0.01f)
    }

    @Test
    fun cameraUtils_computeDngExifOrientation_mapsAllQuadrants() {
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_90,
            CameraUtils.computeDngExifOrientation(90, 0, isFrontFacing = false)
        )
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_180,
            CameraUtils.computeDngExifOrientation(90, 90, isFrontFacing = false)
        )
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            CameraUtils.computeDngExifOrientation(90, 180, isFrontFacing = false)
        )
        assertEquals(
            ExifInterface.ORIENTATION_NORMAL,
            CameraUtils.computeDngExifOrientation(90, 270, isFrontFacing = false)
        )
    }

    @Test
    fun flashMode_cyclesAndParsesSafely() {
        assertEquals(SettingsStore.FlashMode.AUTO, SettingsStore.FlashMode.OFF.next())
        assertEquals(SettingsStore.FlashMode.ON, SettingsStore.FlashMode.AUTO.next())
        assertEquals(SettingsStore.FlashMode.OFF, SettingsStore.FlashMode.ON.next())
        assertEquals(SettingsStore.FlashMode.OFF, SettingsStore.FlashMode.fromPrefValue("invalid"))
    }
}
