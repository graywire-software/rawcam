package com.graywire.rawcam

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.graywire.rawcam.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Primary Camera2 RAW viewfinder screen with Material 3 HUD controls,
 * portrait/landscape auto-rotate, horizon level, rule-of-thirds grid,
 * physical volume shutter, and RAW flash precapture.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settingsStore: SettingsStore
    private lateinit var cameraController: Camera2Controller
    private lateinit var orientationListener: OrientationEventListener

    private var isSurfaceReady = false
    private var isCapturing = false
    private var cameraStartJob: Job? = null
    private var latestDeviceOrientation = 0

    private val hideStatusRunnable = Runnable {
        binding.statusPill.animate()
            .alpha(0f)
            .setDuration(250L)
            .withEndAction { binding.statusPill.visibility = View.GONE }
            .start()
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            startCameraIfReady()
        } else {
            showStatus(getString(R.string.permission_denied), durationMs = 4500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsStore = SettingsStore(this)
        cameraController = Camera2Controller(this)

        hideSystemUI()
        applyOrientationPreference()
        applyResponsiveLayout(resources.configuration.orientation)
        applyCutoutInsets()

        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) {
                    latestDeviceOrientation = orientation
                }
            }
        }

        setupControls()
        setupSurface()
        syncSettingsToUi()

        binding.viewFinder.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                val params = binding.gridLinesView.layoutParams
                if (params.width != v.width || params.height != v.height) {
                    params.width = v.width
                    params.height = v.height
                    binding.gridLinesView.layoutParams = params
                }
            }
        }

        if (!hasCameraPermission()) {
            requestCameraPermission()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyResponsiveLayout(newConfig.orientation)
        ViewCompat.requestApplyInsets(binding.rootLayout)
    }

    override fun onStart() {
        super.onStart()
        if (orientationListener.canDetectOrientation()) {
            orientationListener.enable()
        }
        applyOrientationPreference()
        syncSettingsToUi()
        if (hasCameraPermission() && isSurfaceReady) {
            startCameraIfReady()
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        applyOrientationPreference()
        syncSettingsToUi()
        if (settingsStore.showLevel) {
            binding.levelView.start()
        }
    }

    override fun onPause() {
        super.onPause()
        binding.levelView.stop()
    }

    override fun onStop() {
        super.onStop()
        orientationListener.disable()
        cameraStartJob?.cancel()
        cameraStartJob = null
        cameraController.closeSessionAndCamera()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.statusPill.removeCallbacks(hideStatusRunnable)
        cameraController.release()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (settingsStore.volumeButtonCapture &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            if (event.repeatCount == 0) {
                capturePhoto()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (settingsStore.volumeButtonCapture &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun setupControls() {
        binding.captureButton.setOnClickListener {
            capturePhoto()
        }

        binding.flashButton.setOnClickListener {
            val info = cameraController.cameraInfo
            if (info != null && !info.flashSupported) {
                showStatus(getString(R.string.setting_flash_unavailable))
                return@setOnClickListener
            }
            val nextMode = settingsStore.flashMode.next()
            settingsStore.flashMode = nextMode
            cameraController.setFlashMode(nextMode)
            updateFlashUi(nextMode, info?.flashSupported ?: true)
            if (settingsStore.vibrateOnCapture) {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        binding.settingsButton.setOnClickListener {
            val info = cameraController.cameraInfo
            val intent = Intent(this, SettingsActivity::class.java).apply {
                putExtra(SettingsActivity.EXTRA_FLASH_SUPPORTED, info?.flashSupported ?: true)
                info?.let {
                    putExtra(
                        SettingsActivity.EXTRA_SENSOR_INFO,
                        "Camera ${it.cameraId} • ${it.maxRawSize.width}×${it.maxRawSize.height} RAW"
                    )
                }
            }
            startActivity(intent)
        }
    }

    private fun setupSurface() {
        binding.viewFinder.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                isSurfaceReady = true
                val info = cameraController.prepare()
                if (info == null) {
                    showStatus(getString(R.string.no_raw_camera), durationMs = 5000L)
                    return
                }
                val previewSize = cameraController.previewSize!!
                holder.setFixedSize(previewSize.width, previewSize.height)
                binding.viewFinder.setAspectRatio(previewSize.width, previewSize.height)
                if (hasCameraPermission()) {
                    binding.viewFinder.post { startCameraIfReady() }
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                isSurfaceReady = false
                cameraStartJob?.cancel()
                cameraController.closeSessionAndCamera()
            }
        })
    }

    private fun startCameraIfReady() {
        if (!isSurfaceReady || !hasCameraPermission()) return
        val surface = binding.viewFinder.holder.surface
        if (surface == null || !surface.isValid) return

        cameraStartJob?.cancel()
        cameraStartJob = lifecycleScope.launch {
            try {
                cameraController.start(surface, settingsStore.flashMode)
                val info = cameraController.cameraInfo
                updateFlashUi(settingsStore.flashMode, info?.flashSupported ?: false)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start Camera2 RAW pipeline", e)
                showStatus(getString(R.string.capture_failed, e.localizedMessage ?: "Camera error"))
            }
        }
    }

    private fun capturePhoto() {
        if (isCapturing) return
        isCapturing = true

        if (settingsStore.vibrateOnCapture) {
            binding.captureButton.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        setCaptureBusyUi(true)
        triggerShutterPulse()

        lifecycleScope.launch {
            try {
                val saved = cameraController.captureRawPhoto(
                    deviceOrientationDegrees = latestDeviceOrientation,
                    saveJpeg = settingsStore.saveJpeg
                )
                showStatus(getString(R.string.capture_saved, saved.displayName))
            } catch (e: Exception) {
                Log.e(TAG, "RAW capture failed", e)
                showStatus(getString(R.string.capture_failed, e.localizedMessage ?: "Error"))
            } finally {
                setCaptureBusyUi(false)
                isCapturing = false
            }
        }
    }

    private fun applyOrientationPreference() {
        val desiredOrientation = if (settingsStore.autoRotate) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        if (requestedOrientation != desiredOrientation) {
            requestedOrientation = desiredOrientation
        }
    }

    private fun applyResponsiveLayout(orientation: Int) {
        val isPortrait = orientation == Configuration.ORIENTATION_PORTRAIT
        val density = resources.displayMetrics.density
        val railSizePx = ((if (isPortrait) 124 else 116) * density).toInt()
        val buttonMarginPx = (24 * density).toInt()

        val rootSet = ConstraintSet().apply {
            clone(binding.rootLayout)
            clear(R.id.viewfinderContainer, ConstraintSet.END)
            clear(R.id.viewfinderContainer, ConstraintSet.BOTTOM)
            clear(R.id.controlRail, ConstraintSet.START)
            clear(R.id.controlRail, ConstraintSet.TOP)

            if (isPortrait) {
                connect(
                    R.id.viewfinderContainer,
                    ConstraintSet.END,
                    ConstraintSet.PARENT_ID,
                    ConstraintSet.END
                )
                connect(
                    R.id.viewfinderContainer,
                    ConstraintSet.BOTTOM,
                    R.id.controlRail,
                    ConstraintSet.TOP
                )
                connect(R.id.controlRail, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
                connect(R.id.controlRail, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
                connect(R.id.controlRail, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                constrainWidth(R.id.controlRail, ConstraintSet.MATCH_CONSTRAINT)
                constrainHeight(R.id.controlRail, railSizePx)
            } else {
                connect(
                    R.id.viewfinderContainer,
                    ConstraintSet.END,
                    R.id.controlRail,
                    ConstraintSet.START
                )
                connect(
                    R.id.viewfinderContainer,
                    ConstraintSet.BOTTOM,
                    ConstraintSet.PARENT_ID,
                    ConstraintSet.BOTTOM
                )
                connect(R.id.controlRail, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                connect(R.id.controlRail, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                connect(R.id.controlRail, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
                constrainWidth(R.id.controlRail, railSizePx)
                constrainHeight(R.id.controlRail, ConstraintSet.MATCH_CONSTRAINT)
            }
        }
        rootSet.applyTo(binding.rootLayout)

        val railSet = ConstraintSet().apply {
            clone(binding.controlRail)
            clear(R.id.flashButton, ConstraintSet.TOP)
            clear(R.id.flashButton, ConstraintSet.BOTTOM)
            clear(R.id.flashButton, ConstraintSet.START)
            clear(R.id.flashButton, ConstraintSet.END)
            clear(R.id.settingsButton, ConstraintSet.TOP)
            clear(R.id.settingsButton, ConstraintSet.BOTTOM)
            clear(R.id.settingsButton, ConstraintSet.START)
            clear(R.id.settingsButton, ConstraintSet.END)

            if (isPortrait) {
                connect(R.id.flashButton, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, buttonMarginPx)
                connect(R.id.flashButton, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                connect(R.id.flashButton, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)

                connect(R.id.settingsButton, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, buttonMarginPx)
                connect(R.id.settingsButton, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                connect(R.id.settingsButton, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            } else {
                connect(R.id.flashButton, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                connect(R.id.flashButton, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
                connect(R.id.flashButton, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)

                connect(R.id.settingsButton, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                connect(R.id.settingsButton, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
                connect(R.id.settingsButton, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            }
        }
        railSet.applyTo(binding.controlRail)
        binding.viewFinder.requestLayout()
    }

    private fun applyCutoutInsets() {
        val density = resources.displayMetrics.density
        val pad24 = (24 * density).toInt()
        val pad16 = (16 * density).toInt()
        val margin20 = (20 * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { _, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val isPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            val edgeMarginPx = (settingsStore.controlsMarginDp * density).toInt()

            val badgeParams = binding.hudBadge.layoutParams as ViewGroup.MarginLayoutParams
            badgeParams.topMargin = pad16 + cutout.top
            badgeParams.marginStart = margin20 + if (isPortrait) 0 else cutout.left
            binding.hudBadge.layoutParams = badgeParams

            val railParams = binding.controlRail.layoutParams as ViewGroup.MarginLayoutParams
            if (isPortrait) {
                railParams.bottomMargin = edgeMarginPx + cutout.bottom
                railParams.marginEnd = 0
                binding.controlRail.setPadding(
                    pad16 + cutout.left,
                    pad16,
                    pad16 + cutout.right,
                    pad16
                )
            } else {
                railParams.bottomMargin = 0
                railParams.marginEnd = edgeMarginPx + cutout.right
                binding.controlRail.setPadding(
                    0,
                    pad24 + cutout.top,
                    pad16,
                    pad24 + cutout.bottom
                )
            }
            binding.controlRail.layoutParams = railParams
            insets
        }
    }

    private fun syncSettingsToUi() {
        val showGrid = settingsStore.showGrid
        binding.gridLinesView.visibility = if (showGrid) View.VISIBLE else View.GONE

        val showLevel = settingsStore.showLevel
        binding.levelView.hapticsEnabled = settingsStore.vibrateOnCapture
        binding.levelView.visibility = if (showLevel) View.VISIBLE else View.GONE
        if (showLevel && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            binding.levelView.start()
        } else {
            binding.levelView.stop()
        }

        binding.hudBadge.visibility = if (settingsStore.showHudBadge) View.VISIBLE else View.GONE
        applyButtonSizing(settingsStore.buttonSizeDp)
        ViewCompat.requestApplyInsets(binding.rootLayout)

        val flashSupported = cameraController.cameraInfo?.flashSupported ?: true
        val activeFlash = settingsStore.flashMode
        cameraController.setFlashMode(activeFlash)
        updateFlashUi(activeFlash, flashSupported)
    }

    private fun applyButtonSizing(sizeDp: Int) {
        val density = resources.displayMetrics.density
        val sizePx = (sizeDp * density).toInt()
        val iconPx = (sizePx * 0.5f).toInt()

        listOf(binding.flashButton, binding.settingsButton).forEach { button ->
            val lp = button.layoutParams
            if (lp.width != sizePx || lp.height != sizePx) {
                lp.width = sizePx
                lp.height = sizePx
                button.layoutParams = lp
            }
            if (button.iconSize != iconPx) {
                button.iconSize = iconPx
            }
        }
    }

    private fun updateFlashUi(mode: SettingsStore.FlashMode, flashSupported: Boolean) {
        binding.flashButton.isEnabled = flashSupported
        binding.flashButton.alpha = if (flashSupported) 1.0f else 0.4f

        val iconRes = when {
            !flashSupported || mode == SettingsStore.FlashMode.OFF -> R.drawable.ic_flash_off
            mode == SettingsStore.FlashMode.AUTO -> R.drawable.ic_flash_auto
            else -> R.drawable.ic_flash_on
        }
        binding.flashButton.setIconResource(iconRes)

        val baseBadge = if (settingsStore.saveJpeg) {
            getString(R.string.raw_jpeg_badge)
        } else {
            getString(R.string.raw_badge)
        }
        binding.hudBadgeText.text = when {
            !flashSupported || mode == SettingsStore.FlashMode.OFF -> baseBadge
            mode == SettingsStore.FlashMode.AUTO ->
                getString(R.string.raw_badge_with_flash, baseBadge, getString(R.string.flash_badge_auto))
            else ->
                getString(R.string.raw_badge_with_flash, baseBadge, getString(R.string.flash_badge_on))
        }
    }

    private fun setCaptureBusyUi(busy: Boolean) {
        binding.captureButton.isEnabled = !busy
        binding.captureProgress.visibility = if (busy) View.VISIBLE else View.GONE
        binding.captureButton.animate()
            .scaleX(if (busy) 0.86f else 1.0f)
            .scaleY(if (busy) 0.86f else 1.0f)
            .setDuration(120L)
            .start()
    }

    private fun triggerShutterPulse() {
        binding.captureFlashOverlay.apply {
            animate().cancel()
            alpha = 0.35f
            animate().alpha(0f).setDuration(160L).start()
        }
    }

    private fun showStatus(message: String, durationMs: Long = 2400L) {
        binding.statusPill.removeCallbacks(hideStatusRunnable)
        binding.statusPillText.text = message
        binding.statusPill.apply {
            animate().cancel()
            if (visibility != View.VISIBLE) {
                alpha = 0f
                visibility = View.VISIBLE
            }
            animate().alpha(1f).setDuration(150L).start()
            postDelayed(hideStatusRunnable, durationMs)
        }
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestCameraPermission() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            Toast.makeText(this, R.string.permission_rationale, Toast.LENGTH_LONG).show()
        }
        requestPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun hideSystemUI() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}
