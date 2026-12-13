package dev.lex.remote

import org.junit.Assert.*
import org.junit.Test

class StreamPolicyTest {
    @Test fun videoTargetsDisplayDivisorsWithA60FpsCeiling() {
        assertEquals(60, videoRate(59.94f))
        assertEquals(60, videoRate(120f))
        assertEquals(45, videoRate(90f))
        assertEquals(48, videoRate(144f))
        assertEquals(30, videoRate(30f))
        assertEquals(60, videoRate(Float.NaN))
    }

    @Test fun retryIsBoundedAndNeverRelogsAfterAccessOrIdentityFailure() {
        assertEquals(listOf(800L,1600L,3200L,6400L,null), (0..4).map(::retryDelay))
        assertTrue(transportLost(java.net.SocketTimeoutException()))
        assertTrue(transportLost(java.io.EOFException()))
        assertFalse(transportLost(Link.Rejected("Owner ended the session")))
        assertFalse(transportLost(javax.net.ssl.SSLHandshakeException("Certificate changed")))
        assertFalse(transportLost(java.io.IOException(java.security.cert.CertificateException())))
        assertFalse(transportLost(IllegalStateException()))
    }

    @Test fun autoStepsDownQuicklyButOnlyRecoversAfterSustainedGoodDelivery() {
        val policy = StreamPolicy(true)
        fun sample(ms: Long) = policy.delivered(Quality.Auto, 100000, ms)
        assertEquals(1280, policy.edge(Quality.Auto))
        sample(500)
        assertEquals(1280, policy.edge(Quality.Auto))
        sample(350)
        assertEquals(960, policy.edge(Quality.Auto))
        repeat(6) { sample(400) }
        assertEquals(640, policy.edge(Quality.Auto))
        repeat(7) { sample(110) }
        repeat(40) { policy.delivered(Quality.Auto, 0, 110) }
        assertEquals(640, policy.edge(Quality.Auto))
        sample(175)
        assertEquals(960, policy.edge(Quality.Auto))
        repeat(16) { sample(80) }
        assertEquals(1280, policy.edge(Quality.Auto))
    }

    @Test fun presetsAndIsolatedSpikesDoNotDestabilizeAuto() {
        val policy = StreamPolicy(false)
        repeat(20) {
            policy.delivered(Quality.Auto, 5000, 480)
            policy.delivered(Quality.Auto, 4000, 120)
        }
        repeat(8) { policy.delivered(Quality.Low, 8000, 760) }
        assertEquals(960, policy.edge(Quality.Auto))
        assertEquals(640, policy.edge(Quality.Low))
        assertEquals(1920, policy.edge(Quality.Detail))
    }

    @Test fun meterCountsOnlyImagePayloadDuringEachInterval() {
        val meter = PictureMeter(100)
        assertNull(meter.sample(900, 400))
        assertNull(meter.sample(600, 1350))
        val first = checkNotNull(meter.sample(0, 1600))
        assertEquals(1000L, first.bytesPerSecond)
        assertEquals(2 / 1.5f, first.imagesPerSecond, .0001f)
        assertEquals(StreamStats(0f, 0), meter.sample(0, 3100))
    }

    @Test fun precisionTargetStaysVisibleAndTracksTheSameMonitorPointAcrossResolutions() {
        val v = MonitorViewport()
        assertNull(v.aim(null))
        v.configure(800, 400, 1600, 800, false)
        val center = v.aim(null)
        assertEquals(MonitorViewport.Point(.5f, .5f), center)
        val moved = v.aim(center, 200f, -100f)
        assertEquals(MonitorViewport.Point(.75f, .25f), moved)
        v.configure(800, 400, 640, 320, false)
        assertEquals(moved, v.aim(moved))
        v.zoomAt(400f, 200f, 2f)
        assertEquals(MonitorViewport.Point(.25f, .75f), v.aim(moved, -5000f, 5000f))
        v.configure(400, 400, 1600, 800, true)
        assertEquals(MonitorViewport.Point(.75f, 0f), v.aim(null, 5000f, -5000f))
    }

    @Test fun retrievalPlanRechecksPcListingAndAvoidsDuplicatesAndStaleIds() {
        val shared = listOf(Listing("a", "One", 20), Listing("b", "Two", 30), Listing("b", "Two", 30))
        val jobs = listOf(Transfer("1", "pc", "One", false, remote = "a", state = "Paused"),
            Transfer("2", "other-pc", "Two", false, remote = "b"))
        val batch = planRetrieval("pc", setOf("a", "b", "removed"), shared, jobs, "")
        assertEquals(listOf("b"), batch.map { it.remote })
        assertEquals("Choose folder", batch.single().state)
        assertEquals(30L, batch.single().size)
        assertTrue(planRetrieval("pc", setOf("a", "b"), shared, jobs + batch, "folder").isEmpty())
        val fresh = planRetrieval("pc", setOf("a", "b"), shared, emptyList(), "folder")
        assertEquals(2, fresh.size)
        assertTrue(fresh.all { !it.upload && it.state == "Queued" && it.dest == "folder" && it.pin == "pc" })
    }
}
