package com.steamdepot.android.steam.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class StableWebSocketConnectionTest {
    @Test
    fun `disconnect invokes disconnected handler synchronously before returning and fires at most once`() {
        val connection = StableWebSocketConnection()
        val invocationCount = AtomicInteger(0)
        val callingThread = Thread.currentThread()
        val handlerThread = AtomicReference<Thread?>(null)
        val userInitiatedObserved = AtomicReference<Boolean?>(null)

        connection.disconnected.addEventHandler { _, args ->
            invocationCount.incrementAndGet()
            handlerThread.set(Thread.currentThread())
            userInitiatedObserved.set(args.isUserInitiated)
        }

        // JavaSteam CMClient.connect() calls connection.disconnect(true) and immediately asserts
        // `connection == null`, so the handler MUST have already run on return.
        connection.disconnect(true)

        assertEquals(1, invocationCount.get())
        assertEquals(callingThread, handlerThread.get())
        assertEquals(true, userInitiatedObserved.get())

        // Subsequent disconnect calls must be idempotent no-ops.
        connection.disconnect(false)
        assertEquals(1, invocationCount.get())
    }

    @Test
    fun `concurrent disconnects serialize notification so every caller sees handler completed before return`() {
        val connection = StableWebSocketConnection()
        val invocationCount = AtomicInteger(0)
        val handlerCompleted = AtomicInteger(0)

        connection.disconnected.addEventHandler { _, _ ->
            invocationCount.incrementAndGet()
            Thread.sleep(40L)
            handlerCompleted.incrementAndGet()
        }

        val pool = Executors.newFixedThreadPool(4)
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(4)
        val allSawCompleted = AtomicInteger(0)

        repeat(4) { idx ->
            pool.execute {
                try {
                    startGate.await()
                    connection.disconnect(idx % 2 == 0)
                    if (handlerCompleted.get() == 1) {
                        allSawCompleted.incrementAndGet()
                    }
                } finally {
                    doneGate.countDown()
                }
            }
        }

        startGate.countDown()
        doneGate.await()
        pool.shutdownNow()

        assertEquals(1, invocationCount.get())
        assertTrue("Every concurrent caller must observe onDisconnected completed", allSawCompleted.get() == 4)
    }
}
