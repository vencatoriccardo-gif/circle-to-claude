package app.circletoclaude

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * Opened when you hold the Home button, once Circle to Claude is chosen as the
 * default digital assistant app. Starts circling right away; if the
 * accessibility service isn't on yet, opens the setup screen instead.
 */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (CircleService.instance == null) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        // Give the system a moment to remove this (invisible) screen before the screenshot.
        Handler(Looper.getMainLooper()).postDelayed({
            CircleService.instance?.startCapture(fromShade = false)
        }, 600)
    }
}
