package org.smartiscan.weather

import android.graphics.Color
import android.graphics.drawable.StateListDrawable
import android.text.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.smartiscan.contacts.common.Pinyin
import org.smartiscan.ui.widget.TextField
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val LIMIT_ERROR = "超过添加城市的上限，你需要删除一个已有城市才能添加新的城市"

private val hot = "北京 天津 上海 广州 重庆 南京 杭州 福州 长沙 武汉 海口 成都 西安 厦门 苏州".split(' ').zip(
    "101010100 101030100 101020100 101280101 101040100 101190101 101210101 101230101 101250101 101200101 101310101 101270101 101110101 101230201 101190401".split(' ')
).map { (name,id) -> City("weathercn:$id",name) }

class SearchCityActivity : WeatherActivity() {
    private var query = ""
    private var serial = 0
    private lateinit var content: LinearLayout
    private var requests = mutableListOf<java.util.concurrent.Future<*>>()
    private val search = Runnable { search(query) }
    override fun keys(s: State) = setOf("bg_location_city_item_default","bg_hot_city_item_default",
        "bg_location_city_item_press","bg_hot_city_item_press","app.search.search_bar_left_icon",
        "bg_location_city_item_selected","bg_hot_city_item_selected","widget.titlebar.shadow",
        "app.search.standard_icon_cancel","app.search.standard_icon_cancel_pressed")
    override fun render(s: State) {
        View(this).at(0,0,1080,240).apply { setBackgroundColor(Color.WHITE) }
        val header = FrameLayout(this).at(0,120,1080,120)
        val searchSurface = FrameLayout(this).at(15,21,945,78,header).apply {
            surface(rounded(0xfff5f5f5.toInt(),39).apply { setStroke(px(2),0xffededed.toInt()) })
        }
        val field = TextField(this).at(90,15,855,47,searchSurface).apply {
            hint = "输入城市和地区"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(64))
            setText(query); setSelection(query.length)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun afterTextChanged(s: Editable?) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    query = s.toString().trim(); update()
                }
            })
        }
        field.surface(null)
        field.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,org.smartiscan.ui.Design.textPx(this,35f))
        // Match the A11 text baseline within the 47 design-pixel editor.
        field.setPadding(0,px(3),px(12),0)
        field.setHintTextColor(0xffd0d0d0.toInt())
        fun focusEditor() {
            field.requestFocus()
            field.post { getSystemService(InputMethodManager::class.java)?.showSoftInput(field,0) }
        }
        searchSurface.setOnClickListener { focusEditor() }
        picture("app.search.search_bar_left_icon","⌕").at(30,22,60,75,header)
        picture("app.search.standard_icon_cancel","×",size=60).at(975,15,90,90,header).apply {
            if (this is ImageView) setImageDrawable(StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed),img("app.search.standard_icon_cancel_pressed"))
                addState(intArrayOf(),img("app.search.standard_icon_cancel"))
            })
            contentDescription = "取消"; setOnClickListener { finish() }
        }
        val scroll = ScrollView(this).at(0,240,1080,screen-240)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(0,0,0,insets.getInsets(WindowInsets.Type.ime()).bottom); insets
        }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        View(this).at(0,240,1080,38).surface(img("widget.titlebar.shadow"))
        update()
        focusEditor()
    }
    private fun add(city: City) {
        dbThread.execute {
            val ok = store.add(city)
            main.post { if (ok) finish() else tip(LIMIT_ERROR) }
        }
    }
    private fun update() {
        requests.forEach { it.cancel(true) }; requests.clear()
        serial++; main.removeCallbacks(search); content.removeAllViews()
        if (query.isNotEmpty()) { main.postDelayed(search, 250); return }
        val grid = FrameLayout(this)
        content.addView(grid,px(1080),px(502))
        label("热门城市",35,0xffa8a8a8.toInt(),true).at(60,60,140,47,grid).apply {
            setPadding(0,px(4),0,0)
            typeface = org.smartiscan.ui.Fonts.typeface(context,org.smartiscan.ui.Fonts.WEIGHT_BOLD)
        }
        fun cell(city: City, x: Int, y: Int, w: Int, local: Boolean) {
            val prefix = if (local) "bg_location_city_item_" else "bg_hot_city_item_"
            val added = city.valid && state?.pages?.any { it.city.key == city.key } == true
            label(if (local) "    " + city.name.ifEmpty { "定位" } else city.name,33,
                if (added) 0x4d000000 else 0x99000000.toInt(),true).at(x,y,w,95,grid).apply {
                val normal = patch(prefix + "default")
                surface(if (normal == null) android.graphics.drawable.InsetDrawable(rounded(Color.WHITE,37),px(10))
                    else StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_selected), patch(prefix + "selected") ?: normal)
                        addState(intArrayOf(android.R.attr.state_pressed), patch(prefix + "press") ?: normal)
                        addState(intArrayOf(),normal)
                    })
                setPadding(if (local) 0 else px(2),px(2),0,0)
                typeface = org.smartiscan.ui.Fonts.typeface(context,org.smartiscan.ui.Fonts.WEIGHT_BOLD)
                isSelected = added
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setOnClickListener { if (added) tip("城市已添加") else add(city) }
            }
        }
        val location = state?.pages?.firstOrNull { it.local }?.city ?: City("", "")
        cell(location,35,122,201,true)
        hot.forEachIndexed { i,c -> cell(c,35+i%6*167,217+i/6*95,167,false) }
    }
    private fun search(q: String) {
        if (q.isBlank()) return
        val token = serial
        val matches = linkedMapOf<String,City>()
        var finished = 0
        var errors = 0
        val known = hot + state.orEmptyCities()
        fun submit(block: () -> List<City>) {
            requests += network.submit {
                val result = runCatching(block)
                main.post {
                    if (token != serial || !active) return@post
                    finished++
                    if (result.isFailure) errors++
                    result.getOrNull()?.forEach { matches.putIfAbsent(it.key,it) }
                    content.removeAllViews()
                    matches.values.sortedBy { it.source != CN }.forEach { city ->
                        val row = label(city.name + "    " + city.region,36,left=true).apply {
                            setBackgroundColor(Color.WHITE); setPadding(px(60),0,px(30),0)
                            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                            setOnClickListener { add(city) }
                        }
                        content.addView(row,px(1080),px(140))
                    }
                    if (matches.isEmpty() && finished == 3) content.addView(label(if (errors == 2) "无法获取数据\n请连接网络后刷新重试" else "无搜索结果\n请重新输入搜索内容"),px(1080),px(160))
                }
            }
        }
        submit { known.filter { it.name.contains(q,true) || Pinyin.full(it.name).contains(q,true) || Pinyin.initials(it.name).startsWith(q,true) } }
        submit { WeatherApi.findCn(q) }
        submit { WeatherApi.findGlobal(q) }
    }
    private fun State?.orEmptyCities() = this?.pages.orEmpty().map { it.city }.filter { it.valid }
    override fun onStop() { serial++; main.removeCallbacks(search); super.onStop() }
}

class CityListActivity : WeatherActivity() {
    override fun keys(s: State) = setOf("remove_normal","remove_pressed","list_icon_move","list_icon_move_disable")
    override fun render(s: State) {
        View(this).at(0,0,1080,120).setBackgroundColor(Color.WHITE)
        val scroll = ScrollView(this).at(0,240,1080,screen-345)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        for ((i,p) in s.pages.withIndex()) {
            val row = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
            list.addView(row,px(1080),px(147))
            if (i == 0) View(this).at(0,0,1080,2,row).setBackgroundColor(0xfff2f2f2.toInt())
            View(this).at(0,145,1080,2,row).setBackgroundColor(0xfff2f2f2.toInt())
            fun remove() {
                if (s.pages.size <= 1) { tip("请至少保留一个城市"); return }
                dbThread.execute { store.arrange(p.id,null) }
            }
            picture("remove_normal","⊖","删除城市").at(30,28,90,90,row).apply {
                if (this is ImageView) setImageDrawable(StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed),img("remove_pressed") ?: img("remove_normal"))
                    addState(intArrayOf(),img("remove_normal"))
                })
                setOnClickListener { remove() }
            }
            val unit = if (s.f) "°F" else "°C"
            val r = p.report
            val t = r?.temp?.unit(s.f) ?: "--$unit"
            val today = r?.today
            val name = (if (p.local && p.city.valid) "➤ " else "") + p.city.name
            label("$name  $t",45,0xff333333.toInt(),left=true).at(150,17,810,61,row).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0,px(4),0,0) }
            label((r?.let { sky(it.code) } ?: "--") + " " + (today?.low?.unit(s.f) ?: "--$unit") + " 至 " +
                (today?.high?.unit(s.f) ?: "--$unit"),34,0x62000000,left=true).at(150,83,810,46,row).setPadding(0,px(2),0,0)
            val drag = picture(if (p.local) "list_icon_move_disable" else "list_icon_move","≡","拖动排序").at(971,0,109,147,row)
            row.setOnClickListener { dbThread.execute { store.select(p.id); main.post { finish() } } }
            var x = 0f; var y = 0f; var initial = 0
            row.setOnTouchListener { _,e ->
                if (e.action == MotionEvent.ACTION_DOWN) { x = e.rawX; y = e.rawY }
                val dx = e.rawX-x
                if (e.action == MotionEvent.ACTION_MOVE && abs(dx)>px(20) && abs(dx)>abs(e.rawY-y)) {
                    row.parent.requestDisallowInterceptTouchEvent(true); row.translationX = dx
                }
                val swiped = abs(row.translationX)>0
                if (e.action == MotionEvent.ACTION_UP || e.action == MotionEvent.ACTION_CANCEL) {
                    if (swiped && e.action == MotionEvent.ACTION_UP && abs(dx)>px(260)) remove()
                    row.animate().translationX(0f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
                    if (swiped) { row.isPressed = false; row.cancelPendingInputEvents() }
                }
                swiped
            }
            if (!p.local) drag.setOnTouchListener { _,e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        row.parent.requestDisallowInterceptTouchEvent(true); row.translationZ = px(10).toFloat()
                        y = e.rawY; initial = scroll.scrollY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (e.rawY < px(320)) scroll.scrollBy(0,-px(35))
                        if (e.rawY > px(screen-220)) scroll.scrollBy(0,px(35))
                        row.translationY = e.rawY-y+scroll.scrollY-initial
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val target = i + (row.translationY / px(147)).roundToInt()
                        row.translationZ = 0f
                        row.animate().translationY(0f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
                        if (target != i && e.action == MotionEvent.ACTION_UP) dbThread.execute { store.arrange(p.id,target) }
                    }
                }; true
            }
        }
        title("城市列表").apply {
            addLeftIcon("app.contacts.title.add").apply {
                contentDescription = "添加城市"; setOnClickListener { addCity() }
            }
            addRightIcon("widget.titlebar.complete").apply { contentDescription = "完成"; setOnClickListener { finish() } }
        }
        val attribution = if (s.pages.any { it.city.valid && it.city.source == GLOBAL }) "小米天气 · Open-Meteo / GeoNames / CAMS" else "小米天气"
        if (attribution == "小米天气") {
            label("相关气象数据来自",25,0x4c000000).at(372,screen-83,200,34).setPadding(0,px(4),0,0)
            label(attribution,30,0x4c000000,true).at(587,screen-86,120,41).setPadding(0,px(4),0,0)
        } else label("相关气象数据来自  $attribution",25,0xff999999.toInt()).at(0,screen-86,1080,41)
    }
}
