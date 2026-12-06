package com.graywire.rawcam

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.drawable.Icon
import android.hardware.camera2.CameraManager
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.snackbar.Snackbar
import com.graywire.rawcam.databinding.ActivitySettingsBinding

/**
 * Material 3 settings screen for toggling grid overlay, horizon level, auto-rotate,
 * flash mode, volume shutter, haptics, and Quick Settings tile shortcut.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settingsStore: SettingsStore

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsStore = SettingsStore(this)
        applyOrientationPreference()

        binding.settingsToolbar.setNavigationOnClickListener {
            finish()
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.settingsScrollView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val extraBottom = (24 * resources.displayMetrics.density).toInt()
            view.updatePadding(
                left = bars.left,
                right = bars.right,
                bottom = bars.bottom + extraBottom
            )
            insets
        }

        bindSettings()
        bindSensorMetadata()
    }

    private fun bindSettings() {
        binding.gridSwitch.isChecked = settingsStore.showGrid
        binding.gridSwitch.setOnCheckedChangeListener { _, isChecked ->
            settingsStore.showGrid = isChecked
        }
        binding.gridRow.setOnClickListener {
            binding.gridSwitch.toggle()
        }

        binding.levelSwitch.isChecked = settingsStore.showLevel
        binding.levelSwitch.setOnCheckedChangeListener { _, isChecked ->
            settingsStore.showLevel = isChecked
        }
        binding.levelRow.setOnClickListener {
            binding.levelSwitch.toggle()
        }

        binding.autoRotateSwitch.isChecked = settingsStore.autoRotate
        binding.autoRotateSwitch.setOnCheckedChangeListener { _, isChecked ->
            settingsStore.autoRotate = isChecked
            applyOrientationPreference()
        }
        binding.autoRotateRow.setOnClickListener {
            binding.autoRotateSwitch.toggle()
        }

        binding.hudBadgeSwitch.isChecked = settingsStore.showHudBadge
        binding.hudBadgeSwitch.setOnCheckedChangeListener { _, isChecked ->
            settingsStore.showHudBadge = isChecked
        }
        binding.hudBadgeRow.setOnClickListener {
            binding.hudBadgeSwitch.toggle()
        }

        val initialButtonSize = settingsStore.buttonSizeDp
        binding.buttonSizeSlider.value = initialButtonSize.toFloat()
        binding.buttonSizeValueText.text = getString(R.string.setting_button_size_value, initialButtonSize)
        binding.buttonSizeSlider.addOnChangeListener { _, value, _ ->
            val dp = value.toInt()
            settingsStore.buttonSizeDp = dp
            binding.buttonSizeValueText.text = getString(R.string.setting_button_size_value, dp)
        }

        val initialMargin = settingsStore.controlsMarginDp
        binding.controlsMarginSlider.value = initialMargin.toFloat()
        binding.controlsMarginValueText.text = getString(R.string.setting_controls_margin_value, initialMargin)
        binding.controlsMarginSlider.addOnChangeListener { _, value, _ ->
            val dp = value.toInt()
            settingsStore.controlsMarginDp = dp
            binding.controlsMarginValueText.text = getString(R.string.setting_controls_margin_value, dp)
        }

        binding.saveJpegSwitch.isChecked = settingsStore.saveJpeg
        binding.saveJpegSwitch.setOnCheckedChangeListener { _, isChecked ->
            settingsStore.saveJpeg = isChecked
        }
        binding.saveJpegRow.setOnClickListener {
            binding.saveJpegSwitch.toggle()
        }

        binding.volumeShutterSwitch.isChecked = settingsStore.volumeButtonCapture
        binding.volumeShutterSwitch.setOnCheckedChangeListener { _, isChecked ->
            settingsStore.volumeButtonCapture = isChecked
        }
        binding.volumeShutterRow.setOnClickListener {
            binding.volumeShutterSwitch.toggle()
        }

        binding.vibrateSwitch.isChecked = settingsStore.vibrateOnCapture
        binding.vibrateSwitch.setOnCheckedChangeListener { _, isChecked ->
            settingsStore.vibrateOnCapture = isChecked
        }
        binding.vibrateRow.setOnClickListener {
            binding.vibrateSwitch.toggle()
        }

        binding.quickTileRow.setOnClickListener {
            requestQuickSettingsTile()
        }

        val flashSupported = intent.getBooleanExtra(EXTRA_FLASH_SUPPORTED, true)
        val initialCheckId = when (settingsStore.flashMode) {
            SettingsStore.FlashMode.OFF -> R.id.flashOffButton
            SettingsStore.FlashMode.AUTO -> R.id.flashAutoButton
            SettingsStore.FlashMode.ON -> R.id.flashOnButton
        }
        binding.flashToggleGroup.check(initialCheckId)

        if (!flashSupported) {
            binding.flashSummaryText.setText(R.string.setting_flash_unavailable)
            binding.flashOffButton.isEnabled = false
            binding.flashAutoButton.isEnabled = false
            binding.flashOnButton.isEnabled = false
        } else {
            binding.flashToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
                if (!isChecked) return@addOnButtonCheckedListener
                settingsStore.flashMode = when (checkedId) {
                    R.id.flashAutoButton -> SettingsStore.FlashMode.AUTO
                    R.id.flashOnButton -> SettingsStore.FlashMode.ON
                    else -> SettingsStore.FlashMode.OFF
                }
            }
        }
    }

    private fun requestQuickSettingsTile() {
        val statusBarManager = getSystemService(StatusBarManager::class.java) ?: return
        statusBarManager.requestAddTileService(
            ComponentName(this, RawCamTileService::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_qs_rawcam),
            mainExecutor
        ) { resultCode ->
            val msgRes = when (resultCode) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    R.string.setting_quick_tile_added
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    R.string.setting_quick_tile_already_added
                else -> null
            }
            msgRes?.let {
                Snackbar.make(binding.settingsRoot, it, Snackbar.LENGTH_SHORT).show()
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

    private fun bindSensorMetadata() {
        val providedInfo = intent.getStringExtra(EXTRA_SENSOR_INFO)
        if (!providedInfo.isNullOrBlank()) {
            binding.sensorInfoText.text = providedInfo
            return
        }

        val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val rawInfo = CameraUtils.findRawBackCamera(cameraManager)
        binding.sensorInfoText.text = if (rawInfo != null) {
            "Camera ${rawInfo.cameraId} • ${rawInfo.maxRawSize.width}×${rawInfo.maxRawSize.height} RAW"
        } else {
            getString(R.string.no_raw_camera)
        }
    }

    companion object {
        const val EXTRA_FLASH_SUPPORTED = "extra_flash_supported"
        const val EXTRA_SENSOR_INFO = "extra_sensor_info"
    }
}
