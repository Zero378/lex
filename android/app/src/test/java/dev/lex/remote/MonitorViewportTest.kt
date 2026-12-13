package dev.lex.remote

import org.junit.Assert.*
import org.junit.Test

class MonitorViewportTest {
    private val tolerance = .0001f
    @Test fun pointerAccelerationIsBoundedAndIndependentOfEventFrequency() {
        assertEquals(.8f, pointerScale(1f, 16), tolerance)
        assertEquals(pointerScale(4f, 8), pointerScale(8f, 16), tolerance)
        assertTrue(pointerScale(8f, 16) < pointerScale(12f, 16))
        assertEquals(2f, pointerScale(100f, 16), tolerance)
        assertEquals(1f, pointerScale(8f, 0), tolerance)
    }

    private fun assertPoint(v: MonitorViewport, x: Float, y: Float, monitorX: Float, monitorY: Float) {
        val point = checkNotNull(v.monitorPoint(x, y))
        assertEquals(monitorX, point.x, tolerance)
        assertEquals(monitorY, point.y, tolerance)
    }

    @Test fun fitOmitsLetterboxFromHitTesting() {
        val view = MonitorViewport()
        view.configure(800, 800, 1920, 1080, false)
        assertEquals(175f, view.top, tolerance)
        assertEquals(625f, view.bottom, tolerance)
        assertNull(view.monitorPoint(400f, 174f))
        assertNull(view.monitorPoint(400f, 626f))
        assertPoint(view, 200f, 512.5f, .25f, .75f)
    }

    @Test fun fillMapsCroppedRegionAndPansToBothEdges() {
        val view = MonitorViewport()
        view.configure(1000, 1000, 2000, 1000, true)
        assertPoint(view, 0f, 250f, .25f, .25f)
        assertPoint(view, 500f, 500f, .5f, .5f)
        view.pan(10000f, 500f)
        assertPoint(view, 0f, 0f, 0f, 0f)
        view.pan(-20000f, -500f)
        assertPoint(view, 998f, 0f, .999f, 0f)
        assertNull(view.monitorPoint(-1f, 500f))
    }

    @Test fun zoomKeepsOffCenterAnchorAndLowDataPreservesPosition() {
        val view = MonitorViewport()
        view.configure(1000, 500, 2000, 1000, false)
        view.zoomAt(250f, 125f, 2f)
        assertPoint(view, 250f, 125f, .25f, .25f)
        view.pan(-100f, -50f)
        assertPoint(view, 250f, 125f, .3f, .3f)
        view.configure(1000, 500, 640, 320, false)
        assertPoint(view, 250f, 125f, .3f, .3f)
        view.reset()
        assertPoint(view, 250f, 125f, .25f, .25f)
    }

    @Test fun orientationChangeAndFitToggleResetCrop() {
        val view = MonitorViewport()
        view.configure(400, 800, 2000, 1000, true)
        assertPoint(view, 0f, 400f, .375f, .5f)
        view.configure(800, 400, 2000, 1000, true)
        assertPoint(view, 0f, 200f, 0f, .5f)
        view.zoomAt(200f, 100f, 3f)
        view.configure(400, 800, 2000, 1000, false)
        assertEquals(300f, view.top, tolerance)
        assertPoint(view, 0f, 300f, 0f, 0f)
    }

    @Test fun emptyMonitorAndEmptyViewportAreInert() {
        val view = MonitorViewport()
        view.configure(0, 0, 1920, 1080, false)
        view.zoomAt(0f, 0f, 2f)
        assertNull(view.monitorPoint(0f, 0f))
        view.configure(1080, 1920, 0, 0, true)
        view.pan(50f, 50f)
        assertNull(view.monitorPoint(100f, 100f))
    }
}
