package dev.onbus.core

import kotlin.math.*

/** Offline geometry matching. Coordinates and recent fixes are memory-only. */
object PilotMatcher {
    private const val METERS_PER_DEGREE_LAT = 111_320.0
    data class Point(val lat: Double, val lon: Double) {
        fun distance(other: Point) = distanceMeters(GeoPoint(lat, lon), GeoPoint(other.lat, other.lon))
    }
    data class Fix(val point: Point, val millis: Long, val accuracy: Double)
    data class Stop(val code: String, val name: String, val metres: Int)
    data class Line(val number: String, val destination: String, val operator: String)
    data class Pattern(val line: Line, val shape: Shape, val stops: List<Stop>)
    data class Match(val pattern: Pattern, val score: Double, val progress: Double)
    data class Candidate(val line: Line, val score: Double)
    data class LineSuggestion(val line: Line, val suggestedByLocation: Boolean, val score: Double? = null)
    sealed interface Next {
        data class StopAhead(val stop: Stop) : Next
        data object Unsure : Next
        data object AtEnd : Next
    }

    class Shape(points: List<Point>) {
        internal data class Projection(val distance: Double, val progress: Double)
        private data class Edge(val a: Point, val dx: Double, val dy: Double, val len: Double, val start: Double)
        private val refLat = points.map { it.lat }.average()
        private val lonScale = METERS_PER_DEGREE_LAT * cos(Math.toRadians(refLat)).coerceAtLeast(1e-6)
        private val edges: List<Edge>
        private val minLat = points.minOf { it.lat } - 0.002
        private val maxLat = points.maxOf { it.lat } + 0.002
        private val minLon = points.minOf { it.lon } - 0.002
        private val maxLon = points.maxOf { it.lon } + 0.002
        init {
            var start = 0.0
            edges = points.zipWithNext().mapNotNull { (a, b) ->
                val dx = (b.lon - a.lon) * lonScale
                val dy = (b.lat - a.lat) * METERS_PER_DEGREE_LAT
                val len = hypot(dx, dy)
                if (len < 0.01) null else Edge(a, dx, dy, len, start).also { start += len }
            }
        }
        internal fun project(p: Point, radius: Double, minProgress: Double, maxProgress: Double): Projection? {
            if (p.lat !in minLat..maxLat || p.lon !in minLon..maxLon) return null
            var best2 = radius * radius
            var result: Projection? = null
            for (e in edges) {
                if (e.start + e.len < minProgress || e.start > maxProgress) continue
                val x = (p.lon - e.a.lon) * lonScale
                val y = (p.lat - e.a.lat) * METERS_PER_DEGREE_LAT
                if (x !in min(0.0, e.dx) - radius..max(0.0, e.dx) + radius ||
                    y !in min(0.0, e.dy) - radius..max(0.0, e.dy) + radius) continue
                val lo = max(0.0, (minProgress - e.start) / e.len)
                val hi = min(1.0, (maxProgress - e.start) / e.len)
                val t = ((x * e.dx + y * e.dy) / (e.len * e.len)).coerceIn(lo, hi)
                val off2 = (x - e.dx*t).pow(2) + (y - e.dy*t).pow(2)
                if (off2 < best2) {
                    best2 = off2
                    result = Projection(sqrt(off2), e.start + t * e.len)
                }
            }
            return result
        }
    }

    /** Require coherent movement, not a single fix or a reported speed. */
    fun isMoving(fixes: List<Fix>): Boolean {
        if (fixes.size < 3) return false
        val dt = (fixes.last().millis - fixes.first().millis) / 1_000.0
        val direct = fixes.first().point.distance(fixes.last().point)
        val travel = fixes.zipWithNext().sumOf { (a, b) -> a.point.distance(b.point) }
        return dt >= 5 && direct >= max(32.0, (fixes.first().accuracy + fixes.last().accuracy)*0.85) &&
            direct / dt >= 1.4 && direct / dt <= 34 && travel <= direct*1.9
    }

    fun rank(patterns: List<Pattern>, fixes: List<Fix>): List<Match> {
        if (!isMoving(fixes)) return emptyList()
        val span = fixes.first().point.distance(fixes.last().point)
        val scores = mutableMapOf<Shape, Pair<Double, Double>?>()
        fun score(shape: Shape): Pair<Double, Double>? {
            val projections = fixes.map { f ->
                shape.project(f.point, (f.accuracy*0.8+24).coerceIn(32.0, 60.0), 0.0, Double.POSITIVE_INFINITY)
                    ?: return null
            }
            val advance = projections.last().progress - projections.first().progress
            if (advance < span*0.52 || advance > span*2.4+25) return null
            if (projections.zipWithNext().any { (a, b) -> b.progress < a.progress-22 }) return null
            return projections.map { it.distance }.average() + abs(advance-span)*0.13 to projections.last().progress
        }
        return patterns.mapNotNull { pattern ->
            if (!scores.containsKey(pattern.shape)) scores[pattern.shape] = score(pattern.shape)
            val (score, progress) = scores[pattern.shape] ?: return@mapNotNull null
            if (progress < pattern.stops.first().metres-65 || progress > pattern.stops.last().metres+45) return@mapNotNull null
            Match(pattern, score, progress)
        }.sortedWith(compareBy({it.score}, {it.pattern.line.number}, {it.pattern.line.destination}))
    }

    fun candidates(matches: List<Match>): List<Candidate> = matches.distinctBy { it.pattern.line }
        .map { Candidate(it.pattern.line, it.score) }

    /**
     * Manual-first UX helper: always returns every unique line in [allLines],
     * floating GPS-matched lines to the top without blocking manual choice when GPS is weak or stationary.
     */
    fun suggestLines(patterns: List<Pattern>, allLines: List<Line>, fixes: List<Fix>): List<LineSuggestion> {
        val ranked = candidates(rank(patterns, fixes))
        val suggestedScores = ranked.associate { it.line to it.score }
        val suggested = ranked.map { LineSuggestion(it.line, suggestedByLocation = true, score = it.score) }
        val remaining = allLines.distinct().filter { it !in suggestedScores }
            .sortedWith(compareBy({ it.number.toIntOrNull() ?: Int.MAX_VALUE }, { it.number }, { it.destination }))
            .map { LineSuggestion(it, suggestedByLocation = false, score = null) }
        return suggested + remaining
    }

    private fun findNext(matches: List<Match>): Next {
        val best = matches.firstOrNull() ?: return Next.Unsure
        val contenders = matches.takeWhile { it.score <= best.score+15 }
        val ahead = contenders.map { m -> m.pattern.stops.firstOrNull { it.metres + 18 >= m.progress } }
        if (ahead.all { it == null }) return Next.AtEnd
        val stop = ahead.first() ?: return Next.Unsure
        return if (ahead.all { it != null && it.code == stop.code && it.name == stop.name }) Next.StopAhead(stop) else Next.Unsure
    }

    data class Choice(val line: Line, val available: Boolean)

    /** A chooser session keeps display order separate from current evidence. */
    class Session(private val patterns: List<Pattern>) {
        private data class Held(val match: Match, val anchor: Fix)
        private val fixes = ArrayDeque<Fix>()
        private val order = linkedSetOf<Line>()
        private val held = linkedMapOf<Pattern, Held>()
        private var available = emptyList<Match>()
        private var active = emptyList<Match>()
        var selected: Line? = null
            private set
        var lastGood: Long? = null
            private set
        val moving: Boolean get() = isMoving(fixes.toList())
        val candidates: List<Candidate> get() = candidates(available)

        fun isFresh(now: Long) = lastGood?.let { now - it in 0L..MAX_FIX_GAP } == true
        fun next(now: Long): Next = if (isFresh(now)) findNext(active) else Next.Unsure
        fun choices(now: Long): List<Choice> {
            val valid = if (isFresh(now)) available.mapTo(hashSetOf()) { it.pattern.line } else emptySet()
            return order.map { Choice(it, it in valid) }
        }

        fun fix(f: Fix) {
            val previous = lastGood
            if (!f.point.lat.isFinite() || !f.point.lon.isFinite() || !f.accuracy.isFinite() ||
                f.accuracy !in 0.01..55.0 || (previous != null && f.millis <= previous)) return
            val lapse = previous?.let { f.millis - it } ?: 0L
            if (lapse > MAX_FIX_GAP) {
                fixes.clear()
                held.clear()
                available = emptyList()
                active = emptyList()
            }
            lastGood = f.millis
            fixes.addLast(f)
            while (fixes.size > 12 || f.millis - fixes.first().millis > MAX_FIX_GAP) fixes.removeFirst()
            if (selected == null) {
                updateChooser(f)
                return
            }
            if (active.isEmpty()) {
                active = rank(patterns.filter { it.line == selected }, fixes.toList())
                return
            }
            active = active.mapNotNull { m ->
                val p = m.pattern.shape.project(f.point, (f.accuracy + 26).coerceIn(35.0, 65.0),
                    max(0.0, m.progress-15), m.progress + 33*lapse/1_000 + 28) ?: return@mapNotNull null
                Match(m.pattern, m.score*0.82 + p.distance*0.18, max(m.progress, p.progress))
            }.sortedBy { it.score }
        }

        private fun updateChooser(f: Fix) {
            val ranked = rank(patterns, fixes.toList())
            val rankedPatterns = ranked.mapTo(hashSetOf()) { it.pattern }
            // A red light gives fresh nearby samples without new movement. Don't reset the
            // pause clock/anchor from jitter; only new moving matches can renew evidence.
            val iterator = held.entries.iterator()
            while (iterator.hasNext()) {
                val (pattern, snapshot) = iterator.next()
                if (pattern in rankedPatterns) continue
                if (f.millis - snapshot.anchor.millis > MAX_HOLD ||
                    f.point.distance(snapshot.anchor.point) > HOLD_RADIUS ||
                    pattern.shape.project(f.point, (f.accuracy*0.8+24).coerceIn(32.0, 60.0),
                        max(0.0, snapshot.match.progress-HOLD_RADIUS), snapshot.match.progress+HOLD_RADIUS) == null) {
                    iterator.remove()
                }
            }
            for (m in ranked) {
                held[m.pattern] = Held(m, f)
                order.add(m.pattern.line)
            }
            // Keep the last moving progress, not a noisy stationary GPS jump, as the
            // seed for the next-stop tracker. Held matches cannot nominate a new line.
            available = (ranked + held.values.filter { it.match.pattern !in rankedPatterns }.map { it.match })
                .sortedBy { it.score }
        }

        fun confirm(line: Line, now: Long): Boolean {
            if (selected != null || !isFresh(now)) return false
            val valid = available.filter { it.pattern.line == line }
            if (valid.isEmpty()) return false
            selected = line
            active = valid
            return true
        }

        /** Suspend tracking: keep only the rider's explicit choice, never location or progress. */
        fun forgetTracking() {
            fixes.clear(); order.clear(); held.clear(); available = emptyList(); active = emptyList()
            lastGood = null
        }

        /** Restore from Android task state only. The feed must still contain this exact choice. */
        fun restoreSelection(line: Line) {
            require(selected == null)
            forgetTracking()
            selected = line.takeIf { key -> patterns.any { it.line == key } }
        }

        fun reset() {
            forgetTracking()
            selected = null
        }

        private companion object {
            const val MAX_FIX_GAP = 12_000L
            const val MAX_HOLD = 75_000L
            const val HOLD_RADIUS = 32.0
        }
    }
}
