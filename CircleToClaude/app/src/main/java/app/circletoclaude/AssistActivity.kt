package app.circletoclaude

import android.app.Activity
import android.os.Bundle

/**
 * Invisible screen that starts circling. Used by the tile when the service is
 * asleep, and as a fallback for the Home button. Normally the Home button goes
 * through [CircleAssistService], because opening a screen (even an invisible
 * one) makes apps like YouTube shrink their video to picture-in-picture.
 */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The delay gives the system time to remove this screen before the screenshot.
        CircleStarter.start(this, captureDelayMs = 600) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
