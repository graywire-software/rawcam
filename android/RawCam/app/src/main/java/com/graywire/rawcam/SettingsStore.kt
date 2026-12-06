package com.graywire.rawcam

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Persistent user preferences for RawCam overlays, capture flash, orientation, sizing, and output.
 */
class SettingsStore(context: Context) {

    enum class FlashMode(val prefValue: String) {
        OFF("off"),
        AUTO("auto"),
        ON("on");

        fun next(): FlashMode = when (this) {
            OFF -> AUTO
            AUTO -> ON
            ON -> OFF
        }

        companion object {
            fun fromPrefValue(value: String?): FlashMode =
                entries.firstOrNull { it.prefValue == value } ?: OFF
        }
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var showGrid: Boolean
        get() = prefs.getBoolean(KEY_SHOW_GRID, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_GRID, value) }

    var showLevel: Boolean
        get() = prefs.getBoolean(KEY_SHOW_LEVEL, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_LEVEL, value) }

    var showHudBadge: Boolean
        get() = prefs.getBoolean(KEY_SHOW_HUD_BADGE, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_HUD_BADGE, value) }

    var flashMode: FlashMode
        get() = FlashMode.fromPrefValue(prefs.getString(KEY_FLASH_MODE, FlashMode.OFF.prefValue))
        set(value) = prefs.edit { putString(KEY_FLASH_MODE, value.prefValue) }

    var saveJpeg: Boolean
        get() = prefs.getBoolean(KEY_SAVE_JPEG, false)
        set(value) = prefs.edit { putBoolean(KEY_SAVE_JPEG, value) }

    var vibrateOnCapture: Boolean
        get() = prefs.getBoolean(KEY_VIBRATE_ON_CAPTURE, true)
        set(value) = prefs.edit { putBoolean(KEY_VIBRATE_ON_CAPTURE, value) }

    var autoRotate: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ROTATE, true)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_ROTATE, value) }

    var volumeButtonCapture: Boolean
        get() = prefs.getBoolean(KEY_VOLUME_CAPTURE, true)
        set(value) = prefs.edit { putBoolean(KEY_VOLUME_CAPTURE, value) }

    var buttonSizeDp: Int
        get() {
            val raw = prefs.getInt(KEY_BUTTON_SIZE_DP, DEFAULT_BUTTON_SIZE_DP)
                .coerceIn(MIN_BUTTON_SIZE_DP, MAX_BUTTON_SIZE_DP)
            val steps = ((raw - MIN_BUTTON_SIZE_DP) + STEP_BUTTON_SIZE_DP / 2) / STEP_BUTTON_SIZE_DP
            return (MIN_BUTTON_SIZE_DP + steps * STEP_BUTTON_SIZE_DP)
                .coerceIn(MIN_BUTTON_SIZE_DP, MAX_BUTTON_SIZE_DP)
        }
        set(value) = prefs.edit {
            putInt(KEY_BUTTON_SIZE_DP, value.coerceIn(MIN_BUTTON_SIZE_DP, MAX_BUTTON_SIZE_DP))
        }

    var controlsMarginDp: Int
        get() {
            val raw = prefs.getInt(KEY_CONTROLS_MARGIN_DP, DEFAULT_CONTROLS_MARGIN_DP)
                .coerceIn(MIN_CONTROLS_MARGIN_DP, MAX_CONTROLS_MARGIN_DP)
            val steps = ((raw - MIN_CONTROLS_MARGIN_DP) + STEP_CONTROLS_MARGIN_DP / 2) / STEP_CONTROLS_MARGIN_DP
            return (MIN_CONTROLS_MARGIN_DP + steps * STEP_CONTROLS_MARGIN_DP)
                .coerceIn(MIN_CONTROLS_MARGIN_DP, MAX_CONTROLS_MARGIN_DP)
        }
        set(value) = prefs.edit {
            putInt(KEY_CONTROLS_MARGIN_DP, value.coerceIn(MIN_CONTROLS_MARGIN_DP, MAX_CONTROLS_MARGIN_DP))
        }

    companion object {
        private const val PREFS_NAME = "rawcam_prefs"
        private const val KEY_SHOW_GRID = "show_grid"
        private const val KEY_SHOW_LEVEL = "show_level"
        private const val KEY_SHOW_HUD_BADGE = "show_hud_badge"
        private const val KEY_FLASH_MODE = "flash_mode"
        private const val KEY_SAVE_JPEG = "save_jpeg"
        private const val KEY_VIBRATE_ON_CAPTURE = "vibrate_on_capture"
        private const val KEY_AUTO_ROTATE = "auto_rotate"
        private const val KEY_VOLUME_CAPTURE = "volume_button_capture"
        private const val KEY_BUTTON_SIZE_DP = "button_size_dp"
        private const val KEY_CONTROLS_MARGIN_DP = "controls_margin_dp"

        const val MIN_BUTTON_SIZE_DP = 50
        const val MAX_BUTTON_SIZE_DP = 100
        const val STEP_BUTTON_SIZE_DP = 10
        const val DEFAULT_BUTTON_SIZE_DP = 60

        const val MIN_CONTROLS_MARGIN_DP = 0
        const val MAX_CONTROLS_MARGIN_DP = 100
        const val STEP_CONTROLS_MARGIN_DP = 20
        const val DEFAULT_CONTROLS_MARGIN_DP = 20
    }
}
