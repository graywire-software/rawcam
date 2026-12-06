package com.graywire.rawcam

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat

/**
 * Quick Settings tile that launches RawCam directly from the system Quick Settings shade.
 */
class RawCamTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.app_name)
            subtitle = getString(R.string.raw_badge)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val pendingWrapper = PendingIntentActivityWrapper(
            this,
            REQUEST_CODE_TILE,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT,
            false
        )

        val openCamera = Runnable {
            TileServiceCompat.startActivityAndCollapse(this, pendingWrapper)
        }

        if (isLocked) {
            unlockAndRun(openCamera)
        } else {
            openCamera.run()
        }
    }

    companion object {
        private const val REQUEST_CODE_TILE = 1001
    }
}
