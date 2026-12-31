package org.smartiscan.weather

import android.app.Activity
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.*
import android.os.*
import android.provider.Settings
import android.util.TypedValue
import android.view.*
import android.widget.*
import org.smartiscan.sdk.theme.ThemeManager
import org.smartiscan.sdk.weather.WeatherContract
import org.smartiscan.ui.*
import org.smartiscan.ui.widget.TipToast
import org.smartiscan.ui.widget.TitleBar
import java.util.concurrent.Executors
import kotlin.math.roundToInt

private val artwork = Executors.newSingleThreadExecutor()
abstract class WeatherActivity : Activity() {
    protected val store by lazy { WeatherStore.get(this) }
    protected val main = Handler(Looper.getMainLooper())
    protected lateinit var root: FrameLayout
    protected var state: State? = null
    protected var screen = 2280
    private val manager by lazy { ThemeManager.from(applicationContext) }
    private val images = mutableMapOf<String, Drawable.ConstantState?>()
    private val themeChanged = ThemeManager.ThemeListener { main.post { images.clear(); reload() } }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { reload() }
    }
    private var generation = 0
    protected var active = false
    protected fun px(n: Int) = Design.px(this, n.toFloat())
    protected fun box(x: Int, y: Int, w: Int, h: Int) = FrameLayout.LayoutParams(px(w),px(h)).apply {
        leftMargin = px(x); topMargin = px(y)
    }
    protected fun <T: View> T.at(x: Int, y: Int, w: Int, h: Int, parent: FrameLayout = root): T {
        parent.addView(this, box(x,y,w,h)); return this
    }
    protected fun label(s: String, size: Int = 35, color: Int = 0xff606060.toInt(), bold: Boolean = false, left: Boolean = false) = TextView(this).apply {
        text = s
        gravity = if (left) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Design.textPx(context, size.toFloat()))
        typeface = Fonts.typeface(context, if (bold) Fonts.WEIGHT_MEDIUM else Fonts.WEIGHT_REGULAR)
        setTextColor(color)
        includeFontPadding = false
    }
    protected fun rounded(color: Int, radius: Int = 25) = GradientDrawable().apply {
        setColor(color); cornerRadius = px(radius).toFloat()
    }
    protected fun img(key: String) = images[key]?.newDrawable(resources)?.mutate()
    // Weather nine-patches in the theme keep the original xxhdpi fixed spans.
    // Match R2 at 400 dpi before the usual short-side scaling.
    protected fun patch(key: String, fixedDensityScale: Boolean = false): Drawable? {
        val image = img(key) ?: return null
        if (image !is NinePatchDrawable) return image
        val factor = Design.scale(this) * 5f / 6f
        return object : DrawableWrapper(image) {
            override fun draw(canvas: Canvas) {
                val w = (bounds.width() / factor).roundToInt().coerceAtLeast(1)
                val h = (bounds.height() / factor).roundToInt().coerceAtLeast(1)
                val level = canvas.save()
                if (fixedDensityScale) canvas.clipRect(bounds)
                canvas.translate(bounds.left.toFloat(),bounds.top.toFloat())
                if (fixedDensityScale) {
                    // Resource nine-patches round their internal bounds and retain the density ratio.
                    canvas.scale(factor, factor)
                } else canvas.scale(bounds.width().toFloat()/w, bounds.height().toFloat()/h)
                image.setBounds(0,0,w,h)
                image.draw(canvas)
                canvas.restoreToCount(level)
            }
        }
    }
    protected fun addCity() {
        if ((state?.pages?.size ?: 0) >= 36) tip(LIMIT_ERROR) else open(SearchCityActivity::class.java)
    }
    protected fun picture(key: String, fallback: String = "", desc: String? = null, size: Int = 45): View {
        val art = img(key)
        return (if (art != null) ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            setImageDrawable(art)
        } else label(fallback, size)).apply { contentDescription = desc }
    }
    protected fun View.surface(backgroundImage: Drawable?) {
        background = backgroundImage
        setPadding(0,0,0,0)
    }
    protected fun title(text: String) = TitleBar(this).apply {
        setTitle(text); setBarHeight(px(120))
        setShadowVisible(true)
    }.at(0,120,1080,120)
    protected fun open(type: Class<*>) = startActivity(Intent(this, type))
    protected fun tip(text: String) = TipToast.makeText(this,text,TipToast.DURATION_SHORT,TipToast.STYLE_STANDARD).show(this)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = (windowManager.currentWindowMetrics.bounds.height() / Design.scale(this)).toInt()
        root = FrameLayout(this)
        setContentView(root)
        window.insetsController?.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
    }
    override fun onStart() {
        super.onStart()
        active = true
        dbThread.execute {
            manager.addListener(artwork, themeChanged)
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(UNIT), false, observer)
            contentResolver.registerContentObserver(WeatherContract.CURRENT_URI, false, observer)
        }
        images.clear()
        reload()
    }
    override fun onStop() {
        active = false; generation++
        dbThread.execute { manager.removeListener(themeChanged); contentResolver.unregisterContentObserver(observer) }
        super.onStop()
    }
    protected fun reload() {
        if (!active) return
        val current = ++generation
        val known = images.keys.toSet()
        dbThread.execute {
            val snapshot = store.read(this is CityListActivity)
            artwork.execute {
                val art = (keys(snapshot) - known).associateWith {
                    manager.getDrawable(if ('.' in it) it else "app.weather.$it")?.constantState
                }
                main.post {
                    if (current != generation || !active) return@post
                    images.putAll(art)
                    state = snapshot
                    root.removeAllViews()
                    root.surface(PageBackground.create(this))
                    render(snapshot)
                }
            }
        }
    }
    protected open fun keys(s: State) = emptySet<String>()
    protected abstract fun render(s: State)
}
