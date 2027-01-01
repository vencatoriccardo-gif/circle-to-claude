package app.circletoclaude

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Makes Circle to Claude a "real" digital assistant. Holding Home then reaches us
 * without opening any screen, so the app underneath never notices: YouTube keeps
 * playing full size. While selected, Android also keeps this service running.
 */
class CircleAssistService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        // We take our own screenshot: don't let the system collect screen content for us.
        setDisabledShowContext(
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
        )
    }
}

/** Creates the session Android opens each time you hold Home. */
class CircleSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = CircleSession(this)
}

/** Has no window of its own: it only starts circling, then closes. */
private class CircleSession(context: Context) : VoiceInteractionSession(context) {
    override fun onCreate() {
        super.onCreate()
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        CircleStarter.start(context, captureDelayMs = 300) { hide() }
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
