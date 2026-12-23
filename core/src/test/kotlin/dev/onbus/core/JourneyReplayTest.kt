package dev.onbus.core

import dev.onbus.core.JourneyReplay.Line
import dev.onbus.core.JourneyReplay.Stage
import dev.onbus.core.StopForecastReplay.Status
import kotlin.test.*

class JourneyReplayTest {
    @Test fun simulatedTripAlightsAndWithdrawsTheTransferWhenDepartureDisappears() {
        assertEquals(Stage.CHOOSE_LINE, JourneyReplay.display(null).stage)
        assertEquals(Stage.NO_TRIP, JourneyReplay.display(Line.OTHER_DIRECTION).stage)
        val aboard = JourneyReplay.display(Line.FIXTURE_WEST)
        assertEquals(Stage.ONBOARD, aboard.stage)
        assertEquals(40L, aboard.evaluation?.remainingSeconds)
        assertFalse(aboard.evaluation!!.allowedToGuideRider)
        assertEquals(Stage.AT_ALIGHTING_STOP, JourneyReplay.display(Line.FIXTURE_WEST, atStop = true).stage)
        for (atStop in listOf(false, true)) {
            val lost = JourneyReplay.display(Line.FIXTURE_WEST, atStop = atStop, missingDeparture = true)
            assertEquals(Stage.NO_DEPARTURE_FORECAST, lost.stage)
            assertNull(lost.evaluation?.remainingSeconds)
            assertEquals(Status.FRESH_IN_REPLAY, lost.evaluation?.arrival?.state)
            assertEquals(Status.SCHEDULED_NO_UPDATE, lost.evaluation?.departure?.state)
            assertFalse(lost.evaluation!!.allowedToGuideRider)
        }
        val delayed = JourneyReplay.display(Line.FIXTURE_WEST, arrivalDelayed = true)
        assertEquals(Stage.TOO_TIGHT, delayed.stage)
        assertEquals(0L, delayed.evaluation?.remainingSeconds)
    }
}
