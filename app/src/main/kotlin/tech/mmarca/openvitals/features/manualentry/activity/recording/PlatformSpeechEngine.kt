package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Android's [TextToSpeech] behind [SpeechEngine]. The handler is made on first use: unit tests build a voice that never speaks. */
internal class PlatformSpeechEngines(context: Context) : SpeechEngineFactory {
    private val appContext = context.applicationContext ?: context
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    override fun start(events: SpeechEngineEvents): SpeechEngine =
        PlatformSpeechEngine(appContext, mainHandler, events)
}

/**
 * One [TextToSpeech]. Its callbacks are posted to the main thread: the init callback can come
 * from inside the constructor when no engine is found, and utterance progress comes on a binder
 * thread. Other audio ducks while it speaks.
 */
private class PlatformSpeechEngine(
    context: Context,
    private val mainHandler: Handler,
    private val events: SpeechEngineEvents,
) : SpeechEngine {
    private val focus = SpeechAudioFocus(context)

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit
        override fun onDone(utteranceId: String?) = finished(utteranceId, events::onDone)
        override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId, events::onStopped)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finished(utteranceId, events::onError)
        override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId, events::onError)
    }

    private val textToSpeech = TextToSpeech(context) { status -> mainHandler.post { onInit(status) } }

    private fun onInit(status: Int) {
        val started = status == TextToSpeech.SUCCESS
        if (started) {
            runCatching { textToSpeech.setAudioAttributes(focus.attributes) }
            textToSpeech.setOnUtteranceProgressListener(listener)
        }
        events.onReady(started)
    }

    private fun finished(utteranceId: String?, report: (String) -> Unit) {
        val id = utteranceId ?: return
        focus.onUtteranceFinished(id)
        mainHandler.post { report(id) }
    }

    /** Whether a voice that speaks on the phone itself was found for the language asked for. */
    private var offlineVoice = false

    /**
     * Only a voice installed on the phone will do: one that needs the network would send the
     * spoken text, a pace or a heart rate, off the phone through the engine's app.
     */
    override fun setLanguage(locale: Locale): Boolean = runCatching {
        val voice = textToSpeech.voices.orEmpty().filter {
            !it.isNetworkConnectionRequired && it.locale.language == locale.language &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }.maxWithOrNull(compareBy({ it.locale == locale }, { it.quality }))
        offlineVoice = voice != null && textToSpeech.setVoice(voice) == TextToSpeech.SUCCESS
        offlineVoice
    }.getOrDefault(false)

    override fun setSpeechRate(rate: Float) {
        runCatching { textToSpeech.setSpeechRate(rate) }
    }

    override fun stop() {
        runCatching { textToSpeech.stop() }
        focus.release()
    }

    override fun speak(text: String, utteranceId: String, flush: Boolean): Boolean {
        if (!offlineVoice) {
            // Taken and not said: the voice reports it as a language it has no voice for.
            mainHandler.post { events.onError(utteranceId) }
            return true
        }
        focus.onUtteranceQueued(utteranceId)
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val accepted = runCatching {
            textToSpeech.speak(text, mode, null, utteranceId) == TextToSpeech.SUCCESS
        }.getOrDefault(false)
        if (!accepted) focus.onUtteranceFinished(utteranceId)
        return accepted
    }

    override fun shutdown() {
        runCatching { textToSpeech.shutdown() }
        focus.release()
    }
}

/**
 * Holds transient audio focus while speech plays, so music ducks under the
 * announcement and comes back once the queue is empty.
 */
internal class SpeechAudioFocus(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var request: AudioFocusRequest? = null
    private val pending = mutableSetOf<String>()

    /** Speech attributes: routed like navigation prompts, so headphones hear it over music. */
    val attributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    @Synchronized
    fun onUtteranceQueued(utteranceId: String) {
        pending += utteranceId
        if (request != null) return
        val manager = audioManager ?: return
        val built = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(false)
            .build()
        val granted = runCatching { manager.requestAudioFocus(built) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) request = built
    }

    @Synchronized
    fun onUtteranceFinished(utteranceId: String) {
        if (!pending.remove(utteranceId)) return
        if (pending.isEmpty()) release()
    }

    @Synchronized
    fun release() {
        pending.clear()
        request?.let { runCatching { audioManager?.abandonAudioFocusRequest(it) } }
        request = null
    }
}
