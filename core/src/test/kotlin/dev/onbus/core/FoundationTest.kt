package dev.onbus.core

import java.time.Duration
import kotlin.test.*

class FoundationTest {
    @Test fun `zero distance has no bearing`() {
        val p = GeoPoint(32.0, 34.0)
        assertEquals(0.0, distanceMeters(p, p))
        assertNull(initialBearingDegrees(p, p))
    }

    @Test fun `equator due east bearing and scale`() {
        val a = GeoPoint(0.0, 0.0)
        val b = GeoPoint(0.0, 0.01)
        assertEquals(90.0, initialBearingDegrees(a, b)!!, 0.001)
        assertEquals(1112.0, distanceMeters(a, b), 1.0)
    }

    @Test fun `buffer follows arrival and cannot be negative`() {
        val estimate = SharonReplay.estimates().first()
        assertEquals(estimate.arrival.plusSeconds(120), estimate.toOnwardQuery(SharonReplay.buffer, SharonReplay.destination).notBefore)
        assertFailsWith<IllegalArgumentException> { estimate.toOnwardQuery(Duration.ofSeconds(-1), SharonReplay.destination) }
    }

    @Test fun `synthetic delay makes later stop quicker`() {
        fun firstOptions(delayMinutes: Long) = SharonReplay.estimates(Duration.ofMinutes(delayMinutes)).map {
            val result = assertIs<OnwardResult.Options>(SharonReplay.onward(it.toOnwardQuery(SharonReplay.buffer, SharonReplay.destination)))
            assertTrue(result.routes.all { option -> option.timingSource == TimingSource.REPLAY })
            it.call.sequence to result.routes.minOf { option -> option.arrivesAtDestination }
        }
        assertEquals(10, firstOptions(0).minBy { it.second }.first)
        assertEquals(20, firstOptions(5).minBy { it.second }.first)
    }
}
