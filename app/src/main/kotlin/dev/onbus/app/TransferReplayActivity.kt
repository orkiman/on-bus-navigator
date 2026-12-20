package dev.onbus.app

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.onbus.core.TimetableReplay as Replay
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** Offline, explicitly fictional ride through a real archived timetable. No GPS input. */
class TransferReplayActivity : Activity() {
    private val ink = 0xff152c26.toInt()
    private val subtle = 0xff3e5d52.toInt()
    private val paper = 0xfff4f7f5.toInt()
    private val green = 0xff0c503c.toInt()
    private val mint = 0xffdaf0e4.toInt()
    private val white = 0xffffffff.toInt()
    private var delaySeconds = 0
    private var stage = 0
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private var scenario: Replay.Scenario? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        delaySeconds = savedInstanceState?.getInt("delay") ?: 0
        stage = savedInstanceState?.getInt("stage") ?: 0
        scenario = runCatching { readScenario() }.getOrNull()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        @Suppress("DEPRECATION")
        window.statusBarColor = paper
        @Suppress("DEPRECATION")
        window.navigationBarColor = paper
        scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(paper)
            clipToPadding = false
            if (Build.VERSION.SDK_INT >= 35) setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top + dp(12), b.right, b.bottom + dp(16)); insets
            } else setPadding(0, dp(12), 0, dp(16))
        }
        body = column().apply { setPadding(dp(20), 0, dp(20), 0) }
        scroll.addView(body)
        setContentView(scroll)
        if (Build.VERSION.SDK_INT >= 35) scroll.requestApplyInsets()
        draw()
    }

    internal fun readScenario(): Replay.Scenario {
        val j = JSONObject(assets.open("transfer-replay.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        fun call(v: JSONObject) = Replay.Call(v.getString("stopId"), v.getString("code"), v.getString("name"),
            v.getInt("sequence"), v.getInt("arrival"), v.getInt("departure"))
        fun trip(v: JSONObject) = Replay.Leg(v.getString("tripId"), v.getString("routeId"), v.getString("line"),
            v.getString("headsign"), call(v.getJSONObject("origin")), call(v.getJSONObject("destination")))
        return Replay.Scenario(LocalDate.parse(j.getString("serviceDate")), LocalDate.parse(j.getString("snapshot")),
            trip(j.getJSONObject("inbound")), trip(j.getJSONObject("outbound")), j.getInt("allowanceSeconds"))
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("stage", stage); out.putInt("delay", delaySeconds)
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
    private fun rounded(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(16).toFloat() }
    private fun LinearLayout.add(view: View, top: Int = 0) = addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    private fun label(copy: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = copy; textSize = size; setTextColor(color); gravity = Gravity.START; textDirection = View.TEXT_DIRECTION_RTL
        setLineSpacing(dp(2).toFloat(), 1f); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun action(copy: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = copy; textDirection = View.TEXT_DIRECTION_RTL; textSize = 15f; isAllCaps = false; minHeight = dp(48)
        setPadding(dp(12), dp(7), dp(12), dp(7)); setTextColor(if (primary) white else green)
        background = rounded(if (primary) green else mint); setOnClickListener { onClick() }
    }
    private fun card(title: String, detail: String, accent: Boolean = false) = column().apply {
        background = rounded(if (accent) mint else white); setPadding(dp(14), dp(11), dp(14), dp(11))
        add(label(title,17f,if (accent) green else ink,true)); add(label(detail,14f),3)
    }
    private fun date(d: LocalDate) = d.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    private fun span(n: Int) = "${abs(n)/60} דקות ו־${abs(n)%60} שניות"
    private fun headline(s: Replay.Scenario) {
        body.add(label("בדרך  /  מעבדת החלפה", 15f, green, true), 6)
        body.add(label("החלפה אחת לפי לוח הזמנים", 27f, ink, true), 5)
        body.add(label("סימולציה ל־${date(s.date)} • לא זמן אמת", 15f, subtle, true), 5)
        body.add(label("זהו תרחיש קבוע. הוא לא משתמש במיקום שלך ולא נותן הוראות לנסיעה בפועל.", 14f, subtle), 5)
    }
    private fun draw() {
        body.removeAllViews()
        val s = scenario
        if (s == null) {
            body.add(card("הסימולציה לא נטענה", "לא מוצגים פרטי החלפה."), 12)
        } else {
            headline(s)
            val i = s.inbound; val o = s.outbound; val r = s.evaluate(delaySeconds)
            when (stage) {
                0 -> {
                    body.add(card("1 / כבר בקו ${i.line}", "לכיוון ${i.headsign}\n${i.origin.name} · ${s.clock(i.origin.departure)}"), 12)
                    body.add(card("2 / ירידה ב־${i.destination.name}", "תחנה ${i.destination.code} · ${s.clock(i.destination.arrival)} לפי הלו״ז"), 7)
                    body.add(card("3 / קו ${o.line} מאותה תחנה", "לכיוון ${o.headsign} · ${s.clock(o.origin.departure)}\n${o.destination.name} · ${s.clock(o.destination.arrival)}"), 7)
                    body.add(card("${span(r.gap)} להחלפה לפי הלו״ז", "אותה תחנה (לא נדרש מעבר בין תחנות). בסימולציה דורשים ${s.allowance/60} דקות לפחות.",true), 8)
                    body.add(action("התחלת הדמיה בקו ${i.line}",true) { stage = 1; draw() }, 10)
                }
                1 -> {
                    body.add(card("הגעה מדומה לתחנת ההחלפה", "${i.destination.name} · תחנה ${i.destination.code}\nשעת ירידה בתרחיש: ${s.clock(r.adjustedArrival)}"), 12)
                    when (r.connection) {
                        Replay.Connection.ENOUGH_ON_PAPER -> {
                            body.add(card("יש מרווח לפי הלו״ז", "קו ${o.line} מתוכנן לצאת ב־${s.clock(o.origin.departure)}. מרווח: ${span(r.gap)}.",true), 8)
                            body.add(action("עלייה מדומה לקו ${o.line}",true) { stage = 2; draw() }, 10)
                        }
                        Replay.Connection.TOO_TIGHT -> body.add(card("מרווח קטן מדי: לא מציעים עלייה", "נותרו ${span(r.gap)}, פחות מ־${s.allowance/60} דקות.",true), 8)
                        Replay.Connection.DEPARTURE_PASSED -> body.add(card("ההחלפה לא אפשרית בתרחיש", "מועד היציאה המתוכנן של קו ${o.line} כבר עבר.",true), 8)
                    }
                    body.add(action("הדמיית איחור של 10 דקות") { delaySeconds = 600; draw() }, 8)
                    body.add(action("הדמיית איחור של 15 דקות") { delaySeconds = 900; draw() }, 6)
                    if (delaySeconds > 0) body.add(action("חזרה לזמן לפי הלו״ז") { delaySeconds = 0; draw() }, 6)
                }
                else -> {
                    body.add(card("סיום הסימולציה", "קו ${o.line} לכיוון ${o.headsign}\n${o.destination.name} · ${s.clock(o.destination.arrival)} לפי הלו״ז.",true), 12)
                    body.add(action("התחלה מחדש") { stage = 0; delaySeconds = 0; draw() }, 10)
                }
            }
            body.add(label("מקור: GTFS סטטי של משרד התחבורה · ${date(s.snapshot)}. ללא שיבושים, מיקום אוטובוס או תחזיות הגעה.",13f,subtle), 12)
        }
        body.add(action("חזרה למסך הניסוי") { finish() }, 10)
        scroll.post { scroll.scrollTo(0,0) }
    }
}
