package dev.onbus.core

import dev.onbus.core.ExactRide as Ride
import dev.onbus.core.StopForecastReplay as Forecast
import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant

/** One dated static route with a separate replay-only proof. Never emits real rider guidance. */
class IntegratedPreflight(val plan: Plan) {
    data class Stop(val id: String, val code: String, val name: String, val sequence: Int,
                    val arrival: Long, val departure: Long) {
        init { require(id.isNotBlank() && code.isNotBlank() && sequence > 0 && arrival in 0..172799 && departure in arrival..172799) }
    }
    data class Leg(val tripId: String, val routeId: String, val direction: String, val headsign: String,
                   val line: String, val origin: Stop, val end: Stop) {
        init { require(tripId.isNotBlank() && routeId.isNotBlank() && direction.isNotBlank() && origin.sequence < end.sequence && origin.departure <= end.arrival) }
    }
    data class Plan(val day: LocalDate, val snapshot: LocalDate, val inbound: Leg, val onward: Leg, val allowance: Int) {
        init {
            require(day >= snapshot && inbound.tripId != onward.tripId && inbound.routeId != onward.routeId)
            require(inbound.end.id == onward.origin.id && inbound.end.code == onward.origin.code)
            require(onward.origin.departure > inbound.end.arrival && allowance in 1..600)
        }
    }
    enum class Direction { CANDIDATE, OPPOSITE }
    enum class Input { NO_FORECASTS, SIMULATED, SIMULATED_NO_ONWARD, SIMULATED_LATE, SIMULATED_STALE, SIMULATED_CANCELLED }
    enum class Phase { CHOOSE_LINE, CHOOSE_DESTINATION, WRONG_DIRECTION, OTHER_DESTINATION, TIMETABLE_ONLY,
        SIMULATED_ONBOARD, SIMULATED_ALIGHTING, SIMULATED_TOO_TIGHT, SIMULATED_UNAVAILABLE, NO_TRIP }
    data class Screen(val phase: Phase, val assessment: Forecast.Evaluation? = null,
                      val siri: SiriInspection? = null) {
        val mayGuideRider = false
    }
    /** An explicit crosswalk input, not a transformation of the GTFS ID or public line number. */
    data class SiriBinding(val serviceDay: LocalDate, val gtfsTripId: String, val sourceCall: SiriSmOffline.CallRef)
    data class SiriInspection(val arrival: SiriSmOffline.Reading? = null, val departure: SiriSmOffline.Reading? = null,
                              val rejection: SiriSmOffline.Rejection? = null, val bindingsMatchPlan: Boolean = false)

    /** Exercise the data-to-screen gate without enabling the separate, synthetic training alert. */
    fun screenFromSiri(direction: Direction?, destination: String?, report: SiriSmOffline.Result,
                       arrival: SiriBinding, departure: SiriBinding, now: Instant): Screen {
        val screen = screen(direction, destination, Input.NO_FORECASTS, atStop = false)
        if (screen.phase != Phase.TIMETABLE_ONLY) return screen
        fun SiriBinding.matches(call: Ride.Call) = serviceDay == call.trip.serviceDay &&
            gtfsTripId == call.trip.gtfsTripId && sourceCall.stopCode == call.stopCode &&
            sourceCall.order == call.sequence &&
            // In Israel's MoT SIRI-SM feed, LineRef carries the GTFS route_id (e.g. 16812), not the published line number ("15").
            sourceCall.journey.line == call.trip.variant.routeRef
        if (!arrival.matches(alight) || !departure.matches(board) || arrival.sourceCall.journey == departure.sourceCall.journey)
            return screen.copy(siri = SiriInspection())
        val inspection = when (report) {
            is SiriSmOffline.Result.Rejected -> SiriInspection(rejection = report.reason, bindingsMatchPlan = true)
            is SiriSmOffline.Result.Parsed -> SiriInspection(
                SiriSmOffline.observe(report.delivery, arrival.sourceCall, SiriSmOffline.Event.ARRIVAL, now),
                SiriSmOffline.observe(report.delivery, departure.sourceCall, SiriSmOffline.Event.DEPARTURE, now),
                bindingsMatchPlan = true)
        }
        // Parsing does not prove who issued a forecast, when it was generated, actual trip identity,
        // or boarding cutoffs. Do not promote parsed input to Forecast.Estimate or expose a margin.
        return screen.copy(siri = inspection)
    }
    // One known stop destination, intentionally not a general geocoder or an address inference.
    private val destination = HebrewDestinationSearch.Point(plan.onward.end.code,plan.onward.end.name,0.0,0.0,
        "stop",null,listOf("השונית יורדי ים הרצליה", "יורדי ים"))
    fun search(text: String) = HebrewDestinationSearch.search(text,listOf(destination))

    private val session = "integrated-preflight-0.8"
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun afterMidnight(seconds: Long) = plan.day.atStartOfDay(zone).toLocalDateTime().plusSeconds(seconds).atZone(zone).toInstant()
    private val inbound = Ride.Trip(plan.day,Ride.Variant("fixture-metropoline",plan.inbound.routeId,plan.inbound.direction),plan.inbound.tripId)
    private val onward = Ride.Trip(plan.day,Ride.Variant("fixture-metropoline",plan.onward.routeId,plan.onward.direction),plan.onward.tripId)
    private val passed = Ride.Call(inbound,plan.inbound.origin.sequence,plan.inbound.origin.code)
    private val alight = Ride.Call(inbound,plan.inbound.end.sequence,plan.inbound.end.code)
    private val board = Ride.Call(onward,plan.onward.origin.sequence,plan.onward.origin.code)
    private val registry = Ride.Registry(plan.day,mapOf(inbound to setOf(passed,alight),onward to setOf(board)))
    private val variants = setOf(inbound.variant, inbound.variant.copy(routeRef = "unmatched-fixture-variant"))
    private val path = Forecast.FootLink(0,0,plan.allowance)

    private fun frame(now: Instant, first: Boolean): Ride.Frame {
        val timestamp = now.minusSeconds(if(first) 18 else 6)
        // Artificial, independent measurements of the same last-passed stop. Not user/vehicle data.
        val fix = Ride.Position(Ride.Geo(32.174,if(first) 34.9119 else 34.9115),7.0,timestamp.minusMillis(150))
        val bus = Ride.Position(fix.point.copy(lat=fix.point.lat+.00003),8.0,timestamp.minusMillis(300))
        return Ride.Frame("controlled-position-replay-v1",session,plan.day,timestamp,fix,variants,
            listOf(Ride.Vehicle("fixture-inbound",inbound.variant,inbound,bus,passed)))
    }

    fun screen(direction: Direction?, selectedDestination: String?, input: Input, atStop: Boolean): Screen {
        if(direction == null) return Screen(Phase.CHOOSE_LINE)
        if(direction != Direction.CANDIDATE) return Screen(Phase.WRONG_DIRECTION)
        if(selectedDestination == null) return Screen(Phase.CHOOSE_DESTINATION)
        if(selectedDestination != destination.id) return Screen(Phase.OTHER_DESTINATION)
        if(input == Input.NO_FORECASTS) return Screen(Phase.TIMETABLE_ONLY)
        val arrival = afterMidnight(plan.inbound.end.arrival+25)
        val now = if(atStop) arrival else arrival.minusSeconds(25)
        val proof = Ride.resolve(Ride.PatternChoice(session,plan.day,plan.inbound.line,variants),
            listOf(frame(now,true),frame(now,false)),registry,now)
        val incoming = Forecast.Estimate(Forecast.Key(alight,Forecast.Event.ARRIVAL),"controlled-stop-forecast-v1",arrival,now.minusSeconds(8))
        val departing = Forecast.Estimate(Forecast.Key(board,Forecast.Event.DEPARTURE),"controlled-stop-forecast-v1",
            if(input == Input.SIMULATED_LATE) arrival.plusSeconds(plan.allowance.toLong()) else afterMidnight(plan.onward.origin.departure-10),
            now.minusSeconds(if(input == Input.SIMULATED_STALE) 120 else 8),
            if(input == Input.SIMULATED_CANCELLED) Forecast.Disposition.CANCELLED else Forecast.Disposition.PREDICTED)
        val evaluation = Forecast.compare(proof,session,alight,board,registry,listOf(incoming),
            if(input == Input.SIMULATED_NO_ONWARD) emptyList() else listOf(departing),path,now)
        return Screen(when(evaluation.result) {
            Forecast.Outcome.POSSIBLE_IN_REPLAY -> if(atStop) Phase.SIMULATED_ALIGHTING else Phase.SIMULATED_ONBOARD
            Forecast.Outcome.SCHEDULE_ONLY -> Phase.TIMETABLE_ONLY
            Forecast.Outcome.NOT_ENOUGH_TIME_IN_REPLAY -> Phase.SIMULATED_TOO_TIGHT
            Forecast.Outcome.SERVICE_UNAVAILABLE_IN_REPLAY -> Phase.SIMULATED_UNAVAILABLE
            else -> Phase.NO_TRIP
        },evaluation)
    }
}
