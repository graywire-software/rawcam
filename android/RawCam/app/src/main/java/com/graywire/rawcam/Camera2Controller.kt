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

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import androidx.exifinterface.media.ExifInterface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Result of a saved RAW DNG capture.
 */
data class RawCaptureOutput(
    val uri: Uri,
    val displayName: String
)

/**
 * Manages the Camera2 pipeline for live preview, AE/flash precapture, and 14/16-bit RAW (.dng) output.
 */
class Camera2Controller(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val captureMutex = Mutex()

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var imageReaderThread: HandlerThread? = null
    private var imageReaderHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null

    var cameraInfo: RawCameraInfo? = null
        private set

    var previewSize: Size? = null
        private set

    @Volatile
    private var flashMode: SettingsStore.FlashMode = SettingsStore.FlashMode.OFF

    @Volatile
    private var precaptureSignal: CompletableDeferred<Unit>? = null

    @Volatile
    private var sawPrecaptureState = false

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val signal = precaptureSignal ?: return
            if (signal.isCompleted) return

            val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
            if (aeState == null) {
                signal.complete(Unit)
                return
            }

            when (aeState) {
                CaptureResult.CONTROL_AE_STATE_PRECAPTURE -> {
                    sawPrecaptureState = true
                }
                CaptureResult.CONTROL_AE_STATE_CONVERGED,
                CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED,
                CaptureResult.CONTROL_AE_STATE_LOCKED -> {
                    // Wait until precapture actually runs or settle once converged/flash-required.
                    if (sawPrecaptureState || aeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED) {
                        signal.complete(Unit)
                    }
                }
            }
        }
    }

    /**
     * Resolves the primary RAW-capable back camera and computes the matching preview size.
     */
    fun prepare(): RawCameraInfo? {
        val info = CameraUtils.findRawBackCamera(cameraManager) ?: return null
        cameraInfo = info
        previewSize = CameraUtils.choosePreviewSize(context, info.characteristics, info.maxRawSize)
        return info
    }

    /**
     * Opens the Camera2 device, creates the [ImageReader] for [ImageFormat.RAW_SENSOR],
     * and starts the repeating preview session on [surface].
     */
    @SuppressLint("MissingPermission")
    suspend fun start(surface: Surface, initialFlashMode: SettingsStore.FlashMode) {
        val info = cameraInfo ?: prepare()
            ?: throw IllegalStateException("No RAW-capable back camera found on this device.")

        flashMode = initialFlashMode
        previewSurface = surface
        ensureThreads()

        closeSessionAndCamera()

        val reader = ImageReader.newInstance(
            info.maxRawSize.width,
            info.maxRawSize.height,
            ImageFormat.RAW_SENSOR,
            IMAGE_BUFFER_SIZE
        )
        imageReader = reader

        val device = openCameraDevice(info.cameraId, cameraHandler!!)
        cameraDevice = device

        val targets = listOf(surface, reader.surface)
        val session = createSession(device, targets, cameraHandler!!)
        captureSession = session

        applyRepeatingPreview()
    }

    /**
     * Updates the active flash mode and refreshes the repeating preview AE state.
     */
    fun setFlashMode(mode: SettingsStore.FlashMode) {
        flashMode = mode
        if (captureSession != null && cameraDevice != null && previewSurface != null) {
            try {
                applyRepeatingPreview()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to update flash mode on preview", e)
            }
        }
    }

    /**
     * Captures a full-resolution RAW sensor frame (triggering flash precapture when enabled)
     * and writes a compliant DNG file to MediaStore under Pictures/RawCam.
     */
    suspend fun captureRawPhoto(
        deviceOrientationDegrees: Int,
        saveJpeg: Boolean = false
    ): RawCaptureOutput = captureMutex.withLock {
        val info = cameraInfo ?: throw IllegalStateException("Camera not prepared")
        val device = cameraDevice ?: throw IllegalStateException("Camera device not open")
        val session = captureSession ?: throw IllegalStateException("Capture session not active")
        val reader = imageReader ?: throw IllegalStateException("ImageReader not initialized")
        val camHandler = cameraHandler ?: throw IllegalStateException("Camera handler unavailable")
        val readerHandler = imageReaderHandler ?: throw IllegalStateException("Reader handler unavailable")

        val useFlashPrecapture = info.flashSupported && flashMode != SettingsStore.FlashMode.OFF
        if (useFlashPrecapture) {
            runAePrecapture(device, session, camHandler)
        }

        val captured = try {
            captureStillRaw(info, device, session, reader, camHandler, readerHandler)
        } finally {
            if (useFlashPrecapture) {
                resetAePrecapture(device, session, camHandler)
            }
        }

        return@withLock withContext(Dispatchers.IO) {
            captured.image.use { rawImage ->
                val exifOrientation = CameraUtils.computeDngExifOrientation(
                    sensorOrientation = info.sensorOrientation,
                    deviceOrientationDegrees = deviceOrientationDegrees,
                    isFrontFacing = info.isFrontFacing
                )
                saveCaptureToMediaStore(
                    characteristics = info.characteristics,
                    metadata = captured.metadata,
                    rawImage = rawImage,
                    exifOrientation = exifOrientation,
                    saveJpeg = saveJpeg
                )
            }
        }
    }

    private fun ensureThreads() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("RawCamCameraThread").apply { start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
        if (imageReaderThread == null) {
            imageReaderThread = HandlerThread("RawCamImageReaderThread").apply { start() }
            imageReaderHandler = Handler(imageReaderThread!!.looper)
        }
    }

    private fun applyRepeatingPreview() {
        val session = captureSession ?: return
        val device = cameraDevice ?: return
        val surface = previewSurface ?: return
        val info = cameraInfo ?: return

        val previewRequest = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            configureCommonControls(this, info)
        }
        session.setRepeatingRequest(previewRequest.build(), previewCallback, cameraHandler)
    }

    private fun configureCommonControls(
        builder: CaptureRequest.Builder,
        info: RawCameraInfo
    ) {
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)

        val afModes = info.characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        if (afModes != null && afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }

        val aeModes = info.characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
        val desiredAeMode = when {
            !info.flashSupported -> CaptureRequest.CONTROL_AE_MODE_ON
            flashMode == SettingsStore.FlashMode.ON &&
                aeModes?.contains(CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH) == true ->
                CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            flashMode == SettingsStore.FlashMode.AUTO &&
                aeModes?.contains(CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH) == true ->
                CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
            else -> CaptureRequest.CONTROL_AE_MODE_ON
        }
        builder.set(CaptureRequest.CONTROL_AE_MODE, desiredAeMode)
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
    }

    private suspend fun runAePrecapture(
        device: CameraDevice,
        session: CameraCaptureSession,
        handler: Handler
    ) {
        val surface = previewSurface ?: return
        val info = cameraInfo ?: return

        sawPrecaptureState = false
        val deferred = CompletableDeferred<Unit>()
        precaptureSignal = deferred

        try {
            val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                configureCommonControls(this, info)
                set(
                    CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                    CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START
                )
            }
            session.capture(triggerBuilder.build(), previewCallback, handler)
            withTimeoutOrNull(AE_PRECAPTURE_TIMEOUT_MS) {
                deferred.await()
            }
        } catch (e: Exception) {
            Log.w(TAG, "AE precapture interrupted, proceeding with capture", e)
        } finally {
            precaptureSignal = null
        }
    }

    private fun resetAePrecapture(
        device: CameraDevice,
        session: CameraCaptureSession,
        handler: Handler
    ) {
        val surface = previewSurface ?: return
        val info = cameraInfo ?: return
        try {
            val cancelBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                configureCommonControls(this, info)
                set(
                    CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                    CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL
                )
            }
            session.capture(cancelBuilder.build(), null, handler)
            applyRepeatingPreview()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to reset AE precapture state", e)
        }
    }

    private suspend fun captureStillRaw(
        info: RawCameraInfo,
        device: CameraDevice,
        session: CameraCaptureSession,
        reader: ImageReader,
        camHandler: Handler,
        readerHandler: Handler
    ): RawCaptureFrame {
        // Drain any stale buffered frames before capturing.
        while (true) {
            val stale = reader.acquireNextImage() ?: break
            stale.close()
        }

        val imageQueue = ArrayBlockingQueue<Image>(IMAGE_BUFFER_SIZE)
        val resultDeferred = CompletableDeferred<TotalCaptureResult>()

        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireNextImage() ?: return@setOnImageAvailableListener
            if (!imageQueue.offer(img)) {
                img.close()
            }
        }, readerHandler)

        val stillBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(reader.surface)
            configureCommonControls(this, info)
        }

        session.capture(stillBuilder.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult
            ) {
                resultDeferred.complete(result)
            }

            override fun onCaptureFailed(
                session: CameraCaptureSession,
                request: CaptureRequest,
                failure: android.hardware.camera2.CaptureFailure
            ) {
                resultDeferred.completeExceptionally(
                    RuntimeException("RAW capture failed (reason=${failure.reason})")
                )
            }
        }, camHandler)

        return try {
            withTimeout(CAPTURE_TIMEOUT_MS) {
                val totalResult = resultDeferred.await()
                val targetTimestamp = totalResult.get(CaptureResult.SENSOR_TIMESTAMP)
                val matchedImage = withContext(Dispatchers.IO) {
                    while (isActive) {
                        val candidate = imageQueue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        if (targetTimestamp == null || candidate.timestamp == targetTimestamp) {
                            return@withContext candidate
                        }
                        candidate.close()
                    }
                    throw java.util.concurrent.CancellationException("Image capture cancelled")
                }
                RawCaptureFrame(matchedImage, totalResult)
            }
        } finally {
            reader.setOnImageAvailableListener(null, null)
            while (imageQueue.isNotEmpty()) {
                imageQueue.poll()?.close()
            }
        }
    }

    private fun saveCaptureToMediaStore(
        characteristics: CameraCharacteristics,
        metadata: TotalCaptureResult,
        rawImage: Image,
        exifOrientation: Int,
        saveJpeg: Boolean
    ): RawCaptureOutput {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val dngFilename = "RAW_$timestamp.dng"

        if (!saveJpeg) {
            val dngUri = insertMediaStoreDng(dngFilename) { stream ->
                DngCreator(characteristics, metadata).use { dngCreator ->
                    dngCreator.setOrientation(exifOrientation)
                    dngCreator.writeImage(stream, rawImage)
                }
            }
            return RawCaptureOutput(uri = dngUri, displayName = dngFilename)
        }

        val tempDngFile = File(context.cacheDir, "temp_$timestamp.dng")
        return try {
            FileOutputStream(tempDngFile).use { tempOut ->
                DngCreator(characteristics, metadata).use { dngCreator ->
                    dngCreator.setOrientation(exifOrientation)
                    dngCreator.writeImage(tempOut, rawImage)
                }
            }

            val dngUri = insertMediaStoreDng(dngFilename) { stream ->
                tempDngFile.inputStream().use { it.copyTo(stream) }
            }

            val bitmap = BitmapFactory.decodeFile(tempDngFile.absolutePath)
            if (bitmap != null) {
                try {
                    val jpgFilename = "IMG_$timestamp.jpg"
                    insertMediaStoreJpeg(jpgFilename, bitmap, exifOrientation)
                } finally {
                    bitmap.recycle()
                }
            }

            RawCaptureOutput(uri = dngUri, displayName = "$dngFilename + JPG")
        } finally {
            tempDngFile.delete()
        }
    }

    private fun insertMediaStoreDng(
        filename: String,
        writer: (java.io.OutputStream) -> Unit
    ): Uri {
        val resolver = context.contentResolver
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/x-adobe-dng")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/RawCam")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            ?: throw IOException("Unable to create MediaStore entry for $filename")

        try {
            val outputStream = resolver.openOutputStream(uri)
                ?: throw IOException("Unable to open MediaStore output stream for $uri")
            outputStream.use(writer)

            val completedValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, completedValues, null, null)
            return uri
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }

    private fun insertMediaStoreJpeg(
        filename: String,
        bitmap: Bitmap,
        exifOrientation: Int
    ) {
        val resolver = context.contentResolver
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/RawCam")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            ?: throw IOException("Unable to create MediaStore entry for $filename")

        try {
            val outputStream = resolver.openOutputStream(uri)
                ?: throw IOException("Unable to open MediaStore output stream for $uri")
            outputStream.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)
            }

            resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                ExifInterface(pfd.fileDescriptor).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, exifOrientation.toString())
                    saveAttributes()
                }
            }

            val completedValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, completedValues, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openCameraDevice(
        cameraId: String,
        handler: Handler
    ): CameraDevice = suspendCancellableCoroutine { cont ->
        cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                if (cont.isActive) {
                    cont.resume(device)
                } else {
                    device.close()
                }
            }

            override fun onDisconnected(device: CameraDevice) {
                device.close()
                if (cont.isActive) {
                    cont.resumeWithException(RuntimeException("Camera $cameraId disconnected"))
                }
            }

            override fun onError(device: CameraDevice, error: Int) {
                device.close()
                if (cont.isActive) {
                    cont.resumeWithException(RuntimeException("Camera $cameraId open error ($error)"))
                }
            }
        }, handler)
    }

    private suspend fun createSession(
        device: CameraDevice,
        targets: List<Surface>,
        handler: Handler
    ): CameraCaptureSession = suspendCancellableCoroutine { cont ->
        val outputConfigs = targets.map { OutputConfiguration(it) }
        val executor = Executor { command -> handler.post(command) }
        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (cont.isActive) {
                    cont.resume(session)
                } else {
                    session.close()
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                if (cont.isActive) {
                    cont.resumeWithException(
                        RuntimeException("Failed to configure capture session for camera ${device.id}")
                    )
                }
            }
        }
        val sessionConfig = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputConfigs,
            executor,
            stateCallback
        )
        device.createCaptureSession(sessionConfig)
    }

    fun closeSessionAndCamera() {
        precaptureSignal?.cancel()
        precaptureSignal = null

        try {
            captureSession?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing capture session", e)
        } finally {
            captureSession = null
        }

        try {
            cameraDevice?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing camera device", e)
        } finally {
            cameraDevice = null
        }

        try {
            imageReader?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing image reader", e)
        } finally {
            imageReader = null
        }
    }

    fun release() {
        closeSessionAndCamera()
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
        imageReaderThread?.quitSafely()
        imageReaderThread = null
        imageReaderHandler = null
    }

    private class RawCaptureFrame(
        val image: Image,
        val metadata: TotalCaptureResult
    )

    companion object {
        private const val TAG = "Camera2Controller"
        private const val IMAGE_BUFFER_SIZE = 3
        private const val AE_PRECAPTURE_TIMEOUT_MS = 2000L
        private const val CAPTURE_TIMEOUT_MS = 6000L
    }
}
