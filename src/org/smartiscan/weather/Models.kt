package org.smartiscan.weather

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

const val CN = "xiaomi-v1"
const val GLOBAL = "open-meteo-v1"
const val LOCAL = "location"
const val UNIT = "smartiscan_weather_temperature_unit"
const val NETWORK_ERROR = "请检查网络连接后点击刷新按钮重试"
const val GPS_ERROR = "请检查是否打开 GPS 定位服务"
val cnKey = Regex("weathercn:[0-9]{9}")
val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val publicationClock = DateTimeFormatter.ofPattern("MM/dd HH:mm", Locale.ROOT)
internal fun updatedTime(published: Long, zone: String): String =
    Instant.ofEpochMilli(published).atZone(ZoneId.of(zone)).format(publicationClock)
fun timestamp(s: String) = runCatching { OffsetDateTime.parse(s) }.getOrNull()
fun Int.degrees(f: Boolean) = if (f) (this * 1.8 + 32).roundToInt() else this
fun Int.unit(f: Boolean) = degrees(f).toString() + if (f) "°F" else "°C"
fun ago(time: Long, now: Long = System.currentTimeMillis()): String {
    val m = (now - time) / 60000
    return when {
        m < 1 -> "刚刚"
        m < 60 -> "$m 分钟前"
        m < 1440 -> (m / 60).toString() + " 小时前"
        else -> (m / 1440).toString() + " 天前"
    } + "更新"
}

data class City(val key: String, val name: String, val lat: Double = 0.0, val lon: Double = 0.0,
                val region: String = "") {
    val source get() = if (cnKey.matches(key)) CN else GLOBAL
    val valid get() = cnKey.matches(key) || (key.matches(Regex("om:[0-9]+")) && lat in -90.0..90.0 && lon in -180.0..180.0)
}
data class Day(val date: LocalDate, val code: Int, val high: Int, val low: Int, val sun: String?)
internal fun calendarDays(days: List<Day>, today: LocalDate): List<Day> {
    val end = today.plusDays(4)
    return days.filter { it.date in today..end && it.low <= it.high }
        .distinctBy { it.date }.sortedBy { it.date }
}

data class Hour(val at: LocalDateTime, val code: Int, val temp: Int)
data class HourColumn(val at: LocalDateTime, val icon: String, val description: String, val temp: Int?)
data class Warning(val title: String, val pub: Long, val detail: String, val defense: String, val end: Long) {
    fun visibleAt(now: Long) = title.isNotBlank() && !title.contains("解除") && now in pub until end
}

internal fun warning(title: String, published: String, expires: String, detail: String, defense: String): Warning? {
    fun millis(value: String) = runCatching { timestamp(value)?.toInstant()?.toEpochMilli() }.getOrNull()
    val pub = millis(published) ?: return null
    val end = if (expires.isBlank()) pub + 86400000L else millis(expires) ?: return null
    return Warning(title, pub, detail, defense, end).takeIf { end > pub }
}

internal fun localDay(zone: String, now: Instant) = now.atZone(ZoneId.of(zone)).toLocalDate()
internal fun nextMidnight(zone: String, date: LocalDate): Long =
    date.plusDays(1).atStartOfDay(ZoneId.of(zone)).toInstant().toEpochMilli()

internal fun validSun(rise: LocalDateTime, set: LocalDateTime, date: LocalDate): String? =
    if (rise.toLocalDate() == date && set.toLocalDate() == date && rise < set)
        rise.format(clock) + "|" + set.format(clock) else null

data class Report(val pub: Long, val temp: Int, val code: Int, val aqi: Int?, val feels: Int?,
                  val humidity: Int?, val pressure: Int?, val wind: Int?, val speed: Int?, val uv: Int?,
                  val hours: List<Hour>, val days: List<Day>, val alerts: List<Warning> = emptyList(),
                  val advice: String = "", val particles: Map<Pollutant, Double> = emptyMap(),
                  val zone: String = "Asia/Shanghai") {
    val date = localDay(zone, Instant.now())
    val nextChange = minOf(nextMidnight(zone, date), alerts.minOfOrNull { it.end } ?: Long.MAX_VALUE)
    val today = days.firstOrNull { it.date == date }
    val future = days.filter { it.date > date }.distinctBy { it.date }.sortedBy { it.date }
    val columns = hourColumns(hours, days)
}
data class Page(val id: String, val city: City, val fetched: Long = 0, val report: Report? = null) {
    val local get() = id == LOCAL
    val name get() = if (local && city.key.isEmpty()) "定位" else city.name
}
data class State(val pages: List<Page>, val index: Int, val f: Boolean) {
    val page get() = pages[index]
}

private val labels = "晴 多云 阴 阵雨 雷阵雨 雷阵雨伴冰雹 雨夹雪 小雨 中雨 大雨 暴雨 大暴雨 特大暴雨 阵雪 小雪 中雪 大雪 暴雪 雾 冻雨 沙尘暴 小到中雨 中到大雨 大到暴雨 暴雨到大暴雨 大暴雨到特大暴雨 小到中雪 中到大雪 大到暴雪 浮尘 扬沙 沙尘暴 浓雾".split(' ')
fun sky(code: Int) = labels.getOrNull(code) ?: when (code) {
    49, 57, 58 -> "浓雾"
    in 53..56 -> "霾"
    else -> "未知"
}
fun chineseCode(n: Int) = when (n) {
    20 -> 31
    in 0..32, 49, in 53..58 -> n
    else -> 99
}
fun wmo(n: Int) = when (n) {
    0 -> 0
    1, 2 -> 1
    3 -> 2
    45, 48 -> 18
    51, 53, 55, 61 -> 7
    56, 57, 66, 67 -> 19
    63 -> 8
    65 -> 9
    71, 77 -> 14
    73 -> 15
    75 -> 16
    80, 81, 82 -> 3
    85, 86 -> 13
    95 -> 4
    96, 99 -> 5
    else -> 99
}
fun level(aqi: Int) = listOf(50,100,150,200,300,Int.MAX_VALUE).indexOfFirst { aqi <= it }
fun quality(aqi: Int) = listOf("优","良","轻度污染","中度污染","重度污染","严重污染")[level(aqi)]
fun direction(angle: Int) = listOf("北","东北","东","东南","南","西南","西","西北")[(angle / 45.0).roundToInt() % 8] + "风"

val dayLabel = DateTimeFormatter.ofPattern("MM.dd EEEE", Locale.SIMPLIFIED_CHINESE)
val weekday = DateTimeFormatter.ofPattern("EEEE", Locale.SIMPLIFIED_CHINESE)

fun forecastIcon(code: Int, night: Boolean = false): String {
    val name = when (code) {
        0 -> "sunny"
        1 -> "cloudy"
        2 -> "overcast"
        3 -> "shower"
        4 -> "thundershower"
        5 -> "thundershowerhail"
        6, 19 -> "icerain"
        7 -> "lightrain"
        8, 21 -> "moderaterain"
        9, 22 -> "heavyrain"
        in 10..12, in 23..25 -> "storm"
        13 -> "snow"
        14 -> "lightsnow"
        15, 26 -> "moderatesnow"
        16, 17, 27, 28 -> "heavysnow"
        18, 32, 49, 57, 58 -> "foggy"
        29, 30, in 53..56 -> "haze"
        31 -> "sandstorm"
        else -> "unknown"
    }
    val suffix = if (night && code in listOf(0, 1, 4, 5, 13)) "_night_shadow" else "_shadow"
    return "little_icon_" + name + suffix
}

// Keep the date attached to each local time across midnight and year boundaries.
fun hourColumns(hours: List<Hour>, days: List<Day>): List<HourColumn> {
    if (hours.isEmpty()) return emptyList()
    val daylight = mutableMapOf<LocalDate, ClosedRange<LocalDateTime>>()
    for (day in days) {
        val sun = day.sun ?: continue
        val rise = runCatching { LocalTime.parse(sun.substringBefore('|'), clock) }.getOrNull() ?: continue
        val set = runCatching { LocalTime.parse(sun.substringAfter('|'), clock) }.getOrNull() ?: continue
        if (rise < set) daylight[day.date] = day.date.atTime(rise)..day.date.atTime(set)
    }
    val entries = hours.associateTo(sortedMapOf()) { hour ->
        val night = daylight[hour.at.toLocalDate()]?.let { hour.at !in it } ?: false
        hour.at to HourColumn(hour.at, forecastIcon(hour.code, night), sky(hour.code), hour.temp)
    }
    val window = entries.firstKey()..entries.lastKey()
    for ((_, span) in daylight) {
        if (span.start in window) entries[span.start] = HourColumn(span.start, "little_icon_sunrise_shadow", "日出", null)
        if (span.endInclusive in window) entries[span.endInclusive] = HourColumn(span.endInclusive, "little_icon_sunset_shadow", "日落", null)
    }
    return entries.values.toList()
}

private val airBadges = listOf("perfect", "good", "mild_polluted", "moderately_polluted",
    "severe_pollution", "severe_pollution_most")

enum class Pollutant(val key: String, val label: String, vararg private val limits: Int) {
    PM10("pm10", "PM10", 50, 150, 250, 350, 420),
    PM25("pm25", "PM2.5", 35, 75, 115, 150, 250),
    NO2("no2", "NO₂", 100, 200, 700, 1200, 2340),
    O3("o3", "O₃", 160, 200, 300, 400, 800),
    SO2("so2", "SO₂", 150, 500, 650, 800, 1600),
    CO("co", "CO", 5, 10, 35, 60, 90);

    fun reading(raw: String?) = raw?.toDoubleOrNull()?.takeIf { it in 0.0..10000.0 }
    fun badge(value: Double) = "weather_air_" + airBadges[limits.count { value > it }]
}

internal fun reordered(ids: List<String>, id: String, target: Int?): List<String>? {
    val order = ids.toMutableList()
    if (!order.remove(id) || order.isEmpty()) return null
    if (target != null) {
        if (id == LOCAL) return null
        order.add(target.coerceIn(if (LOCAL in order) 1 else 0, order.size), id)
    }
    return order
}
