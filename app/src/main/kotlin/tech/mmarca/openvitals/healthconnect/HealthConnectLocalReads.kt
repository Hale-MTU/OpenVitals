package tech.mmarca.openvitals.healthconnect

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Marks a read that must be answered from the local copy alone.
 *
 * The reader support runs a guarded read under it first. The copy answers most reads, and those
 * need none of what guards a call to Health Connect: no permit, no pacing, no backoff to wait out
 * or be skipped by. When the copy cannot answer, the code that would call Health Connect throws
 * [NeedsHealthConnectException] instead, and the support runs the read again under the full
 * guard. A read is a read: running it twice changes nothing.
 */
internal class LocalOnlyReads private constructor() : AbstractCoroutineContextElement(LocalOnlyReads) {
    companion object Key : CoroutineContext.Key<LocalOnlyReads> {
        val Element = LocalOnlyReads()
    }
}

/** The local copy cannot answer; the read is run again with Health Connect allowed. */
internal class NeedsHealthConnectException : RuntimeException("the local copy cannot answer this read") {
    // Thrown on every read the copy cannot answer: a stack trace would be wasted work.
    override fun fillInStackTrace(): Throwable = this
}

/** Called just before a call to Health Connect. Throws while only the local copy may be read. */
internal suspend fun requireHealthConnectAllowed() {
    if (currentCoroutineContext()[LocalOnlyReads] != null) throw NeedsHealthConnectException()
}

/** True for a failure that is not one: a read to be run again with Health Connect allowed. */
internal fun Throwable.isNeedsHealthConnect(): Boolean = this is NeedsHealthConnectException

/**
 * Marks a read that Health Connect cannot answer now (the backoff runs, or it just refused) and
 * that takes what the local copy holds instead, even where the copy does not reach back far
 * enough to be sure it holds everything. Better a partial answer, marked degraded, than none.
 */
internal class PartialCopyReads private constructor() : AbstractCoroutineContextElement(PartialCopyReads) {
    companion object Key : CoroutineContext.Key<PartialCopyReads> {
        val Element = PartialCopyReads()
    }
}

/** True inside a read that takes what the copy holds, all of it or not. */
internal suspend fun partialCopyAllowed(): Boolean = currentCoroutineContext()[PartialCopyReads] != null
