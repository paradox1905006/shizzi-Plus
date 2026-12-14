package dev.shizzi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageMathTest {

    @Test
    fun `first reading counts the whole association`() {
        assertEquals(UsageDelta(100, 200), usageDelta(null, RawCounters(100, 200, 10)))
    }

    @Test
    fun `later reading adds only what is new`() {
        val delta = usageDelta(RawCounters(100, 200, 10), RawCounters(150, 500, 20))
        assertEquals(UsageDelta(50, 300), delta)
    }

    @Test
    fun `counters that went back mean a new association`() {
        assertEquals(UsageDelta(30, 40), usageDelta(RawCounters(100, 200, 50), RawCounters(30, 40, 5)))
    }

    @Test
    fun `a shorter connected time means a new association even with larger counters`() {
        assertEquals(UsageDelta(900, 900), usageDelta(RawCounters(100, 100, 500), RawCounters(900, 900, 20)))
    }

    @Test
    fun `limit is reached at the limit and never when zero`() {
        assertTrue(isLimitReached(500, 500))
        assertFalse(isLimitReached(500, 499))
        assertFalse(isLimitReached(0, 1_000_000))
    }

    @Test
    fun `sizes parse as decimal units`() {
        assertEquals(500_000_000L, parseSize("500"))
        assertEquals(500_000_000L, parseSize("500 MB"))
        assertEquals(1_500_000_000L, parseSize("1.5gb"))
        assertEquals(1_500_000_000L, parseSize("1,5 GB"))
        assertEquals(750_000L, parseSize("750 kb"))
    }

    @Test
    fun `blank and off mean no limit and junk is rejected`() {
        assertEquals(0L, parseSize(""))
        assertEquals(0L, parseSize("off"))
        assertEquals(0L, parseSize("0"))
        assertNull(parseSize("lots"))
        assertNull(parseSize("5 parsecs"))
    }

    @Test
    fun `macs are normalized`() {
        assertEquals("aa:bb:cc:dd:ee:ff", normalizeMac("AA-BB-CC-DD-EE-FF"))
        assertNull(normalizeMac("aa:bb:cc"))
    }
}
