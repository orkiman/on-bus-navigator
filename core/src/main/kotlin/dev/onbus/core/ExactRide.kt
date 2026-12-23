package dev.onbus.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.math.*

/** A closed, replay-only policy between the chooser and the route engine. No automatic production proof. */
object ExactRide {
    data class Variant(val operator: String, val routeRef: String, val direction: String)
    data class Trip(val serviceDay: LocalDate, val variant: Variant, val gtfsTripId: String)
    data class Call(val trip: Trip, val sequence: Int, val stopCode: String)
    data class PatternChoice(val session: String, val serviceDay: LocalDate, val displayedLine: String, val possibleVariants: Set<Variant>)
    data class Geo(val lat: Double, val lon: Double) {
        init { require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) }
    }
    data class Position(val point: Geo, val errorM: Double, val measuredAt: Instant) {
        init { require(errorM.isFinite() && errorM in 0.0..1000.0) }
    }
    data class Vehicle(val token: String?,val variant: Variant,val trip: Trip?,val pos: Position?,val lastPassed: Call?)
    data class Frame(val source: String,val session: String,val serviceDay: LocalDate,val producedAt: Instant,
                     val rider: Position?,val coveredVariants: Set<Variant>,val vehicles: List<Vehicle>)
    data class Registry(val serviceDay: LocalDate,val exactCalls: Map<Trip, Set<Call>>) {
        fun includes(c: Call) = c.trip.serviceDay==serviceDay && !c.trip.gtfsTripId.isBlank() && c.sequence>0 &&
            c.stopCode.isNotBlank() && exactCalls[c.trip]?.contains(c)==true
    }
    enum class Uncertainty { NO_PATTERN, WRONG_SESSION_OR_SERVICE_DAY, MISSING_FRAME, UNQUALIFIED_SOURCE, INCOMPLETE_COVERAGE,
        STALE_OR_FUTURE, MISSING_OR_IMPRECISE_RIDER_FIX, MISSING_OR_IMPRECISE_VEHICLE_FIX, MISSING_EXACT_TRIP_OR_STOP,
        MULTIPLE_PLAUSIBLE_VEHICLES, NO_MATCH, CONFIDENCE_TOO_LOW, NEEDS_INDEPENDENT_REPEAT, DIFFERENT_TRIP_OR_VEHICLE,
        INCONSISTENT_PROGRESSION }
    sealed interface Resolution {
        data class Unknown(val reason: Uncertainty): Resolution
        // Only [resolve] can construct a supported proof and every supported proof is replay-only.
        class ConfirmedInReplay internal constructor(val session:String,val trip: Trip,val lastPassed: Call,val confirmedAt: Instant,
                    val expiresAt: Instant): Resolution
    }
    private data class Candidate(val vehicle:String,val trip:Trip,val call:Call,val freshnessUntil:Instant,val position:Position)
    private val trustedFixturePositionSources=setOf("controlled-position-replay-v1")
    private const val freshSeconds=24L
    private const val riderAccuracyM=18.0
    private const val vehicleAccuracyM=20.0
    private const val maxTimeSkewMs=1800L
    private const val assumedMaxMotionMps=15.0
    // Illustrative bus-scale values for a replay, not a safety threshold or a vehicle identification guarantee.
    private const val plausibleM=42.0
    private const val strongM=54.0

    fun resolve(choice: PatternChoice?,frames: List<Frame>,registry: Registry,now: Instant): Resolution {
        fun no(why:Uncertainty)=Resolution.Unknown(why)
        if(choice==null || choice.possibleVariants.isEmpty() || choice.displayedLine.isBlank() || choice.session.isBlank()) return no(Uncertainty.NO_PATTERN)
        if(choice.serviceDay!=registry.serviceDay) return no(Uncertainty.WRONG_SESSION_OR_SERVICE_DAY)
        if(frames.isEmpty()) return no(Uncertainty.MISSING_FRAME)
        if(frames.any { it.session!=choice.session || it.serviceDay!=choice.serviceDay }) return no(Uncertainty.WRONG_SESSION_OR_SERVICE_DAY)
        val sorted=frames.sortedBy(Frame::producedAt)
        val newest=sorted.last()
        val latest=unique(choice,newest,registry,now)
        if(latest is Checked.Held) return no(latest.why)
        val second=(latest as Checked.Ok).c
        val previous=sorted.getOrNull(sorted.lastIndex-1) ?: return no(Uncertainty.NEEDS_INDEPENDENT_REPEAT)
        if(previous.source!=newest.source) return no(Uncertainty.UNQUALIFIED_SOURCE)
        // Confirm there are two independent table/rider/vehicle reports, not two deliveries of one observation.
        if(Duration.between(previous.producedAt,newest.producedAt).toMillis() !in 7000..19000) return no(Uncertainty.NEEDS_INDEPENDENT_REPEAT)
        val prev=unique(choice,previous,registry,now)
        if(prev is Checked.Held) return no(prev.why)
        val first=(prev as Checked.Ok).c
        val rs=Duration.between(previous.rider!!.measuredAt,newest.rider!!.measuredAt).toMillis()
        val vs=Duration.between(first.position.measuredAt,second.position.measuredAt).toMillis()
        if(rs !in 6000..20000 || vs !in 6000..20000) return no(Uncertainty.NEEDS_INDEPENDENT_REPEAT)
        if(first.vehicle!=second.vehicle || first.trip!=second.trip) return no(Uncertainty.DIFFERENT_TRIP_OR_VEHICLE)
        if(second.call.sequence<first.call.sequence || second.call.sequence-first.call.sequence>3) return no(Uncertainty.INCONSISTENT_PROGRESSION)
        val moved=meters(first.position.point,second.position.point)
        val riderMoved=meters(previous.rider.point,newest.rider.point)
        if(moved>vs/1000.0*assumedMaxMotionMps+first.position.errorM+second.position.errorM ||
           riderMoved>rs/1000.0*assumedMaxMotionMps+previous.rider.errorM+newest.rider.errorM) return no(Uncertainty.INCONSISTENT_PROGRESSION)
        return Resolution.ConfirmedInReplay(choice.session,second.trip,second.call,now,second.freshnessUntil)
    }

    private sealed interface Checked {
        data class Held(val why:Uncertainty):Checked
        data class Ok(val c:Candidate):Checked
    }
    private fun unique(choice:PatternChoice, f:Frame, registry:Registry, now:Instant):Checked {
        fun no(why:Uncertainty)=Checked.Held(why)
        if(f.source !in trustedFixturePositionSources) return no(Uncertainty.UNQUALIFIED_SOURCE)
        if(!f.coveredVariants.containsAll(choice.possibleVariants)) return no(Uncertainty.INCOMPLETE_COVERAGE)
        if(!fresh(f.producedAt,now)) return no(Uncertainty.STALE_OR_FUTURE)
        val rider=f.rider ?:return no(Uncertainty.MISSING_OR_IMPRECISE_RIDER_FIX)
        if(rider.errorM>riderAccuracyM) return no(Uncertainty.MISSING_OR_IMPRECISE_RIDER_FIX)
        if(!fresh(rider.measuredAt,now) || rider.measuredAt.isAfter(f.producedAt)) return no(Uncertainty.STALE_OR_FUTURE)
        val candidates=mutableListOf<Pair<Vehicle,Boolean>>()
        for(v in f.vehicles.distinct().filter { it.variant in choice.possibleVariants }) {
            // An incomplete relevant observation cannot be used as evidence that a competing vehicle is absent.
            val vp=v.pos ?:return no(Uncertainty.MISSING_OR_IMPRECISE_VEHICLE_FIX)
            if(vp.errorM>vehicleAccuracyM) return no(Uncertainty.MISSING_OR_IMPRECISE_VEHICLE_FIX)
            if(!fresh(vp.measuredAt,now) || vp.measuredAt.isAfter(f.producedAt)) return no(Uncertainty.STALE_OR_FUTURE)
            val skew=abs(Duration.between(rider.measuredAt,vp.measuredAt).toMillis())
            if(skew>maxTimeSkewMs) return no(Uncertainty.MISSING_OR_IMPRECISE_VEHICLE_FIX)
            val spread=rider.errorM+vp.errorM+skew/1000.0*assumedMaxMotionMps
            val d=meters(rider.point,vp.point)
            if(d-spread<=plausibleM) candidates+=v to (d+spread<=strongM)
        }
        if(candidates.isEmpty()) return no(Uncertainty.NO_MATCH)
        if(candidates.size!=1) return no(Uncertainty.MULTIPLE_PLAUSIBLE_VEHICLES)
        val (v,strong)=candidates.single()
        val trip=v.trip
        val c=v.lastPassed
        if(v.token.isNullOrBlank() || trip==null || c==null || trip.variant!=v.variant || c.trip!=trip || !registry.includes(c))
            return no(Uncertainty.MISSING_EXACT_TRIP_OR_STOP)
        if(!strong) return no(Uncertainty.CONFIDENCE_TOO_LOW)
        val vp=v.pos!!
        return Checked.Ok(Candidate(v.token,trip,c,minOf(f.producedAt,rider.measuredAt,vp.measuredAt).plusSeconds(freshSeconds),vp))
    }
    private fun fresh(at:Instant,now:Instant)=!at.isAfter(now) && Duration.between(at,now)<Duration.ofSeconds(freshSeconds)
    private fun meters(a:Geo,b:Geo):Double {
        val dLat=(b.lat-a.lat)*PI/180;val dLon=(b.lon-a.lon)*PI/180
        val x=sin(dLat/2).pow(2)+cos(a.lat*PI/180)*cos(b.lat*PI/180)*sin(dLon/2).pow(2)
        return 12_742_000*asin(sqrt(x.coerceIn(0.0,1.0)))
    }
}
