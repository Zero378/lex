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

internal enum class ScreenInput(val title: String) {
    Direct("Touch"), Precision("Precision"), ViewOnly("View only")
}

internal class MonitorView(context: Context, private val model: RemoteModel) : View(context) {
    private var mode = ScreenInput.Direct
    private var aim: MonitorViewport.Point? = null
    private var pressedMonitor: Int? = null
    private val density = resources.displayMetrics.density
    private val lensClip = Path()
    private val finger = PointF()
    private var magnifying = false
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val cursor = Path().apply {
        moveTo(0f, 0f); lineTo(1f, 16f); lineTo(5f, 12f); lineTo(8f, 19f)
        lineTo(11f, 17.5f); lineTo(8f, 11f); lineTo(14f, 11f); close()
    }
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

    fun display(next: ScreenImage?, crop: Boolean, reset: Int, input: ScreenInput) {
        if (next?.index != frame?.index || reset != resetZoom) {
            viewport.reset()
            aim = null
            magnifying = false
            pressedMonitor = null
        }
        if (mode != input) {
            mode = input
            aim = null
            magnifying = false
            pressedMonitor = null
        }
        contentDescription = when (mode) {
            ScreenInput.Direct -> "Remote monitor. Tap to click, pinch to zoom and drag to pan."
            ScreenInput.Precision -> "Precision pointer. Drag to aim and tap the image to click."
            ScreenInput.ViewOnly -> "Read-only monitor. Pinch to zoom and drag to pan."
        }
        isClickable = mode != ScreenInput.ViewOnly
        resetZoom = reset
        frame = next
        fill = crop
        updateViewport()
    }

    private fun updateViewport() {
        val image = frame?.image
        viewport.configure(width, height, image?.width ?: 0, image?.height ?: 0, fill)
        updateAim()
    }

    private fun updateAim(dx: Float = 0f, dy: Float = 0f) {
        if (mode == ScreenInput.Precision) aim = viewport.aim(aim, dx, dy)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateViewport()
    }

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            viewport.zoomAt(d.focusX, d.focusY, d.scaleFactor)
            updateAim()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!zoom.isInProgress && (!multiTouch || b.pointerCount == 2)) {
                if (!multiTouch && mode == ScreenInput.Precision) {
                    finger.set(b.x, b.y)
                    magnifying = true
                    updateAim(-dx * .65f, -dy * .65f)
                } else {
                    viewport.pan(-dx, -dy)
                    updateAim()
                }
            }
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            tap = target(e)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            val point = target(e) ?: return
            if (model.live.value?.screenV2 == true && clickAt(point, "right")) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
        }
    }).apply { setOnDoubleTapListener(null) }

    private fun target(e: MotionEvent): MonitorViewport.Point? {
        if (multiTouch || pressedMonitor != frame?.index || mode == ScreenInput.ViewOnly) return null
        val location = viewport.monitorPoint(e.x, e.y) ?: return null
        return aim ?: location
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        imageRect.set(viewport.left, viewport.top, viewport.right, viewport.bottom)
        val picture = frame ?: return
        canvas.drawBitmap(picture.image, null, imageRect, paint)
        picture.pointer?.let { (x, y) ->
            canvas.save()
            canvas.clipRect(imageRect)
            canvas.translate(imageRect.left + x * imageRect.width(), imageRect.top + y * imageRect.height())
            canvas.scale(density, density)
            marker.style = Paint.Style.FILL_AND_STROKE
            marker.color = Color.BLACK
            marker.strokeWidth = 2.5f
            canvas.drawPath(cursor, marker)
            marker.style = Paint.Style.FILL
            marker.color = Color.WHITE
            canvas.drawPath(cursor, marker)
            canvas.restore()
        }
        aim?.let { point ->
            val x = imageRect.left + point.x * imageRect.width()
            val y = imageRect.top + point.y * imageRect.height()
            crosshair(canvas, x, y, 12 * density)
            if (magnifying) drawLens(canvas, picture.image, x, y)
        }
    }

    private fun crosshair(canvas: Canvas, x: Float, y: Float, radius: Float) {
        marker.style = Paint.Style.STROKE
        repeat(2) { pass ->
            marker.color = if (pass == 0) Color.BLACK else Color.rgb(156, 255, 203)
            marker.strokeWidth = (if (pass == 0) 3.5f else 1.5f) * density
            canvas.drawCircle(x, y, radius, marker)
            canvas.drawLine(x - 6 * density, y, x + 6 * density, y, marker)
            canvas.drawLine(x, y - 6 * density, x, y + 6 * density, marker)
        }
    }

    // Magnify the already decoded image. No extra capture, pixel copy or network request.
    private fun drawLens(canvas: Canvas, bitmap: Bitmap, x: Float, y: Float) {
        val radius = min(54 * density, min(width, height) / 5f)
        if (radius < 16 * density) return
        val margin = radius + 12 * density
        val cx = x.coerceIn(margin, width - margin)
        val above = y - 1.65f * radius
        val below = y + 1.65f * radius
        val cy = when {
            above < margin -> below
            below > height - margin -> above
            finger.y < y -> below
            else -> above
        }.coerceIn(margin, height - margin)
        // When the finger is offset from the aim point, keep it out of the magnifier too.
        val lx = if (hypot(finger.x - cx, finger.y - cy) < 1.5f * radius) {
            (if (cx < width / 2f) cx + 2 * radius else cx - 2 * radius).coerceIn(margin, width - margin)
        } else cx
        lensClip.rewind()
        lensClip.addCircle(lx, cy, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(lensClip)
        canvas.drawColor(Color.BLACK)
        canvas.translate(lx, cy)
        canvas.scale(2.5f, 2.5f)
        canvas.translate(-x, -y)
        canvas.drawBitmap(bitmap, null, imageRect, paint)
        canvas.restore()
        crosshair(canvas, lx, cy, radius)
    }

    override fun performClick(): Boolean {
        super.performClick()
        val point = tap ?: aim ?: viewport.monitorPoint(width / 2f, height / 2f) ?: return false
        tap = null
        return clickAt(point, "left")
    }

    private fun clickAt(point: MonitorViewport.Point, button: String): Boolean {
        val monitor = frame?.index ?: return false
        if (mode == ScreenInput.ViewOnly || (model.live.value?.permissions ?: 0) and 9 != 9 || model.screenPaused.value) return false
        model.command("point", "monitor", monitor, "button", button,
            "x", (point.x * 10000).roundToInt(), "y", (point.y * 10000).roundToInt())
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tap = null
                pressedMonitor = frame?.index
                multiTouch = false
                firstFinger.set(event.x, event.y)
                tapCandidate = onTwoFingerTap != null
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                magnifying = false
                invalidate()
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
            magnifying = false
            invalidate()
            pressedMonitor = null
            parent.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
