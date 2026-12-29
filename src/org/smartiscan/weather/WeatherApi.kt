package org.smartiscan.weather

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt

object Wire {
    init { System.loadLibrary("smartiscan_weather") }
    external fun canonical(bytes: ByteArray): String?
}

private fun request(url: String, params: Map<String, Any>): String {
    val builder = Uri.parse(url).buildUpon()
    params.forEach { (k, v) -> builder.appendQueryParameter(k, v.toString()) }
    val c = URL(builder.build().toString()).openConnection() as HttpsURLConnection
    try {
        c.connectTimeout = 6000
        c.readTimeout = 10000
        c.instanceFollowRedirects = false
        c.useCaches = false
        val limit = 2 * 1024 * 1024
        require(c.responseCode == 200 && c.contentLengthLong <= limit)
        val out = ByteArrayOutputStream()
        c.inputStream.use { input ->
            val buf = ByteArray(16384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                require(out.size() + n <= limit && !Thread.currentThread().isInterrupted)
                out.write(buf, 0, n)
            }
        }
        return requireNotNull(Wire.canonical(out.toByteArray()))
    } finally { c.disconnect() }
}

private fun xm(path: String, vararg extra: Pair<String, Any>) = request(
    "https://weatherapi.market.xiaomi.com/wtr-v3/" + path,
    // Published client identifiers required by the wtr-v3 protocol.
    mapOf("appKey" to "weather20151024", "sign" to "zUFJoAR2ZVrDy1vF3D07",
          "isGlobal" to false, "locale" to "zh_cn", *extra))
private fun JSONObject.str(k: String, n: Int = 64) = if (isNull(k)) "" else (opt(k) as? String)?.take(n)?.trim().orEmpty()
private fun JSONArray?.rows(max: Int = 20) = (0 until minOf(this?.length() ?: 0, max)).mapNotNull { this?.optJSONObject(it) }
private fun Any?.num() = toString().toDoubleOrNull()?.takeIf { it.isFinite() && it in -10000.0..10000.0 }?.roundToInt()
private fun Any?.temp() = num()?.takeIf { it in -100..80 }
private fun JSONObject.value(k: String) = optJSONObject(k)?.opt("value")
private fun JSONObject.arr(k: String) = value(k) as? JSONArray
private fun JSONObject.cn(k: String) = chineseCode(opt(k)?.toString().orEmpty().toIntOrNull() ?: 99)
private fun JSONArray?.cn(i: Int) = chineseCode(this?.opt(i).toString().toIntOrNull() ?: 99)

object WeatherApi {
    fun findCn(q: String) = cities(xm("location/city/search", "name" to q.take(64)))
    fun locate(lat: Double, lon: Double) = cities(xm("location/city/geo", "latitude" to lat, "longitude" to lon)).firstOrNull()
    private fun cities(s: String) = JSONArray(s).rows().mapNotNull { row ->
        val key = row.str("locationKey").ifEmpty { row.str("key") }
        val name = row.str("name").removeSuffix("市")
        if (row.opt("status")?.toString() == "0" && cnKey.matches(key) &&
            (row.isNull("key") || row.str("key") == key) && name.isNotBlank())
            City(key, name, region = row.str("affiliation")) else null
    }.distinctBy { it.key }
    fun findGlobal(q: String): List<City> {
        val r = request("https://geocoding-api.open-meteo.com/v1/search", mapOf("name" to q.take(64), "language" to "zh", "count" to 20))
        return JSONObject(r).optJSONArray("results").rows().mapNotNull {
            if (it.str("country_code") in setOf("", "CN", "HK", "MO", "TW")) return@mapNotNull null
            City("om:" + it.optLong("id", -1), it.str("name"), it.optDouble("latitude"), it.optDouble("longitude"),
                listOf(it.str("admin1"), it.str("country")).filter(String::isNotEmpty).joinToString("，"))
                .takeIf { city -> city.valid && city.name.isNotBlank() }
        }
    }
    fun fetch(city: City): String {
        require(city.valid)
        val doc = JSONObject().put("provider", city.source).put("key", city.key)
        if (city.source == CN) {
            doc.put("data", JSONObject(xm("weather/all", "locationKey" to city.key, "days" to 15,
                "latitude" to 0, "longitude" to 0)))
        } else {
            val coordinates = mapOf("latitude" to city.lat, "longitude" to city.lon)
            doc.put("data", JSONObject(request("https://api.open-meteo.com/v1/forecast", coordinates + mapOf(
                "timezone" to "auto", "forecast_days" to 15,
                "current" to "temperature_2m,weather_code,apparent_temperature,relative_humidity_2m,surface_pressure,wind_speed_10m,wind_direction_10m",
                "hourly" to "temperature_2m,weather_code,uv_index",
                "daily" to "temperature_2m_max,temperature_2m_min,weather_code,sunrise,sunset"))))
        }
        return doc.toString().also { require(it.toByteArray().size <= 1536 * 1024) }
    }
    fun withAirQuality(city: City, raw: String): String? {
        require(city.valid && city.source == GLOBAL)
        val response = request("https://air-quality-api.open-meteo.com/v1/air-quality",
            mapOf("latitude" to city.lat, "longitude" to city.lon, "current" to "us_aqi"))
        val us = JSONObject(response).getJSONObject("current").opt("us_aqi").num()?.takeIf { it >= 0 } ?: return null
        return JSONObject(raw).put("us_aqi", us).toString().takeIf { it.toByteArray().size <= 1536 * 1024 }
    }
    fun decode(city: City, raw: String): Report {
        val doc = JSONObject(requireNotNull(Wire.canonical(raw.toByteArray())))
        require(city.valid && doc.str("provider") == city.source && doc.str("key") == city.key)
        val data = doc.getJSONObject("data")
        return if (city.source == CN) domestic(data) else abroad(data, doc.opt("us_aqi").num())
    }
    private fun domestic(root: JSONObject): Report {
        val c = root.getJSONObject("current")
        val pub = requireNotNull(timestamp(c.str("pubTime")))
        val d = root.optJSONObject("forecastDaily") ?: JSONObject()
        val start = (timestamp(d.str("pubTime")) ?: pub).withOffsetSameInstant(pub.offset)
        val days = (0..14).mapNotNull { i ->
            val w = d.arr("weather")?.optJSONObject(i) ?: return@mapNotNull null
            val t = d.arr("temperature")?.optJSONObject(i) ?: return@mapNotNull null
            val a = t.opt("from").temp() ?: return@mapNotNull null
            val b = t.opt("to").temp() ?: return@mapNotNull null
            if (w.opt("from").num() == null) return@mapNotNull null
            val sun = d.arr("sunRiseSet")?.optJSONObject(i)?.let {
                val rise = timestamp(it.str("from")) ?: return@let null
                val set = timestamp(it.str("to")) ?: return@let null
                validSun(rise.withOffsetSameInstant(pub.offset).toLocalDateTime(),
                    set.withOffsetSameInstant(pub.offset).toLocalDateTime(), start.toLocalDate().plusDays(i.toLong()))
            }
            Day(start.toLocalDate().plusDays(i.toLong()), w.cn("from"), maxOf(a,b), minOf(a,b), sun)
        }
        val h = root.optJSONObject("forecastHourly") ?: JSONObject()
        val base = timestamp(h.optJSONObject("weather")?.str("pubTime").orEmpty())
        val hours = (0..23).mapNotNull { i ->
            val t = h.arr("temperature")?.opt(i).temp() ?: return@mapNotNull null
            if (base == null || h.arr("weather")?.opt(i).num() == null) return@mapNotNull null
            Hour(base.withOffsetSameInstant(pub.offset).plusHours(i.toLong()).toLocalDateTime(), h.arr("weather").cn(i), t)
        }
        val now = System.currentTimeMillis()
        val alerts = root.optJSONArray("alerts").rows(16).mapNotNull { a ->
            warning(a.str("title", 160), a.str("pubTime"), a.str("endTime"), a.str("detail", 4096),
                a.optJSONArray("defense").rows(12).joinToString("\n") { it.str("defenseText", 512) })
                ?.takeIf { it.visibleAt(now) }
        }
        val air = root.optJSONObject("aqi")?.takeIf { it.opt("status")?.toString() == "0" }
        val wind = c.optJSONObject("wind")
        return Report(pub.toInstant().toEpochMilli(), requireNotNull(c.value("temperature").temp()), c.cn("weather"),
            air?.opt("aqi").num()?.takeIf { it >= 0 }, c.value("feelsLike").temp(), c.value("humidity").num()?.takeIf { it in 0..100 },
            c.value("pressure").num(), wind?.value("direction").num()?.takeIf { it in 0..360 }, wind?.value("speed").num(),
            c.opt("uvIndex").num(), hours, days, alerts, air?.str("suggest", 512).orEmpty(),
            Pollutant.values().mapNotNull { item ->
                item.reading(air?.opt(item.key)?.toString())?.let { item to it }
            }.toMap(), zone = pub.offset.id)
    }
    private fun abroad(root: JSONObject, us: Int?): Report {
        val c = root.getJSONObject("current")
        val zone = ZoneId.of(root.getString("timezone"))
        val time = LocalDateTime.parse(c.getString("time"))
        val h = root.optJSONObject("hourly") ?: JSONObject()
        val d = root.optJSONObject("daily") ?: JSONObject()
        val days = (0..14).mapNotNull { i ->
            val high = d.optJSONArray("temperature_2m_max")?.opt(i).temp() ?: return@mapNotNull null
            val low = d.optJSONArray("temperature_2m_min")?.opt(i).temp() ?: return@mapNotNull null
            val code = d.optJSONArray("weather_code")?.opt(i).num() ?: return@mapNotNull null
            if (low > high) return@mapNotNull null
            val date = runCatching { LocalDate.parse(d.getJSONArray("time").getString(i)) }.getOrNull()
                ?: return@mapNotNull null
            val sun = runCatching {
                validSun(LocalDateTime.parse(d.getJSONArray("sunrise").getString(i)),
                    LocalDateTime.parse(d.getJSONArray("sunset").getString(i)), date)
            }.getOrNull()
            Day(date, wmo(code), high, low, sun)
        }
        val times = h.optJSONArray("time")
        val start = time.withMinute(0).withSecond(0).withNano(0)
        var uv: Int? = null
        val hours = (0 until minOf(512, times?.length() ?: 0)).asSequence().mapNotNull { i ->
            val at = runCatching { LocalDateTime.parse(times?.getString(i)) }.getOrNull() ?: return@mapNotNull null
            if (at < start) return@mapNotNull null
            if (at == start) uv = h.optJSONArray("uv_index")?.opt(i).num()?.takeIf { it >= 0 }
            val code = h.optJSONArray("weather_code")?.opt(i).num() ?: return@mapNotNull null
            Hour(at, wmo(code), h.optJSONArray("temperature_2m")?.opt(i).temp() ?: return@mapNotNull null)
        }.take(24).toList()
        return Report(time.atZone(zone).toInstant().toEpochMilli(), requireNotNull(c.opt("temperature_2m").temp()),
            wmo(c.optInt("weather_code", -1)), us?.takeIf { it >= 0 }, c.opt("apparent_temperature").temp(),
            c.opt("relative_humidity_2m").num()?.takeIf { it in 0..100 }, c.opt("surface_pressure").num(),
            c.opt("wind_direction_10m").num()?.takeIf { it in 0..360 }, c.opt("wind_speed_10m").num(),
            uv, hours, days, zone = zone.id)
    }
}
