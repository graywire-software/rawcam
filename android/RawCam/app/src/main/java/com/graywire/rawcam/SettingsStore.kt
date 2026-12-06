package com.graywire.rawcam

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Persistent user preferences for RawCam overlays, capture flash, orientation, and haptics.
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

    var flashMode: FlashMode
        get() = FlashMode.fromPrefValue(prefs.getString(KEY_FLASH_MODE, FlashMode.OFF.prefValue))
        set(value) = prefs.edit { putString(KEY_FLASH_MODE, value.prefValue) }

    var vibrateOnCapture: Boolean
        get() = prefs.getBoolean(KEY_VIBRATE_ON_CAPTURE, true)
        set(value) = prefs.edit { putBoolean(KEY_VIBRATE_ON_CAPTURE, value) }

    var autoRotate: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ROTATE, true)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_ROTATE, value) }

    var volumeButtonCapture: Boolean
        get() = prefs.getBoolean(KEY_VOLUME_CAPTURE, true)
        set(value) = prefs.edit { putBoolean(KEY_VOLUME_CAPTURE, value) }

    companion object {
        private const val PREFS_NAME = "rawcam_prefs"
        private const val KEY_SHOW_GRID = "show_grid"
        private const val KEY_SHOW_LEVEL = "show_level"
        private const val KEY_FLASH_MODE = "flash_mode"
        private const val KEY_VIBRATE_ON_CAPTURE = "vibrate_on_capture"
        private const val KEY_AUTO_ROTATE = "auto_rotate"
        private const val KEY_VOLUME_CAPTURE = "volume_button_capture"
    }
}
