package dev.onbus.core

import dev.onbus.core.IntegratedPreflight as I
import dev.onbus.core.StopForecastReplay as F
import java.time.LocalDate
import org.junit.Test
import org.junit.Assert.*

class IntegratedPreflightTest {
    private val a = I.Stop("858","39822","תחנה מרכזית",17,72119,72119)
    private val b = I.Stop("24400","37030","קניון ערים/וייצמן",20,72299,72299)
    private val c = I.Stop("24400","37030","קניון ערים/וייצמן",18,73063,73063)
    private val d = I.Stop("14365","27104","השונית/יורדי ים",60,75839,75839)
    private val plan = I.Plan(LocalDate.parse("2026-12-23"),LocalDate.parse("2026-12-20"),
        I.Leg("a-real-fixture","16812","0","רעננה","15",a,b),
        I.Leg("b-real-fixture","7924","0","הרצליה","29",c,d),180)
    private val f = I(plan)
    private fun screen(input: I.Input, atStop: Boolean = true) = f.screen(I.Direction.CANDIDATE,"27104",input,atStop)

    @Test fun unmatchedSelectionsNeverDisplayPlanOrReplay() {
        assertEquals(I.Phase.CHOOSE_LINE,f.screen(null,"27104",I.Input.SIMULATED,true).phase)
        assertEquals(I.Phase.WRONG_DIRECTION,f.screen(I.Direction.OPPOSITE,"27104",I.Input.SIMULATED,true).phase)
        assertEquals(I.Phase.OTHER_DESTINATION,f.screen(I.Direction.CANDIDATE,"bogus",I.Input.SIMULATED,true).phase)
        assertEquals(I.Phase.CHOOSE_DESTINATION,f.screen(I.Direction.CANDIDATE,null,I.Input.SIMULATED,true).phase)
    }
    @Test fun hebrewInputRequiresMatchingARealCatalogEntry() {
        assertEquals("27104",f.search("הַשּׁוֹנִית").single().id)
        assertEquals("27104",f.search("יורדי ים").single().id)
        assertTrue(f.search("השונית 99").isEmpty())
        assertTrue(f.search("תל אביב").isEmpty())
    }
    @Test fun missingAndStaleDeparturesRemoveReplayAlertAndMargin() {
        assertEquals(I.Phase.TIMETABLE_ONLY,screen(I.Input.NO_FORECASTS).phase)
        assertNull(screen(I.Input.NO_FORECASTS).assessment)
        assertEquals(I.Phase.SIMULATED_ONBOARD,screen(I.Input.SIMULATED,false).phase)
        assertEquals(I.Phase.SIMULATED_ALIGHTING,screen(I.Input.SIMULATED).phase)
        assertEquals(549L,screen(I.Input.SIMULATED).assessment!!.remainingSeconds)
        for(mode in listOf(I.Input.SIMULATED_NO_ONWARD,I.Input.SIMULATED_STALE)) {
            val result = screen(mode)
            assertEquals(I.Phase.TIMETABLE_ONLY,result.phase)
            assertEquals(F.Status.FRESH_IN_REPLAY,result.assessment!!.arrival!!.state)
            assertNull(result.assessment.remainingSeconds)
            assertFalse(result.mayGuideRider)
        }
    }
    @Test fun cancelledAndZeroMarginNeverAlert() {
        assertEquals(I.Phase.SIMULATED_UNAVAILABLE,screen(I.Input.SIMULATED_CANCELLED).phase)
        assertEquals(I.Phase.SIMULATED_TOO_TIGHT,screen(I.Input.SIMULATED_LATE).phase)
        assertEquals(0L,screen(I.Input.SIMULATED_LATE).assessment!!.remainingSeconds)
        assertFalse(screen(I.Input.SIMULATED).mayGuideRider)
    }
    @Test(expected=IllegalArgumentException::class) fun matchingNamesCannotHideDifferentStopIds() {
        plan.copy(onward=plan.onward.copy(origin=c.copy(id="a-different-platform")))
    }
}
