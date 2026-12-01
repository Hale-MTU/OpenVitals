package tech.mmarca.openvitals.features.imports

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The quota pauses shared by the CSV and Apple Health imports, driven with a
 * recorder instead of real sleeps: every limit is exercised in milliseconds.
 */
class ImportQuotaPausesTest {

    private val quotaError = IllegalStateException("Quota has been exceeded")

    /** The pauses the pauser asked for, in milliseconds; nothing actually sleeps. */
    private val waited = mutableListOf<Long>()
    private val countdowns = mutableListOf<Int>()
    private var cancelled = false

    private fun pauses(): ImportQuotaPauses = ImportQuotaPauses(
        isCancelled = { cancelled },
        onCountdown = { seconds -> countdowns += seconds },
        waitMillis = { millis -> waited += millis },
    )

    @Test
    fun `the pause ladder climbs 15s to 300s and then repeats the last step`() = runTest {
        val pauses = pauses()

        repeat(6) { assertTrue(pauses.pause()) }

        // The recorder sees one-second slices; the countdown's first second of each
        // pause is the pause length: 15, 30, 60, 120, 300, then 300 again.
        val pauseStarts = countdowns.filterIndexed { index, _ -> index == 0 || countdowns[index - 1] == 1 }
        assertEquals(listOf(15, 30, 60, 120, 300, 300), pauseStarts)
        assertEquals((15 + 30 + 60 + 120 + 300 + 300) * 1_000L, waited.sum())
        assertEquals(6, pauses.takeCount())
        assertEquals(waited.sum(), pauses.takeWaitMillis())
    }

    @Test
    fun `the budget stops the streak just past 30 minutes, not on the first refusal`() = runTest {
        val pauses = pauses()

        // 15+30+60+120+300 = 525 s, then 300 s repeats: the 10th pause starts at
        // 1725 s (below the 1800 s budget) and ends at 2025 s (above it).
        var taken = 0
        while (pauses.pause()) taken++

        assertEquals(10, taken)
        assertEquals(2_025_000L, waited.sum())
        assertTrue(waited.sum() >= IMPORT_QUOTA_PAUSE_BUDGET_MILLIS)
        assertTrue(waited.sum() < IMPORT_QUOTA_PAUSE_BUDGET_MILLIS + IMPORT_QUOTA_PAUSES_MILLIS.last())
        assertEquals(10, pauses.takeCount())
        assertEquals(2_025_000L, pauses.takeWaitMillis())
        // The tally resets after being taken.
        assertEquals(0, pauses.takeCount())
        assertEquals(0L, pauses.takeWaitMillis())
    }

    @Test
    fun `an accepted write resets the streak, so the next pause is 15 s again`() = runTest {
        val pauses = pauses()

        assertTrue(pauses.pause())
        assertTrue(pauses.pause())
        pauses.writeAccepted()
        assertTrue(pauses.pause())

        val pauseStarts = countdowns.filterIndexed { index, _ -> index == 0 || countdowns[index - 1] == 1 }
        assertEquals(listOf(15, 30, 15), pauseStarts)
        assertEquals(60_000L, waited.sum())
    }

    @Test
    fun `a pause counts down in whole seconds to 1`() = runTest {
        val pauses = pauses()

        assertTrue(pauses.pause())

        assertEquals((15 downTo 1).toList(), countdowns)
        assertEquals(15 * IMPORT_QUOTA_PAUSE_SLICE_MILLIS, waited.sum())
    }

    @Test
    fun `a cancel during a pause is answered within one slice`() = runTest {
        // The flag flips from inside the fourth one-second slice, as the UI cancel would.
        val pauser = ImportQuotaPauses(
            isCancelled = { cancelled },
            onCountdown = { },
            waitMillis = { millis ->
                waited += millis
                if (waited.size == 4) cancelled = true
            },
        )

        val continued = pauser.pause()

        assertEquals(false, continued)
        assertEquals(4 * IMPORT_QUOTA_PAUSE_SLICE_MILLIS, waited.sum())
    }

    @Test
    fun `a write accepted on the first try takes no pause`() = runTest {
        val pauses = pauses()
        var calls = 0

        val error = writeUntilAccepted(pauses) { calls++ }

        assertNull(error)
        assertEquals(1, calls)
        assertEquals(0, pauses.takeCount())
        assertTrue(waited.isEmpty())
    }

    @Test
    fun `a quota-refused write is retried whole after each pause until accepted`() = runTest {
        val pauses = pauses()
        var calls = 0

        val error = writeUntilAccepted(pauses) {
            calls++
            if (calls <= 2) throw quotaError
        }

        assertNull(error)
        assertEquals(3, calls)
        assertEquals(2, pauses.takeCount())
        assertEquals(IMPORT_QUOTA_PAUSES_MILLIS[0] + IMPORT_QUOTA_PAUSES_MILLIS[1], pauses.takeWaitMillis())
    }

    @Test
    fun `a non-quota failure returns at once with no pause`() = runTest {
        val pauses = pauses()
        val failure = IllegalArgumentException("batch refused")
        var calls = 0

        val error = writeUntilAccepted(pauses) {
            calls++
            throw failure
        }

        assertEquals(failure, error)
        assertEquals(1, calls)
        assertEquals(0, pauses.takeCount())
        assertTrue(waited.isEmpty())
    }

    @Test
    fun `a quota that never refills gives up after the budget with the last error`() = runTest {
        val pauses = pauses()
        var calls = 0

        val error = writeUntilAccepted(pauses) {
            calls++
            throw quotaError
        }

        assertEquals(quotaError, error)
        // One attempt, then one per pause until the budget was spent.
        assertEquals(11, calls)
        assertTrue(waited.sum() >= IMPORT_QUOTA_PAUSE_BUDGET_MILLIS)
    }
}
