package dev.onbus.core

import java.time.Duration
import kotlin.test.*

class DemoRideTest {
    @Test fun replayBeginsInMotionBeforeEitherDecisionStop() {
        assertTrue(DemoRide.movingFix.speedMetersPerSecond!! > 0)
        assertTrue(SharonReplay.estimates().all { it.arrival.isAfter(DemoRide.movingFix.recordedAt) })
        assertEquals(listOf("R1", "R2"), DemoRide.lines.map { it.number })
    }

    @Test fun delayChangesActualDecisionAndResetRestoresIt() {
        val before = assertNotNull(DemoRide.recommend("R1", delayed = false))
        val delayed = assertNotNull(DemoRide.recommend("R1", delayed = true))
        assertEquals("a", before.call.stop.stopId)
        assertEquals(OnwardMode.TRANSIT, before.onward.mode)
        assertEquals("b", delayed.call.stop.stopId)
        assertEquals(OnwardMode.WALK_ONLY, delayed.onward.mode)
        assertEquals(TimingSource.REPLAY, delayed.onward.timingSource)
        assertEquals(Duration.ofMinutes(5), Duration.between(SharonReplay.estimates().last().arrival, delayed.busArrives))
        assertEquals(before, DemoRide.recommend("R1", delayed = false))
    }

    @Test fun noDecisionForAnUnsimulatedLineOrPassedStop() {
        assertNull(DemoRide.recommend("R2", delayed = false))
        assertNull(DemoRide.recommend("R2", delayed = true))
        assertEquals("b", DemoRide.recommend("R1", delayed = false, afterSequence = 10)?.call?.stop?.stopId)
        assertNull(DemoRide.recommend("R1", delayed = true, afterSequence = 20))
    }
}
