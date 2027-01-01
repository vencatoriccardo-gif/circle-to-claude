package app.circletoclaude

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager

/**
 * Makes Panda Lens a "real" digital assistant. Holding Home then reaches us
 * without opening any screen, so the app underneath never notices: YouTube keeps
 * playing full size. While selected, Android also keeps this service running.
 */
class CircleAssistService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(ASK_NOTHING)
    }

    companion object {
        /** Normally we take our own screenshot: the system shouldn't collect anything for us. */
        const val ASK_NOTHING =
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
    }
}

/** Creates the session Android opens each time you hold Home. */
class CircleSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = CircleSession(this)
}

/**
 * One press of Home. Usually it just wakes [CircleService] and closes. If that
 * service is off or asleep (phones like to kill it), the session asks Android for
 * the screenshot and shows the overlay in its own window instead.
 */
private class CircleSession(context: Context) : VoiceInteractionSession(context), OverlayHost {
    private val main = Handler(Looper.getMainLooper())
    private var overlay: OverlayController? = null
    private var waitUntil = 0L
    private var wantScreenshot = false

    private val giveUp = Runnable {
        Log.w(TAG, "no screenshot from the system")
        wantScreenshot = false
        hide()
        CircleStarter.openSetup(context)
    }

    private val start = object : Runnable {
        override fun run() {
            when {
                CircleService.instance != null -> {
                    hide()
                    main.postDelayed({ CircleService.instance?.startCapture(fromShade = false) }, 300)
                }
                SystemClock.uptimeMillis() < waitUntil -> main.postDelayed(this, 100)
                else -> askForScreenshot()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (args?.getBoolean(OWN_SCREENSHOT) == true) return // it arrives in onHandleScreenshot
        overlay?.let {
            it.dismiss("triggered again")
            return
        }
        if (wantScreenshot) return
        // Switched on but not connected: give it a moment, it's the faster way.
        waitUntil = if (CircleService.isEnabled(context)) SystemClock.uptimeMillis() + 1000 else 0L
        main.removeCallbacks(start)
        start.run()
    }

    private fun askForScreenshot() {
        Log.i(TAG, "accessibility service not available, asking the system for the screenshot")
        wantScreenshot = true
        main.postDelayed(giveUp, 3000)
        // Android gives the picture only together with the text on screen. We never read the text.
        setDisabledShowContext(0)
        show(Bundle().apply { putBoolean(OWN_SCREENSHOT, true) }, SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT)
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        if (!wantScreenshot || screenshot == null) return
        wantScreenshot = false
        main.removeCallbacks(giveUp)
        val copy = screenshot.copy(Bitmap.Config.ARGB_8888, false) ?: return hide()
        overlay = OverlayController(context, copy, this) { overlay = null }.also { it.show() }
    }

    override fun attach(root: View, onLost: () -> Unit) {
        setUiEnabled(true)
        window.window?.apply {
            setDecorFitsSystemWindows(false)
            setLayout(MATCH_PARENT, MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            attributes = attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        setContentView(root)
    }

    override fun detach(root: View) {
        (root.parent as? ViewGroup)?.removeView(root)
        setUiEnabled(false)
        hide()
        setDisabledShowContext(CircleAssistService.ASK_NOTHING)
    }

    override fun onHide() {
        super.onHide()
        overlay?.dismiss("session hidden")
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        overlay?.dismiss("session destroyed")
        super.onDestroy()
    }

    private companion object {
        const val TAG = "PandaLens"
        const val OWN_SCREENSHOT = "own_screenshot"
    }
}

/** Android requires every assistant to declare a speech recognizer. We don't do speech. */
class NoSpeechService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: RecognitionService.Callback?) {
        runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onCancel(listener: RecognitionService.Callback?) = Unit
    override fun onStopListening(listener: RecognitionService.Callback?) = Unit
}
