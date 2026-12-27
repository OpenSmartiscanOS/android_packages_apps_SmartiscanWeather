package org.smartiscan.weather

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.*
import org.smartiscan.ui.Design
import org.smartiscan.ui.Fonts

fun icon(point: Point): String {
    val name = when (point.code) {
        0 -> "sunny"
        1 -> "cloudy"
        2 -> "overcast"
        3 -> "shower"
        4 -> "thundershower"
        5 -> "thundershowerhail"
        6 -> "snow"
        7,21 -> "lightrain"
        8,22 -> "moderaterain"
        9,23 -> "heavyrain"
        10,11,12,24,25 -> "storm"
        13,14,26 -> "lightsnow"
        15,27 -> "moderatesnow"
        16,17,28 -> "heavysnow"
        18,32,49,57,58 -> "foggy"
        19 -> "icerain"
        29,30,31 -> "sandstorm"
        in 53..56 -> "haze"
        else -> "unknown"
    }
    val hour = point.label.substringBefore(':').toIntOrNull()
    return "little_icon_" + name + if (hour != null && hour !in 6..17 && point.code in listOf(0,1,4,5,6)) "_night" else ""
}
private val airColors = intArrayOf(0xff60bd77.toInt(),0xffe3be44.toInt(),0xfff18b46.toInt(),0xffe35955.toInt(),0xff95548c.toInt(),0xff803444.toInt())
private class Curve(context: Context, val points: List<Point>, val f: Boolean, art: (String) -> Drawable?) : View(context) {
    private val icons = points.map { art(icon(it)) }
    private val min = points.minOf { it.low ?: it.high }
    private val max = points.maxOf { it.high }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = Design.textPx(context,30f); textAlign = Paint.Align.CENTER
        typeface = Fonts.typeface(context,Fonts.WEIGHT_REGULAR)
    }
    private val scale = Design.scale(context)
    private val step = if (points.first().low == null) 120f else 145f
    init { contentDescription = points.joinToString("，") { it.label + sky(it.code) + it.high.unit(f) } }
    override fun onMeasure(w: Int,h: Int) = setMeasuredDimension(Design.px(context,step*points.size),Design.px(context,343f))
    override fun onDraw(c: Canvas) {
        c.save(); c.scale(scale,scale); p.textSize = Design.textPx(context,30f)/scale
        fun y(t: Int) = 256f - 87f*(t-min)/maxOf(1,max-min)
        for ((i,item) in points.withIndex()) {
            val x = step*(i+.5f)
            p.color = 0x70000000
            c.drawText(item.label,x,43f,p)
            icons[i]?.let { it.setBounds(x.toInt()-37,48,x.toInt()+38,123); it.draw(c) } ?: c.drawText(sky(item.code),x,100f,p)
            fun line(t: Int, previous: Int?, low: Boolean) {
                p.color = if (low) 0xff739cce.toInt() else 0xff5074a9.toInt()
                p.strokeWidth = 3f
                if (previous != null) c.drawLine(x-step,y(previous),x,y(t),p)
                c.drawCircle(x,y(t),6f,p)
                c.drawText(t.degrees(f).toString()+"°",x,y(t)+if (low) 43 else -18,p)
            }
            line(item.high,points.getOrNull(i-1)?.high,false)
            item.low?.let { line(it,points.getOrNull(i-1)?.low,true) }
        }
        c.restore()
    }
}
class Forecast(context: Context, r: Report, f: Boolean, domestic: Boolean, art: (String) -> Drawable?) : LinearLayout(context) {
    private fun px(n: Int) = Design.px(context,n.toFloat())
    init {
        orientation = VERTICAL
        setPadding(px(38),px(40),px(38),px(55))
        fun line(s: String, size: Int = 34) {
            if (s.isEmpty()) return
            addView(TextView(context).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,Design.textPx(context,size.toFloat()))
                setTextColor(0x99000000.toInt()); text = s
                typeface = Fonts.typeface(context,Fonts.WEIGHT_REGULAR)
                setPadding(px(22),px(19),px(22),px(19))
            })
        }
        fun chart(points: List<Point>) {
            if (points.isEmpty()) return
            addView(View(context).apply { setBackgroundColor(0x15000000) },LayoutParams.MATCH_PARENT,px(2))
            addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false; addView(Curve(context,points,f,art))
            },LayoutParams.MATCH_PARENT,px(343))
        }
        r.days.firstOrNull()?.let { line("今天    " + sky(it.code) + "                 " + it.low?.unit(f) + " 至 " + it.high.unit(f)) }
        chart(r.hours); chart(r.days)
        r.aqi?.let { aqi ->
            line(if (domestic) "空气质量  $aqi    " + quality(aqi) else "US AQI  $aqi")
            val strip = LinearLayout(context)
            airColors.forEachIndexed { i,color ->
                strip.addView(View(context).apply { setBackgroundColor(color) }, LayoutParams(0,px(if (level(aqi)==i) 24 else 12),1f))
            }
            addView(strip,LayoutParams.MATCH_PARENT,px(26))
            line(r.particles,30); line(r.advice,30)
        }
        val details = listOfNotNull(r.feels?.let { "体感  " + it.unit(f) }, r.humidity?.let { "湿度  $it%" },
            r.pressure?.let { "气压  $it hPa" },r.wind?.let(::direction),r.speed?.let { "$it km/h" },r.uv?.let { "紫外线指数  $it" })
        details.chunked(3).forEach { line(it.joinToString("      "),32) }
        r.days.firstOrNull()?.sun?.let { line("日出  " + it.replace("|","      日落  ")) }
        line(if (domestic) "相关气象数据来自  小米天气" else "Open-Meteo · GeoNames · CAMS",25)
    }
}
class WeatherAlertActivity : WeatherActivity() {
    private val badges = linkedMapOf("森林火灾" to "00_frost_fire", "雷雨大风" to "00_thunderstorm",
        "冰冻" to "00_frozen", "寒冷" to "00_cold", "降温" to "00_cool_down", "干热风" to "00_dry_hot_air",
        "低温" to "00_low_temp", "道路冰雪" to "00_road_ice_and_snow", "台风" to "01", "暴雨" to "02",
        "暴雪" to "03", "寒潮" to "04", "大风" to "05", "沙尘暴" to "06", "高温" to "07", "干旱" to "08",
        "雷电" to "09", "冰雹" to "10", "霜冻" to "11", "大雾" to "12", "霾" to "13", "道路结冰" to "14")
    private fun badge(text: String) = "alert_" + (badges.entries.firstOrNull { text.contains(it.key) }?.value ?: "common")
    private fun severity(text: String) = "alert_level_0" + (listOf("蓝色","黄色","橙色","红色").indexOfFirst { text.contains(it) }.let { if (it < 0) 5 else it+1 })
    override fun keys(s: State) = s.page.report?.alerts.orEmpty().flatMap { listOf(badge(it.title),severity(it.title)) }.toSet()
    private val tick = Runnable { reload() }
    private var details: ScrollView? = null
    override fun onStop() { main.removeCallbacks(tick); super.onStop() }
    override fun render(s: State) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).at(0,240,1080,screen-240)
        val previousY = details?.scrollY ?: 0
        details = scroll
        scroll.addView(list)
        if (previousY > 0) scroll.post { scroll.scrollTo(0,previousY) }
        View(this).at(0,0,1080,120).setBackgroundColor(Color.WHITE)
        for (warning in s.page.report?.alerts.orEmpty()) {
            val row = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
            list.addView(row,px(1080),px(100))
            val heading = label(warning.title,38,0xff666666.toInt(),true,true).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            row.addView(heading,box(30,0,720,100))
            val x = 45 + (heading.paint.measureText(warning.title) / Design.scale(this)).toInt().coerceAtMost(720)
            picture(severity(warning.title)).at(x,28,45,45,row)
            picture(badge(warning.title),"!",size=24).at(x+10,38,25,25,row)
            label(ago(warning.pub),30,0xff999999.toInt(),true).at(817,0,233,100,row).gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
            list.addView(View(this).apply { setBackgroundColor(0xffebebeb.toInt()) },px(1080),px(2))
            list.addView(label(listOf(warning.detail,warning.defense).filter { it.isNotBlank() }.joinToString("\n\n"),40,0xff666666.toInt(),left=true).apply {
                setPadding(px(60),px(35),px(60),px(45)); setBackgroundColor(Color.WHITE)
            })
        }
        if (list.childCount == 0) finish()
        title("天气预警").addLeftIcon("widget.titlebar.back").setOnClickListener { finish() }
        main.removeCallbacks(tick); main.postDelayed(tick,60000)
    }
}
