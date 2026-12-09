package dev.lex.remote

import android.content.Context
import android.graphics.*
import android.view.*
import kotlin.math.*

class PadView(context: Context, private val model: RemoteModel) : View(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private var startX = 0f; private var startY = 0f
    private var lastX = 0f; private var lastY = 0f
    private var fractionX = 0f; private var fractionY = 0f
    private var centerY = 0f; private var wheel = 0f
    private var moved = false; private var multi = false; private var drag = false
    private var twoMoved = false; private var twoX = 0f; private var twoY = 0f
    private var pressed = false
    private val hold = Runnable {
        if (pressed && !moved && !multi) {
            drag = true; model.command("button", "button", "left", "down", true)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); invalidate()
        }
    }
    init { contentDescription = "Remote touchpad"; isClickable = true }
    override fun onDraw(c: Canvas) {
        c.drawColor(Color.rgb(29, 49, 46))
        ink.color = Color.rgb(65, 88, 81); val spacing = 18 * density
        var y = height / 2 % spacing
        while (y < height) {
            var x = width / 2 % spacing
            while (x < width) { c.drawCircle(x, y, density, ink); x += spacing }
            y += spacing
        }
        ink.color = if (drag) Color.rgb(174, 241, 193) else Color.rgb(119, 154, 137)
        ink.strokeWidth = 1.5f * density
        val cx = width / 2f; val cy = height / 2f
        c.drawLine(cx - 7*density, cy, cx + 7*density, cy, ink)
        c.drawLine(cx, cy - 7*density, cx, cy + 7*density, ink)
    }
    private fun end() {
        pressed = false; removeCallbacks(hold)
        if (drag) { model.command("button", "button", "left", "down", false); drag = false; invalidate() }
    }
    override fun onDetachedFromWindow() { end(); super.onDetachedFromWindow() }
    override fun performClick(): Boolean { super.performClick(); model.command("click", "button", "left"); return true }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                startX = e.x; lastX = e.x; startY = e.y; lastY = e.y
                moved = false; multi = false; twoMoved = false; pressed = true
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                end(); multi = true
                if (e.pointerCount == 2) {
                    twoX = (e.getX(0) + e.getX(1)) / 2; twoY = (e.getY(0) + e.getY(1)) / 2
                    centerY = twoY; wheel = 0f
                } else twoMoved = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) {
                    val x = (e.getX(0) + e.getX(1)) / 2; val y = (e.getY(0) + e.getY(1)) / 2
                    if (hypot(x-twoX, y-twoY) > slop) twoMoved = true
                    wheel += (y-centerY) / (24 * density)
                    centerY = y
                    val ticks = wheel.toInt()
                    if (ticks != 0) { model.command("scroll", "y", ticks * 120); wheel -= ticks }
                } else if (!multi) {
                    if (!moved && hypot(e.x-startX, e.y-startY) > slop) { moved = true; removeCallbacks(hold) }
                    if (moved || drag) {
                        val gain = model.sensitivity.value / density
                        fractionX += (e.x-lastX)*gain; fractionY += (e.y-lastY)*gain
                        val x = fractionX.toInt(); val y = fractionY.toInt()
                        if (x != 0 || y != 0) model.command("move", "x", x, "y", y)
                        fractionX -= x; fractionY -= y; lastX = e.x; lastY = e.y
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (multi) { if (!twoMoved && e.eventTime-e.downTime < 400) model.command("click", "button", "right") }
                else if (!moved && !drag) performClick()
                end(); parent.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> end()
        }
        return true
    }
}

class MonitorView(context: Context, private val model: RemoteModel) : View(context) {
    private var frame: ScreenImage? = null
    private var tap: PointF? = null
    private var scale = 1f; private var panX = 0f; private var panY = 0f
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    fun display(next: ScreenImage?) {
        if (next?.index != frame?.index) { scale = 1f; panX = 0f; panY = 0f }
        frame = next; invalidate()
    }
    private fun rect(): RectF {
        val bmp = frame?.image ?: return RectF()
        val factor = min(width.toFloat()/bmp.width, height.toFloat()/bmp.height) * scale
        val w = bmp.width*factor; val h = bmp.height*factor
        val mx = max(0f, (w-width)/2); val my = max(0f, (h-height)/2)
        panX = panX.coerceIn(-mx, mx); panY = panY.coerceIn(-my, my)
        val left = (width-w)/2+panX; val top = (height-h)/2+panY
        return RectF(left, top, left+w, top+h)
    }
    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val old = scale; scale = (old * d.scaleFactor).coerceIn(1f, 6f)
            panX = d.focusX-width/2 - (d.focusX-width/2-panX)*scale/old
            panY = d.focusY-height/2 - (d.focusY-height/2-panY)*scale/old
            invalidate(); return true
        }
    })
    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!zoom.isInProgress) { panX -= dx; panY -= dy; invalidate() }
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val r = rect()
            if (r.contains(e.x, e.y)) tap = PointF((e.x-r.left)/r.width(), (e.y-r.top)/r.height())
            return true
        }
    })
    init { contentDescription = "Remote monitor. Pinch to zoom and tap to click."; isClickable = true }
    override fun onDraw(canvas: Canvas) { canvas.drawColor(Color.BLACK); frame?.let { canvas.drawBitmap(it.image, null, rect(), paint) } }
    override fun performClick(): Boolean {
        super.performClick()
        val p = tap ?: PointF(.5f, .5f)
        tap = null
        val f = frame ?: return false
        if ((model.live.value?.permissions ?: 0) and 1 == 0) return false
        model.command("point", "monitor", f.index, "x", (p.x*10000).roundToInt(), "y", (p.y*10000).roundToInt())
        return true
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        zoom.onTouchEvent(event); taps.onTouchEvent(event)
        if (tap != null) performClick()
        return true
    }
}
