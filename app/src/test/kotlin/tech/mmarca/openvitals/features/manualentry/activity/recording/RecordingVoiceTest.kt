package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The voice's queue and engine handling, against a fake engine that reports only when told to. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordingVoiceTest {

    private class FakeEngine(val events: SpeechEngineEvents) : SpeechEngine {
        /** Utterance id, text and whether it flushed, in the order the engine took them. */
        val said = mutableListOf<Triple<String, String, Boolean>>()
        val languages = mutableListOf<Locale>()
        var hasVoice = true
        var refuses = false
        var shutDown = false

        override fun setLanguage(locale: Locale): Boolean {
            languages += locale
            return hasVoice
        }

        override fun speak(text: String, utteranceId: String, flush: Boolean): Boolean {
            if (refuses) return false
            said += Triple(utteranceId, text, flush)
            return true
        }

        override fun shutdown() {
            shutDown = true
        }

        fun texts(): List<String> = said.map { it.second }

        fun doneWith(text: String) = events.onDone(said.single { it.second == text }.first)
    }

    private val engines = mutableListOf<FakeEngine>()
    private var appLocale: Locale = Locale.US

    private fun voice(scope: CoroutineScope) = RecordingVoice(
        engines = { events -> FakeEngine(events).also { engines += it } },
        scope = scope,
        locale = { appLocale },
        volumeOff = { false },
    )

    private fun TestScope.readyVoice(): RecordingVoice = voice(backgroundScope).also {
        it.say("warm up")
        engines.single().events.onReady(true)
        engines.single().doneWith("warm up")
    }

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test fun `a line said while the engine starts is said once it is up`() = runTest {
        val voice = voice(backgroundScope)
        val outcomes = mutableListOf<SpeechOutcome>()

        voice.say("Time 5:00") { outcomes += it }
        val engine = engines.single()
        assertTrue(engine.said.isEmpty())

        engine.events.onReady(true)
        assertEquals(listOf("Time 5:00"), engine.texts())
        engine.doneWith("Time 5:00")
        assertEquals(listOf(SpeechOutcome.SPOKEN), outcomes)
    }

    @Test fun `an engine that does not start fails the waiting lines, and the next line tries again`() = runTest {
        val voice = voice(backgroundScope)
        val outcomes = mutableListOf<SpeechOutcome>()

        voice.say("first") { outcomes += it }
        engines.single().events.onReady(false)
        assertEquals(listOf(SpeechOutcome.NO_ENGINE), outcomes)
        assertTrue(engines.single().shutDown)

        voice.say("second")
        assertEquals(2, engines.size)
        engines[1].events.onReady(true)
        assertEquals(listOf("second"), engines[1].texts())
    }

    @Test fun `an engine that never answers counts as absent, and its late answer is ignored`() = runTest {
        val voice = voice(backgroundScope)
        val outcomes = mutableListOf<SpeechOutcome>()

        voice.say("first") { outcomes += it }
        advanceTimeBy(RecordingVoice.StartTimeoutMillis + 1)
        runCurrent()
        assertEquals(listOf(SpeechOutcome.NO_ENGINE), outcomes)

        engines.single().events.onReady(true)
        assertTrue(engines.single().said.isEmpty())
    }

    @Test fun `an engine that refuses a line is replaced and the line said on the new one`() = runTest {
        val voice = readyVoice()
        val outcomes = mutableListOf<SpeechOutcome>()
        engines.single().refuses = true

        voice.say("Distance 1 km") { outcomes += it }
        assertTrue(engines[0].shutDown)
        engines[1].events.onReady(true)
        engines[1].doneWith("Distance 1 km")

        assertEquals(listOf(SpeechOutcome.SPOKEN), outcomes)
    }

    @Test fun `a line refused by two engines fails`() = runTest {
        val voice = readyVoice()
        val outcomes = mutableListOf<SpeechOutcome>()
        engines.single().refuses = true

        voice.say("Distance 1 km") { outcomes += it }
        engines[1].refuses = true
        engines[1].events.onReady(true)

        assertEquals(listOf(SpeechOutcome.FAILED), outcomes)
        assertEquals(2, engines.size)
    }

    @Test fun `the engine is asked for the app's language without extensions, and a missing voice is reported`() = runTest {
        appLocale = Locale.forLanguageTag("en-US-u-mu-celsius")
        val voice = voice(backgroundScope)
        val outcomes = mutableListOf<SpeechOutcome>()

        voice.say("Idle.") { outcomes += it }
        val engine = engines.single()
        engine.hasVoice = false
        engine.events.onReady(true)
        engine.doneWith("Idle.")

        assertEquals(listOf(Locale.US), engine.languages)
        assertEquals(listOf(SpeechOutcome.LANGUAGE_UNAVAILABLE), outcomes)
    }

    @Test fun `a flushed line cuts off what was being said`() = runTest {
        val voice = readyVoice()
        val outcomes = mutableListOf<SpeechOutcome>()

        voice.say("Time 10:00") { outcomes += it }
        voice.say("Slow down", flush = true)

        assertEquals(listOf(SpeechOutcome.INTERRUPTED), outcomes)
        val (_, text, flushed) = engines.single().said.last()
        assertEquals("Slow down", text)
        assertTrue(flushed)
    }

    @Test fun `shutting down waits for the line being said, and a later line starts a new engine`() = runTest {
        val voice = readyVoice()

        voice.say("Plan complete.")
        voice.shutdownWhenDone()
        assertFalse(engines.single().shutDown)

        engines.single().doneWith("Plan complete.")
        assertTrue(engines.single().shutDown)

        voice.say("Next run")
        assertEquals(2, engines.size)
    }

    @Test fun `shutting down gives up on an engine that never finishes`() = runTest {
        val voice = readyVoice()
        val outcomes = mutableListOf<SpeechOutcome>()

        voice.say("Plan complete.") { outcomes += it }
        voice.shutdownWhenDone()
        advanceTimeBy(RecordingVoice.CloseTimeoutMillis + 1)
        runCurrent()

        assertTrue(engines.single().shutDown)
        assertEquals(listOf(SpeechOutcome.INTERRUPTED), outcomes)
    }
}
