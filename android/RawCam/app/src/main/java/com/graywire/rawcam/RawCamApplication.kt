package com.graywire.rawcam

import android.app.Application
import com.google.android.material.color.DynamicColors

/**
 * Application entry point enabling Material 3 dynamic color theming across activities.
 */
class RawCamApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
