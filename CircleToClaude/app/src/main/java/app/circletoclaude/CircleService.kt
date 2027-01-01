package app.circletoclaude

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Accessibility service: the only way a normal app can take a screenshot of
 * whatever is on screen without asking every time. It does nothing until you
 * trigger it (accessibility shortcut or the Quick Settings tile).
 */
class CircleService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: CircleService? = null
            private set

        /** True if the service is switched on in Accessibility settings, even if not connected yet. */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val me = ComponentName(context, CircleService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var overlay: OverlayController? = null
    private var capturing = false
    private var openedAt = 0L
    private var buttonCallback: AccessibilityButtonController.AccessibilityButtonCallback? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val cb = object : AccessibilityButtonController.AccessibilityButtonCallback() {
            override fun onClicked(controller: AccessibilityButtonController) {
                startCapture(fromShade = false)
            }
        }
        accessibilityButtonController.registerAccessibilityButtonCallback(cb, main)
        buttonCallback = cb
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        instance = null
        overlay?.dismiss("service stopped")
        overlay = null
        buttonCallback?.let { accessibilityButtonController.unregisterAccessibilityButtonCallback(it) }
        buttonCallback = null
    }

    /** Called by the shortcut or the tile. Pressing again while open closes it. */
    fun startCapture(fromShade: Boolean) {
        overlay?.let {
            // Ignore a second trigger right after opening (e.g. the Home long-press
            // firing twice), otherwise the overlay would close immediately.
            if (SystemClock.uptimeMillis() - openedAt < 1500) {
                toast("(ignored a repeated trigger)")
                return
            }
            it.dismiss("triggered again")
            return
        }
        if (capturing) return
        capturing = true

        if (fromShade) {
            // Close the Quick Settings panel first so it isn't in the screenshot.
            if (Build.VERSION.SDK_INT >= 31) {
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
            main.postDelayed({ capture() }, 700)
        } else {
            capture()
        }
    }

    private fun capture() {
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    capturing = false
                    val buffer = result.hardwareBuffer
                    val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                    val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle()
                    buffer.close()
                    if (bmp == null) {
                        toast("Couldn't read the screenshot")
                    } else {
                        showOverlay(bmp)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    capturing = false
                    toast("Screenshot failed (code $errorCode). Try again in a second.")
                }
            },
        )
    }

    private fun showOverlay(bmp: Bitmap) {
        if (overlay != null) return
        val controller = OverlayController(this, bmp) { overlay = null }
        overlay = controller
        openedAt = SystemClock.uptimeMillis()
        try {
            controller.show()
        } catch (e: Exception) {
            overlay = null
            toast("Couldn't show overlay: ${e.message}")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
