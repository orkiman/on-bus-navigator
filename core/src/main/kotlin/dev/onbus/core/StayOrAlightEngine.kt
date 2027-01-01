package dev.onbus.core

import java.time.Duration
import java.time.Instant

/**
 * Core "stay on this bus or get off now?" decision engine.
 *
 * Built on the canonical [Transit] / [Ports] types so any real or replay provider
 * (Ministry SIRI-SM, Stride, GTFS static, synthetic fixture) can feed it without
 * duplicating trip/stop models.
 *
 * Supports Israel's SIRI-SM 2.8 realities transparently: when an onward departure
 * is derived from an arrival prediction instead of an independent departure field,
 * the recommendation still works while surfacing explicit [Caveat] flags.
 */
object StayOrAlightEngine {
    enum class Decision {
        GET_OFF_NOW,
        STAY_ON_UNTIL,
        SWITCHED_STOP,
        KEPT_CURRENT_PLAN,
        NO_ROUTE,
    }

    enum class Reason {
        FIRST_RECOMMENDATION,
        DELAY_BROKE_TRANSFER,
        FASTER_OPTION_FOUND,
        WALK_FROM_LATER_STOP_BEST,
        KEPT_PLAN_SMALL_SAVINGS,
        PREVIOUS_STOP_PASSED,
        NO_FEASIBLE_ONWARD,
    }

    enum class Caveat {
        /** Onward boarding time was estimated from ExpectedArrivalTime (e.g. MoT SIRI-SM 2.8). */
        ONWARD_DEPARTURE_ESTIMATED_FROM_ARRIVAL,
        /** At least one timing value came from static schedule rather than a live feed. */
        INCLUDES_SCHEDULE_ONLY_ESTIMATE,
        /** At least one timing value came from offline replay data. */
        INCLUDES_REPLAY_DATA,
        /** Transfer margin beyond the requested buffer is smaller than [Config.tightMarginWarning]. */
        TIGHT_TRANSFER_MARGIN,
        /** Current bus ETA is older than [Config.staleWarningAge]. */
        STALE_ARRIVAL_ESTIMATE,
    }

    enum class Confidence {
        LIVE_EXACT,
        LIVE_WITH_DERIVED_DEPARTURE,
        PARTIAL_LIVE_AND_SCHEDULE,
        SCHEDULE_ONLY,
        REPLAY,
    }

    data class Config(
        val transferBuffer: Duration = Duration.ofMinutes(2),
        val minSwitchSavings: Duration = Duration.ofSeconds(60),
        val tightMarginWarning: Duration = Duration.ofSeconds(90),
        val staleWarningAge: Duration = Duration.ofSeconds(120),
        val arrivalNowThreshold: Duration = Duration.ofSeconds(45),
        val derivedDepartureDwell: Duration = Duration.ZERO,
    ) {
        init {
            require(!transferBuffer.isNegative) { "transferBuffer must be nonnegative" }
            require(!minSwitchSavings.isNegative) { "minSwitchSavings must be nonnegative" }
            require(!tightMarginWarning.isNegative) { "tightMarginWarning must be nonnegative" }
            require(!staleWarningAge.isNegative) { "staleWarningAge must be nonnegative" }
            require(!arrivalNowThreshold.isNegative) { "arrivalNowThreshold must be nonnegative" }
            require(!derivedDepartureDwell.isNegative) { "derivedDepartureDwell must be nonnegative" }
        }
    }

    data class OnwardLegOption(
        val option: OnwardOption,
        val departureFromStop: Instant? = null,
        val departureDerivedFromArrival: Boolean = false,
        val cancelled: Boolean = false,
    )

    data class EvaluatedStop(
        val call: StopCall,
        val busArrives: Instant,
        val busSource: TimingSource,
        val onward: OnwardOption,
        val marginBeyondBuffer: Duration?,
        val confidence: Confidence,
        val caveats: Set<Caveat>,
    ) {
        val arrivesAtDestination: Instant get() = onward.arrivesAtDestination
    }

    data class Recommendation(
        val decision: Decision,
        val reason: Reason,
        val recommended: EvaluatedStop?,
        val rankedOptions: List<EvaluatedStop>,
        val confidence: Confidence?,
        val caveats: Set<Caveat>,
    )

    /**
     * Evaluate every future stop on the rider's current trip and decide whether to get off now,
     * stay on until a later stop, keep the previous plan (hysteresis), or switch stops.
     *
     * [onwardOptionsFor] returns candidate onward options (transit transfers and/or walk-only)
     * given the earliest feasible departure time (`busArrival + transferBuffer`).
     */
    fun evaluate(
        futureArrivals: List<ArrivalEstimate>,
        lastPassedSequence: Int,
        destination: GeoPoint,
        now: Instant,
        previousStopSequence: Int? = null,
        config: Config = Config(),
        onwardOptionsFor: (OnwardQuery) -> List<OnwardLegOption>,
    ): Recommendation {
        val eligible = futureArrivals
            .filter { it.call.sequence > lastPassedSequence && !it.arrival.isBefore(now) }
            .sortedBy { it.call.sequence }

        if (eligible.isEmpty()) {
            return Recommendation(
                decision = Decision.NO_ROUTE,
                reason = Reason.NO_FEASIBLE_ONWARD,
                recommended = null,
                rankedOptions = emptyList(),
                confidence = null,
                caveats = emptySet(),
            )
        }

        val evaluated = eligible.flatMap { estimate ->
            val query = estimate.toOnwardQuery(config.transferBuffer, destination)
            val busStale = estimate.source == TimingSource.LIVE &&
                estimate.observedAt?.let { Duration.between(it, now) >= config.staleWarningAge } == true

            onwardOptionsFor(query).mapNotNull { candidate ->
                if (candidate.cancelled) return@mapNotNull null

                val effectiveDeparture = candidate.departureFromStop?.let { dep ->
                    if (candidate.departureDerivedFromArrival) dep.plus(config.derivedDepartureDwell) else dep
                }

                // If a departure time is known, verify the rider can actually make it after buffer.
                val margin: Duration? = when {
                    candidate.option.mode == OnwardMode.WALK_ONLY -> null
                    effectiveDeparture != null -> {
                        val gap = Duration.between(query.notBefore, effectiveDeparture)
                        if (gap.isNegative) return@mapNotNull null
                        gap
                    }
                    else -> null
                }

                if (candidate.option.arrivesAtDestination.isBefore(query.notBefore)) return@mapNotNull null

                val caveats = buildSet {
                    if (candidate.departureDerivedFromArrival) add(Caveat.ONWARD_DEPARTURE_ESTIMATED_FROM_ARRIVAL)
                    if (estimate.source == TimingSource.SCHEDULE || candidate.option.timingSource == TimingSource.SCHEDULE) {
                        add(Caveat.INCLUDES_SCHEDULE_ONLY_ESTIMATE)
                    }
                    if (estimate.source == TimingSource.REPLAY || candidate.option.timingSource == TimingSource.REPLAY) {
                        add(Caveat.INCLUDES_REPLAY_DATA)
                    }
                    if (margin != null && margin < config.tightMarginWarning) add(Caveat.TIGHT_TRANSFER_MARGIN)
                    if (busStale) add(Caveat.STALE_ARRIVAL_ESTIMATE)
                }

                val confidence = classifyConfidence(
                    busSource = estimate.source,
                    onwardSource = candidate.option.timingSource,
                    derivedDeparture = candidate.departureDerivedFromArrival,
                )

                EvaluatedStop(
                    call = estimate.call,
                    busArrives = estimate.arrival,
                    busSource = estimate.source,
                    onward = candidate.option,
                    marginBeyondBuffer = margin,
                    confidence = confidence,
                    caveats = caveats,
                )
            }
        }.sortedWith(
            compareBy<EvaluatedStop> { it.arrivesAtDestination }
                .thenBy { it.call.sequence }
                .thenBy { if (it.onward.mode == OnwardMode.TRANSIT) 0 else 1 },
        )

        if (evaluated.isEmpty()) {
            return Recommendation(
                decision = Decision.NO_ROUTE,
                reason = Reason.NO_FEASIBLE_ONWARD,
                recommended = null,
                rankedOptions = emptyList(),
                confidence = null,
                caveats = emptySet(),
            )
        }

        val best = evaluated.first()
        val prevPlan = previousStopSequence?.let { seq ->
            evaluated.firstOrNull { it.call.sequence == seq }
        }

        val (chosen, decision, reason) = when {
            previousStopSequence == null -> {
                val action = if (Duration.between(now, best.busArrives) <= config.arrivalNowThreshold) {
                    Decision.GET_OFF_NOW
                } else {
                    Decision.STAY_ON_UNTIL
                }
                val why = if (best.onward.mode == OnwardMode.WALK_ONLY && evaluated.size > 1) {
                    Reason.WALK_FROM_LATER_STOP_BEST
                } else {
                    Reason.FIRST_RECOMMENDATION
                }
                Triple(best, action, why)
            }

            prevPlan == null -> {
                val passed = previousStopSequence <= lastPassedSequence ||
                    eligible.none { it.call.sequence == previousStopSequence }
                val why = when {
                    passed -> Reason.PREVIOUS_STOP_PASSED
                    else -> Reason.DELAY_BROKE_TRANSFER
                }
                val action = if (Duration.between(now, best.busArrives) <= config.arrivalNowThreshold) {
                    Decision.GET_OFF_NOW
                } else {
                    Decision.SWITCHED_STOP
                }
                Triple(best, action, why)
            }

            best.call.sequence == prevPlan.call.sequence -> {
                val action = if (Duration.between(now, prevPlan.busArrives) <= config.arrivalNowThreshold) {
                    Decision.GET_OFF_NOW
                } else {
                    Decision.KEPT_CURRENT_PLAN
                }
                Triple(prevPlan, action, Reason.KEPT_PLAN_SMALL_SAVINGS)
            }

            Duration.between(best.arrivesAtDestination, prevPlan.arrivesAtDestination) < config.minSwitchSavings -> {
                val action = if (Duration.between(now, prevPlan.busArrives) <= config.arrivalNowThreshold) {
                    Decision.GET_OFF_NOW
                } else {
                    Decision.KEPT_CURRENT_PLAN
                }
                Triple(prevPlan, action, Reason.KEPT_PLAN_SMALL_SAVINGS)
            }

            else -> {
                val why = if (best.onward.mode == OnwardMode.WALK_ONLY && best.call.sequence > prevPlan.call.sequence) {
                    Reason.WALK_FROM_LATER_STOP_BEST
                } else {
                    Reason.FASTER_OPTION_FOUND
                }
                val action = if (Duration.between(now, best.busArrives) <= config.arrivalNowThreshold) {
                    Decision.GET_OFF_NOW
                } else {
                    Decision.SWITCHED_STOP
                }
                Triple(best, action, why)
            }
        }

        return Recommendation(
            decision = decision,
            reason = reason,
            recommended = chosen,
            rankedOptions = evaluated,
            confidence = chosen.confidence,
            caveats = chosen.caveats,
        )
    }

    private fun classifyConfidence(
        busSource: TimingSource,
        onwardSource: TimingSource,
        derivedDeparture: Boolean,
    ): Confidence = when {
        busSource == TimingSource.REPLAY || onwardSource == TimingSource.REPLAY -> Confidence.REPLAY
        busSource == TimingSource.SCHEDULE && onwardSource == TimingSource.SCHEDULE -> Confidence.SCHEDULE_ONLY
        busSource == TimingSource.SCHEDULE || onwardSource == TimingSource.SCHEDULE -> Confidence.PARTIAL_LIVE_AND_SCHEDULE
        derivedDeparture -> Confidence.LIVE_WITH_DERIVED_DEPARTURE
        else -> Confidence.LIVE_EXACT
    }
}
