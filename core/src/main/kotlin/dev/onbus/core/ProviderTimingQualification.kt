package dev.onbus.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** Adapter-acceptance check only. No network, rider-facing alert, or permission is created here. */
object ProviderTimingQualification {
    enum class Role { INBOUND_ARRIVAL, ONWARD_DEPARTURE }
    enum class Origin { STOP_EVENT_FORECAST, TIMETABLE, POSITION_ONLY, UNKNOWN }
    enum class IssueClock { FORECAST_ISSUED_AT, DELIVERY_TIMESTAMP, VEHICLE_RECORDED_AT, UNKNOWN }
    /**
     * STRICT_CONTRACT requires CEN-style independent departure and forecast-issue clocks.
     * MOT_ISRAEL_PRAGMATIC accepts MoT SIRI-SM 2.8 realities (vehicle/delivery clocks and arrival-only
     * estimates on the onward leg) while explicitly surfacing caveats instead of disguising them.
     */
    enum class Mode { STRICT_CONTRACT, MOT_ISRAEL_PRAGMATIC }
    enum class Caveat { DEPARTURE_ESTIMATED_FROM_ARRIVAL, USING_VEHICLE_RECORDED_CLOCK, USING_DELIVERY_CLOCK }
    enum class Outcome { HELD, READY_FOR_OFFBOARD_REPLAY, USABLE_WITH_CAVEATS }
    enum class Status {
        NO_REVIEWED_CONTRACT, UNSUPPORTED_EVENT, NO_EXACT_CROSSWALK, AMBIGUOUS_CROSSWALK,
        NO_EXACT_STOP_EVENT, CONFLICTING_OBSERVATIONS, NOT_A_STOP_FORECAST,
        EVENT_CANCELLED_OR_SUPPRESSED, NO_FORECAST_ISSUE_CLOCK, STALE_OR_FUTURE,
        INVALID_TIMING, READY_FOR_REPLAY,
    }

    /** Given by a separate review; never derived from a provider payload or merely successful HTTP. */
    data class Review(val provider: String, val reviewReference: String, val roles: Set<Role>)
    data class ExternalCall(val provider: String, val serviceDay: LocalDate, val operator: String, val route: String,
                            val direction: String, val trip: String, val stop: String, val sequence: Int) {
        fun complete() = sequence > 0 && listOf(provider, operator, route, direction, trip, stop).all(String::isNotBlank)
        fun journey() = listOf(provider, serviceDay.toString(), operator, route, direction, trip)
    }
    data class Binding(val external: ExternalCall, val gtfs: ExactRide.Call)
    data class Observation(val call: ExternalCall, val role: Role, val origin: Origin, val issueClock: IssueClock,
                           val predictedAt: Instant?, val forecastIssuedAt: Instant?, val validUntil: Instant? = null,
                           val cancelledOrSuppressed: Boolean = false)
    data class Leg(val provider: String, val gtfs: ExactRide.Call)
    data class Finding(val status: Status, val caveats: Set<Caveat> = emptySet())
    data class PairFinding(val outcome: Outcome, val arrival: Finding, val departure: Finding) {
        val caveats: Set<Caveat> = arrival.caveats + departure.caveats
        val mayGuideRider: Boolean = outcome == Outcome.USABLE_WITH_CAVEATS
    }

    // Deliberately local policy for tests, not a claim about provider accuracy or SLA.
    private val ageLimit = Duration.ofSeconds(120)
    private val planningHorizon = Duration.ofMinutes(45)

    fun inspect(inbound: Leg, onward: Leg, registry: ExactRide.Registry, reviews: List<Review>,
                bindings: List<Binding>, observations: List<Observation>, now: Instant,
                mode: Mode = Mode.STRICT_CONTRACT): PairFinding {
        val a = check(Role.INBOUND_ARRIVAL, inbound, registry, reviews, bindings, observations, now, mode)
        val d = if (inbound.gtfs.trip == onward.gtfs.trip) Checked(Status.NO_EXACT_CROSSWALK) else
            check(Role.ONWARD_DEPARTURE, onward, registry, reviews, bindings, observations, now, mode)
        // A broken crosswalk must not make two GTFS trips into one physical provider journey.
        val departure = if (a.external != null && a.external.journey() == d.external?.journey())
            Checked(Status.AMBIGUOUS_CROSSWALK) else d
        val outcome = when {
            a.status != Status.READY_FOR_REPLAY || departure.status != Status.READY_FOR_REPLAY -> Outcome.HELD
            mode == Mode.MOT_ISRAEL_PRAGMATIC -> Outcome.USABLE_WITH_CAVEATS
            else -> Outcome.READY_FOR_OFFBOARD_REPLAY
        }
        return PairFinding(outcome, Finding(a.status, a.caveats), Finding(departure.status, departure.caveats))
    }

    private data class Checked(val status: Status, val external: ExternalCall? = null, val caveats: Set<Caveat> = emptySet())
    private fun check(role: Role, leg: Leg, registry: ExactRide.Registry, reviews: List<Review>,
                      bindings: List<Binding>, observations: List<Observation>, now: Instant, mode: Mode): Checked {
        val reviewed = reviews.filter { it.provider == leg.provider }.distinct().singleOrNull()
        if (reviewed == null || reviewed.provider.isBlank() || reviewed.reviewReference.isBlank())
            return Checked(Status.NO_REVIEWED_CONTRACT)
        val derivedDepartureAllowed = mode == Mode.MOT_ISRAEL_PRAGMATIC &&
            role == Role.ONWARD_DEPARTURE && Role.INBOUND_ARRIVAL in reviewed.roles
        if (role !in reviewed.roles && !derivedDepartureAllowed) return Checked(Status.UNSUPPORTED_EVENT)
        if (!registry.includes(leg.gtfs)) return Checked(Status.NO_EXACT_CROSSWALK)
        val matching = bindings.filter { it.gtfs == leg.gtfs && it.external.provider == leg.provider }.distinct()
        if (matching.isEmpty()) return Checked(Status.NO_EXACT_CROSSWALK)
        if (matching.size != 1) return Checked(Status.AMBIGUOUS_CROSSWALK)
        val key = matching.single().external
        if (!key.complete() || key.serviceDay != leg.gtfs.trip.serviceDay) return Checked(Status.NO_EXACT_CROSSWALK)
        if (bindings.any { it.external == key && it.gtfs != leg.gtfs }) return Checked(Status.AMBIGUOUS_CROSSWALK)
        fun found(status: Status, caveats: Set<Caveat> = emptySet()) = Checked(status, key, caveats)

        val caveats = mutableSetOf<Caveat>()
        val exactRoleMatches = observations.filter { it.call == key && it.role == role }.distinct()
        val seen = if (exactRoleMatches.isNotEmpty()) exactRoleMatches else if (derivedDepartureAllowed) {
            observations.filter { it.call == key && it.role == Role.INBOUND_ARRIVAL }.distinct()
                .also { if (it.isNotEmpty()) caveats += Caveat.DEPARTURE_ESTIMATED_FROM_ARRIVAL }
        } else emptyList()

        if (seen.isEmpty()) return found(Status.NO_EXACT_STOP_EVENT)
        if (seen.size != 1) return found(Status.CONFLICTING_OBSERVATIONS)
        val sample = seen.single()
        if (sample.cancelledOrSuppressed) return found(Status.EVENT_CANCELLED_OR_SUPPRESSED)
        if (sample.origin != Origin.STOP_EVENT_FORECAST) return found(Status.NOT_A_STOP_FORECAST)
        val issued = sample.forecastIssuedAt
        val clockAllowed = when (sample.issueClock) {
            IssueClock.FORECAST_ISSUED_AT -> issued != null
            IssueClock.VEHICLE_RECORDED_AT -> (mode == Mode.MOT_ISRAEL_PRAGMATIC && issued != null)
                .also { if (it) caveats += Caveat.USING_VEHICLE_RECORDED_CLOCK }
            IssueClock.DELIVERY_TIMESTAMP -> (mode == Mode.MOT_ISRAEL_PRAGMATIC && issued != null)
                .also { if (it) caveats += Caveat.USING_DELIVERY_CLOCK }
            IssueClock.UNKNOWN -> false
        }
        if (!clockAllowed || issued == null) return found(Status.NO_FORECAST_ISSUE_CLOCK)
        if (issued.isAfter(now) || Duration.between(issued, now) >= ageLimit ||
            sample.validUntil?.let { !now.isBefore(it) } == true) return found(Status.STALE_OR_FUTURE)
        val predicted = sample.predictedAt
        if (predicted == null || predicted.isBefore(now) || predicted.isBefore(issued) ||
            Duration.between(now, predicted) > planningHorizon) return found(Status.INVALID_TIMING)
        return found(Status.READY_FOR_REPLAY, caveats)
    }
}
