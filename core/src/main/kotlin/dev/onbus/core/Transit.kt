package dev.onbus.core

import java.time.Instant
import java.time.LocalDate

data class GeoPoint(val lat: Double, val lon: Double) {
    init { require(lat in -90.0..90.0 && lon in -180.0..180.0) }
}

data class GpsFix(
    val position: GeoPoint,
    val recordedAt: Instant,
    val accuracyMeters: Double,
    val speedMetersPerSecond: Double? = null,
    val bearingDegrees: Double? = null,
) {
    init {
        require(accuracyMeters.isFinite() && accuracyMeters >= 0)
        require(speedMetersPerSecond == null || speedMetersPerSecond.isFinite() && speedMetersPerSecond >= 0)
        require(bearingDegrees == null || bearingDegrees >= 0 && bearingDegrees < 360)
    }
}

// A service date is not necessarily the calendar date at the time of boarding.
data class TripKey(val tripId: String, val serviceDate: LocalDate)

data class Stop(val stopId: String, val name: String, val position: GeoPoint)

// Stop ID can occur more than once along a trip. Use trip and stop sequence as the key.
data class StopCall(val trip: TripKey, val stop: Stop, val sequence: Int)

data class BusTrip(
    val key: TripKey,
    val line: String,
    val headsign: String,
    val shape: List<GeoPoint>,
    val calls: List<StopCall>,
) {
    init {
        require(shape.size >= 2)
        require(calls.isNotEmpty() && calls.all { it.trip == key && it.sequence >= 0 })
        require(calls.zipWithNext().all { (a, b) -> a.sequence < b.sequence })
    }
}

enum class TimingSource { LIVE, SCHEDULE, REPLAY }

data class ArrivalEstimate(
    val call: StopCall,
    val arrival: Instant,
    val source: TimingSource,
    val observedAt: Instant? = null,
) {
    init { require(source != TimingSource.LIVE || observedAt != null) }
}
