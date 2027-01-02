package org.smartiscan.weather

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherPublicationTest {
    private fun millis(value: String) = Instant.parse(value).toEpochMilli()

    @Test fun publicationIncludesMonthDayAndMinutes() {
        assertEquals("12/31 23:05", updatedTime(millis("2026-12-31T15:05:42Z"), "Asia/Shanghai"))
    }

    @Test fun publicationUsesTheCityDateAcrossNewYear() {
        val published = millis("2026-12-31T16:05:00Z")
        assertEquals("01/01 00:05", updatedTime(published, "Asia/Shanghai"))
        assertEquals("12/31 08:05", updatedTime(published, "America/Los_Angeles"))
    }

    @Test fun publicationKeepsTheOriginalDayForStaleCache() {
        assertEquals("12/29 07:02", updatedTime(millis("2026-12-28T23:02:59Z"), "+08:00"))
    }

    @Test fun publicationFollowsCityDaylightSavingRules() {
        val zone = "America/Los_Angeles"
        assertEquals("03/14 01:59", updatedTime(millis("2027-03-14T09:59:00Z"), zone))
        assertEquals("03/14 03:00", updatedTime(millis("2027-03-14T10:00:00Z"), zone))
    }
}
