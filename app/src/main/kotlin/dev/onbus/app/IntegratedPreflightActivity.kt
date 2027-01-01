package dev.onbus.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.Gravity
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.onbus.core.IntegratedPreflight as Flow
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

/** An offline-only launcher for the integrated pilot. No location, permissions, or notifications. */
class IntegratedPreflightActivity : Activity() {
    private var flow: Flow? = null
    private var direction: Flow.Direction? = null
    private var destination: String? = null
    private var query = ""
    private var atStop = false
    private var input = Flow.Input.NO_FORECASTS
    private val teal = 0xff0b5344.toInt()
    private val ink = 0xff152e29.toInt()
    private val muted = 0xff405f56.toInt()
    private val pale = 0xffe7f3ee.toInt()
    private val warning = 0xffffefd6.toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if(!BuildConfig.INTEGRATED_PREFLIGHT) { finish(); return }
        direction = state?.getString("direction")?.let(Flow.Direction::valueOf)
        destination = state?.getString("destination")
        query = state?.getString("query").orEmpty()
        atStop = state?.getBoolean("atStop") ?: false
        input = state?.getString("input")?.let(Flow.Input::valueOf) ?: Flow.Input.NO_FORECASTS
        flow = runCatching {
            val data = JSONObject(assets.open("integrated-candidate.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
            fun stop(o: JSONObject) = Flow.Stop(o.getString("stopId"),o.getString("code"),o.getString("name"),o.getInt("sequence"),o.getLong("arrival"),o.getLong("departure"))
            fun leg(o: JSONObject) = Flow.Leg(o.getString("tripId"),o.getString("routeId"),o.getString("directionId"),o.getString("headsign"),
                o.getString("line"),stop(o.getJSONObject("origin")),stop(o.getJSONObject("destination")))
            Flow(Flow.Plan(LocalDate.parse(data.getString("serviceDate")),LocalDate.parse(data.getString("snapshot")),
                leg(data.getJSONObject("inbound")),leg(data.getJSONObject("outbound")),data.getInt("allowanceSeconds")))
        }.getOrNull()
        draw()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("direction",direction?.name); out.putString("destination",destination)
        out.putString("query",query); out.putBoolean("atStop",atStop); out.putString("input",input.name)
    }

    private fun reselect() { direction = null; destination = null; query = ""; atStop = false; input = Flow.Input.NO_FORECASTS; draw() }
    private fun changeDestination() { destination = null; atStop = false; input = Flow.Input.NO_FORECASTS; draw() }

    private fun draw() {
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(0xfff6faf8.toInt()) }
        if(Build.VERSION.SDK_INT >= 35) scroll.setOnApplyWindowInsetsListener { view, insets ->
            val outer = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(outer.left,outer.top,outer.right,outer.bottom); insets
        }
        val body = column().apply { setPadding(dp(20),dp(20),dp(20),dp(24)); isFocusableInTouchMode = true }
        scroll.addView(body)
        body.add(label("בדרך / בדיקת מסלול",16f,true,teal))
        body.add(label("אין נתוני זמן אמת",28f,true),4)
        body.add(label("גרסת בדיקה ללא חיבור. לא לשימוש בניווט.",16f,false,muted),4)
        val current = flow
        if(current == null) body.add(panel("הנתונים לא נטענו","אין לוח זמנים ואין הנחיית ירידה.",warning),18)
        else {
            val plan = current.plan
            val state = current.screen(direction,destination,input,atStop)
            when(state.phase) {
                Flow.Phase.CHOOSE_LINE -> {
                    body.add(label("1. בחירת קו וכיוון",22f,true),18)
                    body.add(action("קו ${plan.inbound.line} לרעננה") { direction = Flow.Direction.CANDIDATE; draw() },9)
                    body.add(action("קו ${plan.inbound.line} לכפר סבא",false) { direction = Flow.Direction.OPPOSITE; draw() },8)
                }
                Flow.Phase.CHOOSE_DESTINATION -> destinationForm(body,current)
                Flow.Phase.WRONG_DIRECTION -> body.add(panel("הכיוון שנבחר לא כלול בבדיקה","אין מסלול, תחנת ירידה או המלצת החלפה לכיוון הזה.",warning),16)
                Flow.Phase.OTHER_DESTINATION, Flow.Phase.NO_TRIP -> body.add(panel("אין מסלול מאומת בבדיקה","לא מוצגת הודעת ירידה.",warning),16)
                else -> {
                    body.add(label("קו ${plan.inbound.line} לרעננה · ${plan.onward.end.name}",16f,true),10)
                    when(state.phase) {
                        Flow.Phase.TIMETABLE_ONLY -> {
                            body.add(panel(if(input == Flow.Input.SIMULATED_STALE) "תחזית ההמשך המדומה התיישנה" else "אין תחזית יציאה לקו ${plan.onward.line}",
                                "לא ניתן לדעת אם תספיקו להחליף. הודעת הירידה המדומה אינה פעילה.",warning),12)
                            body.add(planned(plan),10)
                            body.add(action("הפעלת תחזיות מדומות") { input = Flow.Input.SIMULATED; atStop = false; draw() },12)
                        }
                        Flow.Phase.SIMULATED_ONBOARD, Flow.Phase.SIMULATED_ALIGHTING -> {
                            val arrived = state.phase == Flow.Phase.SIMULATED_ALIGHTING
                            body.add(panel(if(arrived) "הודעת ירידה בסימולציה" else "תחנת הירידה בתרגול",
                                "${plan.inbound.end.name} (${plan.inbound.end.code}). ${if(arrived) "זו הודעת תרגול בלבד." else "התחנה עדיין לפניכם בתרגול."}"),12)
                            body.add(panel("החלפה בתרגול בלבד","קו ${plan.onward.line} מאותה תחנה. מרווח מדומה: ${state.assessment?.remainingSeconds} שניות מעבר לזמן ההתארגנות."),8)
                            if(!arrived) body.add(action("הגעה מדומה לתחנת הירידה") { atStop = true; draw() },10)
                            body.add(action("הסרת תחזית היציאה המדומה",false) { input = Flow.Input.SIMULATED_NO_ONWARD; draw() },8)
                            body.add(action("איפוס למצב לוח זמנים",false) { input = Flow.Input.NO_FORECASTS; atStop = false; draw() },8)
                        }
                        Flow.Phase.SIMULATED_TOO_TIGHT, Flow.Phase.SIMULATED_UNAVAILABLE -> {
                            body.add(panel("החלפה לא זמינה בתרגול","לא מוצגת הודעת ירידה.",warning),12)
                            body.add(planned(plan),10)
                        }
                        else -> Unit
                    }
                    body.add(action("בחירת יעד אחר",false) { changeDestination() },8)
                }
            }
            if(direction != null) body.add(action("חזרה לבחירת קו",false) { reselect() },10)
        }
        setContentView(scroll)
        body.requestFocus()
        if(Build.VERSION.SDK_INT >= 35) scroll.requestApplyInsets()
    }

    private fun planned(plan: Flow.Plan) = panel("לוח זמנים מתוכנן בלבד",
        "דוגמה היסטורית לתאריך ${plan.day} · לא לו״ז חי\n" +
        "קו ${plan.inbound.line} · ${plan.inbound.origin.name}: ${time(plan.inbound.origin.departure)}\n" +
        "${plan.inbound.end.name} (${plan.inbound.end.code})\n" +
        "הגעת קו ${plan.inbound.line} לפי הלו״ז: ${time(plan.inbound.end.arrival)}\nיציאת קו ${plan.onward.line} לפי הלו״ז: ${time(plan.onward.origin.departure)}\n" +
        "${plan.onward.end.name} (${plan.onward.end.code}): ${time(plan.onward.end.arrival)}")

    private fun time(s: Long): String {
        val days = s / 86400
        return String.format(Locale.ROOT, "%02d:%02d", (s / 3600) % 24, (s / 60) % 60) +
            if (days > 0) " (+$days)" else ""
    }

    private fun destinationForm(body: LinearLayout, current: Flow) {
        body.add(label("2. הזנת יעד",22f,true),18)
        body.add(label("יש יעד אחד בגרסת הבדיקה. נסו להקליד ׳השונית׳.",16f,false,muted),4)
        val results = column()
        val field = EditText(this).apply {
            id = DESTINATION_INPUT_ID; isSingleLine = true; textSize = 18f
            hint = "שם יעד בעברית"; textDirection = View.TEXT_DIRECTION_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START; gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setHorizontallyScrolling(false)
            setTextColor(ink); setHintTextColor(muted); minHeight = dp(54)
            setPadding(dp(12),dp(8),dp(12),dp(8)); setText(query)
        }
        fun update() {
            results.removeAllViews()
            val matches = current.search(query)
            if(matches.isEmpty()) {
                results.add(label(if(query.trim().length < 2) "הקלידו לפחות שתי אותיות" else "היעד לא זמין בגרסת הבדיקה. לא מוצגת תחנת ירידה.",16f,false,muted))
            } else for(point in matches) results.add(action(point.label) {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.hideSoftInputFromWindow(field.windowToken,0)
                destination = point.id; input = Flow.Input.NO_FORECASTS; atStop = false; draw()
            })
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?,start: Int,count: Int,after: Int) = Unit
            override fun onTextChanged(s: CharSequence?,start: Int,before: Int,count: Int) { query = s.toString(); update() }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        body.add(field,8); body.add(results,8); update()
    }

    private fun dp(v: Int) = (resources.displayMetrics.density*v+.5f).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
    private fun label(s: String, size: Float, bold: Boolean = false, color: Int = ink) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START; if(bold) setTypeface(typeface,Typeface.BOLD)
        if(bold && size>=21 && Build.VERSION.SDK_INT>=28) isAccessibilityHeading = true
    }
    private fun shape(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
    private fun panel(title: String, detail: String, color: Int = pale) = column().apply {
        background = shape(color); setPadding(dp(14),dp(11),dp(14),dp(12)); add(label(title,20f,true)); add(label(detail,16f),4)
    }
    private fun action(s: String, primary: Boolean = true, click: () -> Unit) = Button(this).apply {
        text = s; textSize = 15f; isAllCaps = false; minHeight = dp(48); minimumHeight = dp(48)
        background = shape(if(primary) teal else pale); setTextColor(if(primary) Color.WHITE else teal)
        setPadding(dp(10),dp(7),dp(10),dp(7)); setOnClickListener { click() }
    }
    private fun LinearLayout.add(view: View, top: Int = 0) = addView(view,LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(top) })

    private companion object {
        const val DESTINATION_INPUT_ID = 0x20081
    }
}
