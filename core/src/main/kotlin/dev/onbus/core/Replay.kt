package dev.onbus.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** Synthetic Sharon-area coordinates and times. No real trip IDs, rider logs or feed data. */
object SharonReplay {
    private val start = Instant.parse("2026-01-18T08:00:00Z")
    private val key = TripKey("synthetic-1", LocalDate.parse("2026-01-18"))
    private val first = StopCall(key, Stop("a", "תחנת הדגמה א׳", GeoPoint(32.176, 34.892)), 10)
    private val second = StopCall(key, Stop("b", "תחנת הדגמה ב׳", GeoPoint(32.179, 34.870)), 20)
    val bus = BusTrip(key, "R1", "כיוון מערב (הדגמה)", listOf(GeoPoint(32.174, 34.904), first.stop.position, second.stop.position), listOf(first, second))
    val destination = GeoPoint(32.185, 34.865)
    val fixes = listOf(
        GpsFix(GeoPoint(32.174, 34.904), start, 9.0, 9.0, 280.0),
        GpsFix(GeoPoint(32.175, 34.902), start.plusSeconds(20), 8.0, 10.0, 280.0),
        GpsFix(GeoPoint(32.175, 34.900), start.plusSeconds(40), 9.0, 11.0, 280.0),
    )
    val buffer = Duration.ofMinutes(2)

    fun estimates(delay: Duration = Duration.ZERO): List<ArrivalEstimate> {
        require(!delay.isNegative)
        return listOf(
            ArrivalEstimate(first, start.plusSeconds(180).plus(delay), TimingSource.REPLAY),
            ArrivalEstimate(second, start.plusSeconds(420).plus(delay), TimingSource.REPLAY),
        )
    }

    val busSource: BusSnapshotSource = object : BusSnapshotSource {
        override suspend fun tripsNear(position: GeoPoint, at: Instant): List<BusTrip> =
            if (distanceMeters(position, fixes.first().position) <= 800 && !at.isBefore(start) && at.isBefore(start.plusSeconds(900))) listOf(bus) else emptyList()

        override suspend fun upcomingArrivals(trip: TripKey, afterSequence: Int, at: Instant): List<ArrivalEstimate> =
            if (trip == key) estimates().filter { it.call.sequence > afterSequence && !it.arrival.isBefore(at) } else emptyList()
    }

    val router: OnwardRouter = object : OnwardRouter {
        override suspend fun route(query: OnwardQuery): OnwardResult = onward(query)
    }

    internal fun onward(query: OnwardQuery): OnwardResult {
        if (query.destination != destination || query.from !in bus.calls) return OnwardResult.NoItinerary
        val walkingMinutes = if (query.from == first) 30L else 8L
        val options = mutableListOf(OnwardOption(query.notBefore.plusSeconds(walkingMinutes * 60), OnwardMode.WALK_ONLY, TimingSource.REPLAY))
        val connection = start.plusSeconds(360)
        if (query.from == first && !query.notBefore.isAfter(connection)) {
            options += OnwardOption(start.plusSeconds(600), OnwardMode.TRANSIT, TimingSource.REPLAY)
        }
        return OnwardResult.Options(options.sortedBy { it.arrivesAtDestination })
    }
}
