package com.steamdepot.android.download

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadByteBudgetTest {
    @Test
    fun `enforces hard cap, admits head-of-line unconditionally, and prevents double-release`() {
        val budget = DownloadByteBudget(maxBytes = 4L * 1024L * 1024L)

        val l1 = budget.tryAcquire(2L * 1024L * 1024L)
        val l2 = budget.tryAcquire(2L * 1024L * 1024L)
        assertNotNull(l1)
        assertNotNull(l2)
        assertEquals(4L * 1024L * 1024L, budget.reservedBytes)

        // Regular non-head-of-line chunk is rejected while full
        assertNull(budget.tryAcquire(1L * 1024L * 1024L, isHeadOfLine = false))

        // Head-of-line frontier chunk bypasses the cap so the pipeline cannot deadlock
        val hol = budget.tryAcquire(1L * 1024L * 1024L, isHeadOfLine = true)
        assertNotNull(hol)
        assertEquals(5L * 1024L * 1024L, budget.reservedBytes)

        // Double-release is idempotent
        hol!!.release()
        hol.release()
        assertEquals(4L * 1024L * 1024L, budget.reservedBytes)

        l1!!.release()
        l2!!.release()
        assertEquals(0L, budget.reservedBytes)
    }

    @Test
    fun `admits single oversized chunk when nothing is in flight`() {
        val budget = DownloadByteBudget(maxBytes = 2L * 1024L * 1024L)
        val oversized = budget.tryAcquire(10L * 1024L * 1024L)
        assertNotNull(oversized)
        assertNull(budget.tryAcquire(1L))
        oversized!!.release()
        assertEquals(0L, budget.reservedBytes)
    }

    @Test
    fun `suspending acquire unblocks once capacity is released`() =
        runTest {
            val budget = DownloadByteBudget(maxBytes = 1024L)
            val holder = budget.tryAcquire(1024L)!!

            val waiter = async { budget.acquire(512L) }
            delay(30L)
            assertTrue(waiter.isActive)

            holder.release()
            val acquired = waiter.await()
            assertEquals(512L, budget.reservedBytes)
            acquired.release()
            assertEquals(0L, budget.reservedBytes)
        }
}
