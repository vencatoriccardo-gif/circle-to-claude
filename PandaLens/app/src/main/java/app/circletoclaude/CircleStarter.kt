package app.circletoclaude

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast

/**
 * Starts circling as soon as the accessibility service is connected.
 *
 * The phone can kill the app in the background to save battery. The service is
 * then still switched on, but needs a moment to reconnect, so we wait for it
 * instead of opening the setup screen. Setup opens only if it's really off.
 */
object CircleStarter {
    private const val WAIT_MS = 5000L
    private const val POLL_MS = 100L

    private val main = Handler(Looper.getMainLooper())
    private var deadline = 0L // 0 = not waiting

    /** [onDone] runs just before the screenshot (or setup), to close whatever called us. */
    fun start(context: Context, captureDelayMs: Long, onDone: () -> Unit) {
        if (deadline != 0L) { // already waiting for an earlier trigger
            onDone()
            return
        }
        deadline = SystemClock.uptimeMillis() + WAIT_MS
        check(context.applicationContext, captureDelayMs, onDone)
    }

    private fun check(context: Context, captureDelayMs: Long, onDone: () -> Unit) {
        when {
            CircleService.instance != null -> {
                finishWaiting(onDone)
                main.postDelayed({
                    CircleService.instance?.startCapture(fromShade = false)
                }, captureDelayMs)
            }

            CircleService.isEnabled(context) && SystemClock.uptimeMillis() < deadline ->
                main.postDelayed({ check(context, captureDelayMs, onDone) }, POLL_MS)

            else -> {
                openSetup(context)
                finishWaiting(onDone)
            }
        }
    }

    /** Nothing else worked: open the screen where it can be fixed. */
    fun openSetup(context: Context) {
        if (!CircleService.isEnabled(context)) {
            open(context, Intent(context, MainActivity::class.java))
            return
        }
        // Switched on, but Android never reconnected it: only off/on fixes that.
        Toast.makeText(
            context,
            "Panda Lens si è bloccata: qui spegnila e riaccendila.",
            Toast.LENGTH_LONG,
        ).show()
        open(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun finishWaiting(onDone: () -> Unit) {
        deadline = 0L
        onDone()
    }

    private fun open(context: Context, intent: Intent) {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
