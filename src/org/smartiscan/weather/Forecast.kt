package org.smartiscan.weather

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.TranslateAnimation
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.smartiscan.ui.Design
import org.smartiscan.ui.Fonts

private const val DARK = 0x9a000000.toInt()
private const val LIGHT = 0x4c000000
private val airColors = intArrayOf(0xff60bd77.toInt(), 0xffe3be44.toInt(), 0xfff18b46.toInt(),
    0xffe35955.toInt(), 0xff95548c.toInt(), 0xff803444.toInt())

class Forecast(context: Context, report: Report, private val fahrenheit: Boolean,
               private val animateUnit: Boolean, domestic: Boolean,
               private val art: (String) -> Drawable?) : LinearLayout(context) {
    val hourStrip: HorizontalScrollView?

    private fun px(n: Number) = Design.px(context, n.toFloat())
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    private fun text(value: String, size: Float = 33.75f, color: Int = DARK, align: Int = Gravity.START,
                     bold: Boolean = true) = TextView(context).apply {
        text = value
        gravity = align or Gravity.CENTER_VERTICAL
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Design.textPx(context, size))
        setTextColor(color)
        typeface = Fonts.typeface(context, if (bold) Fonts.WEIGHT_BOLD else Fonts.WEIGHT_REGULAR)
    }
    private fun line(top: Int = 0, bottom: Int = 0) {
        addView(View(context).apply { setBackgroundColor(0x0f000000) }, LayoutParams(-1,px(2)).apply {
            setMargins(px(60),px(top),px(60),px(bottom))
        })
    }
    private fun icon(key: String, description: String, fallback: String = description): View {
        val image = art(key) ?: return text(fallback, 22f, LIGHT, Gravity.CENTER)
        return ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(image)
            contentDescription = description
        }
    }
    private fun temperature(celsius: Int?, size: Float, align: Int, suffix: Boolean = false): View {
        fun label(f: Boolean) = text(celsius?.let { if (suffix) it.unit(f) else it.degrees(f).toString() + "°" }.orEmpty(),
            size, LIGHT, align)
        val target = label(fahrenheit)
        if (celsius == null || !animateUnit) return target
        return FrameLayout(context).apply {
            val old = label(!fahrenheit)
            addView(old, FrameLayout.LayoutParams(-1,-1))
            addView(target, FrameLayout.LayoutParams(-1,-1))
            // Relative to the temperature cell, matching the two directions of the unit switch.
            val direction = if (fahrenheit) 1f else -1f
            fun slide(from: Float, to: Float) = TranslateAnimation(0,0f,0,0f,
                TranslateAnimation.RELATIVE_TO_PARENT,from,TranslateAnimation.RELATIVE_TO_PARENT,to).apply {
                duration = 400
            }
            old.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            old.startAnimation(slide(0f,-direction).apply {
                setAnimationListener(object : android.view.animation.Animation.AnimationListener {
                    override fun onAnimationStart(animation: android.view.animation.Animation?) = Unit
                    override fun onAnimationRepeat(animation: android.view.animation.Animation?) = Unit
                    override fun onAnimationEnd(animation: android.view.animation.Animation?) { post { removeView(old) } }
                })
            })
            target.startAnimation(slide(direction,0f))
        }
    }

    init {
        orientation = VERTICAL
        clipChildren = false
        val header = row()
        addView(header, LayoutParams(-1,-2).apply { setMargins(px(60),px(67.5),px(60),0) })
        val today = text(report.date.format(weekday) + "今天")
        val marker = art("weather_today_line")
        if (marker == null) today.text = report.date.format(weekday) + " ｜ 今天"
        val heading = row()
        if (marker == null) heading.addView(today) else {
            heading.addView(text(report.date.format(weekday)))
            heading.addView(text("今天").apply { setCompoundDrawablesWithIntrinsicBounds(marker,null,null,null) })
        }
        header.addView(heading, LayoutParams(0,-2,3f))
        header.addView(View(context), LayoutParams(0,1,1f))
        header.addView(temperature(report.today?.low,33.75f,Gravity.END), LayoutParams(0,-1,1f))
        header.addView(temperature(report.today?.high,33.75f,Gravity.END), LayoutParams(0,-1,1f))

        hourStrip = report.columns.takeIf { it.isNotEmpty() }?.let { columns ->
            line(top = 38)
            val strip = row().apply { setPadding(px(37),0,px(37),0); clipToPadding = false }
            for (hour in columns) {
                val cell = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER }
                cell.addView(text(hour.at.format(clock),30f,LIGHT,Gravity.CENTER), -1,px(50))
                cell.addView(icon(hour.icon,hour.description),px(75),px(120))
                cell.addView(if (hour.temp == null) text(hour.description,30f,LIGHT,Gravity.CENTER)
                    else temperature(hour.temp,30f,Gravity.CENTER), -1,px(44))
                strip.addView(cell, px(120), -1)
            }
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                isHorizontalFadingEdgeEnabled = true
                setFadingEdgeLength(px(45))
                // Ensure the cells receive the full height even when their natural height is smaller.
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_ALWAYS
                addView(strip, FrameLayout.LayoutParams(-2,-1))
                this@Forecast.addView(this, LayoutParams(-1,px(270)))
                line(bottom = 38)
            }
        }

        if (hourStrip == null && report.future.isNotEmpty()) line(top = 38, bottom = 38)
        for (day in report.future) {
            val dayRow = row()
            dayRow.addView(text(day.date.format(dayLabel)), LayoutParams(0,-1,3f))
            dayRow.addView(icon(forecastIcon(day.code),sky(day.code)), LayoutParams(0,px(120),1f))
            dayRow.addView(temperature(day.low,33.75f,Gravity.END), LayoutParams(0,-1,1f))
            dayRow.addView(temperature(day.high,33.75f,Gravity.END), LayoutParams(0,-1,1f))
            addView(dayRow, LayoutParams(-1,px(90)).apply { setMargins(px(60),0,px(60),0) })
        }

        line(top = 30, bottom = 30)
        val wind = report.wind?.let(::direction) ?: "风速"
        var hasDetails = false
        fun detail(left: Pair<String, View>?, right: Pair<String, View>?) {
            if (left == null && right == null) return
            val group = row()
            for (item in listOf(left,right)) {
                val cell = row().apply { setPadding(px(60),0,px(60),0) }
                if (item != null) {
                    cell.addView(text(item.first).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LayoutParams(0,-1,1f))
                    item.second.minimumWidth = px(140)
                    cell.addView(item.second, LayoutParams(if (item.second is TextView) -2 else px(140),-1))
                }
                group.addView(cell, LayoutParams(0,-1,1f))
            }
            addView(group,-1,px(90))
            hasDetails = true
        }
        fun value(label: String, value: String?) = value?.let { label to text(it,color = LIGHT,align = Gravity.END).apply { maxLines = 1 } }
        detail(value("相对湿度",report.humidity?.let { "$it%" }),value(wind,report.speed?.let { "$it km/h" }))
        detail(report.feels?.let { "体感温度" to temperature(it,33.75f,Gravity.END,true) },null)
        detail(value("紫外线辐射",report.uv?.toString()),null)
        detail(value("气压",report.pressure?.let { "$it hPa" }),null)
        val sun = report.today?.sun?.split('|')
        detail(value("日出",sun?.getOrNull(0)),value("日落",sun?.getOrNull(1)))

        if (domestic && report.particles.isNotEmpty()) {
            if (hasDetails) line(top = 30,bottom = 30)
            for (pair in Pollutant.values().asList().chunked(2)) {
                if (pair.none { it in report.particles }) continue
                val group = row()
                for (item in pair) {
                    val cell = row().apply { setPadding(px(35),0,px(60),0) }
                    report.particles[item]?.let { reading ->
                        cell.addView(icon(item.badge(reading),item.label,""),px(67.5),px(90))
                        cell.addView(text(item.label),LayoutParams(0,-1,1f))
                        val formatted = java.math.BigDecimal.valueOf(reading).stripTrailingZeros().toPlainString()
                        cell.addView(text(formatted,color = LIGHT,align = Gravity.END))
                    }
                    group.addView(cell, LayoutParams(0,-1,1f))
                }
                addView(group,-1,px(90))
            }
        }
        report.aqi?.let { aqi ->
            line(top = 30,bottom = 30)
            fun note(value: String, size: Float) {
                addView(text(value,size).apply { setPadding(0,px(10),0,px(10)) },
                    LayoutParams(-1,-2).apply { setMargins(px(60),0,px(60),0) })
            }
            note(if (domestic) "空气质量  $aqi    " + quality(aqi) else "US AQI  $aqi",33.75f)
            if (domestic) {
                val bar = row()
                airColors.forEachIndexed { i, color ->
                    bar.addView(View(context).apply { setBackgroundColor(color) },LayoutParams(0,px(if (level(aqi)==i) 24 else 12),1f))
                }
                addView(bar,LayoutParams(-1,px(38)).apply { setMargins(px(60),0,px(60),0) })
                if (report.advice.isNotBlank()) note(report.advice,30f)
            }
        }
        line(top = 30)
        val source = row().apply { gravity = Gravity.CENTER }
        source.addView(text("相关气象数据来自",25f,LIGHT,bold = false))
        source.addView(text(if (domestic) "小米天气" else "Open-Meteo · GeoNames · CAMS",30f,LIGHT),
            LayoutParams(-2,-2).apply { leftMargin = px(15) })
        addView(source, LayoutParams(-1,-2).apply { setMargins(0,px(52.5),0,px(52.5)) })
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
        main.removeCallbacks(tick)
        s.page.report?.let { main.postDelayed(tick, (it.nextChange - System.currentTimeMillis()).coerceIn(1L, 60000L)) }
    }
}
