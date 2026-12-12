package dev.lex.remote

import kotlin.math.max
import kotlin.math.min

/** One transform for drawing a monitor and mapping touches back to its normalized coordinates. */
internal class MonitorViewport {
    private var viewWidth = 0
    private var viewHeight = 0
    private var imageWidth = 0
    private var imageHeight = 0
    private var fill = false
    private var zoom = 1f
    private var centerX = .5f
    private var centerY = .5f
    private var drawnWidth = 0f
    private var drawnHeight = 0f

    val left: Float get() = viewWidth / 2f - centerX * drawnWidth
    val top: Float get() = viewHeight / 2f - centerY * drawnHeight
    val right: Float get() = left + drawnWidth
    val bottom: Float get() = top + drawnHeight

    fun reset() {
        zoom = 1f
        centerX = .5f
        centerY = .5f
        updateExtent()
    }

    fun configure(vw: Int, vh: Int, iw: Int, ih: Int, crop: Boolean) {
        viewWidth = vw
        viewHeight = vh
        imageWidth = iw
        imageHeight = ih
        if (fill != crop) {
            fill = crop
            reset()
        } else {
            updateExtent()
        }
    }

    private fun updateExtent() {
        if (minOf(viewWidth, viewHeight, imageWidth, imageHeight) <= 0) {
            drawnWidth = 0f
            drawnHeight = 0f
            return
        }
        val sx = viewWidth.toFloat() / imageWidth
        val sy = viewHeight.toFloat() / imageHeight
        val scale = zoom * (if (fill) max(sx, sy) else min(sx, sy))
        drawnWidth = imageWidth * scale
        drawnHeight = imageHeight * scale
        constrainCenter()
    }

    private fun constrainCenter() {
        val halfX = min(.5f, viewWidth / (2 * drawnWidth))
        val halfY = min(.5f, viewHeight / (2 * drawnHeight))
        centerX = centerX.coerceIn(halfX, 1f - halfX)
        centerY = centerY.coerceIn(halfY, 1f - halfY)
    }

    fun pan(dx: Float, dy: Float) {
        if (drawnWidth <= 0f || drawnHeight <= 0f) return
        centerX -= dx / drawnWidth
        centerY -= dy / drawnHeight
        constrainCenter()
    }

    fun zoomAt(x: Float, y: Float, multiplier: Float) {
        if (drawnWidth <= 0f || drawnHeight <= 0f || !multiplier.isFinite() || multiplier <= 0f) return
        val anchorX = (x - left) / drawnWidth
        val anchorY = (y - top) / drawnHeight
        zoom = (zoom * multiplier).coerceIn(1f, 6f)
        updateExtent()
        centerX = anchorX - (x - viewWidth / 2f) / drawnWidth
        centerY = anchorY - (y - viewHeight / 2f) / drawnHeight
        constrainCenter()
    }

    data class Point(val x: Float, val y: Float)

    // The reticle lives in monitor coordinates so resolution changes never move its target.
    fun aim(previous: Point?, dx: Float = 0f, dy: Float = 0f): Point? {
        if (drawnWidth <= 0f || drawnHeight <= 0f) return null
        val x = ((previous?.x ?: centerX) * drawnWidth + left + dx)
            .coerceIn(max(0f, left), min(viewWidth.toFloat(), right))
        val y = ((previous?.y ?: centerY) * drawnHeight + top + dy)
            .coerceIn(max(0f, top), min(viewHeight.toFloat(), bottom))
        return Point(((x - left) / drawnWidth).coerceIn(0f, 1f), ((y - top) / drawnHeight).coerceIn(0f, 1f))
    }

    fun monitorPoint(x: Float, y: Float): Point? {
        if (drawnWidth <= 0f || drawnHeight <= 0f || x < 0f || x >= viewWidth || y < 0f || y >= viewHeight) return null
        if (x < left || x >= right || y < top || y >= bottom) return null
        return Point(((x - left) / drawnWidth).coerceIn(0f, 1f), ((y - top) / drawnHeight).coerceIn(0f, 1f))
    }
}
