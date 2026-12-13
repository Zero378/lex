package dev.lex.remote

import android.content.Context
import android.graphics.*
import android.view.*
import kotlin.math.*

// Speed in dp/ms keeps the curve independent of pixel density and event frequency.
internal fun pointerScale(distanceDp: Float, elapsedMs: Long): Float {
    if (elapsedMs <= 0) return 1f
    val t = ((distanceDp / elapsedMs - .15f) / .8f).coerceIn(0f, 1f)
    return .8f + 1.2f * t * t * (3f - 2f * t)
}

class PadView(context: Context, private val model: RemoteModel) : View(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private var startX = 0f; private var startY = 0f
    private var lastX = 0f; private var lastY = 0f
    private var lastMove = 0L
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
    // The grid is one repeated tile. Finger motion only changes the focus ring.
    private val grid = Paint().apply {
        val size = (19 * density).roundToInt()
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        ink.color = Color.rgb(62, 88, 78)
        Canvas(tile).drawCircle(size / 2f, size / 2f, density, ink)
        shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    private var focusX = 0f
    private var focusY = 0f
    override fun onDraw(c: Canvas) {
        c.drawColor(Color.rgb(24, 45, 40))
        c.drawPaint(grid)
        val active = pressed || multi
        val cx = if (active) focusX else width / 2f
        val cy = if (active) focusY else height / 2f
        val radius = (if (drag) 39 else if (active) 32 else 24) * density
        ink.style = Paint.Style.FILL
        ink.color = if (active) 0x304CEFA1 else 0xFF203D33.toInt()
        c.drawCircle(cx, cy, radius, ink)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = (if (drag) 3f else 1.5f) * density
        ink.color = if (active) 0xFF9CE6BC.toInt() else 0xFF3C6554.toInt()
        c.drawCircle(cx, cy, radius, ink)
        if (multi) c.drawCircle(cx, cy, radius + 6 * density, ink)
        ink.color = 0xFFA9DCC2.toInt()
        c.drawLine(cx - 7*density, cy, cx + 7*density, cy, ink)
        c.drawLine(cx, cy - 7*density, cx, cy + 7*density, ink)
    }
    private fun tap(button: String) {
        model.command("click", "button", button)
        if (model.tapFeedback.value) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
    private fun end() {
        pressed = false; multi = false; removeCallbacks(hold); invalidate()
        if (drag) { model.command("button", "button", "left", "down", false); drag = false }
    }
    override fun onDetachedFromWindow() { end(); super.onDetachedFromWindow() }
    override fun performClick(): Boolean { super.performClick(); tap("left"); return true }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                focusX = e.x; focusY = e.y; invalidate()
                startX = e.x; lastX = e.x; startY = e.y; lastY = e.y
                lastMove = e.eventTime
                moved = false; multi = false; twoMoved = false; pressed = true
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                end(); multi = true
                if (e.pointerCount == 2) {
                    twoX = (e.getX(0) + e.getX(1)) / 2; twoY = (e.getY(0) + e.getY(1)) / 2
                    focusX = twoX; focusY = twoY
                    centerY = twoY; wheel = 0f
                } else twoMoved = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) {
                    val x = (e.getX(0) + e.getX(1)) / 2; val y = (e.getY(0) + e.getY(1)) / 2
                    focusX = x; focusY = y; postInvalidateOnAnimation()
                    if (hypot(x-twoX, y-twoY) > slop) twoMoved = true
                    wheel += (y-centerY) / (24 * density)
                    centerY = y
                    val ticks = wheel.toInt()
                    if (ticks != 0) { model.command("scroll", "y", ticks * (if (model.reverseScroll.value) -120 else 120)); wheel -= ticks }
                } else if (!multi) {
                    focusX = e.x; focusY = e.y; postInvalidateOnAnimation()
                    if (!moved && hypot(e.x-startX, e.y-startY) > slop) { moved = true; removeCallbacks(hold) }
                    if (moved || drag) {
                        val dx = e.x - lastX
                        val dy = e.y - lastY
                        var gain = model.sensitivity.value / density
                        if (model.acceleration.value) gain *= pointerScale(hypot(dx, dy) / density, e.eventTime - lastMove)
                        lastMove = e.eventTime
                        fractionX += dx * gain; fractionY += dy * gain
                        val x = fractionX.toInt(); val y = fractionY.toInt()
                        if (x != 0 || y != 0) model.command("move", "x", x, "y", y)
                        fractionX -= x; fractionY -= y; lastX = e.x; lastY = e.y
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (multi) { if (!twoMoved && e.eventTime-e.downTime < 400) tap("right") }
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
    var video: TextureView? = null
    private var snapshot: Bitmap? = null
    private var snapshotAt = 0L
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
            snapshot = null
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
        val image = frame
        viewport.configure(width, height, image?.width ?: 0, image?.height ?: 0, fill)
        updateAim()
    }

    private fun updateAim(dx: Float = 0f, dy: Float = 0f) {
        if (mode == ScreenInput.Precision) aim = viewport.aim(aim, dx, dy)
        if (frame != null && width > 0 && height > 0) video?.let { view ->
            // Move the view itself. A texture transform can wait for a second decoder
            // buffer, which may never arrive for a perfectly still desktop.
            view.pivotX = 0f
            view.pivotY = 0f
            view.scaleX = (viewport.right - viewport.left) / width
            view.scaleY = (viewport.bottom - viewport.top) / height
            view.translationX = viewport.left
            view.translationY = viewport.top
        }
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
        if (frame == null || frame?.image != null) canvas.drawColor(Color.BLACK)
        imageRect.set(viewport.left, viewport.top, viewport.right, viewport.bottom)
        val picture = frame ?: return
        picture.image?.let { canvas.drawBitmap(it, null, imageRect, paint) }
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
            if (magnifying) {
                val pixels = picture.image ?: lensSnapshot()
                if (pixels != null) drawLens(canvas, pixels, x, y)
            } else snapshot = null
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

    // Only precision dragging needs a CPU copy of video. Keep it small and rate limited.
    private fun lensSnapshot(): Bitmap? {
        val texture = video ?: return null
        val picture = frame ?: return null
        if (!texture.isAvailable || picture.width <= 0 || picture.height <= 0) return null
        val now = android.os.SystemClock.elapsedRealtime()
        if (snapshot == null || now - snapshotAt >= 80) {
            val ratio = min(1f, 960f / max(picture.width, picture.height))
            val w = max(1, (picture.width * ratio).roundToInt())
            val h = max(1, (picture.height * ratio).roundToInt())
            val reuse = snapshot?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            snapshot = texture.getBitmap(reuse)
            snapshotAt = now
        }
        return snapshot
    }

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
