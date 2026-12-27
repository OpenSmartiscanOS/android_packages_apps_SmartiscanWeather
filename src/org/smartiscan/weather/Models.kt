package org.smartiscan.weather

import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

const val CN = "xiaomi-v1"
const val GLOBAL = "open-meteo-v1"
const val LOCAL = "location"
const val UNIT = "smartiscan_weather_temperature_unit"
const val NETWORK_ERROR = "请检查网络连接后点击刷新按钮重试"
const val GPS_ERROR = "请检查是否打开 GPS 定位服务"
val cnKey = Regex("weathercn:[0-9]{9}")
val clock = DateTimeFormatter.ofPattern("HH:mm")
fun timestamp(s: String) = runCatching { OffsetDateTime.parse(s) }.getOrNull()
fun Int.degrees(f: Boolean) = if (f) (this * 1.8 + 32).roundToInt() else this
fun Int.unit(f: Boolean) = degrees(f).toString() + if (f) "°F" else "°C"
fun ago(time: Long): String {
    val m = (System.currentTimeMillis() - time) / 60000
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
data class Point(val label: String, val code: Int, val high: Int, val low: Int? = null,
                 val sun: String? = null, val night: Int? = null)
data class Warning(val title: String, val pub: Long, val detail: String, val defense: String)
data class Report(val pub: Long, val temp: Int, val code: Int, val aqi: Int?, val feels: Int?,
                  val humidity: Int?, val pressure: Int?, val wind: Int?, val speed: Int?, val uv: Int?,
                  val hours: List<Point>, val days: List<Point>, val alerts: List<Warning> = emptyList(),
                  val advice: String = "", val particles: String = "", val zone: String = "Asia/Shanghai")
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
