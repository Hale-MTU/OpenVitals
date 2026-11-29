package tech.mmarca.openvitals.core.presentation

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A copy never crashes the app (Play Console: RuntimeException from ClipboardManager.setPrimaryClip
 * when the Apple Health report was copied), and never swallows a cancellation.
 */
class ClipboardAcceptedTest {
    @Test fun `a clip the platform takes is accepted`() {
        assertTrue(clipboardAccepted {})
    }

    @Test fun `a clip the platform refuses is not, and nothing is thrown`() {
        // What ClipboardManager rethrows for a parcel past Binder's limit.
        assertFalse(clipboardAccepted { throw RuntimeException("android.os.TransactionTooLargeException") })
        assertFalse(clipboardAccepted { throw SecurityException("not the focused app") })
    }

    @Test fun `a cancelled copy still cancels`() {
        assertThrows(CancellationException::class.java) {
            clipboardAccepted { throw CancellationException("left the screen") }
        }
    }
}
