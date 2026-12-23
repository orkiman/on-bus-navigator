package dev.onbus.core

import java.time.Duration
import java.time.Instant

/** Keeps the two stop forecasts separate and never derives an ETA from vehicle coordinates. */
object StopForecastReplay {
    enum class Event { ARRIVAL, DEPARTURE }
    data class Key(val call:ExactRide.Call,val event:Event)
    enum class Disposition { PREDICTED, NO_REPORT, CANCELLED }
    data class Estimate(val key:Key,val source:String,val predicted:Instant?,val generatedAt:Instant?,
                        val disposition:Disposition=Disposition.PREDICTED)
    enum class Status { SCHEDULED_NO_UPDATE, UNKNOWN_MISSING_OR_INVALID, UNKNOWN_STALE_OR_FUTURE,
        UNKNOWN_CONFLICT, UNKNOWN_UNQUALIFIED_SOURCE, UNKNOWN_WRONG_CALL, CANCELLED_IN_REPLAY, FRESH_IN_REPLAY }
    data class Judgement(val state:Status,val predicted:Instant?=null)
    data class FootLink(val metres:Int,val seconds:Int,val boardingBufferSeconds:Int) {
        init { require(metres in 0..5000 && seconds in 0..4000 && boardingBufferSeconds in 1..600 && (metres==0 || seconds>0)) }
    }
    enum class Outcome { ONBOARD_IDENTITY_UNVERIFIED, STOP_PAIR_UNVERIFIED, SCHEDULE_ONLY, SERVICE_UNAVAILABLE_IN_REPLAY, NOT_ENOUGH_TIME_IN_REPLAY, POSSIBLE_IN_REPLAY }
    data class Evaluation(val result:Outcome,val arrival:Judgement?,val departure:Judgement?,val remainingSeconds:Long?,
                          val replayOnly:Boolean=true,val allowedToGuideRider:Boolean=false)
    private val approvedFixtures=setOf("controlled-stop-forecast-v1")

    fun stop(key:Key,observations:List<Estimate>,now:Instant):Judgement {
        if(observations.isEmpty()) return Judgement(Status.SCHEDULED_NO_UPDATE)
        val x=observations.distinct()
        if(x.any { it.key!=key }) return Judgement(Status.UNKNOWN_WRONG_CALL)
        if(x.map { it.disposition }.distinct().size>1 || x.mapNotNull { it.predicted }.distinct().size>1)
            return Judgement(Status.UNKNOWN_CONFLICT)
        if(x.any { it.generatedAt==null || it.disposition==Disposition.NO_REPORT })
            return Judgement(Status.UNKNOWN_MISSING_OR_INVALID)
        if(x.any { it.generatedAt!!.isAfter(now) || Duration.between(it.generatedAt,now)>=Duration.ofSeconds(120) })
            return Judgement(Status.UNKNOWN_STALE_OR_FUTURE)
        if(x.any { it.source !in approvedFixtures }) return Judgement(Status.UNKNOWN_UNQUALIFIED_SOURCE)
        if(x.all { it.disposition==Disposition.CANCELLED }) return Judgement(Status.CANCELLED_IN_REPLAY)
        if(x.any { it.predicted==null }) return Judgement(Status.UNKNOWN_MISSING_OR_INVALID)
        if(x.any { it.predicted!!.isBefore(now) }) return Judgement(Status.UNKNOWN_STALE_OR_FUTURE)
        if(x.any { it.predicted!!.isBefore(it.generatedAt) || Duration.between(now,it.predicted)>Duration.ofMinutes(45) })
            return Judgement(Status.UNKNOWN_MISSING_OR_INVALID)
        return Judgement(Status.FRESH_IN_REPLAY,x.first().predicted)
    }

    fun compare(proof:ExactRide.Resolution,session:String, alighting:ExactRide.Call, onward:ExactRide.Call,
                registry:ExactRide.Registry, currentObservations:List<Estimate>, onwardObservations:List<Estimate>,
                path:FootLink,now:Instant):Evaluation {
        // Never use phone or vehicle positions as a timing substitute, regardless of how good the fix is.
        if(proof !is ExactRide.Resolution.ConfirmedInReplay || proof.session!=session || now.isBefore(proof.confirmedAt) || !now.isBefore(proof.expiresAt))
            return Evaluation(Outcome.ONBOARD_IDENTITY_UNVERIFIED,null,null,null)
        if(!registry.includes(alighting) || !registry.includes(onward) || alighting.trip!=proof.trip ||
            onward.trip==proof.trip || alighting.sequence<=proof.lastPassed.sequence)
            return Evaluation(Outcome.STOP_PAIR_UNVERIFIED,null,null,null)
        val arrival=stop(Key(alighting,Event.ARRIVAL),currentObservations,now)
        val departure=stop(Key(onward,Event.DEPARTURE),onwardObservations,now)
        if(arrival.state==Status.CANCELLED_IN_REPLAY || departure.state==Status.CANCELLED_IN_REPLAY)
            return Evaluation(Outcome.SERVICE_UNAVAILABLE_IN_REPLAY,arrival,departure,null)
        val a=arrival.predicted;val d=departure.predicted
        if(a==null || d==null) return Evaluation(Outcome.SCHEDULE_ONLY,arrival,departure,null)
        val margin=Duration.between(a,d).minusSeconds(path.seconds.toLong()+path.boardingBufferSeconds)
        val outcome=if(margin.isNegative || margin.isZero) Outcome.NOT_ENOUGH_TIME_IN_REPLAY else Outcome.POSSIBLE_IN_REPLAY
        return Evaluation(outcome,arrival,departure,margin.seconds)
    }
}
