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
        assertFalse(s.confirm(west)); assertTrue(s.confirm(east)); assertEquals(M.Next.StopAhead(stopA), s.next)
    }

    @Test fun stopAdvancesOnlyAfterPassAndDisappearsWhenOffRoute() {
        val s = M.Session(listOf(main)); approach(s); s.confirm(east)
        s.fix(fix(100, 10000)); assertEquals(M.Next.StopAhead(stopA), s.next)
        s.fix(fix(130, 13000)); assertEquals(M.Next.StopAhead(stopB), s.next)
        s.fix(M.Fix(M.Point(32.18, 34.903), 16000, 5.0)); assertEquals(M.Next.Unsure, s.next)
    }

    @Test fun ambiguousVariantsDoNotGuessStop() {
        val variant = M.Pattern(east, shape, listOf(M.Stop("9","Different",110), stopB, stopC))
        val s = M.Session(listOf(main, variant)); approach(s)
        assertEquals(1, s.candidates.size); s.confirm(east)
        assertEquals(M.Next.Unsure, s.next)
        s.fix(fix(142, 11000)); assertEquals(M.Next.StopAhead(stopB), s.next)
    }

    @Test fun stationaryPoorAndDiscontinuousSamplesNeverGuess() {
        val s = M.Session(listOf(main)); s.fix(fix(20, 0)); s.fix(fix(24, 3000)); s.fix(fix(18, 6000)); s.fix(fix(80, 9000, 90.0))
        assertEquals(6000L, s.lastGood); assertTrue(s.candidates.isEmpty())
        s.fix(fix(140, 25000)); assertTrue(s.candidates.isEmpty())
        s.reset(); assertNull(s.lastGood); assertNull(s.selected)
    }
}
