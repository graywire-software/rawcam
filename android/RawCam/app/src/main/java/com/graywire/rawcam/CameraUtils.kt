/*
 * Copyright 2020 The Android Open Source Project
 * Modified by Graywire Software for RawCam
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.graywire.rawcam

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import androidx.exifinterface.media.ExifInterface
import android.util.Size
import android.view.SurfaceHolder
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Metadata describing the selected RAW-capable camera sensor.
 */
data class RawCameraInfo(
    val cameraId: String,
    val characteristics: CameraCharacteristics,
    val maxRawSize: Size,
    val sensorOrientation: Int,
    val isFrontFacing: Boolean,
    val flashSupported: Boolean
)

object CameraUtils {

    private const val MAX_PREVIEW_LONG_SIDE = 1920
    private const val MAX_PREVIEW_SHORT_SIDE = 1080

    /**
     * Finds the primary back-facing camera supporting [ImageFormat.RAW_SENSOR].
     * Prefers cameras that also advertise flash hardware support.
     */
    fun findRawBackCamera(cameraManager: CameraManager): RawCameraInfo? {
        var fallbackCandidate: RawCameraInfo? = null

        for (id in cameraManager.cameraIdList) {
            val characteristics = cameraManager.getCameraCharacteristics(id)
            val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
            if (lensFacing != CameraCharacteristics.LENS_FACING_BACK) continue

            val capabilities = characteristics.get(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
            ) ?: continue
            val supportsBackward = capabilities.contains(
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE
            )
            val supportsRaw = capabilities.contains(
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW
            )
            if (!supportsBackward || !supportsRaw) continue

            val streamMap = characteristics.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
            ) ?: continue
            if (!streamMap.outputFormats.contains(ImageFormat.RAW_SENSOR)) continue

            val maxRawSize = streamMap.getOutputSizes(ImageFormat.RAW_SENSOR)
                ?.maxByOrNull { it.width * it.height }
                ?: continue

            val flashSupported = characteristics.get(
                CameraCharacteristics.FLASH_INFO_AVAILABLE
            ) == true
            val sensorOrientation = characteristics.get(
                CameraCharacteristics.SENSOR_ORIENTATION
            ) ?: 90

            val info = RawCameraInfo(
                cameraId = id,
                characteristics = characteristics,
                maxRawSize = maxRawSize,
                sensorOrientation = sensorOrientation,
                isFrontFacing = false,
                flashSupported = flashSupported
            )

            if (flashSupported) {
                return info
            }
            if (fallbackCandidate == null) {
                fallbackCandidate = info
            }
        }

        return fallbackCandidate
    }

    /**
     * Chooses the largest preview [Size] bounded by 1080p / screen bounds that best matches
     * the RAW sensor's aspect ratio.
     */
    fun choosePreviewSize(
        context: Context,
        characteristics: CameraCharacteristics,
        rawSize: Size
    ): Size {
        val windowMetrics = context.getSystemService(WindowManager::class.java).currentWindowMetrics
        val bounds = windowMetrics.bounds
        val screenLong = max(bounds.width(), bounds.height())
        val screenShort = min(bounds.width(), bounds.height())

        val maxLong = min(screenLong, MAX_PREVIEW_LONG_SIDE)
        val maxShort = min(screenShort, MAX_PREVIEW_SHORT_SIDE)

        val streamMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val outputSizes = streamMap.getOutputSizes(SurfaceHolder::class.java)
            .filter { size ->
                val long = max(size.width, size.height)
                val short = min(size.width, size.height)
                long <= maxLong && short <= maxShort
            }
            .ifEmpty {
                streamMap.getOutputSizes(SurfaceHolder::class.java).toList()
            }

        val targetRatio = max(rawSize.width, rawSize.height).toFloat() /
            min(rawSize.width, rawSize.height).toFloat()

        return outputSizes.minWithOrNull(
            compareBy<Size> { size ->
                val ratio = max(size.width, size.height).toFloat() /
                    min(size.width, size.height).toFloat()
                abs(ratio - targetRatio)
            }.thenByDescending { it.width * it.height }
        ) ?: outputSizes.first()
    }

    /**
     * Snaps a raw sensor orientation angle (0..359) to the nearest 90-degree quadrant.
     */
    fun snapOrientationDegrees(degrees: Int): Int {
        if (degrees < 0) return 0
        val normalized = ((degrees % 360) + 360) % 360
        return when {
            normalized >= 315 || normalized < 45 -> 0
            normalized < 135 -> 90
            normalized < 225 -> 180
            else -> 270
        }
    }

    /**
     * Computes the EXIF orientation constant required so a captured RAW sensor frame
     * renders upright based on sensor mounting orientation and physical device rotation.
     */
    fun computeDngExifOrientation(
        sensorOrientation: Int,
        deviceOrientationDegrees: Int,
        isFrontFacing: Boolean
    ): Int {
        val snappedDevice = snapOrientationDegrees(deviceOrientationDegrees)
        val totalRotation = if (isFrontFacing) {
            (sensorOrientation - snappedDevice + 360) % 360
        } else {
            (sensorOrientation + snappedDevice) % 360
        }
        return when (totalRotation) {
            0 -> ExifInterface.ORIENTATION_NORMAL
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }
    }
}
