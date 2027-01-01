package dev.onbus.core

import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/** Stop-specific XML only. In particular, a parsed observation is not a qualified timing source. */
object SiriSmOffline {
    private const val NS = "http://www.siri.org.uk/siri"
    private const val MAX_BYTES = 128 * 1024
    private const val MAX_VISITS = 256
    private val maxAge = Duration.ofSeconds(120) // Local policy, not a provider SLA.
    private val maxLead = Duration.ofMinutes(45)
    private val maxFutureSkew = Duration.ofSeconds(5)

    enum class Profile(val version: String, val hasDocumentedDeparture: Boolean) {
        MOT_NORMAL_XML("2.8", false),
        CEN_XML_FIXTURE("2.0", true),
    }
    enum class Rejection { SIZE, MALFORMED_OR_AMBIGUOUS_XML, UNSUPPORTED_ENVELOPE, UNSUPPORTED_VERSION, SOURCE_ERROR }
    sealed interface Result {
        data class Rejected(val reason: Rejection) : Result
        data class Parsed(val delivery: Delivery) : Result
    }
    data class JourneyRef(val operator: String, val line: String, val direction: String,
                          val dataFrame: String, val datedJourney: String) {
        init { require(listOf(operator, line, direction, dataFrame, datedJourney).all { it.isNotBlank() } && datedJourney != "0") }
    }
    data class CallRef(val journey: JourneyRef, val stopCode: String, val order: Int) {
        init { require(stopCode.isNotBlank() && order > 0) }
    }
    data class Timing(val aimed: Instant?, val expected: Instant?, val status: String?)
    data class Visit(val journey: JourneyRef?, val monitoringRef: String?, val stopPointRef: String?, val order: Int?,
                     val vehicleRecordedAt: Instant?, val validUntil: Instant?, val arrival: Timing, val departure: Timing?)
    data class Delivery(val profile: Profile, val serviceResponseAt: Instant?, val stopResponseAt: Instant?,
                        val validUntil: Instant?, val success: Boolean?, val visits: List<Visit>)
    enum class Event { ARRIVAL, DEPARTURE }
    enum class State { PROFILE_DOES_NOT_DOCUMENT_DEPARTURE, NO_EXACT_CALL, CONFLICTING_VISITS, MISSING_SOURCE_CLOCK,
        STALE_FUTURE_OR_EXPIRED, PLANNED_ONLY, NO_USABLE_EXPECTATION, OBSERVED_IN_XML }
    data class Reading(val state: State, val expected: Instant? = null, val vehicleRecordedAt: Instant? = null)

    /** This preserves evidence, never substitutes RecordedAtTime for a prediction-generation timestamp. */
    fun read(xml: ByteArray, profile: Profile): Result {
        fun rejected(reason: Rejection) = Result.Rejected(reason)
        if (xml.isEmpty() || xml.size > MAX_BYTES) return rejected(Rejection.SIZE)
        try {
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(xml)).toString().removePrefix("\uFEFF")
            // UTF-8/StringReader fixes input decoding; no DTD, external lookup, XInclude or schema validation.
            if ("<!DOCTYPE" in text) return rejected(Rejection.MALFORMED_OR_AMBIGUOUS_XML)
            val builder = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isValidating = false
                isExpandEntityReferences = false
            }.newDocumentBuilder().apply {
                setEntityResolver { _, _ -> throw SAXException("External entities are disabled") }
                setErrorHandler(object : DefaultHandler() {
                    override fun error(e: SAXParseException) { throw e }
                    override fun fatalError(e: SAXParseException) { throw e }
                })
            }
            val document = builder.parse(InputSource(StringReader(text)))
            val root = document.documentElement
            if (document.doctype != null || root.namespaceURI != NS || root.localName != "Siri")
                return rejected(Rejection.UNSUPPORTED_ENVELOPE)
            val service = root.single("ServiceDelivery") ?: return rejected(Rejection.UNSUPPORTED_ENVELOPE)
            val delivery = service.single("StopMonitoringDelivery") ?: return rejected(Rejection.UNSUPPORTED_ENVELOPE)
            if (delivery.getAttribute("version") != profile.version) return rejected(Rejection.UNSUPPORTED_VERSION)
            val status = delivery.boolean("Status")
            if (status == false || service.boolean("Status") == false || delivery.children("ErrorCondition").isNotEmpty() ||
                service.children("ErrorCondition").isNotEmpty())
                return rejected(Rejection.SOURCE_ERROR)
            val visits = delivery.children("MonitoredStopVisit")
            if (visits.size > MAX_VISITS) return rejected(Rejection.SIZE)
            return Result.Parsed(Delivery(profile, service.instant("ResponseTimestamp"), delivery.instant("ResponseTimestamp"),
                delivery.instant("ValidUntil"), status, visits.mapNotNull { it.visit(profile) }))
        } catch (_: CharacterCodingException) {
            return rejected(Rejection.MALFORMED_OR_AMBIGUOUS_XML)
        } catch (_: SAXException) {
            return rejected(Rejection.MALFORMED_OR_AMBIGUOUS_XML)
        } catch (_: ParserConfigurationException) {
            return rejected(Rejection.MALFORMED_OR_AMBIGUOUS_XML)
        } catch (_: InvalidField) {
            return rejected(Rejection.MALFORMED_OR_AMBIGUOUS_XML)
        }
    }

    fun observe(delivery: Delivery, target: CallRef, event: Event, now: Instant): Reading {
        if (event == Event.DEPARTURE && !delivery.profile.hasDocumentedDeparture)
            return Reading(State.PROFILE_DOES_NOT_DOCUMENT_DEPARTURE)
        val matches = delivery.visits.filter {
            it.journey == target.journey && it.monitoringRef == target.stopCode &&
                it.stopPointRef == target.stopCode && it.order == target.order
        }.distinct()
        if (matches.isEmpty()) return Reading(State.NO_EXACT_CALL)
        if (matches.size != 1) return Reading(State.CONFLICTING_VISITS)
        val visit = matches.single()
        val timing = (if (event == Event.ARRIVAL) visit.arrival else visit.departure)
            ?: return Reading(State.NO_USABLE_EXPECTATION, vehicleRecordedAt = visit.vehicleRecordedAt)
        fun held(state: State) = Reading(state, vehicleRecordedAt = visit.vehicleRecordedAt)
        val envelope = delivery.serviceResponseAt ?: return held(State.MISSING_SOURCE_CLOCK)
        val response = delivery.stopResponseAt ?: return held(State.MISSING_SOURCE_CLOCK)
        val recorded = visit.vehicleRecordedAt ?: return held(State.MISSING_SOURCE_CLOCK)
        val latestAllowed = now.plus(maxFutureSkew)
        if (listOf(envelope, response, recorded).any { it.isAfter(latestAllowed) || Duration.between(it, now) >= maxAge } ||
            recorded.isAfter(response) || response.isAfter(envelope) ||
            listOfNotNull(delivery.validUntil, visit.validUntil).any { !now.isBefore(it) })
            return held(State.STALE_FUTURE_OR_EXPIRED)
        val expected = timing.expected ?: return held(if (timing.aimed == null) State.NO_USABLE_EXPECTATION else State.PLANNED_ONLY)
        // ICD 10.6: before a trip begins, ExpectedArrivalTime can simply echo AimedArrivalTime.
        // Only treat it as planned-only when they match; do not discard live predictions that differ from schedule.
        if (event == Event.ARRIVAL && delivery.profile == Profile.MOT_NORMAL_XML && timing.aimed != null && expected == timing.aimed)
            return held(State.PLANNED_ONLY)
        if (timing.status != null && timing.status !in setOf("onTime", "early", "delayed")) return held(State.NO_USABLE_EXPECTATION)
        if (expected.isBefore(now) || Duration.between(now, expected) > maxLead) return held(State.STALE_FUTURE_OR_EXPIRED)
        return Reading(State.OBSERVED_IN_XML, expected, recorded) // Offline observation only, not a validated forecast.
    }

    private class InvalidField : RuntimeException()
    private fun Element.children(name: String): List<Element> = buildList {
        val nodes = childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.let {
            if (it.namespaceURI == NS && it.localName == name) add(it)
        }
    }
    private fun Element.single(name: String): Element? = children(name).let {
        if (it.size > 1) throw InvalidField()
        it.singleOrNull()
    }
    private fun Element.value(name: String): String? = single(name)?.let { element ->
        val nodes = element.childNodes
        if ((0 until nodes.length).any { nodes.item(it) is Element }) throw InvalidField()
        element.textContent.trim().ifEmpty { throw InvalidField() }
    }
    private fun Element.boolean(name: String): Boolean? = value(name)?.let {
        when (it) { "true", "1" -> true; "false", "0" -> false; else -> throw InvalidField() }
    }
    private fun Element.instant(name: String): Instant? = value(name)?.let {
        try { OffsetDateTime.parse(it).toInstant() } catch (_: DateTimeParseException) { throw InvalidField() }
    }
    private fun Element.visit(profile: Profile): Visit? {
        val journey = single("MonitoredVehicleJourney") ?: return null
        val call = journey.single("MonitoredCall") ?: return null
        val frame = journey.single("FramedVehicleJourneyRef")
        val parts = listOf(journey.value("OperatorRef"), journey.value("LineRef"), journey.value("DirectionRef"),
            frame?.value("DataFrameRef"), frame?.value("DatedVehicleJourneyRef"))
        val ref = if (parts.any { it == null } || parts[4] == "0") null else
            JourneyRef(parts[0]!!, parts[1]!!, parts[2]!!, parts[3]!!, parts[4]!!)
        val order = call.value("Order")?.let { it.toIntOrNull()?.takeIf { n -> n > 0 } ?: throw InvalidField() }
        return Visit(ref, value("MonitoringRef"), call.value("StopPointRef"), order, instant("RecordedAtTime"),
            instant("ValidUntilTime"), Timing(call.instant("AimedArrivalTime"), call.instant("ExpectedArrivalTime"), call.value("ArrivalStatus")),
            if (profile.hasDocumentedDeparture) Timing(call.instant("AimedDepartureTime"), call.instant("ExpectedDepartureTime"),
                call.value("DepartureStatus")) else null)
    }
}
