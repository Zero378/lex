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
    private var fill = false
    private var resetZoom = 0
    private var tap: MonitorViewport.Point? = null
    private var multiTouch = false
    var onTwoFingerTap: (() -> Unit)? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val firstFinger = PointF()
    private val secondFinger = PointF()
    private var tapCandidate = false
    private val viewport = MonitorViewport()
    private val imageRect = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun display(next: ScreenImage?, crop: Boolean, reset: Int) {
        if (next?.index != frame?.index || reset != resetZoom) viewport.reset()
        resetZoom = reset
        frame = next
        fill = crop
        updateViewport()
    }

    private fun updateViewport() {
        val image = frame?.image
        viewport.configure(width, height, image?.width ?: 0, image?.height ?: 0, fill)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateViewport()
    }

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            viewport.zoomAt(d.focusX, d.focusY, d.scaleFactor)
            invalidate()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!zoom.isInProgress) {
                viewport.pan(-dx, -dy)
                invalidate()
            }
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!multiTouch) tap = viewport.monitorPoint(e.x, e.y)
            return true
        }
    })

    init {
        contentDescription = "Remote monitor. Pinch to zoom, drag to pan and tap to click."
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        imageRect.set(viewport.left, viewport.top, viewport.right, viewport.bottom)
        frame?.let { canvas.drawBitmap(it.image, null, imageRect, paint) }
    }

    override fun performClick(): Boolean {
        super.performClick()
        val point = tap ?: viewport.monitorPoint(width / 2f, height / 2f)
        tap = null
        val monitor = frame?.index ?: return false
        if (point == null || (model.live.value?.permissions ?: 0) and 1 == 0) return false
        model.command("point", "monitor", monitor, "x", (point.x * 10000).roundToInt(), "y", (point.y * 10000).roundToInt())
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tap = null
                multiTouch = false
                firstFinger.set(event.x, event.y)
                tapCandidate = onTwoFingerTap != null
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (multiTouch || event.pointerCount != 2) tapCandidate = false
                else secondFinger.set(event.getX(1), event.getY(1))
                multiTouch = true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_UP -> {
                if (tapCandidate) {
                    if (hypot(event.x - firstFinger.x, event.y - firstFinger.y) > slop ||
                        (event.pointerCount == 2 && hypot(event.getX(1) - secondFinger.x, event.getY(1) - secondFinger.y) > slop)
                    ) tapCandidate = false
                    if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                        if (tapCandidate && event.eventTime - event.downTime < 350) onTwoFingerTap?.invoke()
                        tapCandidate = false
                    }
                }
            }
        }
        zoom.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if (tap != null) performClick()
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
