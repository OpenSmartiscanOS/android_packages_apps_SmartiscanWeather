package org.smartiscan.weather

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.CompoundButton
import org.smartiscan.ui.Design
import kotlin.math.abs
import kotlin.math.roundToInt

// The R2 weather knob is a wide strip, clipped by the 217 px track.
internal class WeatherSwitch(context: Context, private val track: Drawable, private val strip: Drawable,
                             initial: Boolean) : CompoundButton(context) {
    private val travel = Design.px(context, 98f)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var down = 0f
    private var origin = 0f
    private var drag = false
    private var slide: ValueAnimator? = null
    private var position = if (initial) 1f else 0f

    init {
        background = null
        buttonDrawable = null
        isChecked = initial
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        val margin = Design.px(context, 5f)
        val offset = ((position - 1) * travel).roundToInt()
        track.setBounds(0, margin, width, height - margin)
        strip.setBounds(offset, margin, offset + width + travel, height - margin)
        track.draw(canvas)
        strip.draw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                slide?.cancel()
                down = event.x
                origin = position
                drag = false
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - down) > slop) drag = true
                if (drag) {
                    position = (origin + (event.x - down) / travel).coerceIn(0f, 1f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> if (!drag || (position > .5f) != isChecked) performClick() else settle()
            MotionEvent.ACTION_CANCEL -> settle()
        }
        return true
    }

    override fun toggle() {
        super.toggle()
        settle()
    }

    private fun settle() {
        slide?.cancel()
        val end = if (isChecked) 1f else 0f
        slide = ValueAnimator.ofFloat(position,end).apply {
            duration = (abs(position - end) * 98000 / 875).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { position = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        slide?.cancel()
        super.onDetachedFromWindow()
    }
}
