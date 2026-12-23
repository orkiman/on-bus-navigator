package dev.onbus.core

import dev.onbus.core.TimetableReplay as T
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TimetableReplayTest {
    private val a = T.Call("858", "39822", "Central", 17, 72119, 72119)
    private val b = T.Call("24400", "37030", "Weizmann", 20, 72299, 72299)
    private val c = b.copy(sequence = 18, arrival = 73063, departure = 73063)
    private val d = T.Call("14365", "27104", "Destination", 60, 75839, 75839)
    private val inbound = T.Leg("585113735_201226", "16812", "15", "Rainana", a, b)
    private val outbound = T.Leg("2911428_201226", "7924", "29", "Herzliya", c, d)
    private val scenario = T.Scenario(LocalDate.parse("2026-12-20"), LocalDate.parse("2026-12-19"), inbound, outbound, 180)

    @Test fun archivedEveningHasTwelveMinuteFortyFourSecondSameStopGap() {
        val result = scenario.evaluate()
        assertEquals(764, result.gap)
        assertEquals(T.Connection.ENOUGH_ON_PAPER, result.connection)
        assertEquals("20:04:59",scenario.clock(result.adjustedArrival))
        assertEquals("20:17:43",scenario.clock(c.departure))
        assertEquals("21:03:59",scenario.clock(d.arrival))
        assertEquals("00:01:00 (+1)",scenario.clock(86460))
    }
    @Test fun boundaryAndDepartedAreDifferentAndNeverPresentedAsSafe() {
        assertEquals(T.Connection.ENOUGH_ON_PAPER, scenario.evaluate(584).connection)
        assertEquals(T.Connection.TOO_TIGHT, scenario.evaluate(585).connection)
        assertEquals(T.Connection.DEPARTURE_PASSED, scenario.evaluate(764).connection)
        assertEquals(T.Connection.DEPARTURE_PASSED, scenario.evaluate(900).connection)
        assertFailsWith<IllegalArgumentException> { scenario.evaluate(-1) }
    }
    @Test fun sameNameDifferentPlatformAndReverseStopOrderAreRejected() {
        assertFailsWith<IllegalArgumentException> { scenario.copy(outbound = outbound.copy(origin = c.copy(stopId = "other"))) }
        assertFailsWith<IllegalArgumentException> { outbound.copy(origin = d, destination = c) }
    }
}
