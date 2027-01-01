package dev.onbus.core

import dev.onbus.core.IntegratedPreflight as Flow
import dev.onbus.core.SiriSmOffline as Siri
import dev.onbus.core.SiriSmOffline.Event.*
import dev.onbus.core.SiriSmOffline.Profile.*
import dev.onbus.core.SiriSmOffline.State.*
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SiriSmOfflineTest {
    private val now = Instant.parse("2026-12-23T18:04:59Z")
    private val day = LocalDate.parse("2026-12-23")
    private val arrival = Siri.CallRef(Siri.JourneyRef("999", "16812", "1", "$day", "90000001"), "37030", 20)
    private val departure = Siri.CallRef(Siri.JourneyRef("999", "7924", "1", "$day", "90000002"), "37030", 18)
    private val mot = "mot-arrivals-only.xml"
    private val cen = "cen-independent-departure.xml"
    private fun fixture(name: String = mot): String = checkNotNull(javaClass.getResourceAsStream("/siri-sm/$name"))
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
    private fun read(xml: String = fixture(), profile: Siri.Profile = MOT_NORMAL_XML) = Siri.read(xml.toByteArray(), profile)
    private fun parse(xml: String = fixture(), profile: Siri.Profile = MOT_NORMAL_XML) =
        (read(xml, profile) as Siri.Result.Parsed).delivery
    private fun arriving(xml: String) = Siri.observe(parse(xml), arrival, ARRIVAL, now)

    @Test fun ministryClocksAndExpectedArrivalAreDifferentFields() {
        val delivery = parse()
        assertEquals(Instant.parse("2026-12-23T18:04:30Z"), delivery.serviceResponseAt)
        assertEquals(Instant.parse("2026-12-23T18:04:28Z"), delivery.stopResponseAt)
        assertEquals(Instant.parse("2026-12-23T18:06:00Z"), delivery.validUntil)
        val reading = Siri.observe(delivery, arrival, ARRIVAL, now)
        assertEquals(OBSERVED_IN_XML, reading.state)
        assertEquals(Instant.parse("2026-12-23T18:04:17Z"), reading.vehicleRecordedAt)
        assertEquals(Instant.parse("2026-12-23T18:05:24Z"), reading.expected)
        assertNull(delivery.visits.first().arrival.aimed)
    }

    @Test fun ministryCannotSupplyADepartureEvenIfUnprofiledTagAppears() {
        for (xml in listOf(fixture(), fixture(cen).replace("version=\"2.0\"", "version=\"2.8\""))) {
            val delivery = parse(xml)
            assertEquals(OBSERVED_IN_XML, Siri.observe(delivery, departure, ARRIVAL, now).state)
            assertNull(delivery.visits.last().departure)
            val onward = Siri.observe(delivery, departure, DEPARTURE, now)
            assertEquals(PROFILE_DOES_NOT_DOCUMENT_DEPARTURE, onward.state)
            assertNull(onward.expected)
        }
    }

    @Test fun explicitCenDepartureIsNeitherTheArrivalNorTheAimedDeparture() {
        val xml = fixture(cen).replace("<ExpectedDepartureTime>",
            "<AimedDepartureTime>2026-12-23T20:17:43+02:00</AimedDepartureTime><ExpectedDepartureTime>")
        val delivery = parse(xml, CEN_XML_FIXTURE)
        val a = Siri.observe(delivery, departure, ARRIVAL, now)
        val d = Siri.observe(delivery, departure, DEPARTURE, now)
        assertEquals(Instant.parse("2026-12-23T18:17:05Z"), a.expected)
        assertEquals(Instant.parse("2026-12-23T18:17:33Z"), d.expected)
        assertEquals(Instant.parse("2026-12-23T18:17:43Z"), delivery.visits.last().departure!!.aimed)
        assertNull(Siri.observe(delivery, arrival, DEPARTURE, now).expected)
    }

    @Test fun missingExplicitCenDepartureNeverBorrowsArrivalOrSchedule() {
        val xml = fixture(cen).replace(Regex("<ExpectedDepartureTime>[^<]*</ExpectedDepartureTime>"),
            "<AimedDepartureTime>2026-12-23T20:17:43+02:00</AimedDepartureTime>")
        val actual = Siri.observe(parse(xml, CEN_XML_FIXTURE), departure, DEPARTURE, now)
        assertEquals(PLANNED_ONLY, actual.state)
        assertNull(actual.expected)
    }

    @Test fun ministryUnstartedTripCanEchoScheduleInExpectedArrival() {
        val xml = fixture().replaceFirst("<ExpectedArrivalTime>",
            "<AimedArrivalTime>2026-12-23T20:05:24+02:00</AimedArrivalTime><ExpectedArrivalTime>")
        val result = arriving(xml)
        assertEquals(PLANNED_ONLY, result.state)
        assertNull(result.expected)
        assertEquals(parse(xml).visits.first().arrival.aimed, parse(xml).visits.first().arrival.expected)
    }

    @Test fun ministryLiveArrivalDifferingFromAimedIsAccepted() {
        val xml = fixture().replaceFirst("<ExpectedArrivalTime>",
            "<AimedArrivalTime>2026-12-23T20:04:59+02:00</AimedArrivalTime><ExpectedArrivalTime>")
        val result = arriving(xml)
        assertEquals(OBSERVED_IN_XML, result.state)
        assertEquals(Instant.parse("2026-12-23T18:05:24Z"), result.expected)
    }

    @Test fun minorClockSkewIsToleratedButLargeFutureJumpIsRejected() {
        val slightlyAhead = fixture()
            .replace("2026-12-23T20:04:30+02:00", "2026-12-23T20:05:01+02:00")
            .replace("2026-12-23T20:04:28+02:00", "2026-12-23T20:05:00+02:00")
            .replace("18:04:17Z", "18:05:00Z")
        assertEquals(OBSERVED_IN_XML, arriving(slightlyAhead).state)
        val tooFarAhead = fixture()
            .replace("2026-12-23T20:04:30+02:00", "2026-12-23T20:05:10+02:00")
            .replace("2026-12-23T20:04:28+02:00", "2026-12-23T20:05:09+02:00")
            .replace("18:04:17Z", "18:05:08Z")
        assertEquals(STALE_FUTURE_OR_EXPIRED, arriving(tooFarAhead).state)
    }

    @Test fun noResponseTimeSubstitutionForMissingVehicleClock() {
        for (xml in listOf(fixture().replace(Regex("<RecordedAtTime>[^<]*</RecordedAtTime>"), ""),
            fixture().replaceFirst(Regex("<ResponseTimestamp>[^<]*</ResponseTimestamp>"), ""))) {
            assertEquals(MISSING_SOURCE_CLOCK, arriving(xml).state)
            assertNull(arriving(xml).expected)
        }
    }

    @Test fun staleFutureExpiredAndOutOfSequenceClocksAreHeld() {
        val input = fixture()
        for (xml in listOf(input.replace("18:04:17Z", "18:02:59Z"), input.replace("18:04:17Z", "18:05:04Z"),
            input.replace("20:06:00+02:00", "20:04:59+02:00"), input.replace("18:04:17Z", "18:04:29Z"),
            input.replace("20:04:30+02:00", "20:04:26+02:00"), input.replace("20:05:24+02:00", "20:04:58+02:00"))) {
            assertEquals(STALE_FUTURE_OR_EXPIRED, arriving(xml).state)
            assertNull(arriving(xml).expected)
        }
        val expiredVisit = fixture(cen).replaceFirst("<MonitoringRef>",
            "<ValidUntilTime>2026-12-23T20:04:59+02:00</ValidUntilTime><MonitoringRef>")
        assertEquals(STALE_FUTURE_OR_EXPIRED, Siri.observe(parse(expiredVisit, CEN_XML_FIXTURE), arrival, ARRIVAL, now).state)
    }

    @Test fun matchUsesOperatorRouteDirectionFrameTripStopAndStopOrderTogether() {
        val input = fixture()
        for ((field, wrong) in listOf("OperatorRef" to "123", "LineRef" to "15", "DirectionRef" to "2",
            "DataFrameRef" to "2026-12-22", "DatedVehicleJourneyRef" to "0", "MonitoringRef" to "37034",
            "StopPointRef" to "37034", "Order" to "19")) {
            assertEquals(field, NO_EXACT_CALL, arriving(input.replaceFirst(Regex("<$field>[^<]*</$field>"), "<$field>$wrong</$field>")).state)
        }
        assertEquals(NO_EXACT_CALL, arriving(input.replaceFirst("<Order>20</Order>", "")).state)
    }

    @Test fun duplicateIdenticalVisitsDeduplicateButConflictsAreHeld() {
        val xml = fixture()
        val entry = Regex("(?s)<MonitoredStopVisit>.*?</MonitoredStopVisit>").find(xml)!!.value
        assertEquals(OBSERVED_IN_XML, arriving(xml.replace(entry, "$entry$entry")).state)
        val conflict = entry.replace("20:05:24+02:00", "20:05:25+02:00")
        assertEquals(CONFLICTING_VISITS, arriving(xml.replace(entry, "$entry$conflict")).state)
    }

    @Test fun arrivalStatusesDoNotBecomeDeparturesOrUsableEstimates() {
        for (status in listOf("cancelled", "noReport", "arrived", "made-up")) {
            val xml = fixture().replaceFirst("</ExpectedArrivalTime>", "</ExpectedArrivalTime><ArrivalStatus>$status</ArrivalStatus>")
            val observed = arriving(xml)
            assertEquals(NO_USABLE_EXPECTATION, observed.state)
            assertNull(observed.expected)
        }
    }

    @Test fun foreignAndNestedForecastTagsDoNotCount() {
        val xml = fixture().replaceFirst("<ExpectedArrivalTime>", "<foreign:ExpectedArrivalTime xmlns:foreign=\"urn:elsewhere\">")
            .replaceFirst("</ExpectedArrivalTime>", "</foreign:ExpectedArrivalTime>")
        assertEquals(NO_USABLE_EXPECTATION, arriving(xml).state)
        val nested = fixture().replaceFirst("<ExpectedArrivalTime>", "<Wrapper><ExpectedArrivalTime>")
            .replaceFirst("</ExpectedArrivalTime>", "</ExpectedArrivalTime></Wrapper>")
        assertEquals(NO_USABLE_EXPECTATION, arriving(nested).state)
    }

    @Test fun rejectsAmbiguousMalformedOversizedAndUnsupportedPayloads() {
        val rejected = Siri.Rejection.MALFORMED_OR_AMBIGUOUS_XML
        val input = fixture()
        for (xml in listOf(input.dropLast(18), input.replace("18:04:17Z", "18:04:17"),
            input.replace("<Order>20</Order>", "<Order>20</Order><Order>19</Order>"),
            input.replace("<Siri ", "<!DOCTYPE Siri><Siri "))) assertEquals(Siri.Result.Rejected(rejected), read(xml))
        assertEquals(Siri.Result.Rejected(rejected), Siri.read(byteArrayOf(0xc3.toByte(), 0x28), MOT_NORMAL_XML))
        assertEquals(Siri.Result.Rejected(Siri.Rejection.SIZE), Siri.read(ByteArray(128 * 1024 + 1), MOT_NORMAL_XML))
        assertEquals(Siri.Result.Rejected(Siri.Rejection.UNSUPPORTED_ENVELOPE), read(input.replace("www.siri.org.uk", "elsewhere.invalid")))
        assertEquals(Siri.Result.Rejected(Siri.Rejection.UNSUPPORTED_VERSION), read(fixture(cen)))
    }

    @Test fun errorDeliveryIsRejectedEvenWithVisitPayload() {
        for (status in listOf("<Status>false</Status>", "<ErrorCondition/>")) {
            val input = fixture().replace("<Status>true</Status>", status)
            assertEquals(Siri.Result.Rejected(Siri.Rejection.SOURCE_ERROR), read(input))
        }
        // Official ICD table lists Status, but its successful XML sample omits it.
        assertNull(parse(fixture().replace("<Status>true</Status>", "")).success)
    }

    @Test fun bothProfilesKeepTheIntegratedPlanTimetableOnlyWithoutQualifiedTiming() {
        val a = Flow.Stop("858", "39822", "A", 17, 72119, 72119)
        val b = Flow.Stop("24400", "37030", "B", 20, 72299, 72299)
        val c = Flow.Stop("24400", "37030", "B", 18, 73063, 73063)
        val d = Flow.Stop("14365", "27104", "D", 60, 75839, 75839)
        val plan = Flow.Plan(day, day, Flow.Leg("local-in", "16812", "0", "inbound", "15", a, b),
            Flow.Leg("local-out", "7924", "0", "onward", "29", c, d), 180)
        val flow = Flow(plan)
        val arriveHere = Flow.SiriBinding(day, "local-in", arrival)
        val departHere = Flow.SiriBinding(day, "local-out", departure)
        fun screen(report: Siri.Result, binding: Flow.SiriBinding = departHere, direction: Flow.Direction = Flow.Direction.CANDIDATE) =
            flow.screenFromSiri(direction, "27104", report, arriveHere, binding, now)
        val motScreen = screen(read())
        assertEquals(OBSERVED_IN_XML, motScreen.siri!!.arrival!!.state)
        assertEquals(PROFILE_DOES_NOT_DOCUMENT_DEPARTURE, motScreen.siri.departure!!.state)
        val cenScreen = screen(read(fixture(cen), CEN_XML_FIXTURE))
        assertEquals(OBSERVED_IN_XML, cenScreen.siri!!.departure!!.state)
        val rejected = screen(read("bad XML"))
        assertEquals(Siri.Rejection.MALFORMED_OR_AMBIGUOUS_XML, rejected.siri!!.rejection)
        val badBinding = screen(read(), departHere.copy(gtfsTripId = "different-trip"))
        assertFalse(badBinding.siri!!.bindingsMatchPlan)
        assertNull(badBinding.siri.departure)
        for (result in listOf(motScreen, cenScreen, rejected, badBinding)) {
            assertEquals(Flow.Phase.TIMETABLE_ONLY, result.phase)
            assertNull(result.assessment)
            assertFalse(result.mayGuideRider)
        }
        val wrongDirection = screen(read(), direction = Flow.Direction.OPPOSITE)
        assertEquals(Flow.Phase.WRONG_DIRECTION, wrongDirection.phase)
        assertNull(wrongDirection.siri)
    }
}
