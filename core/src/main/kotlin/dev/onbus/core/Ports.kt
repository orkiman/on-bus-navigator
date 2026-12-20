package dev.onbus.core

import java.time.Duration
import java.time.Instant

data class Candidate(val trip: BusTrip, val reason: String)

data class OnwardQuery(val from: StopCall, val notBefore: Instant, val destination: GeoPoint)

enum class OnwardMode { WALK_ONLY, TRANSIT }

data class OnwardOption(
    val arrivesAtDestination: Instant,
    val mode: OnwardMode,
    val timingSource: TimingSource,
    val observedAt: Instant? = null,
) {
    init { require(timingSource != TimingSource.LIVE || observedAt != null) }
}

sealed interface OnwardResult {
    data class Options(val routes: List<OnwardOption>) : OnwardResult
    data object NoItinerary : OnwardResult
    data object Unavailable : OnwardResult
}

interface OnwardRouter {
    // A future OTP adapter returns options, including walk-only where possible.
    suspend fun route(query: OnwardQuery): OnwardResult
}

interface BusSnapshotSource {
    suspend fun tripsNear(position: GeoPoint, at: Instant): List<BusTrip>
    suspend fun upcomingArrivals(trip: TripKey, afterSequence: Int, at: Instant): List<ArrivalEstimate>
}

// Candidate hints never identify a bus on behalf of the rider.
fun interface BusCandidateRanker { fun rank(fixes: List<GpsFix>, trips: List<BusTrip>): List<Candidate> }

data class ConfirmedRide(val trip: TripKey, val confirmedAt: Instant)

enum class AlightSignal { NO_EVIDENCE, ASK_RIDER }

fun interface AlightSignalDetector {
    fun detect(ride: ConfirmedRide, fixes: List<GpsFix>, nearbyCall: StopCall?): AlightSignal
}

fun ArrivalEstimate.toOnwardQuery(buffer: Duration, destination: GeoPoint): OnwardQuery {
    require(!buffer.isNegative) { "Transfer buffer must be nonnegative" }
    return OnwardQuery(call, arrival.plus(buffer), destination)
}
