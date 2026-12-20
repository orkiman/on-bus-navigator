package dev.onbus.core

import kotlin.math.*

/** Offline geometry matching. Coordinates and recent fixes are memory-only. */
object PilotMatcher {
    private const val X = 94_180.0
    private const val Y = 111_320.0
    data class Point(val lat: Double, val lon: Double) {
        fun distance(other: Point) = hypot((lon - other.lon) * X, (lat - other.lat) * Y)
    }
    data class Fix(val point: Point, val millis: Long, val accuracy: Double)
    data class Stop(val code: String, val name: String, val metres: Int)
    data class Line(val number: String, val destination: String, val operator: String)
    data class Pattern(val line: Line, val shape: Shape, val stops: List<Stop>)
    data class Match(val pattern: Pattern, val score: Double, val progress: Double)
    data class Candidate(val line: Line, val score: Double)
    sealed interface Next {
        data class StopAhead(val stop: Stop) : Next
        data object Unsure : Next
        data object AtEnd : Next
    }

    class Shape(points: List<Point>) {
        internal data class Projection(val distance: Double, val progress: Double)
        private data class Edge(val a: Point, val dx: Double, val dy: Double, val len: Double, val start: Double)
        private val edges: List<Edge>
        private val minLat = points.minOf { it.lat } - 0.002
        private val maxLat = points.maxOf { it.lat } + 0.002
        private val minLon = points.minOf { it.lon } - 0.002
        private val maxLon = points.maxOf { it.lon } + 0.002
        init {
            var start = 0.0
            edges = points.zipWithNext().mapNotNull { (a, b) ->
                val dx = (b.lon - a.lon) * X
                val dy = (b.lat - a.lat) * Y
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
                val x = (p.lon - e.a.lon) * X
                val y = (p.lat - e.a.lat) * Y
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

    private fun findNext(matches: List<Match>): Next {
        val best = matches.firstOrNull() ?: return Next.Unsure
        val contenders = matches.takeWhile { it.score <= best.score+15 }
        val ahead = contenders.map { m -> m.pattern.stops.firstOrNull { it.metres + 18 >= m.progress } }
        if (ahead.all { it == null }) return Next.AtEnd
        val stop = ahead.first() ?: return Next.Unsure
        return if (ahead.all { it != null && it.code == stop.code && it.name == stop.name }) Next.StopAhead(stop) else Next.Unsure
    }

    /** Preserve route hypotheses through a normal stop, but hide the answer off-route. */
    class Session(private val patterns: List<Pattern>) {
        private val fixes = ArrayDeque<Fix>()
        private var matches = emptyList<Match>()
        var selected: Line? = null
            private set
        val candidates: List<Candidate> get() = candidates(matches)
        private var active = emptyList<Match>()
        var lastGood: Long? = null
            private set
        val moving: Boolean get() = isMoving(fixes.toList())
        val next: Next get() = findNext(active)

        fun fix(f: Fix) {
            if (!f.point.lat.isFinite() || !f.point.lon.isFinite() || !f.accuracy.isFinite() ||
                f.accuracy !in 0.01..55.0 || (lastGood != null && f.millis <= lastGood!!)) return
            val lapse = lastGood?.let { f.millis - it } ?: 0L
            if (lapse > 12_000L) { fixes.clear(); matches = emptyList(); active = emptyList() }
            lastGood = f.millis
            fixes.addLast(f)
            while (fixes.size > 12 || f.millis - fixes.first().millis > 12_000L) fixes.removeFirst()
            if (selected == null) {
                matches = rank(patterns, fixes.toList())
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

        fun confirm(line: Line): Boolean {
            val ranked = matches.filter { it.pattern.line == line }
            if (ranked.isEmpty()) return false
            selected = line; active = ranked
            return true
        }

        fun reset() { fixes.clear(); matches = emptyList(); active = emptyList(); selected = null; lastGood = null }
    }
}
