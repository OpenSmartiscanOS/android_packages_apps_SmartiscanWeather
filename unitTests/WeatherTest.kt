package org.smartiscan.weather

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class WeatherTest {
    @Test fun calendarForecastUsesFiveLocalDatesAcrossNewYear() {
        val start = LocalDate.of(2026, 12, 30)
        fun day(offset: Long, low: Int = -1, high: Int = 7) =
            Day(start.plusDays(offset), 18, high, low, null)
        val rows = calendarDays(listOf(day(5), day(4), day(2, 8, 7), day(1),
            day(0), day(1, 2), day(-1)), start)
        assertEquals(listOf("2026-12-30", "2026-12-31", "2027-01-03"), rows.map { it.date.toString() })
        assertEquals(listOf(-1, -1, -1), rows.map { it.low })
    }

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
    @Test fun hoursCrossMidnightAndYearWithSunEvents() {
        val dec = LocalDate.of(2026,12,31)
        val jan = dec.plusDays(1)
        val forecasts = listOf(Hour(dec.atTime(16,0),0,12),Hour(dec.atTime(23,0),1,1),
            Hour(jan.atTime(6,0),13,-8),Hour(jan.atTime(7,0),0,-6),Hour(jan.atTime(8,0),0,-2))
        val days = listOf(Day(dec,0,12,1,"07:15|16:45"), Day(jan,0,7,-8,"07:00|16:46"))
        val columns = hourColumns(forecasts,days)
        assertEquals(listOf("16:00","16:45","23:00","06:00","07:00","08:00"),columns.map { it.at.format(clock) })
        assertEquals(listOf(12,null,1,-8,null,-2),columns.map { it.temp })
        assertEquals(listOf("晴","日落","多云","阵雪","日出","晴"),columns.map { it.description })
        assertEquals("little_icon_cloudy_night_shadow",columns[2].icon)
        assertEquals("little_icon_snow_night_shadow",columns[3].icon)
        assertEquals("01.01 星期五",jan.format(dayLabel))
        assertEquals(5,hourColumns(forecasts,emptyList()).size)
        assertEquals("little_icon_cloudy_shadow",hourColumns(forecasts,emptyList())[1].icon)
    }
    @Test fun shadowIconsFollowWeatherMeaning() {
        assertEquals("little_icon_icerain_shadow",forecastIcon(6,true))
        assertEquals("little_icon_moderaterain_shadow",forecastIcon(21))
        assertEquals("little_icon_heavyrain_shadow",forecastIcon(22))
        assertEquals("little_icon_storm_shadow",forecastIcon(23))
        assertEquals("little_icon_moderatesnow_shadow",forecastIcon(26))
        assertEquals("little_icon_heavysnow_shadow",forecastIcon(27))
        assertEquals("little_icon_haze_shadow",forecastIcon(30))
        assertEquals("little_icon_sandstorm_shadow",forecastIcon(chineseCode(20)))
        assertEquals("little_icon_unknown_shadow",forecastIcon(chineseCode(301)))
    }
    @Test fun pollutantsPreserveDecimalAndMissingValues() {
        assertEquals(0.65,Pollutant.CO.reading("0.65")!!,0.0)
        assertNull(Pollutant.CO.reading("NaN"))
        assertNull(Pollutant.CO.reading("-1"))
        assertNull(Pollutant.CO.reading(null))
        assertEquals("weather_air_good",Pollutant.CO.badge(10.0))
        assertEquals("weather_air_mild_polluted",Pollutant.CO.badge(10.01))
        assertEquals("weather_air_perfect",Pollutant.PM25.badge(35.0))
        assertEquals("weather_air_severe_pollution_most",Pollutant.NO2.badge(2341.0))
    }

    @Test fun expiryAndCancellation() {
        val start = "2026-12-31T23:00:00+08:00"
        val end = "2027-01-01T00:00:00+08:00"
        val alert = warning("道路冰雪",start,end,"","")!!
        assertFalse(alert.visibleAt(alert.pub-1))
        assertTrue(alert.visibleAt(alert.pub))
        assertTrue(alert.visibleAt(alert.end-1))
        assertFalse(alert.visibleAt(alert.end))
        assertFalse(alert.copy(title="解除冰冻").visibleAt(alert.pub))
        assertNull(warning("低温",end,start,"",""))
        assertNull(warning("低温",start,"invalid","",""))
        assertEquals(86400000L,warning("低温",start,"","","")!!.end-alert.pub)
    }

    @Test fun ageThresholds() {
        val labels = listOf(59999L,60000L,3600000L,86400000L).map { ago(0,it) }
        assertEquals(listOf("刚刚更新","1 分钟前更新","1 小时前更新","1 天前更新"),labels)
    }

    @Test fun forecastWindowUsesCityMidnight() {
        val now = java.time.Instant.parse("2026-12-31T16:00:00Z")
        val sh = localDay("+08:00",now)
        val la = localDay("America/Los_Angeles",now)
        assertEquals("2027-01-01",sh.toString())
        assertEquals("2026-12-31",la.toString())
        assertEquals(now.toEpochMilli(),nextMidnight("+08:00",la))
        assertEquals(16*3600000L,nextMidnight("America/Los_Angeles",la)-now.toEpochMilli())
    }

    @Test fun invalidSunPairIsOmitted() {
        val day = LocalDate.of(2026,12,31)
        val a = day.atTime(7,0); val b = day.atTime(16,56)
        assertNull(validSun(a,b.plusDays(1),day))
        assertNull(validSun(b,a,day))
        assertEquals("07:00|16:56",validSun(a,b,day))
    }

    @Test fun cityOrderPinsLocationAndProtectsLast() {
        val ids = listOf(LOCAL,"a","b")
        assertNull(reordered(listOf(LOCAL),LOCAL,null))
        assertNull(reordered(ids,LOCAL,2))
        assertEquals(listOf(LOCAL,"b","a"),reordered(ids,"b",0))
        assertEquals(listOf("a","b"),reordered(ids,LOCAL,null))
        assertEquals(listOf("b","a"),reordered(ids.drop(1),"a",9))
    }
}
