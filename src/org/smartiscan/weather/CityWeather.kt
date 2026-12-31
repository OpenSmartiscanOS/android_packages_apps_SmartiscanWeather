package org.smartiscan.weather

import android.Manifest.permission.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.*
import android.graphics.drawable.*
import android.location.*
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.animation.*
import android.widget.*
import org.smartiscan.ui.widget.SwitchButton
import kotlin.math.abs

private fun variant(code: Int?) = when (code) {
    1 -> "cloud"
    2 -> "overcast"
    in 3..12, 19, in 21..25 -> "rain"
    in 13..17, in 26..28 -> "snow"
    18,32,49,57,58 -> "foggy"
    29,30,31 -> "sandstorm"
    in 53..56 -> "haze"
    null -> "error"
    else -> "sunny"
}
private fun palette(s: State) = when (val v = variant(s.page.report?.code)) {
    "error","cloud" -> "sunny"
    "overcast" -> "rain"
    else -> v
}
private fun buttonKey(name: String, palette: String, pressed: Boolean): String {
    val color = when {
        name != "refresh" -> palette
        pressed -> if (palette == "rain") "foggy" else palette
        palette == "snow" || palette == "haze" -> "snow"
        else -> "sunny"
    }
    return "button_" + name + "_" + color + if (pressed) "_press" else "_normal"
}
private fun colors(v: String) = when (v) {
        "foggy" -> intArrayOf(0xfff6f8fa.toInt(),0xffedeff3.toInt())
        "rain" -> intArrayOf(0xfff4f6fa.toInt(),0xffe9ecf1.toInt())
        "haze" -> intArrayOf(0xfff6f6f7.toInt(),0xffebebed.toInt())
        "snow" -> intArrayOf(0xfff3faff.toInt(),0xffe7eefc.toInt())
        "sandstorm" -> intArrayOf(0xfffbf9f7.toInt(),0xfff8f6f2.toInt())
        else -> intArrayOf(0xfff6faff.toInt(),0xffe8eefc.toInt())
    }
private fun gradient(v: String) = GradientDrawable(GradientDrawable.Orientation.TL_BR,colors(v))

private fun knob(color: String) = "btn_unpressed_" + if (color == "sunny" || color == "sandstorm") "sunny" else "snow"

class CityWeather : WeatherActivity() {
    private val moving = mutableListOf<View>()
    private var previousColor = "sunny"
    private var changeDirection = 0
    private var dragging = false
    private var lastX = 0f
    private var speed: VelocityTracker? = null
    private val slop by lazy { ViewConfiguration.get(this).scaledPagingTouchSlop }
    private var back: android.animation.ValueAnimator? = null
    private var loading: String? = null
    private var attempted: String? = null
    private var locationRequest: CancellationSignal? = null
    private var spinner: View? = null
    private var refreshButton: View? = null
    private var spinPage: String? = null
    private var turn: android.animation.ValueAnimator? = null
    private var startX = 0f
    private var startY = 0f
    private var forecast: ScrollView? = null
    private var hours: HorizontalScrollView? = null
    private var inHourStrip = false
    private var offset = 0
    private var preceding: Page? = null
    private var precedingF = false
    private var refreshDue = Runnable { reload() }
    private var requestedLocation = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dbThread.execute { store.schedule() }
    }
    override fun onStop() {
        speed?.recycle(); speed = null
        turn?.cancel(); back?.cancel()
        root.overlay.clear()
        changeDirection = 0
        attempted = null
        main.removeCallbacks(refreshDue)
        if (locationRequest != null) { locationRequest?.cancel(); locationRequest = null; loading = null }
        super.onStop()
    }
    override fun keys(s: State): Set<String> {
        val color = palette(s)
        val k = mutableSetOf("frame_$color",knob(color),"line","weather_arrow_seleted","weather_arrow_normal","loading","weather_error_icon","bg_weather_info_" + variant(s.page.report?.code),
            "bg_forecast_$color","button_refresh_icon_$color","dot_grey","dot_highlight","alert_left_icon","alert_right_icon")
        for (name in listOf("refresh","add","list")) for (pressed in listOf(false,true)) k.add(buttonKey(name,color,pressed))
        for (u in listOf("celsuis","fahrenheit")) for (mode in listOf("focus","unfocus")) k.add(u+"_"+mode+"_"+color)
        s.page.report?.let { r ->
            r.columns.forEach { k += it.icon }
            r.future.forEach { k += forecastIcon(it.code) }
            r.particles.forEach { (pollutant,reading) -> k += pollutant.badge(reading) }
            k += "weather_today_line"
            if (r.aqi != null) k += listOf("weather_aqi_seperator", "weather_aqi_tips")
            k += listOf("anim_c","anim_f")
            for (n in (0..9).map { it.toString() } + "minus") {
                k += listOf("num_$n", "num_${n}_1", "num_${n}_2")
            }
            for (n in 1..3) k += "mohuzhong_$n"
        }
        return k
    }
    override fun render(s: State) {
        val p = s.page
        val r = p.report
        val precedingPage = preceding
        val previous = preceding?.takeIf { it.id == p.id && it.city.key == p.city.key }
        val oldF = precedingF
        preceding = p; precedingF = s.f
        main.removeCallbacks(refreshDue)
        if (r != null) main.postDelayed(refreshDue, (r.nextChange - System.currentTimeMillis()).coerceAtLeast(1L))
        val oldScroll = if (previous == null) 0 else forecast?.scrollY ?: 0
        val oldHours = if (previous == null) 0 else hours?.scrollX ?: 0
        forecast = null; hours = null
        val color = palette(s)
        back?.cancel()
        val direction = changeDirection.takeIf { precedingPage != null && precedingPage.id != p.id } ?: 0
        val outgoing = moving.toList()
        root.overlay.clear()
        moving.clear()
        val background = View(this).at(0,120,1080,screen-120)
        root.setBackgroundColor(colors(color).first())
        val oldColor = previousColor
        previousColor = color
        if (direction != 0 && oldColor != color) {
            val crossfade = TransitionDrawable(arrayOf(gradient(oldColor),gradient(color)))
            background.surface(crossfade)
            background.postDelayed({ crossfade.startTransition(400) },100)
        } else background.surface(gradient(color))
        moving += label(p.name,45,0x99000000.toInt(),true).at(36,120,1008,120).apply {
            maxLines = 1; setPadding(0,px(4),0,0)
            typeface = org.smartiscan.ui.Fonts.typeface(context,org.smartiscan.ui.Fonts.WEIGHT_BOLD)
        }
        View(this).at(36,240,1008,3).surface(img("line") ?: ColorDrawable(0x16000000))
        val track = img("frame_$color")
        val strip = img(knob(color))
        val sw = if (track != null && strip != null) {
            WeatherSwitch(this,track,strip,s.f).at(108,266,217,153)
        } else {
            SwitchButton(this).apply {
                isChecked = s.f
                FrameLayout(this@CityWeather).at(108,266,217,153).addView(this,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
            }
        }
        sw.isEnabled = r != null
        sw.contentDescription = if (s.f) "华氏度" else "摄氏度"
        sw.setOnCheckedChangeListener { _,f ->
            dbThread.execute { Settings.Secure.putInt(contentResolver,UNIT,if (f) 2 else 1) }
        }
        fun unit(f: Boolean, name: String, desc: String, symbol: String, x: Int) {
            val mode = if (s.f == f && r != null) "focus_" else "unfocus_"
            picture(name + "_" + mode + color,symbol,desc,34).at(x,271,70,143).apply {
                if (r != null) setOnClickListener { if (s.f != f) sw.performClick() }
            }
        }
        unit(false,"celsuis","摄氏度","°C",38); unit(true,"fahrenheit","华氏度","°F",325)
        fun button(name: String, desc: String, symbol: String, x: Int, action: () -> Unit) {
            val key = buttonKey(name,color,false)
            val v = picture(key,symbol,desc).at(x,283,118,118)
            if (v is ImageView) v.setImageDrawable(StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed),img(buttonKey(name,color,true)) ?: img(key))
                addState(intArrayOf(),img(key))
            })
            if (name == "refresh") refreshButton = v
            v.setOnClickListener { action() }
        }
        button("refresh","刷新","↻",706) { refresh(p,true) }
        spinner = picture("button_refresh_icon_$color").at(706,283,118,118)
        if (spinPage != p.id) turn?.cancel()
        if (loading == p.id && spinPage == null) spin(p.id)
        refreshButton?.isEnabled = spinPage == null
        button("add","添加城市","+",824) { addCity() }
        button("list","以列表形式显示","≡",942) { open(CityListActivity::class.java) }
        val top = FrameLayout(this).at(30,442,1020,517)
        top.surface(patch("bg_weather_info_" + variant(r?.code), fixedDensityScale = true) ?: rounded(0xff679cea.toInt()))
        val bottom = FrameLayout(this).at(30,1019,1020,maxOf(240,screen-1139))
        bottom.surface(patch("bg_forecast_$color", fixedDensityScale = true) ?: rounded(0x10668cd2))
        val face = FrameLayout(this).at(0,0,1020,517,top)
        moving += face
        val autoRefresh = attempted != p.id && (p.city.valid || hasLocation()) &&
            (r == null || System.currentTimeMillis() - p.fetched > 3600000)
        if (r == null && (loading == p.id || autoRefresh)) {
            picture("loading").at(470,145,80,80,face).apply { rotateForever() }
            label("加载中...",35,Color.WHITE,true).at(0,262,1020,47,face)
        } else if (r == null) {
            picture("weather_error_icon","!").at(472,157,75,75,face)
            label("获取天气数据失败",35,Color.WHITE,true).at(0,262,1020,47,face).apply {
                typeface = org.smartiscan.ui.Fonts.typeface(context,org.smartiscan.ui.Fonts.WEIGHT_BOLD)
                setPadding(0,px(4),px(2),0)
            }
            label(if (p.local && !p.city.valid) GPS_ERROR else NETWORK_ERROR,30,Color.WHITE).at(0,319,1020,41,face).setPadding(0,px(2),px(2),0)
        } else {
            val domestic = p.city.source == CN
            val old = previous?.report?.temp?.degrees(oldF)
            drawTemperature(face, r.temp.degrees(s.f), s.f, old, oldF, previous != null && previous.fetched != p.fetched)
            val summary = LinearLayout(this).at(60,278,910,48,face).apply { gravity = Gravity.CENTER_VERTICAL }
            summary.addView(label(sky(r.code),34,Color.WHITE,true))
            r.aqi?.let { value ->
                summary.addView(picture("weather_aqi_seperator","|",size=28),px(52),px(47))
                summary.addView(label(if (domestic) "空气质量 $value" else "US AQI $value",34,Color.WHITE,true))
                if (domestic) {
                    val tint = when (color) {
                        "rain", "foggy" -> 0xff7488b0
                        "haze" -> 0xff808091
                        "snow" -> 0xff699eef
                        "sandstorm" -> 0xffc8b190
                        else -> 0xff4e84e8
                    }
                    val grade = label(quality(value),20,tint.toInt(),true).apply {
                        surface(img("weather_aqi_tips") ?: rounded(Color.WHITE,10))
                        setPadding(px(10),px(3),px(10),px(3))
                    }
                    summary.addView(grade,LinearLayout.LayoutParams(-2,-2).apply { leftMargin = px(15) })
                }
            }
            if (r.alerts.isNotEmpty()) {
                picture("alert_left_icon","⚠").at(60,351,30,30,face)
                val banner = ViewFlipper(this).at(100,332,800,68,face)
                for (warning in r.alerts) banner.addView(label(warning.title,32,Color.WHITE,true,true).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (banner.childCount > 1) {
                    fun slide(from: Float, to: Float) = TranslateAnimation(0,0f,0,0f,
                        Animation.RELATIVE_TO_PARENT,from,Animation.RELATIVE_TO_PARENT,to).apply { duration = 1000 }
                    banner.inAnimation = slide(1f,0f); banner.outAnimation = slide(0f,-1f)
                    banner.flipInterval = 3500
                    banner.startFlipping()
                }
                picture("alert_right_icon","›").at(910,349,25,35,face)
                top.setOnClickListener { open(WeatherAlertActivity::class.java) }
            }
            label("更新于 " + java.time.Instant.ofEpochMilli(r.pub).atZone(java.time.ZoneId.of(r.zone)).format(clock),25,0x99ffffff.toInt(),left=true).at(60,if (r.alerts.isEmpty()) 344 else 408,910,42,face)
            val content = Forecast(this,r,s.f,previous?.report != null && s.f != oldF,domestic,::img)
            hours = content.hourStrip
            forecast = ScrollView(this).at(0,0,1020,maxOf(240,screen-1139),bottom).apply {
                isVerticalScrollBarEnabled = false
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(px(45))
                isFillViewport = true
                addView(content)
                if (oldScroll > 0 || oldHours > 0) addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(v: View, l: Int,t: Int,r: Int,b: Int,ol: Int,ot: Int,oldRight: Int,ob: Int) {
                        removeOnLayoutChangeListener(this)
                        scrollTo(0,oldScroll)
                        content.hourStrip?.scrollTo(oldHours,0)
                    }
                })
            }
        }
        forecast?.let { moving += it }
        if (direction != 0) {
            changeDirection = 0
            val distance = direction * px(120).toFloat()
            for (v in outgoing) {
                v.animate().cancel()
                val parent = v.parent as? ViewGroup
                val x = v.left + (parent?.left ?: 0)
                val y = v.top + (parent?.top ?: 0)
                parent?.removeView(v)
                root.overlay.add(v)
                v.layout(x,y,x+v.width,y+v.height)
                v.animate().translationXBy(-distance).alpha(0f).setStartDelay(0).setDuration(200)
                    .setInterpolator(AccelerateDecelerateInterpolator()).withEndAction { root.overlay.remove(v) }.start()
            }
            for (v in moving) {
                v.alpha = 0f; v.translationX = distance
                v.animate().translationX(0f).alpha(1f).setStartDelay(50).setDuration(200)
                    .setInterpolator(AccelerateDecelerateInterpolator()).start()
            }
        }
        val gap = minOf(42,1080/s.pages.size)
        val side = gap*30/42
        s.pages.forEachIndexed { i, page ->
            val x = 540 + (2*i-s.pages.size+1)*gap/2
            val marker = if (page.local) {
                if (s.index == i) "weather_arrow_seleted" else "weather_arrow_normal"
            } else if (s.index == i) "dot_highlight" else "dot_grey"
            val view = picture(marker,if (page.local) "➤" else "•",size=25)
            if (page.local && view is TextView) view.rotation = -45f
            view.at(x-side/2,screen-60-side/2,side,side).apply {
                contentDescription = page.name; setOnClickListener { dbThread.execute { store.select(page.id) } }
            }
        }
        if (p.local && !hasLocation() && !requestedLocation && previous?.id != p.id && s.pages.size > 1) {
            requestedLocation = true
            refresh(p,true)
        } else if (autoRefresh) {
            attempted = p.id
            refresh(p,false)
        } else attempted = p.id
    }
    private fun drawTemperature(top: FrameLayout, current: Int, f: Boolean, old: Int?, wasF: Boolean, refreshed: Boolean) {
        val frame = FrameLayout(this).at(55,50,925,188,top)
        frame.contentDescription = current.toString() + if (f) "°F" else "°C"
        val rowHeight = px(188)
        fun digits(value: Int, phase: Int = 0, unit: Boolean = false): FrameLayout {
            val row = FrameLayout(this)
            if (img("num_0") == null) {
                label(value.toString() + when { !unit -> ""; f -> "°F"; else -> "°C" },158,Color.WHITE,left=true)
                    .at(0,0,925,188,row)
                return row
            }
            var x = 0
            for (ch in value.toString()) {
                val width = if (ch == '-') 55 else 90
                val key = if (ch == '-') "num_minus" else "num_$ch"
                val blurred = key + "_" + phase
                picture(if (phase > 0 && img(blurred) != null) blurred else key).at(x,0,width,188,row)
                x += width-5
            }
            if (unit) picture(if (f) "anim_f" else "anim_c").at(x,0,90,188,row)
            return row
        }
        val target = digits(current,unit=true).at(0,0,925,188,frame)
        if (old != null && abs(current - old) >= 2) {
            val strip = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val changingUnit = f != wasF
            val down = changingUnit && !f
            val first = if (down) current else old
            val last = if (down) old else current
            val step = if (first < last) 1 else -1
            val count = abs(last-first)
            val middle = listOf(first+2*step,last-2*step).map { abs(it).toString().length }
            var travel = -rowHeight
            fun append(view: View, height: Int = rowHeight) {
                strip.addView(view,px(925),height)
                travel += height
            }
            if (changingUnit && count >= 6 && middle.all { img("mohuzhong_$it") != null }) {
                for (i in 0..2) append(digits(first+i*step,i))
                for (n in middle) {
                    val row = FrameLayout(this)
                    picture("mohuzhong_$n").at(0,0,n*85+5,1438,row)
                    append(row,px(1438))
                }
                for (i in 2 downTo 0) append(digits(last-i*step,i))
            } else {
                for (i in 0..count) {
                    val phase = if (changingUnit) minOf(i,count-i,2) else 0
                    append(digits(first+i*step,phase))
                }
            }
            target.visibility = View.INVISIBLE
            frame.addView(strip,px(925),rowHeight+travel)
            val offset = -travel.toFloat()
            strip.translationY = if (down) offset else 0f
            strip.animate().translationY(if (down) 0f else offset).setDuration(1400)
                .setInterpolator(OvershootInterpolator(.5f)).withEndAction {
                    frame.removeView(strip)
                    target.visibility = View.VISIBLE
                    if (changingUnit && target.childCount > 1) target.getChildAt(target.childCount-1).apply {
                        alpha = 0f
                        animate().alpha(1f).setDuration(300).setInterpolator(DecelerateInterpolator()).start()
                    }
                }.start()
        } else if (old == current && refreshed) {
            val d = px(13).toFloat()
            fun move(y: Float, ms: Long) = android.animation.ObjectAnimator.ofFloat(frame,View.TRANSLATION_Y,y).setDuration(ms)
            android.animation.AnimatorSet().apply {
                startDelay = 70
                playSequentially(move(-d,125),move(d,250),move(0f,250).apply { interpolator = DecelerateInterpolator() })
                start()
            }
        }
    }
    private fun moveContent(x: Float) {
        for (v in moving) {
            v.translationX = x
            v.alpha = (1f - abs(x) / px(300)).coerceAtLeast(0f)
        }
    }

    private fun settlePage(s: State, velocity: Float, cancelled: Boolean) {
        val x = moving.firstOrNull()?.translationX ?: return
        val step = if (x < 0f) 1 else -1
        val next = s.pages.getOrNull(s.index + step)
        if (!cancelled && next != null && abs(x) > px(150)) {
            changeDirection = step
            dbThread.execute { store.select(next.id) }
            return
        }
        val width = root.width.coerceAtLeast(1)
        val ratio = (abs(x) / width).coerceAtMost(1f)
        val distance = width / 2 * (1 + kotlin.math.sin((ratio - .5f) * .15 * Math.PI))
        val ms = if (velocity == 0f) (100 * (1 + ratio)).toLong()
            else 4 * Math.round(1000 * distance / abs(velocity))
        back = android.animation.ValueAnimator.ofFloat(x,0f).apply {
            duration = ms.coerceIn(1L,600L)
            interpolator = android.animation.TimeInterpolator { t -> val u = t-1; 1 + u*u*u*u*u }
            addUpdateListener { moveContent(it.animatedValue as Float) }
            start()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val s = state ?: return super.dispatchTouchEvent(event)
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            startX = event.x; startY = event.y; offset = forecast?.scrollY ?: 0
            val area = Rect()
            inHourStrip = hours?.getGlobalVisibleRect(area) == true && area.contains(startX.toInt(),startY.toInt())
            speed?.recycle(); speed = VelocityTracker.obtain()
            dragging = false
        }
        speed?.addMovement(event)
        val dx = event.x-startX; val dy = event.y-startY
        if (action == MotionEvent.ACTION_MOVE && !inHourStrip && startY > px(420) && changeDirection == 0) {
            if (!dragging && abs(dx) > slop && abs(dx) > abs(dy)*2) {
                dragging = true
                back?.cancel()
                moving.forEach { it.animate().cancel() }
                lastX = startX + if (dx > 0) slop else -slop
                val cancel = MotionEvent.obtain(event).apply { this.action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel); cancel.recycle()
            }
            if (dragging) {
                val delta = event.x - lastX
                lastX = event.x
                val x = moving.first().translationX
                val dest = x + delta
                val edge = if (dest > 0) s.index == 0 else s.index == s.pages.lastIndex
                val resistance = if (edge && dest * delta > 0) 1 + 12 * abs(dest) / root.width else 1f
                moveContent(x + delta / resistance)
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            speed?.computeCurrentVelocity(1000,ViewConfiguration.get(this).scaledMaximumFlingVelocity.toFloat())
            val vx = speed?.xVelocity ?: 0f
            speed?.recycle(); speed = null
            if (dragging) {
                dragging = false
                settlePage(s,vx,action == MotionEvent.ACTION_CANCEL)
                return true
            }
            if (action == MotionEvent.ACTION_UP && startY > px(420) && dy > px(205) && dy > abs(dx)*1.5 && offset == 0) {
                val cancel = MotionEvent.obtain(event).apply { this.action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel); cancel.recycle()
                refresh(s.page,true)
                return true
            }
        }
        return dragging || super.dispatchTouchEvent(event)
    }
    // A short or failed request still completes its current turn (CircleAnimButton).
    private fun spin(id: String) {
        spinPage = id
        refreshButton?.isEnabled = false
        turn = android.animation.ValueAnimator.ofFloat(0f,360f).apply {
            duration = 1000
            repeatCount = 100
            interpolator = LinearInterpolator()
            addUpdateListener { spinner?.rotation = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationRepeat(animation: android.animation.Animator) {
                    if (loading != id) animation.end()
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    spinPage = null
                    spinner?.rotation = 0f
                    refreshButton?.isEnabled = true
                }
            })
            start()
        }
    }
    private fun View.rotateForever() {
        startAnimation(RotateAnimation(0f,360f,Animation.RELATIVE_TO_SELF,.5f,Animation.RELATIVE_TO_SELF,.5f).apply {
            duration = 1000; repeatCount = Animation.INFINITE; interpolator = LinearInterpolator()
        })
    }
    private fun hasLocation() = checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED
    private fun refresh(p: Page, manual: Boolean) {
        if (loading != null || spinPage == p.id) return
        if (p.local && !hasLocation() && manual) {
            requestPermissions(arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION),48); return
        }
        loading = p.id; spin(p.id)
        if (manual && p.report == null) reload()
        fun load(location: Location?) {
            network.execute {
                val city = if (location == null) p.city else runCatching { resolve(location) }.getOrNull()
                val ok = city != null && store.refresh(p,city,manual)
                main.post {
                    loading = null
                    if (active && !ok && manual) tip(if (p.local && (city?.valid != true)) GPS_ERROR else NETWORK_ERROR)
                    if (active && state?.page?.id != p.id) { attempted = null; reload() }
                    else if (active && !ok && p.report == null) reload()
                }
            }
        }
        if (!p.local || !hasLocation()) { load(null); return }
        val lm = getSystemService(LocationManager::class.java)!!
        val provider = listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER,LocationManager.FUSED_PROVIDER)
            .firstOrNull { lm.isProviderEnabled(it) && (it != LocationManager.GPS_PROVIDER || checkSelfPermission(ACCESS_FINE_LOCATION)==PERMISSION_GRANTED) }
        if (provider == null) { load(null); return }
        val signal = CancellationSignal(); locationRequest = signal
        fun complete(point: Location?) {
            if (locationRequest !== signal) return
            locationRequest = null; signal.cancel(); load(point)
        }
        try {
            lm.getCurrentLocation(provider,signal,mainExecutor) { complete(it) }
            main.postDelayed({ complete(null) },12000)
        } catch (_: SecurityException) { complete(null) }
    }
    @Suppress("DEPRECATION")
    private fun resolve(loc: Location): City? {
        val lat = loc.latitude; val lon = loc.longitude
        if (lat in 3.0..54.0 && lon in 73.0..136.0) WeatherApi.locate(lat,lon)?.let { return it }
        if (!Geocoder.isPresent()) return null
        val name = Geocoder(this).getFromLocation(lat,lon,1)?.firstOrNull()?.locality ?: return null
        return WeatherApi.findGlobal(name).minByOrNull { abs(it.lat-lat)+abs(it.lon-lon) }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if (requestCode == 48 && hasLocation()) state?.page?.let { refresh(it,true) }
        else tip(GPS_ERROR)
    }
}
