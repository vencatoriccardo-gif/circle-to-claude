package app.circletoclaude

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager

/** The window the overlay lives in: the accessibility service's, or the assistant's own. */
interface OverlayHost {
    /** Shows [root] full screen. [onLost] is called if the window goes away for good. */
    fun attach(root: View, onLost: () -> Unit)
    fun detach(root: View)
}

/** Usual case: a window of the accessibility service. */
class AccessibilityOverlayHost(context: Context) : OverlayHost {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var closing = false
    private var reattachCount = 0

    private val params = WindowManager.LayoutParams(
        MATCH_PARENT,
        MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    }

    override fun attach(root: View, onLost: () -> Unit) {
        wm.addView(root, params)
        // Some phones (e.g. Realme/ColorOS after the Home long-press) remove overlay
        // windows on their own. If that happens, put the overlay back.
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (closing || reattachCount >= 3) return
                reattachCount++
                Log.w("PandaLens", "overlay removed by the system, reopening")
                main.postDelayed({
                    if (!closing && root.parent == null) {
                        runCatching { wm.addView(root, params) }.onFailure { onLost() }
                    }
                }, 250)
            }
        })
    }

    override fun detach(root: View) {
        closing = true
        runCatching { wm.removeView(root) }
    }
}
