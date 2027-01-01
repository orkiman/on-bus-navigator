package dev.onbus.core

import dev.onbus.core.PilotMatcher as M
import kotlin.test.*

class PilotMatcherTest {
    private fun point(m: Int) = M.Point(32.175, 34.902 + m/94_180.0)
    private fun fix(m: Int, t: Long, accuracy: Double = 6.0) = M.Fix(point(m), t, accuracy)
    private val east = M.Line("29", "East", "Metro")
    private val west = M.Line("29", "West", "Metro")
    private val shared = M.Line("567", "East", "Metro")
    private val shape = M.Shape(listOf(point(0), point(100), point(200), point(400)))
    private val reverse = M.Shape(listOf(point(400), point(200), point(100), point(0)))
    private val stopA = M.Stop("10", "A", 100)
    private val stopB = M.Stop("20", "B", 200)
    private val stopC = M.Stop("30", "C", 400)
    private val main = M.Pattern(east, shape, listOf(stopA, stopB, stopC))
    private fun approach(s: M.Session) { s.fix(fix(4, 0)); s.fix(fix(25, 3000)); s.fix(fix(55, 6000)) }

    @Test fun movementRanksHeadingThenPreservesSharedCorridorAlternatives() {
        val s = M.Session(listOf(main, M.Pattern(west, reverse, main.stops), M.Pattern(shared, shape, main.stops)))
        s.fix(fix(4, 0)); s.fix(fix(25, 3000)); assertEquals(emptyList(), s.candidates)
        s.fix(fix(55, 6000)); assertEquals(listOf(east, shared), s.candidates.map { it.line })
        assertFalse(s.confirm(west, 6000)); assertTrue(s.confirm(east, 6000)); assertEquals(M.Next.StopAhead(stopA), s.next(6000))
    }

    @Test fun stopAdvancesOnlyAfterPassAndDisappearsWhenOffRoute() {
        val s = M.Session(listOf(main)); approach(s); s.confirm(east, 6000)
        s.fix(fix(100, 10000)); assertEquals(M.Next.StopAhead(stopA), s.next(10000))
        s.fix(fix(130, 13000)); assertEquals(M.Next.StopAhead(stopB), s.next(13000))
        s.fix(M.Fix(M.Point(32.18, 34.903), 16000, 5.0)); assertEquals(M.Next.Unsure, s.next(16000))
    }

    @Test fun ambiguousVariantsDoNotGuessStop() {
        val variant = M.Pattern(east, shape, listOf(M.Stop("9","Different",110), stopB, stopC))
        val s = M.Session(listOf(main, variant)); approach(s)
        assertEquals(1, s.candidates.size); s.confirm(east, 6000)
        assertEquals(M.Next.Unsure, s.next(6000))
        s.fix(fix(142, 11000)); assertEquals(M.Next.StopAhead(stopB), s.next(11000))
    }

    @Test fun stationaryPoorAndDiscontinuousSamplesNeverGuess() {
        val s = M.Session(listOf(main)); s.fix(fix(20, 0)); s.fix(fix(24, 3000)); s.fix(fix(18, 6000)); s.fix(fix(80, 9000, 90.0))
        assertEquals(6000L, s.lastGood); assertTrue(s.candidates.isEmpty())
        s.fix(fix(140, 25000)); assertTrue(s.candidates.isEmpty())
        s.reset(); assertNull(s.lastGood); assertNull(s.selected)
    }

    @Test fun thirtyToSixtySecondRedLightRetainsAll35ChoicesAndLine15CanBeConfirmed() {
        val lines = (1..35).map { M.Line(it.toString(), "East", "Metro") }
        val route = lines.map { M.Pattern(it, shape, main.stops) }
        for (seconds in listOf(30, 45, 60)) {
            val s = M.Session(route)
            approach(s)
            val start = s.choices(6000).map { it.line }
            assertEquals(35, start.size)
            assertNull(s.selected)
            for (second in 1..seconds) {
                val t = (6L + second) * 1000
                s.fix(fix(55 + second % 5 - 2, t))
                assertEquals(start, s.choices(t).map { it.line })
                assertTrue(s.choices(t).all { it.available })
            }
            val last = (6L + seconds) * 1000
            assertFalse(s.moving)
            val chosen = lines.single { it.number == "15" }
            assertTrue(s.confirm(chosen, last))
            assertFalse(s.confirm(lines.first(), last))
            assertEquals(chosen, s.selected)
            assertEquals(M.Next.StopAhead(stopA), s.next(last))
            s.fix(fix(100, last + 4000))
            assertEquals(M.Next.StopAhead(stopA), s.next(last + 4000))
            s.fix(fix(134, last + 7000))
            assertEquals(M.Next.StopAhead(stopB), s.next(last + 7000))
        }
    }

    @Test fun inactiveOrOldFixesNeverEnableConfirmationAndRecoveryRequiresMovement() {
        val s = M.Session(listOf(main)); approach(s)
        val order = s.choices(6000).map { it.line }
        // A poor sample and a repeated timestamp do not extend freshness.
        s.fix(fix(55, 17000, 80.0)); s.fix(fix(55, 6000))
        val stale = 18001L
        assertEquals(order, s.choices(stale).map { it.line })
        assertTrue(s.choices(stale).none { it.available })
        assertFalse(s.confirm(east, stale))
        assertEquals(M.Next.Unsure, s.next(stale))
        s.fix(fix(55, 19000)); s.fix(fix(56, 22000)); s.fix(fix(54, 25000))
        assertFalse(s.confirm(east, 25000))
        s.fix(fix(85, 28000)); s.fix(fix(120, 31000))
        assertTrue(s.confirm(east, 31000))
        assertEquals(M.Next.StopAhead(stopB), s.next(31000))
        assertEquals(M.Next.Unsure, s.next(43001))
        s.fix(fix(124, 44000)); assertEquals(M.Next.Unsure, s.next(44000))
        s.fix(fix(155, 47000)); s.fix(fix(190, 50000))
        assertEquals(M.Next.StopAhead(stopB), s.next(50000))
        s.fix(fix(240, 53000)); assertEquals(M.Next.StopAhead(stopC), s.next(53000))
    }

    @Test fun prolongedPauseDoesNotRenewTheHeldEvidenceAndDepartureInvalidatesIt() {
        val idle = M.Session(listOf(main)); approach(idle)
        for (sec in 7L..100L) idle.fix(fix(55 + (sec % 3).toInt(), sec * 1000))
        assertTrue(idle.isFresh(100000))
        assertFalse(idle.confirm(east, 100000))
        val offRoute = M.Session(listOf(main)); approach(offRoute)
        offRoute.fix(M.Fix(M.Point(32.176, point(55).lon), 7000, 5.0))
        assertFalse(offRoute.confirm(east, 7000))
    }

    @Test fun orderUsesInitialRankAndNewChoicesAppendEvenIfTheyRankFirstLater() {
        val later = M.Line("15", "East", "Other")
        val near = M.Pattern(later, M.Shape(listOf(point(80), point(100), point(200), point(400))),
            listOf(M.Stop("X", "Nearby", 20), M.Stop("Y", "Farther", 120)))
        val offset = M.Shape((0..4).map { point(it * 100).let { p -> p.copy(lat = p.lat + 0.000035) } })
        val s = M.Session(listOf(main.copy(shape = offset), near)); approach(s)
        assertEquals(listOf(east), s.choices(6000).map { it.line })
        for (step in 1..14) s.fix(fix(55+step*12, 6000L + step*1000))
        assertEquals(later, s.candidates.first().line)
        assertEquals(listOf(east, later), s.choices(20000).map { it.line })
        for (step in 15..25) s.fix(fix(55+step*12, 6000L + step*1000))
        assertEquals(listOf(east, later), s.choices(31000).map { it.line })
        assertFalse(s.choices(31000).last().available)
        assertFalse(s.confirm(later, 31000))
    }

    @Test fun suggestLinesFloatsGpsMatchesFirstAndKeepsAllLinesSelectableWhenStationary() {
        val line15 = M.Line("15", "Raanana", "Metropoline")
        val line29 = M.Line("29", "Herzliya", "Metropoline")
        val line567 = M.Line("567", "Tel Aviv", "Metropoline")
        val all = listOf(line567, line15, line29)
        val patterns = listOf(
            M.Pattern(line29, shape, main.stops),
            M.Pattern(line15, reverse, main.stops),
        )
        // Stationary/empty GPS: no suggestions flagged, all lines still available in numeric order.
        val manualOnly = M.suggestLines(patterns, all, emptyList())
        assertEquals(listOf(line15, line29, line567), manualOnly.map { it.line })
        assertTrue(manualOnly.none { it.suggestedByLocation })

        // Moving east matches line 29 and floats it to the top while keeping 15 and 567 selectable.
        val movingEast = listOf(fix(4, 0), fix(25, 3000), fix(55, 6000))
        val suggested = M.suggestLines(patterns, all, movingEast)
        assertEquals(listOf(line29, line15, line567), suggested.map { it.line })
        assertTrue(suggested.first().suggestedByLocation)
        assertFalse(suggested[1].suggestedByLocation)
        assertFalse(suggested[2].suggestedByLocation)
    }
}
