package dev.onbus.core

import dev.onbus.core.ExactRide as Ride
import dev.onbus.core.StopForecastReplay as Forecast
import java.time.Instant
import java.time.LocalDate
import java.util.Properties
import kotlin.test.*

class ExactRideAndForecastTest {
    private val fixture=Properties().apply {
        ExactRideAndForecastTest::class.java.getResourceAsStream("/kfar-saba-forecast-replay.properties")!!.use(::load)
    }
    private val day=LocalDate.parse(fixture.getProperty("fixtureId").removePrefix("kfar-saba-"))
    private val otherDay=day.plusDays(1)
    private val now=Instant.parse("2026-12-21T05:28:00Z")
    private val west=Ride.Variant("15","7924","toward-Herzliya")
    private val alternate=Ride.Variant("15","pilot-alt","toward-Herzliya")
    private val onwardVariant=Ride.Variant("15","16812","toward-Raanana")
    private val boarded=Ride.Trip(day,west,"16509669_211226")
    private val overlap=Ride.Trip(day,west,"overlapping-fixture-trip")
    private val sharedRoad=Ride.Trip(day,alternate,"shared-road-variant-trip")
    private val onward=Ride.Trip(day,onwardVariant,"584644651_211226")
    private val last=Ride.Call(boarded,15,"39822")
    private val prev=Ride.Call(boarded,14,"36561")
    private val alight=Ride.Call(boarded,16,fixture.getProperty("alightStopCode"))
    private val repeating=Ride.Call(boarded,30,"37034") // Same stop code, intentionally different synthetic occurrence.
    private val next=Ride.Call(onward,19,fixture.getProperty("onwardStopCode"))
    private val registry=Ride.Registry(day,mapOf(boarded to setOf(prev,last,alight,repeating),overlap to setOf(Ride.Call(overlap,15,"39822")),
        sharedRoad to setOf(Ride.Call(sharedRoad,15,"39822")),onward to setOf(next)))
    private val selected=Ride.PatternChoice("session-after-GPS-start",day,"29",setOf(west,alternate))
    private val path=Forecast.FootLink(fixture.getProperty("walkMeters").toInt(),fixture.getProperty("walkSeconds").toInt(),
        fixture.getProperty("transferBufferSeconds").toInt()) // Walk routed in the archived OTP graph.
    private val fixtureSource="controlled-stop-forecast-v1"

    private fun frame(first:Boolean):Ride.Frame {
        val at=now.minusSeconds(if(first) 18 else 6)
        val phone=Ride.Position(Ride.Geo(32.173927,if(first) 34.9152 else 34.9148),7.0,at.minusMillis(150))
        val p=Ride.Position(phone.point.copy(lat=phone.point.lat+.000030),8.0,at.minusMillis(300))
        return Ride.Frame("controlled-position-replay-v1",selected.session,day,at,phone,selected.possibleVariants,
            listOf(Ride.Vehicle("lab-vehicle-1",west,boarded,p,if(first) prev else last)))
    }
    private fun exact()=listOf(frame(true),frame(false))
    private fun solve(frames:List<Ride.Frame> = exact(),choice:Ride.PatternChoice?=selected,clock:Instant=now)=Ride.resolve(choice,frames,registry,clock)
    private fun reason(r:Ride.Resolution)=assertIs<Ride.Resolution.Unknown>(r).reason
    private fun mutate(f:(Ride.Frame)->Ride.Frame)=listOf(frame(true),f(frame(false)))
    private fun event(c:Ride.Call,kind:Forecast.Event, whenS:Long, generated:Instant?=now.minusSeconds(19),source:String=fixtureSource)=
        Forecast.Estimate(Forecast.Key(c,kind),source,now.plusSeconds(whenS),generated)
    private val arr=event(alight,Forecast.Event.ARRIVAL,20)
    private val dep=event(next,Forecast.Event.DEPARTURE,363)
    private fun compare(a:List<Forecast.Estimate> = listOf(arr),d:List<Forecast.Estimate> = listOf(dep),
                        proof:Ride.Resolution=solve(), clock:Instant=now, pick:Ride.Call=alight, session:String=selected.session)=
        Forecast.compare(proof,session,pick,next,registry,a,d,path,clock)

    @Test fun noPatternOrChosenPatternAloneNeverProvesTrip() {
        assertEquals(Ride.Uncertainty.NO_PATTERN,reason(solve(choice=null)))
        assertEquals(Ride.Uncertainty.MISSING_FRAME,reason(solve(emptyList())))
    }
    @Test fun oneComparisonDoesNotConfirm() {
        assertEquals(Ride.Uncertainty.NEEDS_INDEPENDENT_REPEAT,reason(solve(listOf(frame(false)))))
    }
    @Test fun sameBatchOrReplayedPositionDoesNotConfirm() {
        assertEquals(Ride.Uncertainty.NEEDS_INDEPENDENT_REPEAT,reason(solve(listOf(frame(false),frame(false)))))
        assertIs<Ride.Resolution.Unknown>(solve(mutate { it.copy(vehicles=frame(true).vehicles) }))
    }
    @Test fun twoDistinctAlignedObservationsIdentifyOnlyDatedTripAndOccurrence() {
        val p=assertIs<Ride.Resolution.ConfirmedInReplay>(solve())
        assertEquals(boarded,p.trip);assertEquals(last,p.lastPassed);assertEquals(selected.session,p.session)
    }
    @Test fun wrongSessionOrDayCannotCarryTheIdentificationForward() {
        assertEquals(Ride.Uncertainty.WRONG_SESSION_OR_SERVICE_DAY,reason(solve(mutate{it.copy(session="before-reopen")})))
        assertEquals(Ride.Uncertainty.WRONG_SESSION_OR_SERVICE_DAY,reason(solve(mutate{it.copy(serviceDay=otherDay)})))
    }
    @Test fun absentOrImprecisePhoneFixRevokes() {
        assertEquals(Ride.Uncertainty.MISSING_OR_IMPRECISE_RIDER_FIX,reason(solve(mutate{it.copy(rider=null)})))
        assertEquals(Ride.Uncertainty.MISSING_OR_IMPRECISE_RIDER_FIX,reason(solve(mutate{it.copy(rider=it.rider!!.copy(errorM=50.0))})))
    }
    @Test fun staleAndFutureFramesBlocked() {
        assertEquals(Ride.Uncertainty.STALE_OR_FUTURE,reason(solve(clock=now.plusSeconds(30))))
        assertEquals(Ride.Uncertainty.STALE_OR_FUTURE,reason(solve(mutate{it.copy(producedAt=now.plusSeconds(1))})))
    }
    @Test fun missingCoverageCannotBeTreatedAsNoOtherVehicles() {
        assertEquals(Ride.Uncertainty.INCOMPLETE_COVERAGE,reason(solve(mutate{it.copy(coveredVariants=setOf(west))})))
    }
    @Test fun missingInScopeVehiclePositionNotSilent() {
        assertEquals(Ride.Uncertainty.MISSING_OR_IMPRECISE_VEHICLE_FIX,reason(solve(mutate {
            it.copy(vehicles=it.vehicles+Ride.Vehicle(null,alternate,null,null,null))
        })))
    }
    @Test fun missingTripIdentityOrWrongStopFails() {
        assertEquals(Ride.Uncertainty.MISSING_EXACT_TRIP_OR_STOP,reason(solve(mutate {
            it.copy(vehicles=listOf(it.vehicles[0].copy(trip=null)))
        })))
        assertEquals(Ride.Uncertainty.MISSING_EXACT_TRIP_OR_STOP,reason(solve(mutate {
            it.copy(vehicles=listOf(it.vehicles[0].copy(lastPassed=Ride.Call(boarded,15,"12345"))))
        })))
    }
    @Test fun overlappingVehiclesSameGraphAndSharedRouteVariantsAreAmbiguous() {
        for (challenger in listOf(overlap,sharedRoad)) assertEquals(Ride.Uncertainty.MULTIPLE_PLAUSIBLE_VEHICLES,reason(solve(mutate {
            val known=it.vehicles.single();it.copy(vehicles=it.vehicles+known.copy(token="another",variant=challenger.variant,
                trip=challenger,lastPassed=registry.exactCalls[challenger]!!.single()))
        })))
    }
    @Test fun twoVehiclesOnSameScheduledTripRemainAmbiguous() {
        assertEquals(Ride.Uncertainty.MULTIPLE_PLAUSIBLE_VEHICLES,reason(solve(mutate {
            it.copy(vehicles=it.vehicles+it.vehicles.single().copy(token="another"))
        })))
    }
    @Test fun exactRepeatsOfSingleRowAreNotTwoVehicles() {
        assertIs<Ride.Resolution.ConfirmedInReplay>(solve(mutate{it.copy(vehicles=it.vehicles+it.vehicles)}))
    }
    @Test fun largeDistanceNoMatchAndAmbiguityResolutionNeverUsesClosestShortcut() {
        assertEquals(Ride.Uncertainty.NO_MATCH,reason(solve(mutate{
            val v=it.vehicles.single();it.copy(vehicles=listOf(v.copy(pos=v.pos!!.copy(point=Ride.Geo(32.180,34.912)))))
        })))
    }
    @Test fun changedVehicleTokenAndProgressRegressionAreRejected() {
        assertEquals(Ride.Uncertainty.DIFFERENT_TRIP_OR_VEHICLE,reason(solve(mutate{it.copy(vehicles=listOf(it.vehicles.single().copy(token="another")))})))
        assertEquals(Ride.Uncertainty.INCONSISTENT_PROGRESSION,reason(solve(mutate{it.copy(vehicles=listOf(it.vehicles.single().copy(lastPassed=repeating)))})))
    }
    @Test fun sourceNameFromObservedPayloadDoesNotExpandLabAllowlist() {
        assertEquals(Ride.Uncertainty.UNQUALIFIED_SOURCE,reason(solve(mutate{it.copy(source="public-provider")})))
    }
    @Test fun freshArrivalAndDepartureCompareIndependentlyIncludingMappedWalkAndBuffer() {
        val r=compare()
        assertEquals(Forecast.Outcome.POSSIBLE_IN_REPLAY,r.result);assertEquals(40L,r.remainingSeconds)
        assertEquals(Forecast.Status.FRESH_IN_REPLAY,r.arrival?.state);assertEquals(Forecast.Status.FRESH_IN_REPLAY,r.departure?.state)
        assertTrue(r.replayOnly);assertFalse(r.allowedToGuideRider)
        val late=compare(a=listOf(arr.copy(predicted=now.plusSeconds(60))))
        assertEquals(Forecast.Outcome.NOT_ENOUGH_TIME_IN_REPLAY,late.result);assertEquals(0L,late.remainingSeconds)
    }
    @Test fun noExactIdentityOrExpiredProofCannotUseEvenFreshEstimates() {
        assertEquals(Forecast.Outcome.ONBOARD_IDENTITY_UNVERIFIED,compare(proof=solve(emptyList())).result)
        assertEquals(Forecast.Outcome.ONBOARD_IDENTITY_UNVERIFIED,compare(session="backgrounded").result)
        assertEquals(Forecast.Outcome.ONBOARD_IDENTITY_UNVERIFIED,compare(clock=now.plusSeconds(30)).result)
    }
    @Test fun sameStopNameAndArrivalVsDepartureAreNotInterchangeable() {
        assertEquals(Forecast.Outcome.STOP_PAIR_UNVERIFIED,compare(pick=last).result)
        assertEquals(Forecast.Status.UNKNOWN_WRONG_CALL,compare(pick=repeating).arrival?.state)
        assertEquals(Forecast.Status.UNKNOWN_WRONG_CALL,compare(d=listOf(dep.copy(key=dep.key.copy(event=Forecast.Event.ARRIVAL)))).departure?.state)
    }
    @Test fun anArrivalAloneNeverCountsAsABoardableDeparture() {
        val unknown=compare(d=emptyList())
        assertEquals(Forecast.Outcome.SCHEDULE_ONLY,unknown.result);assertNull(unknown.remainingSeconds)
        assertEquals(Forecast.Status.FRESH_IN_REPLAY,unknown.arrival?.state)
        assertEquals(Forecast.Status.SCHEDULED_NO_UPDATE,unknown.departure?.state)
    }
    @Test fun oldFutureTimestamplessAndConflictingForecastsFallBack() {
        for (sample in listOf(dep.copy(generatedAt=null),dep.copy(generatedAt=now.minusSeconds(120)),dep.copy(generatedAt=now.plusSeconds(1)))) {
            val r=compare(d=listOf(sample));assertEquals(Forecast.Outcome.SCHEDULE_ONLY,r.result);assertNull(r.remainingSeconds)
        }
        val r=compare(d=listOf(dep,dep.copy(predicted=dep.predicted!!.plusSeconds(10))))
        assertEquals(Forecast.Outcome.SCHEDULE_ONLY,r.result);assertEquals(Forecast.Status.UNKNOWN_CONFLICT,r.departure?.state)
    }
    @Test fun realLookingButUnqualifiedProviderNeverSteersReplay() {
        assertEquals(Forecast.Status.UNKNOWN_UNQUALIFIED_SOURCE,compare(d=listOf(dep.copy(source="public-proxy"))).departure?.state)
    }
    @Test fun cancellationExplicitAndFreshWithheldInsteadOfShowingTheTimetableService() {
        val cancelled=dep.copy(disposition=Forecast.Disposition.CANCELLED,predicted=null)
        val r=compare(d=listOf(cancelled))
        assertEquals(Forecast.Outcome.SERVICE_UNAVAILABLE_IN_REPLAY,r.result);assertEquals(Forecast.Status.CANCELLED_IN_REPLAY,r.departure?.state)
        assertNull(r.remainingSeconds)
        val conflict=compare(d=listOf(cancelled,dep))
        assertEquals(Forecast.Status.UNKNOWN_CONFLICT,conflict.departure?.state);assertNull(conflict.remainingSeconds)
        assertEquals(Forecast.Status.UNKNOWN_STALE_OR_FUTURE,compare(d=listOf(cancelled.copy(generatedAt=now.minusSeconds(130)))).departure?.state)
    }
    @Test fun noReportCannotBeTurnedIntoZeroDelay() {
        val r=compare(d=listOf(dep.copy(disposition=Forecast.Disposition.NO_REPORT)))
        assertEquals(Forecast.Status.UNKNOWN_MISSING_OR_INVALID,r.departure?.state)
        assertEquals(Forecast.Outcome.SCHEDULE_ONLY,r.result)
    }
    @Test fun teleportedPairAndStaleReportsStayUnconfirmed() {
        val teleport=solve(mutate { f ->
            val gps=f.rider!!.copy(point=Ride.Geo(32.2,34.86));val v=f.vehicles.single()
            f.copy(rider=gps,vehicles=listOf(v.copy(pos=v.pos!!.copy(point=gps.point))))
        })
        assertEquals(Ride.Uncertainty.INCONSISTENT_PROGRESSION,reason(teleport))
        val stale=solve(mutate { f ->
            val v=f.vehicles.single();f.copy(vehicles=listOf(v.copy(pos=v.pos!!.copy(measuredAt=now.minusSeconds(120)))))
        })
        assertEquals(Ride.Uncertainty.STALE_OR_FUTURE,reason(stale))
    }
}
