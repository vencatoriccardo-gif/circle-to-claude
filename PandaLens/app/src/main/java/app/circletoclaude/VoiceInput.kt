package app.circletoclaude

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

/**
 * Turns what you say into text with the phone's own dictation (usually Google's).
 * Works on top of other apps because Android lends the microphone to the selected
 * digital assistant. Listens only between [start] and the end of your sentence.
 */
class VoiceInput(private val context: Context, private val events: Events) {

    interface Events {
        fun onPartial(text: String)
        fun onLevel(level: Float)

        /** Exactly once per [start]: the sentence, or null with the reason in [problem]. */
        fun onFinished(text: String?, problem: String?)
    }

    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .build()
    private var recognizer: SpeechRecognizer? = null
    private var lastPartial = ""

    val listening get() = recognizer != null

    fun start() {
        if (listening) return
        val component = findRecognizer(context)
        if (component == null) {
            events.onFinished(null, "Non trovo la dettatura di Google sul telefono. Usa il microfono della tastiera.")
            return
        }
        lastPartial = ""
        audio.requestAudioFocus(focus) // pauses a playing video while you talk
        recognizer = SpeechRecognizer.createSpeechRecognizer(context, component).apply {
            setRecognitionListener(listener)
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName),
            )
        }
    }

    /** You're done talking: the text arrives in [Events.onFinished]. */
    fun finish() {
        recognizer?.stopListening()
    }

    /** Stop without using what was said. */
    fun cancel() {
        recognizer?.cancel()
        release()
    }

    private fun release() {
        recognizer?.destroy()
        recognizer = null
        audio.abandonAudioFocusRequest(focus)
    }

    private fun done(text: String?, problem: String?) {
        if (!listening) return
        release()
        events.onFinished(text, problem)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onRmsChanged(rmsdB: Float) = events.onLevel((rmsdB + 2f) / 12f)

        override fun onPartialResults(partialResults: Bundle?) {
            val text = best(partialResults)
            if (text.isNotEmpty() && listening) {
                lastPartial = text
                events.onPartial(text)
            }
        }

        override fun onResults(results: Bundle?) {
            val text = best(results).ifEmpty { lastPartial }
            if (text.isEmpty()) done(null, NOTHING_HEARD) else done(text, null)
        }

        override fun onError(error: Int) {
            Log.w("PandaLens", "speech error $error")
            if (lastPartial.isNotEmpty()) {
                done(lastPartial, null)
                return
            }
            done(
                null,
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NOTHING_HEARD
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Per capire la voce serve internet."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Il microfono è bloccato. Controlla i passi 2 e 3 in Panda Lens."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Il microfono è occupato. Riprova tra un attimo."
                    else -> "La dettatura si è interrotta (errore $error). Riprova."
                },
            )
        }

        private fun best(b: Bundle?): String =
            b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
    }

    companion object {
        private const val NOTHING_HEARD = "Non ho sentito niente. Tocca Parla e riprova."

        fun hasPermission(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** The phone's default is our own empty one (see [NoSpeechService]), so look for a real one. */
        @Suppress("DEPRECATION")
        fun findRecognizer(context: Context): ComponentName? {
            val found = context.packageManager
                .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
                .filter { it.packageName != context.packageName }
            return found.firstOrNull { it.packageName == "com.google.android.googlequicksearchbox" }
                ?: found.firstOrNull { it.packageName == "com.google.android.tts" }
                ?: found.firstOrNull()
        }
    }
}
