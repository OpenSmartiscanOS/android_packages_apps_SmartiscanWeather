package org.smartiscan.weather

import org.junit.Assert.*
import org.junit.Test

class WeatherTest {
    @Test fun codeSystems() {
        assertEquals(31, chineseCode(20))
        assertEquals(99, chineseCode(301))
        assertEquals(2, wmo(3))
        assertEquals(3, chineseCode(3))
        assertEquals(99, wmo(100))
    }
    @Test fun providerBoundary() {
        assertTrue(City("weathercn:101010100", "北京").valid)
        assertFalse(City("accu:101010100", "北京").valid)
        assertFalse(City("weathercn:10101010", "北京").valid)
        assertFalse(City("om:123", "", 90.2, 0.0).valid)
    }
    @Test fun units() {
        assertEquals(-40, (-40).degrees(true))
        assertEquals(32, 0.degrees(true))
        assertEquals(68, 20.degrees(true))
    }
    @Test fun offset() {
        val at = timestamp("2026-12-27T08:15:00+08:00")!!
        assertEquals("08:15", at.format(clock))
        assertEquals(at.toInstant(),timestamp("2026-12-27T00:15:00Z")!!.toInstant())
    }
    @Test fun thresholds() {
        assertEquals(listOf(0,1,1,2,3,4,5),listOf(50,51,100,101,151,201,301).map(::level))
    }
}
