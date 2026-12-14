package com.steamdepot.android.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Unified global memory budget bounding ALL in-flight chunk bytes across the entire download
 * pipeline (HTTP fetch buffers + decrypt queue + out-of-order reorder buffer).
 *
 * Modeled on GameNative's `depot_writer.rs` (`budget_admits` + head-of-line rescue):
 * - Always admits immediately when [isHeadOfLine] returns `true` (the exact chunk sitting at the
 *   sequential write frontier) so the pipeline can NEVER deadlock even when out-of-order chunks
 *   have saturated the budget.
 * - Always admits when `reservedBytes == 0` so a single chunk larger than [maxBytes] still runs.
 * - Every returned [Lease] is idempotent on [Lease.release] so error/cancel/write paths can never
 *   double-release or leak budget permits.
 */
class DownloadByteBudget(
    val maxBytes: Long = DEFAULT_BUDGET_BYTES,
) {
    companion object {
        const val MIN_BUDGET_BYTES: Long = 24L * 1024L * 1024L
        const val DEFAULT_BUDGET_BYTES: Long = 24L * 1024L * 1024L
        const val MAX_BUDGET_BYTES: Long = 36L * 1024L * 1024L
        private const val POLL_INTERVAL_MS: Long = 10L

        /**
         * Sizes the global budget from configured concurrency while keeping total ART heap well
         * below Android growth limits even with concurrent OkHttp/AES/Zstd scratch buffers.
         */
        fun budgetForConcurrency(fetchConcurrency: Int): Long {
            val scaled = fetchConcurrency.coerceAtLeast(1).toLong() * 1_536L * 1024L
            return scaled.coerceIn(MIN_BUDGET_BYTES, MAX_BUDGET_BYTES)
        }
    }

    init {
        require(maxBytes > 0L) { "Budget maxBytes must be positive" }
    }

    private val reserved = AtomicLong(0L)

    val reservedBytes: Long
        get() = reserved.get()

    inner class Lease internal constructor(
        val bytes: Long,
    ) {
        private val released = AtomicBoolean(false)

        fun release() {
            if (released.compareAndSet(false, true) && bytes > 0L) {
                reserved.addAndGet(-bytes)
            }
        }
    }

    /**
     * Non-blocking admission check matching GameNative's `budget_admits`.
     */
    fun tryAcquire(
        bytes: Long,
        isHeadOfLine: Boolean = false,
    ): Lease? {
        val safeBytes = bytes.coerceAtLeast(1L)
        while (true) {
            val current = reserved.get()
            val admitted = isHeadOfLine || current == 0L || (current + safeBytes <= maxBytes)
            if (!admitted) return null
            if (reserved.compareAndSet(current, current + safeBytes)) {
                return Lease(safeBytes)
            }
        }
    }

    /**
     * Suspends until [bytes] fit within [maxBytes], OR immediately bypasses the cap whenever
     * [isHeadOfLine] becomes true (so the frontier chunk immediately unblocks draining).
     */
    suspend fun acquire(
        bytes: Long,
        isHeadOfLine: () -> Boolean = { false },
    ): Lease {
        while (true) {
            tryAcquire(bytes, isHeadOfLine = isHeadOfLine())?.let { return it }
            try {
                delay(POLL_INTERVAL_MS)
            } catch (e: CancellationException) {
                throw e
            }
        }
    }
}
