package dev.onbus.core

import java.time.Duration
import java.time.Instant

/** The offline replay keeps the decision point fixed just before the first stop. */
object DemoRide {
    val movingFix: GpsFix = SharonReplay.fixes.last()
    val lines: List<Line> = listOf(
        Line(SharonReplay.bus.line, "מערבה", "מתאים לכיוון הנסיעה בהדגמה"),
        Line("R2", "מערבה", "חולק את קטע הדרך הזה בהדגמה"),
    )
    val primaryLine: String get() = SharonReplay.bus.line

    data class Line(val number: String, val direction: String, val reason: String)
    data class Plan(val call: StopCall, val busArrives: Instant, val onward: OnwardOption)

    fun recommend(line: String, delayed: Boolean, afterSequence: Int = 0): Plan? {
        if (line != primaryLine) return null
        val delay = if (delayed) Duration.ofMinutes(5) else Duration.ZERO
        return SharonReplay.estimates(delay)
            .filter { it.call.sequence > afterSequence && it.arrival.isAfter(movingFix.recordedAt) }
            .flatMap { estimate ->
                val query = estimate.toOnwardQuery(SharonReplay.buffer, SharonReplay.destination)
                val result = SharonReplay.onward(query) as? OnwardResult.Options
                result?.routes.orEmpty().filter { !it.arrivesAtDestination.isBefore(query.notBefore) }
                    .map { Plan(estimate.call, estimate.arrival, it) }
            }
            .minWithOrNull(compareBy<Plan> { it.onward.arrivesAtDestination }.thenBy { it.call.sequence })
    }
}
