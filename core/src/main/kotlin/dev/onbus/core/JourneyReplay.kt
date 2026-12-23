package dev.onbus.core

import dev.onbus.core.ExactRide as Ride
import dev.onbus.core.StopForecastReplay as Forecast
import java.time.Instant
import java.time.LocalDate

/** All timestamps, vehicle observations, and trip IDs in this exercise are synthetic. */
object JourneyReplay {
    enum class Stage { CHOOSE_LINE, NO_TRIP, ONBOARD, AT_ALIGHTING_STOP, NO_DEPARTURE_FORECAST, TOO_TIGHT }
    enum class Line { FIXTURE_WEST, OTHER_DIRECTION }
    data class Screen(val stage: Stage, val evaluation: Forecast.Evaluation? = null)
    private val day = LocalDate.of(2026, 12, 21)
    private val now = Instant.parse("2026-12-21T05:28:00Z")
    private const val session = "journey-replay-v1"
    private val west = Ride.Variant("fixture", "fixture-15-west", "west")
    private val alternative = Ride.Variant("fixture", "fixture-15-west-alternative", "west")
    private val trip = Ride.Trip(day, west, "fixture-onboard-15-west")
    private val onward = Ride.Trip(day, Ride.Variant("fixture", "fixture-15-east", "east"), "fixture-onward-15-east")
    private val previous = Ride.Call(trip, 14, "36561")
    private val passed = Ride.Call(trip, 15, "39822")
    private val alighting = Ride.Call(trip, 16, "37034")
    private val boarding = Ride.Call(onward, 19, "37031")
    private val registry = Ride.Registry(day, mapOf(trip to setOf(previous, passed, alighting), onward to setOf(boarding)))
    private val variants = setOf(west, alternative)
    // Prior local OTP reroute for 37034 to 37031: 327 m, 243 s. The buffer is an exercise parameter.
    private val walk = Forecast.FootLink(327, 243, 60)

    private fun frame(at: Instant, first: Boolean): Ride.Frame {
        val produced = at.minusSeconds(if (first) 18 else 6)
        val phone = Ride.Position(Ride.Geo(32.173927, if (first) 34.9152 else 34.9148), 7.0, produced.minusMillis(150))
        val vehicle = Ride.Position(phone.point.copy(lat = phone.point.lat + .000030), 8.0, produced.minusMillis(300))
        return Ride.Frame("controlled-position-replay-v1", session, day, produced, phone, variants,
            listOf(Ride.Vehicle("fixture-vehicle", west, trip, vehicle, if (first) previous else passed)))
    }

    fun display(line: Line?, atStop: Boolean = false, missingDeparture: Boolean = false, arrivalDelayed: Boolean = false): Screen {
        if (line == null) return Screen(Stage.CHOOSE_LINE)
        if (line != Line.FIXTURE_WEST) return Screen(Stage.NO_TRIP)
        val at = if (atStop) now.plusSeconds(20) else now
        val proof = Ride.resolve(Ride.PatternChoice(session, day, "15", variants), listOf(frame(at, true), frame(at, false)), registry, at)
        val arrival = Forecast.Estimate(Forecast.Key(alighting, Forecast.Event.ARRIVAL), "controlled-stop-forecast-v1",
            now.plusSeconds(if (arrivalDelayed) 60 else 20), at.minusSeconds(8))
        val departure = Forecast.Estimate(Forecast.Key(boarding, Forecast.Event.DEPARTURE), "controlled-stop-forecast-v1",
            now.plusSeconds(363), at.minusSeconds(8))
        val evaluation = Forecast.compare(proof, session, alighting, boarding, registry, listOf(arrival),
            if (missingDeparture) emptyList() else listOf(departure), walk, at)
        val stage = when (evaluation.result) {
            Forecast.Outcome.POSSIBLE_IN_REPLAY -> if (atStop) Stage.AT_ALIGHTING_STOP else Stage.ONBOARD
            Forecast.Outcome.SCHEDULE_ONLY -> Stage.NO_DEPARTURE_FORECAST
            Forecast.Outcome.NOT_ENOUGH_TIME_IN_REPLAY -> Stage.TOO_TIGHT
            else -> Stage.NO_TRIP
        }
        return Screen(stage, evaluation)
    }
}
