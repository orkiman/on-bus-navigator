package dev.onbus.core

import dev.onbus.core.ProviderTimingQualification as Q
import dev.onbus.core.ProviderTimingQualification.Outcome.*
import dev.onbus.core.ProviderTimingQualification.Status.*
import java.time.Instant
import java.time.LocalDate
import kotlin.test.*

class ProviderTimingQualificationTest {
    private val date = LocalDate.of(2026,12,23)
    private val now = Instant.parse("2026-12-23T18:04:59Z")
    private val aTrip = ExactRide.Trip(date, ExactRide.Variant("fixture-operator","16812","0"), "fixture-gtfs-a")
    private val dTrip = ExactRide.Trip(date, ExactRide.Variant("fixture-operator","7924","0"), "fixture-gtfs-d")
    private val alight = ExactRide.Call(aTrip,20,"37030")
    private val board = ExactRide.Call(dTrip,18,"37030")
    private val reg = ExactRide.Registry(date,mapOf(aTrip to setOf(alight),dTrip to setOf(board)))
    private val src = "synthetic-source"
    private val aKey = Q.ExternalCall(src,date,"fixture-operator","provider-route-a","provider-direction-a","trip-a","provider-platform",120)
    private val dKey = Q.ExternalCall(src,date,"fixture-operator","provider-route-d","provider-direction-d","trip-d","provider-platform",118)
    private val aLeg = Q.Leg(src,alight)
    private val dLeg = Q.Leg(src,board)
    private val roleA = Q.Role.INBOUND_ARRIVAL
    private val roleD = Q.Role.ONWARD_DEPARTURE
    private val bindings = listOf(Q.Binding(aKey,alight),Q.Binding(dKey,board))
    private val recorded = now.minusSeconds(20)
    private val a = Q.Observation(aKey,roleA,Q.Origin.STOP_EVENT_FORECAST,Q.IssueClock.FORECAST_ISSUED_AT,now.plusSeconds(25),recorded)
    private val d = Q.Observation(dKey,roleD,Q.Origin.STOP_EVENT_FORECAST,Q.IssueClock.FORECAST_ISSUED_AT,now.plusSeconds(754),recorded)
    private val review = Q.Review(src,"synthetic test contract",setOf(roleA,roleD))
    private fun assess(rows: List<Q.Observation> = listOf(a,d), policy: List<Q.Review> = listOf(review),
                       map: List<Q.Binding> = bindings, onward: Q.Leg = dLeg, registry: ExactRide.Registry = reg) =
        Q.inspect(aLeg,onward,registry,policy,map,rows,now)
    private fun held(result: Q.PairFinding, arrival: Q.Status = READY_FOR_REPLAY, departure: Q.Status) {
        assertEquals(HELD, result.outcome)
        assertEquals(arrival, result.arrival.status)
        assertEquals(departure, result.departure.status)
        assertFalse(result.mayGuideRider)
    }

    @Test fun twoIndependentSyntheticStopEventsCanBeReplayedButNeverGuide() {
        val result = assess()
        assertEquals(READY_FOR_OFFBOARD_REPLAY,result.outcome)
        assertEquals(READY_FOR_REPLAY,result.arrival.status)
        assertEquals(READY_FOR_REPLAY,result.departure.status)
        assertFalse(result.mayGuideRider)
        // A replay can reveal a missed connection; eligibility is not a feasibility statement.
        assertEquals(READY_FOR_OFFBOARD_REPLAY,assess(listOf(a,d.copy(predictedAt=now.plusSeconds(10)))).outcome)
    }

    @Test fun reviewedProviderCanCoverArrivalOnlyEvenWithAnUnexpectedDepartureField() {
        held(assess(policy=listOf(review.copy(roles=setOf(roleA)))),departure=UNSUPPORTED_EVENT)
    }

    @Test fun receiptOfDataDoesNotCreateAnIndependentProviderReview() {
        held(assess(policy=emptyList()),NO_REVIEWED_CONTRACT,NO_REVIEWED_CONTRACT)
        held(assess(policy=listOf(review.copy(reviewReference=""))),NO_REVIEWED_CONTRACT,NO_REVIEWED_CONTRACT)
    }

    @Test fun twoReviewEntriesWithConflictingRulesAreNotApproved() {
        held(assess(policy=listOf(review,review.copy(roles=setOf(roleA)))),NO_REVIEWED_CONTRACT,NO_REVIEWED_CONTRACT)
    }

    @Test fun arrivalAtSecondBusStopDoesNotCountAsDeparture() {
        held(assess(listOf(a,d.copy(role=roleA))),departure=NO_EXACT_STOP_EVENT)
    }

    @Test fun missingFirstBusForecastAlsoHoldsThePair() {
        held(assess(listOf(d)),NO_EXACT_STOP_EVENT,READY_FOR_REPLAY)
    }

    @Test fun staticOrGpsObservationsNeverSubstituteForForecasts() {
        for (origin in listOf(Q.Origin.TIMETABLE,Q.Origin.POSITION_ONLY,Q.Origin.UNKNOWN))
            held(assess(listOf(a,d.copy(origin=origin))),departure=NOT_A_STOP_FORECAST)
    }

    @Test fun deliveryAndVehicleTimesAreNotIssueClockEvenIfFresh() {
        for (clock in listOf(Q.IssueClock.DELIVERY_TIMESTAMP,Q.IssueClock.VEHICLE_RECORDED_AT,Q.IssueClock.UNKNOWN))
            held(assess(listOf(a,d.copy(issueClock=clock))),departure=NO_FORECAST_ISSUE_CLOCK)
        held(assess(listOf(a,d.copy(forecastIssuedAt=null))),departure=NO_FORECAST_ISSUE_CLOCK)
    }

    @Test fun staleFutureAndExpiredAreEachHeld() {
        for (sample in listOf(d.copy(forecastIssuedAt=now.minusSeconds(120)),d.copy(forecastIssuedAt=now.plusSeconds(1)),d.copy(validUntil=now)))
            held(assess(listOf(a,sample)),departure=STALE_OR_FUTURE)
        assertEquals(READY_FOR_OFFBOARD_REPLAY,assess(listOf(a,d.copy(forecastIssuedAt=now.minusSeconds(119)))).outcome)
    }

    @Test fun pastMissingAndTooDistantPredictionIsInvalid() {
        for (estimate in listOf(null,now.minusSeconds(1),now.plusSeconds(2_701)))
            held(assess(listOf(a,d.copy(predictedAt=estimate))),departure=INVALID_TIMING)
    }

    @Test fun explicitCancelledOrSuppressedNeverEnablesTiming() {
        held(assess(listOf(a,d.copy(cancelledOrSuppressed=true))),departure=EVENT_CANCELLED_OR_SUPPRESSED)
    }

    @Test fun everyExternalIdentityFieldMustMatchForTheSameStopEvent() {
        for (different in listOf(dKey.copy(provider="other"),dKey.copy(serviceDay=date.plusDays(1)),dKey.copy(operator="other"),
            dKey.copy(route="other"),dKey.copy(direction="other"),dKey.copy(trip="other"),dKey.copy(stop="other"),dKey.copy(sequence=119)))
            held(assess(listOf(a,d.copy(call=different))),departure=NO_EXACT_STOP_EVENT)
    }

    @Test fun blankOrWrongDateCrosswalkAndUnknownGtfsCallFailClosed() {
        for (key in listOf(dKey.copy(trip=""),dKey.copy(serviceDay=date.minusDays(1))))
            held(assess(map=listOf(bindings.first(),Q.Binding(key,board))),departure=NO_EXACT_CROSSWALK)
        held(assess(registry=reg.copy(exactCalls=mapOf(aTrip to setOf(alight)))),departure=NO_EXACT_CROSSWALK)
    }

    @Test fun crosswalkMustBeOneToOneInBothDirections() {
        held(assess(map=bindings+Q.Binding(dKey.copy(trip="other"),board)),departure=AMBIGUOUS_CROSSWALK)
        held(assess(map=bindings+Q.Binding(dKey,board.copy(sequence=24))),departure=AMBIGUOUS_CROSSWALK)
    }

    @Test fun sameProviderJourneyCannotStandInForTwoDifferentTrips() {
        val same = aKey.copy(sequence=dKey.sequence)
        held(assess(listOf(a,d.copy(call=same)),map=listOf(bindings.first(),Q.Binding(same,board))),
            departure=AMBIGUOUS_CROSSWALK)
        held(assess(onward=aLeg),departure=NO_EXACT_CROSSWALK)
    }

    @Test fun identicalRecordsDoNotCreateCoverageButDifferentValuesConflict() {
        assertEquals(READY_FOR_OFFBOARD_REPLAY,assess(listOf(a,a,d,d),map=bindings+bindings).outcome)
        held(assess(listOf(a,d,d.copy(predictedAt=now.plusSeconds(10)))),departure=CONFLICTING_OBSERVATIONS)
    }

    @Test fun actualMinistryProfileFixtureHasNoUsableClockAndNoSecondBusDeparture() {
        val f = xmlFixture("mot-arrivals-only.xml", SiriSmOffline.Profile.MOT_NORMAL_XML)
        assertEquals(SiriSmOffline.State.OBSERVED_IN_XML, f.first.state)
        assertEquals(SiriSmOffline.State.PROFILE_DOES_NOT_DOCUMENT_DEPARTURE, f.second.state)
        val arrivalOnly = review.copy(roles=setOf(roleA))
        val projected = a.copy(predictedAt=f.first.expected, issueClock=Q.IssueClock.VEHICLE_RECORDED_AT, forecastIssuedAt=null)
        held(assess(listOf(projected), policy=listOf(arrivalOnly)), NO_FORECAST_ISSUE_CLOCK, UNSUPPORTED_EVENT)
    }

    @Test fun actualCenFixtureShowsSeparateFieldsButNeitherHasAPredictionIssueClock() {
        val f = xmlFixture("cen-independent-departure.xml", SiriSmOffline.Profile.CEN_XML_FIXTURE)
        assertEquals(SiriSmOffline.State.OBSERVED_IN_XML, f.first.state)
        assertEquals(SiriSmOffline.State.OBSERVED_IN_XML, f.second.state)
        assertNotEquals(f.first.expected, f.second.expected)
        // Even assuming a reviewed field contract, the observed vehicle time is not an issue time.
        val arrival = a.copy(predictedAt=f.first.expected, issueClock=Q.IssueClock.VEHICLE_RECORDED_AT, forecastIssuedAt=null)
        val departure = d.copy(predictedAt=f.second.expected, issueClock=Q.IssueClock.VEHICLE_RECORDED_AT, forecastIssuedAt=null)
        held(assess(listOf(arrival,departure)), NO_FORECAST_ISSUE_CLOCK, NO_FORECAST_ISSUE_CLOCK)
    }

    private fun xmlFixture(name: String, profile: SiriSmOffline.Profile): Pair<SiriSmOffline.Reading,SiriSmOffline.Reading> {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/siri-sm/$name")).use { it.readBytes() }
        val delivery = assertIs<SiriSmOffline.Result.Parsed>(SiriSmOffline.read(bytes,profile)).delivery
        fun call(route: String, trip: String, order: Int) = SiriSmOffline.CallRef(
            SiriSmOffline.JourneyRef("999",route,"1",date.toString(),trip),"37030",order)
        return SiriSmOffline.observe(delivery,call("16812","90000001",20),SiriSmOffline.Event.ARRIVAL,now) to
            SiriSmOffline.observe(delivery,call("7924","90000002",18),SiriSmOffline.Event.DEPARTURE,now)
    }

    @Test fun twoSeparatelyReviewedProvidersMayCoverDifferentLegs() {
        val other = dKey.copy(provider="synthetic-other-source")
        val contracts = listOf(review.copy(roles=setOf(roleA)),Q.Review(other.provider,"another synthetic test contract",setOf(roleD)))
        val result = assess(listOf(a,d.copy(call=other)),contracts,listOf(bindings.first(),Q.Binding(other,board)),Q.Leg(other.provider,board))
        assertEquals(READY_FOR_OFFBOARD_REPLAY,result.outcome)
        assertFalse(result.mayGuideRider)
    }

    @Test fun pragmaticMotModeAcceptsArrivalOnlyOnwardAndRecordedClockWithExplicitCaveats() {
        val arrivalOnly = review.copy(roles = setOf(roleA))
        val motInbound = a.copy(issueClock = Q.IssueClock.VEHICLE_RECORDED_AT, forecastIssuedAt = recorded)
        val motOnward = d.copy(role = roleA, issueClock = Q.IssueClock.VEHICLE_RECORDED_AT, forecastIssuedAt = recorded)
        val result = Q.inspect(
            aLeg, dLeg, reg, listOf(arrivalOnly), bindings, listOf(motInbound, motOnward), now,
            mode = Q.Mode.MOT_ISRAEL_PRAGMATIC,
        )
        assertEquals(Q.Outcome.USABLE_WITH_CAVEATS, result.outcome)
        assertTrue(result.mayGuideRider)
        assertTrue(Q.Caveat.DEPARTURE_ESTIMATED_FROM_ARRIVAL in result.caveats)
        assertTrue(Q.Caveat.USING_VEHICLE_RECORDED_CLOCK in result.caveats)

        // Cancelled, stale, and timetable-only inputs stay rejected even in pragmatic mode.
        val cancelled = Q.inspect(
            aLeg, dLeg, reg, listOf(arrivalOnly), bindings,
            listOf(motInbound, motOnward.copy(cancelledOrSuppressed = true)), now,
            mode = Q.Mode.MOT_ISRAEL_PRAGMATIC,
        )
        assertEquals(HELD, cancelled.outcome)
        assertEquals(EVENT_CANCELLED_OR_SUPPRESSED, cancelled.departure.status)

        val stale = Q.inspect(
            aLeg, dLeg, reg, listOf(arrivalOnly), bindings,
            listOf(motInbound, motOnward.copy(forecastIssuedAt = now.minusSeconds(120))), now,
            mode = Q.Mode.MOT_ISRAEL_PRAGMATIC,
        )
        assertEquals(HELD, stale.outcome)
        assertEquals(STALE_OR_FUTURE, stale.departure.status)
    }
}
