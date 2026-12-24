package io.github.billblueinnit.boxpilot.design

import io.github.billblueinnit.boxpilot.ffi.Latency
import io.github.billblueinnit.boxpilot.ffi.NodeMetric
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale

class FormatTest {
    private val before = Locale.getDefault()

    @Before
    fun english() = Locale.setDefault(Locale.US)

    @After
    fun restore() = Locale.setDefault(before)

    @Test
    fun `sizes keep three digits at most`() {
        assertEquals("0 B", Bytes.size(0uL))
        assertEquals("999 B", Bytes.size(999uL))
        assertEquals("1 KB", Bytes.size(1000uL))
        assertEquals("9.8 MB", Bytes.size(10_276_045uL))
        assertEquals("98 MB", Bytes.size(102_760_448uL))
        assertEquals("1 GB", Bytes.size(1_073_741_824uL))
        assertEquals("16,777,216 TB", Bytes.size(ULong.MAX_VALUE))
    }

    @Test
    fun `numbers follow the language`() {
        Locale.setDefault(Locale.forLanguageTag("ru"))
        assertEquals("9,8 MB/s", Bytes.speed(10_276_045uL))
    }

    @Test
    fun `a clock grows hours only when needed`() {
        assertEquals("0:00", Times.clock(-5))
        assertEquals("0:42", Times.clock(42))
        assertEquals("12:05", Times.clock(725))
        assertEquals("1:04:09", Times.clock(3849))
        assertEquals("100:00:00", Times.clock(360_000))
    }

    @Test
    fun `a flag that repeats the region badge is dropped`() {
        assertEquals("香港 04", nodeTitle("🇭🇰 香港 04", "HK"))
        // Measured elsewhere: the provider's claim stays visible.
        assertEquals("🇭🇰 香港 04", nodeTitle("🇭🇰 香港 04", "NL"))
        assertEquals("🇭🇰", nodeTitle("🇭🇰", "HK"))
        assertEquals("Plain", nodeTitle("Plain", "US"))
        assertEquals("🇺🇸 West", nodeTitle("🇺🇸 West", null))
    }

    @Test
    fun `a real request says more than a URL test`() {
        fun metric(url: Latency, real: Latency) =
            NodeMetric(key = "n", latency = url, realLatency = real, speed = null, speedTesting = false)

        val slow = Latency.Measured(300u)
        val quick = Latency.Measured(80u)
        assertEquals(Latency.Unknown, null.shownLatency())
        assertEquals(quick, metric(quick, Latency.Unknown).shownLatency())
        assertEquals(slow, metric(quick, slow).shownLatency())
        assertEquals(Latency.Unreachable, metric(quick, Latency.Unreachable).shownLatency())
        assertEquals(Latency.Testing, metric(Latency.Testing, slow).shownLatency())
    }

    @Test
    fun `a region without a name shows its code`() {
        assertEquals("Japan", regionName("JP"))
        assertEquals("??", regionName("??"))
    }
}
