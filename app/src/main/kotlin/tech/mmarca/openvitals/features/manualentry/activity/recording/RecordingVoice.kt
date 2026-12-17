package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import android.media.AudioManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** What became of one line given to [RecordingVoice]. */
enum class SpeechOutcome {
    /** The engine said it. Whether anyone heard it is up to the volume and the output. */
    SPOKEN,

    /** No text-to-speech engine started: none installed, none turned on, or none the app can see. */
    NO_ENGINE,

    /** The engine has no voice for the app's language. It may still have read the line in another one. */
    LANGUAGE_UNAVAILABLE,

    /** The engine took the line and failed, or stopped answering. */
    FAILED,

    /** A later line cut it off, or the voice was shut down first. */
    INTERRUPTED,
}

/** One started text-to-speech engine, as [RecordingVoice] drives it. Called on the main thread. */
internal interface SpeechEngine {
    /** False when the engine has no voice for [locale]. */
    fun setLanguage(locale: Locale): Boolean

    /** False when the engine refused the line: it is gone, or never came up. */
    fun speak(text: String, utteranceId: String, flush: Boolean): Boolean

    /** How fast the next lines are said; 1 is the engine's own pace. */
    fun setSpeechRate(rate: Float) {}

    /** Cuts off what is being said and drops what the engine holds. */
    fun stop() {}

    fun shutdown()
}

/** What an engine reports. Delivered on the main thread, never from inside [SpeechEngineFactory.start]. */
internal interface SpeechEngineEvents {
    fun onReady(started: Boolean)
    fun onDone(utteranceId: String)
    fun onError(utteranceId: String)
    fun onStopped(utteranceId: String)
}

internal fun interface SpeechEngineFactory {
    fun start(events: SpeechEngineEvents): SpeechEngine
}

/**
 * The recording's voice. Run announcements, workout-plan cues, the heart rate recovery test's
 * cues and Settings' voice check all speak through it: one engine, one queue.
 *
 * The engine starts with the first line. Lines said while it starts wait for it, so an
 * announcement that falls due then comes late instead of never. An engine that does not start
 * fails the lines waiting for it and the next line tries again; one that goes away mid-recording
 * (its app updated, its process killed) is replaced and the line said on the new one.
 * [shutdownWhenDone] lets the queue finish first. Main thread only.
 */
@Singleton
class RecordingVoice internal constructor(
    private val engines: SpeechEngineFactory,
    private val scope: CoroutineScope,
    private val locale: () -> Locale,
    private val volumeOff: () -> Boolean,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        engines = PlatformSpeechEngines(context),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        locale = { context.resources.configuration.locales[0] },
        volumeOff = { context.mediaVolumeOff() },
    )

    private class Line(val text: String, val rate: Float, val onResult: ((SpeechOutcome) -> Unit)?) {
        var attempts = 0

        fun finish(outcome: SpeechOutcome) {
            onResult?.invoke(outcome)
        }
    }

    private var engine: SpeechEngine? = null

    /** Bumped for every engine started or dropped, so a dropped engine's late callbacks are ignored. */
    private var engineGeneration = 0
    private var ready = false
    private var spokenLocale: Locale? = null
    private var languageMissing = false
    private val waiting = ArrayDeque<Line>()
    private val speaking = LinkedHashMap<String, Line>()
    private var nextUtterance = 0L
    private var closing = false
    private var startTimeout: Job? = null
    private var closeTimeout: Job? = null

    /** Says [text] after what is queued, or instead of it when [flush], at [rate]. [onResult] hears what came of it. */
    fun say(text: String, flush: Boolean = false, rate: Float = 1f, onResult: ((SpeechOutcome) -> Unit)? = null) {
        stopClosing()
        if (flush) interruptAll()
        val line = Line(text, rate, onResult)
        val current = engine
        if (current != null && ready) speakOn(current, line, flush) else wait(line)
    }

    suspend fun sayAndWait(text: String): SpeechOutcome = suspendCancellableCoroutine { continuation ->
        say(text) { outcome -> if (continuation.isActive) continuation.resume(outcome) }
    }

    /** Cuts off the line being said and drops the ones waiting. The engine stays up for the next line. */
    fun silence() {
        interruptAll()
        engine?.stop()
        closeIfQuiet()
    }

    /** True when the stream speech plays on is muted, so a spoken line is not heard. */
    fun mediaVolumeOff(): Boolean = volumeOff()

    /** Shuts the engine down once the queue is said, or after [CloseTimeoutMillis] at the latest. */
    fun shutdownWhenDone() {
        if (waiting.isEmpty() && speaking.isEmpty()) {
            shutdownNow()
            return
        }
        if (closing) return
        closing = true
        closeTimeout = scope.launch {
            delay(CloseTimeoutMillis)
            shutdownNow()
        }
    }

    private fun wait(line: Line, first: Boolean = false) {
        if (first) waiting.addFirst(line) else waiting.addLast(line)
        while (waiting.size > MaxWaitingLines) waiting.removeFirst().finish(SpeechOutcome.INTERRUPTED)
        if (engine == null) start()
    }

    private fun start() {
        val generation = ++engineGeneration
        ready = false
        engine = engines.start(Events(generation))
        startTimeout?.cancel()
        startTimeout = scope.launch {
            delay(StartTimeoutMillis)
            if (generation == engineGeneration && !ready) startFailed()
        }
    }

    private fun onReady(started: Boolean) {
        startTimeout?.cancel()
        if (!started) {
            startFailed()
            return
        }
        ready = true
        while (waiting.isNotEmpty()) {
            val current = engine?.takeIf { ready } ?: break
            speakOn(current, waiting.removeFirst(), flush = false)
        }
    }

    private fun startFailed() {
        Log.w(TAG, "No text-to-speech engine started; ${waiting.size} lines not said")
        dropEngine()
        val lines = waiting.toList()
        waiting.clear()
        lines.forEach { it.finish(SpeechOutcome.NO_ENGINE) }
        closeIfQuiet()
    }

    private fun speakOn(current: SpeechEngine, line: Line, flush: Boolean) {
        applyLanguage(current)
        current.setSpeechRate(line.rate)
        val utteranceId = "openvitals_voice_${nextUtterance++}"
        line.attempts += 1
        speaking[utteranceId] = line
        if (current.speak(line.text, utteranceId, flush)) return

        // The engine is gone: its process died or its app was updated. What it held is lost.
        Log.w(TAG, "The text-to-speech engine refused a line; starting a new one")
        speaking.remove(utteranceId)
        val lost = speaking.values.toList()
        speaking.clear()
        dropEngine()
        lost.forEach { it.finish(SpeechOutcome.FAILED) }
        if (line.attempts >= MaxAttempts) {
            line.finish(SpeechOutcome.FAILED)
            closeIfQuiet()
        } else {
            wait(line, first = true)
        }
    }

    private fun applyLanguage(current: SpeechEngine) {
        // The engine is asked for language and country only, the way it lists its voices.
        val appLocale = locale()
        val wanted = runCatching {
            Locale.Builder().setLanguage(appLocale.language).setRegion(appLocale.country).build()
        }.getOrDefault(appLocale)
        if (wanted == spokenLocale) return
        spokenLocale = wanted
        languageMissing = !current.setLanguage(wanted)
        if (languageMissing) Log.w(TAG, "The text-to-speech engine has no voice for the app's language")
    }

    private fun finished(utteranceId: String, outcome: SpeechOutcome) {
        speaking.remove(utteranceId)?.finish(outcome)
        closeIfQuiet()
    }

    private fun interruptAll() {
        val lines = waiting.toList() + speaking.values
        waiting.clear()
        speaking.clear()
        lines.forEach { it.finish(SpeechOutcome.INTERRUPTED) }
    }

    private fun closeIfQuiet() {
        if (closing && waiting.isEmpty() && speaking.isEmpty()) shutdownNow()
    }

    private fun stopClosing() {
        closing = false
        closeTimeout?.cancel()
        closeTimeout = null
    }

    private fun shutdownNow() {
        stopClosing()
        interruptAll()
        dropEngine()
    }

    private fun dropEngine() {
        startTimeout?.cancel()
        engineGeneration += 1
        engine?.shutdown()
        engine = null
        ready = false
        spokenLocale = null
        languageMissing = false
    }

    private inner class Events(private val generation: Int) : SpeechEngineEvents {
        private val current: Boolean get() = generation == engineGeneration

        override fun onReady(started: Boolean) {
            if (current) this@RecordingVoice.onReady(started)
        }

        override fun onDone(utteranceId: String) {
            if (current) finished(utteranceId, if (languageMissing) SpeechOutcome.LANGUAGE_UNAVAILABLE else SpeechOutcome.SPOKEN)
        }

        override fun onError(utteranceId: String) {
            if (current) finished(utteranceId, if (languageMissing) SpeechOutcome.LANGUAGE_UNAVAILABLE else SpeechOutcome.FAILED)
        }

        override fun onStopped(utteranceId: String) {
            if (current) finished(utteranceId, SpeechOutcome.INTERRUPTED)
        }
    }

    internal companion object {
        private const val TAG = "RecordingVoice"

        /** An engine that has not answered by then is taken for absent. */
        const val StartTimeoutMillis = 15_000L

        /** How long a shutdown waits for the queue. */
        const val CloseTimeoutMillis = 30_000L

        /** A line is tried on two engines at most. */
        const val MaxAttempts = 2

        /** Lines kept while the engine starts. Older ones are stale by the time it is up. */
        const val MaxWaitingLines = 4
    }
}

/** Speech is routed like navigation prompts, and those play on the media stream. */
private fun Context.mediaVolumeOff(): Boolean {
    val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
    return runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }.getOrDefault(false)
}
