package com.steamdepot.android.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {
    @Test
    fun `formatEta formats seconds, minutes, hours, and guards zero rates`() {
        assertEquals("", Formatters.formatEta(remainingBytes = 1000L, bytesPerSecond = 0L))
        assertEquals("", Formatters.formatEta(remainingBytes = 0L, bytesPerSecond = 1000L))
        assertEquals("~45s", Formatters.formatEta(remainingBytes = 45_000L, bytesPerSecond = 1_000L))
        assertEquals("~2m 5s", Formatters.formatEta(remainingBytes = 125_000L, bytesPerSecond = 1_000L))
        assertEquals("~1h 30m", Formatters.formatEta(remainingBytes = 5_400_000L, bytesPerSecond = 1_000L))
    }

    @Test
    fun `formatPlaytime and formatCountdown format human-readable strings`() {
        assertEquals("", Formatters.formatPlaytime(0))
        assertEquals("45m played", Formatters.formatPlaytime(45))
        assertEquals("12.5h played", Formatters.formatPlaytime(750))
        assertEquals("142h played", Formatters.formatPlaytime(8520))

        assertEquals("00:00", Formatters.formatCountdown(-5))
        assertEquals("00:09", Formatters.formatCountdown(9))
        assertEquals("01:48", Formatters.formatCountdown(108))
    }
}
