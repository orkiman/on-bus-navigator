package dev.onbus.core

import dev.onbus.core.StayOrAlightEngine as Engine
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.*

class StayOrAlightEngineTest {
    private val now = Instant.parse("2027-01-01T08:00:00Z")
    private val day = LocalDate.of(2027, 1, 1)
    private val trip = TripKey("kfar-saba-15-test", day)
    private val destination = GeoPoint(32.1640, 34.7940)

    private val kanyonArim = StopCall(trip, Stop("37030", "קניון ערים/וייצמן", GeoPoint(32.1750, 34.9060)), 20)
    private val raananaJunction = StopCall(trip, Stop("37040", "צומת רעננה/וייצמן", GeoPoint(32.1780, 34.8920)), 25)
    private val terminusArea = StopCall(trip, Stop("37050", "אזור תעשייה רעננה", GeoPoint(32.1810, 34.8800)), 30)

    private fun liveEstimate(call: StopCall, arrivalOffsetSec: Long, observedAgoSec: Long = 20) =
        ArrivalEstimate(call, now.plusSeconds(arrivalOffsetSec), TimingSource.LIVE, now.minusSeconds(observedAgoSec))

    @Test fun onTimeTransferBeatsStayingOnButDelaySwitchesToLaterStop() {
        val transferDeparture = now.plusSeconds(420) // 7 min from now
        val options: (OnwardQuery) -> List<Engine.OnwardLegOption> = { query ->
            when (query.from) {
                kanyonArim -> listOf(
                    Engine.OnwardLegOption(
                        option = OnwardOption(now.plusSeconds(1800), OnwardMode.TRANSIT, TimingSource.LIVE, now.minusSeconds(15)),
                        departureFromStop = transferDeparture,
                        departureDerivedFromArrival = true,
                    ),
                    Engine.OnwardLegOption(
                        option = OnwardOption(query.notBefore.plusSeconds(2400), OnwardMode.WALK_ONLY, TimingSource.LIVE, now.minusSeconds(15)),
                    ),
                )
                raananaJunction -> listOf(
                    Engine.OnwardLegOption(
                        option = OnwardOption(query.notBefore.plusSeconds(1500), OnwardMode.WALK_ONLY, TimingSource.LIVE, now.minusSeconds(15)),
                    ),
                )
                else -> emptyList()
            }
        }

        // On time: line 15 arrives at 3 min, buffer 2 min -> ready at 5 min, catches line 29 at 7 min.
        val onTime = Engine.evaluate(
            futureArrivals = listOf(liveEstimate(kanyonArim, 180), liveEstimate(raananaJunction, 420)),
            lastPassedSequence = 17,
            destination = destination,
            now = now,
            onwardOptionsFor = options,
        )
        assertEquals(Engine.Decision.STAY_ON_UNTIL, onTime.decision)
        assertEquals(kanyonArim, onTime.recommended!!.call)
        assertEquals(Duration.ofSeconds(120), onTime.recommended!!.marginBeyondBuffer)
        assertEquals(Engine.Confidence.LIVE_WITH_DERIVED_DEPARTURE, onTime.confidence)
        assertTrue(Engine.Caveat.ONWARD_DEPARTURE_ESTIMATED_FROM_ARRIVAL in onTime.caveats)

        // 5-minute delay: line 15 arrives at 8 min, misses line 29 (7 min) -> switches to staying on to raananaJunction.
        val delayed = Engine.evaluate(
            futureArrivals = listOf(liveEstimate(kanyonArim, 480), liveEstimate(raananaJunction, 720)),
            lastPassedSequence = 17,
            destination = destination,
            now = now,
            previousStopSequence = kanyonArim.sequence,
            onwardOptionsFor = options,
        )
        assertEquals(Engine.Decision.SWITCHED_STOP, delayed.decision)
        assertEquals(raananaJunction, delayed.recommended!!.call)
        assertEquals(OnwardMode.WALK_ONLY, delayed.recommended!!.onward.mode)
    }

    @Test fun hysteresisKeepsCurrentPlanWhenAlternativeSavesLessThanThreshold() {
        val result = Engine.evaluate(
            futureArrivals = listOf(liveEstimate(kanyonArim, 180), liveEstimate(raananaJunction, 300)),
            lastPassedSequence = 17,
            destination = destination,
            now = now,
            previousStopSequence = kanyonArim.sequence,
            config = Engine.Config(minSwitchSavings = Duration.ofSeconds(60)),
            onwardOptionsFor = { query ->
                when (query.from) {
                    kanyonArim -> listOf(Engine.OnwardLegOption(OnwardOption(now.plusSeconds(1200), OnwardMode.WALK_ONLY, TimingSource.LIVE, now)))
                    raananaJunction -> listOf(Engine.OnwardLegOption(OnwardOption(now.plusSeconds(1170), OnwardMode.WALK_ONLY, TimingSource.LIVE, now)))
                    else -> emptyList()
                }
            },
        )
        assertEquals(Engine.Decision.KEPT_CURRENT_PLAN, result.decision)
        assertEquals(Engine.Reason.KEPT_PLAN_SMALL_SAVINGS, result.reason)
        assertEquals(kanyonArim, result.recommended!!.call)
    }

    @Test fun getOffNowWhenBestStopIsImminentAndCancelledOnwardIsIgnored() {
        val result = Engine.evaluate(
            futureArrivals = listOf(liveEstimate(kanyonArim, 30), liveEstimate(terminusArea, 600)),
            lastPassedSequence = 17,
            destination = destination,
            now = now,
            config = Engine.Config(arrivalNowThreshold = Duration.ofSeconds(45)),
            onwardOptionsFor = { query ->
                when (query.from) {
                    kanyonArim -> listOf(
                        Engine.OnwardLegOption(
                            OnwardOption(now.plusSeconds(900), OnwardMode.TRANSIT, TimingSource.LIVE, now),
                            departureFromStop = now.plusSeconds(300),
                            cancelled = true,
                        ),
                        Engine.OnwardLegOption(
                            OnwardOption(now.plusSeconds(1000), OnwardMode.WALK_ONLY, TimingSource.LIVE, now),
                        ),
                    )
                    terminusArea -> listOf(
                        Engine.OnwardLegOption(OnwardOption(now.plusSeconds(1500), OnwardMode.WALK_ONLY, TimingSource.LIVE, now)),
                    )
                    else -> emptyList()
                }
            },
        )
        assertEquals(Engine.Decision.GET_OFF_NOW, result.decision)
        assertEquals(kanyonArim, result.recommended!!.call)
        assertEquals(OnwardMode.WALK_ONLY, result.recommended!!.onward.mode)
    }

    @Test fun passedStopsAreExcludedAndScheduleFallbackIsLabeledHonestly() {
        val result = Engine.evaluate(
            futureArrivals = listOf(
                ArrivalEstimate(kanyonArim, now.plusSeconds(60), TimingSource.SCHEDULE),
                ArrivalEstimate(raananaJunction, now.plusSeconds(300), TimingSource.SCHEDULE),
            ),
            lastPassedSequence = 20, // kanyonArim already passed
            destination = destination,
            now = now,
            onwardOptionsFor = { query ->
                listOf(Engine.OnwardLegOption(OnwardOption(query.notBefore.plusSeconds(600), OnwardMode.WALK_ONLY, TimingSource.SCHEDULE)))
            },
        )
        assertEquals(raananaJunction, result.recommended!!.call)
        assertEquals(Engine.Confidence.SCHEDULE_ONLY, result.confidence)
        assertTrue(Engine.Caveat.INCLUDES_SCHEDULE_ONLY_ESTIMATE in result.caveats)
    }

    @Test fun staleLiveEstimateAddsWarningCaveatWithoutBlocking() {
        val result = Engine.evaluate(
            futureArrivals = listOf(liveEstimate(kanyonArim, 180, observedAgoSec = 180)),
            lastPassedSequence = 17,
            destination = destination,
            now = now,
            config = Engine.Config(staleWarningAge = Duration.ofSeconds(120)),
            onwardOptionsFor = { query ->
                listOf(
                    Engine.OnwardLegOption(
                        OnwardOption(now.plusSeconds(1200), OnwardMode.TRANSIT, TimingSource.LIVE, now.minusSeconds(10)),
                        departureFromStop = now.plusSeconds(340), // margin = 40s < tightMarginWarning (90s)
                    ),
                )
            },
        )
        assertTrue(Engine.Caveat.STALE_ARRIVAL_ESTIMATE in result.caveats)
        assertTrue(Engine.Caveat.TIGHT_TRANSFER_MARGIN in result.caveats)
    }
}
