package dev.onbus.core

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A deliberately dated, same-platform timetable exercise, never a live routing decision. */
object TimetableReplay {
    data class Call(val stopId: String, val code: String, val name: String, val sequence: Int,
                    val arrival: Int, val departure: Int)
    data class Leg(val tripId: String, val routeId: String, val line: String, val headsign: String,
                   val origin: Call, val destination: Call) {
        init {
            require(tripId.isNotBlank() && routeId.isNotBlank())
            require(origin.sequence < destination.sequence)
            require(origin.arrival >= 0 && origin.arrival <= origin.departure &&
                    origin.departure <= destination.arrival && destination.arrival <= destination.departure)
        }
    }
    enum class Connection { ENOUGH_ON_PAPER, TOO_TIGHT, DEPARTURE_PASSED }
    data class Result(val adjustedArrival: Int, val gap: Int, val allowance: Int, val connection: Connection)
    data class Scenario(val date: LocalDate, val snapshot: LocalDate, val inbound: Leg, val outbound: Leg,
                        val allowance: Int) {
        init {
            require(inbound.tripId != outbound.tripId && inbound.routeId != outbound.routeId && allowance > 0)
            require(inbound.destination.stopId.isNotBlank() && inbound.destination.stopId == outbound.origin.stopId)
            require(snapshot <= date)
        }
        fun evaluate(hypotheticalInboundDelay: Int = 0): Result {
            require(hypotheticalInboundDelay in 0..3600)
            val arrival = inbound.destination.arrival + hypotheticalInboundDelay
            val gap = outbound.origin.departure - arrival
            return Result(arrival, gap, allowance, when {
                gap <= 0 -> Connection.DEPARTURE_PASSED
                gap < allowance -> Connection.TOO_TIGHT
                else -> Connection.ENOUGH_ON_PAPER
            })
        }
        fun clock(seconds: Int): String {
            // GTFS uses local service-day time with >24:00 after midnight. This
            // replay date is not a DST transition. Keep an explicit day offset.
            val instant = date.atStartOfDay(ZoneId.of("Asia/Jerusalem")).plusSeconds(seconds.toLong())
            val time = instant.format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            val day = instant.toLocalDate().toEpochDay() - date.toEpochDay()
            return if (day == 0L) time else "$time (+$day)"
        }
    }
}
