package app.sniff.capture

import android.service.quicksettings.TileService

/**
 * Quick Settings tile "Check clipboard". Starts [ClipboardCheckActivity], because only a
 * focused activity may read the clipboard on Android 10+. Stub; owner: stream C.
 */
class ClipboardTileService : TileService() {
    override fun onClick() {
        // Stream C.
    }
}
