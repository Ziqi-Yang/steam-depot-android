package com.steamdepot.android

import com.steamdepot.android.util.Formatters
import com.steamdepot.android.util.Formatters.toHexString
import org.junit.Assert.assertEquals
import org.junit.Test

class SmokeUnitTest {
    @Test
    fun formatsBytesSpeedsAndSanitizesNames() {
        assertEquals("512 B", Formatters.formatBytes(512L))
        assertEquals("2.0 KB", Formatters.formatBytes(2048L))
        assertEquals("1.5 MB/s", Formatters.formatSpeed(1_572_864L))
        assertEquals("Slay_the_Spire_2_Beta", Formatters.sanitizeDirectoryName("Slay the Spire 2: Beta!", "app_1"))
        assertEquals("app_42", Formatters.sanitizeDirectoryName("!!!", "app_42"))
        assertEquals("aaf4c61ddcc5e8a2dabede0f3b482cd9aea9434d", Formatters.sha1Bytes("hello".toByteArray()).toHexString())
    }
}
