package dev.onbus.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.onbus.core.PilotMatcher as Match
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class PilotActivity : Activity(), LocationListener {
    private data class Feed(val snapshot: LocalDate, val first: LocalDate, val last: LocalDate, val patterns: List<Match.Pattern>)
    private val paper = 0xfff4f7f5.toInt()
    private val ink = 0xff152c26.toInt()
    private val subtle = 0xff3e5d52.toInt()
    private val green = 0xff0c503c.toInt()
    private val mint = 0xffdaf0e4.toInt()
    private val white = 0xffffffff.toInt()
    private val handler = Handler(Looper.getMainLooper())
    private val gps by lazy { getSystemService(LocationManager::class.java) }
    private var feed: Feed? = null
    private var dataError = false
    private var session: Match.Session? = null
    private var started = false
    private var listening = false
    private var trackingSince = 0L
    private var restoringLine: Match.Line? = null
    private var active = false
    private var gone = false
    private var allowPrompt = true
    private var chooser: Chooser? = null
    private data class Chooser(val source: Match.Session, val search: EditText, val status: TextView,
        val list: LinearLayout, val rows: MutableMap<Match.Line, Button> = linkedMapOf(),
        var choices: List<Match.Choice> = emptyList(), var fresh: Boolean = false,
        var moving: Boolean = false)
    private var lastRender: List<Any?>? = null
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private val tick = object : Runnable {
        override fun run() { draw(); if (active) handler.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        @Suppress("DEPRECATION")
        window.statusBarColor = paper
        @Suppress("DEPRECATION")
        window.navigationBarColor = paper
        scroll = ScrollView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
            setBackgroundColor(paper)
            clipToPadding = false
            if (Build.VERSION.SDK_INT >= 35) setOnApplyWindowInsetsListener { v, w ->
                val bars = w.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top + dp(14), bars.right, bars.bottom + dp(16)); w
            } else setPadding(0, dp(14), 0, dp(16))
        }
        body = column().apply {
            setPadding(dp(20), 0, dp(20), 0)
            isFocusableInTouchMode = true
        }
        scroll.addView(body)
        setContentView(scroll)
        if (Build.VERSION.SDK_INT >= 35) scroll.requestApplyInsets()
        started = savedInstanceState?.getBoolean("started") == true
        restoringLine = if (started) savedInstanceState?.getStringArray("selectedLine")
            ?.takeIf { it.size == 3 }?.let { Match.Line(it[0], it[1], it[2]) } else null
        draw()
        thread(name = "pilot-static-data") {
            val loaded = runCatching { loadFeed() }.getOrNull()
            handler.post {
                if (!gone) {
                    feed = loaded
                    dataError = loaded == null
                    session = loaded?.let { Match.Session(it.patterns).apply {
                        if (feedInRange()) restoringLine?.let(::restoreSelection)
                    } }
                    restoringLine = null
                    attachGps(); draw()
                }
            }
        }
    }

    private fun loadFeed(): Feed {
        val j = GZIPInputStream(assets.open("kfar-saba.gtfs")).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
        val shapes = j.getJSONObject("shapes")
        val parsed = shapes.keys().asSequence().associateWith { key ->
            val points = shapes.getJSONArray(key)
            Match.Shape((0 until points.length()).map { i ->
                val p = points.getJSONArray(i)
                Match.Point(p.getInt(0) / 1e6, p.getInt(1) / 1e6)
            })
        }
        val pp = j.getJSONArray("patterns")
        val patterns = (0 until pp.length()).map { i ->
            val p = pp.getJSONArray(i)
            val stops = p.getJSONArray(6)
            Match.Pattern(Match.Line(p.getString(2), p.getString(4), p.getString(5)), parsed.getValue(p.getString(1)),
                (0 until stops.length()).map { k ->
                    val s = stops.getJSONArray(k)
                    Match.Stop(s.getString(0), s.getString(1), s.getInt(2))
                })
        }
        return Feed(LocalDate.parse(j.getString("snapshot")), LocalDate.parse(j.getString("first")),
            LocalDate.parse(j.getString("last")), patterns)
    }

    override fun onStart() { super.onStart(); active = true; attachGps(); handler.post(tick) }
    override fun onStop() {
        active = false; handler.removeCallbacks(tick); detachGps()
        session?.forgetTracking(); chooser = null; lastRender = null
        super.onStop()
    }
    override fun onDestroy() { gone = true; handler.removeCallbacks(tick); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("started", started)
        if (started) (session?.selected ?: restoringLine)?.let { out.putStringArray("selectedLine", arrayOf(it.number, it.destination, it.operator)) }
    }

    private fun precise() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun approximate() = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun feedInRange(): Boolean {
        val f = feed ?: return false
        val today = LocalDate.now(ZoneId.of("Asia/Jerusalem"))
        return today >= f.first && today <= f.last
    }
    private fun enabled() = runCatching { gps.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
    private fun attachGps() {
        if (listening || !active || !started || !precise() || !enabled() || !feedInRange()) return
        trackingSince = SystemClock.elapsedRealtime()
        listening = runCatching {
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, mainLooper)
        }.isSuccess
    }
    private fun detachGps() { if (listening) { gps.removeUpdates(this); listening = false } }

    private fun locationGrant() {
        if (precise()) { attachGps(); draw(); return }
        if (!allowPrompt || approximate()) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), 902)
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 902) {
            allowPrompt = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
            attachGps(); draw()
        }
    }
    override fun onLocationChanged(location: Location) {
        if (!listening || !active || !started || !precise() || !location.hasAccuracy()) return
        val time = location.elapsedRealtimeNanos / 1_000_000
        // A provider can deliver a cached location immediately after re-registering.
        if (time < trackingSince || SystemClock.elapsedRealtime() - time !in 0L..5000L) return
        session?.fix(Match.Fix(Match.Point(location.latitude, location.longitude), time, location.accuracy.toDouble()))
        draw()
    }
    @Deprecated("Android 10 and later do not call this callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) { attachGps(); draw() }
    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) { detachGps(); session?.forgetTracking(); draw() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun box(color: Int, radius: Int = 18) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
    private fun text(copy: String, sp: Float, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = copy; textSize = sp; setTextColor(color); gravity = Gravity.START; textDirection = View.TEXT_DIRECTION_RTL
        setLineSpacing(dp(2).toFloat(), 1f); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun LinearLayout.add(v: View, top: Int = 0) {
        addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }
    private fun card(color: Int = white) = column().apply { setPadding(dp(16), dp(13), dp(16), dp(13)); background = box(color) }
    private fun button(copy: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        isAllCaps = false; text = copy; textSize = 16f; textDirection = View.TEXT_DIRECTION_RTL; gravity = Gravity.CENTER
        minHeight = dp(50); setPadding(dp(12), dp(8), dp(12), dp(8)); setTextColor(if (primary) white else green)
        background = RippleDrawable(ColorStateList.valueOf(0x223d7564), box(if (primary) green else mint,14), null)
        setOnClickListener { action() }
    }
    private fun heading(name: String, info: String) {
        body.add(text(name, 29f, ink, true), 7); body.add(text(info, 15f, subtle), 4)
    }
    private fun note(title: String, detail: String) {
        body.add(card(mint).apply { add(text(title, 20f, green, true)); add(text(detail, 15f, ink), 5) }, 14)
    }
    private fun buildChooser(s: Match.Session): Chooser {
        heading("באיזה קו אתה נוסע?", "בדוק את המספר ואת הכיוון לפי השלט באוטובוס.")
        val search = EditText(this).apply {
            id = View.generateViewId()
            setSingleLine()
            hint = "למשל 15"
            inputType = InputType.TYPE_CLASS_NUMBER
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            textSize = 17f
            setTextColor(ink)
            setHintTextColor(subtle)
            minHeight = dp(52)
            setPadding(dp(14), 0, dp(14), 0)
            background = box(white, 12)
        }
        body.add(text("חיפוש לפי מספר קו", 16f, ink, true).apply { labelFor = search.id }, 15)
        body.add(search, 4)
        val status = text("", 14f, subtle).apply { setLines(2) }
        body.add(status, 7)
        val list = column()
        body.add(list)
        return Chooser(s, search, status, list).also { ui ->
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = showMatchingRows(ui)
                override fun afterTextChanged(s: Editable?) = Unit
            })
            body.requestFocus()
        }
    }

    private fun updateChooser(ui: Chooser, choices: List<Match.Choice>, fresh: Boolean, moving: Boolean) {
        if (ui.choices == choices && ui.fresh == fresh && ui.moving == moving) return
        ui.choices = choices
        ui.fresh = fresh
        ui.moving = moving
        // Stable line + destination + operator identity. New possibilities append; no
        // detaching, reorder, scroll restoration, or replacing the focused input at GPS ticks.
        for ((line, _) in choices) {
            if (line in ui.rows) continue
            val row = button("קו ${line.number} · ${line.destination}\n${line.operator}") {
                if (chooser === ui && active && started && precise() && enabled() && feedInRange() &&
                    ui.source.confirm(line, SystemClock.elapsedRealtime())) {
                    getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(ui.search.windowToken, 0)
                    draw(true)
                } else draw()
            }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                minHeight = dp(64)
                setPadding(dp(14), dp(9), dp(14), dp(9))
            }
            ui.rows[line] = row
            ui.list.add(row, 7)
        }
        showMatchingRows(ui)
    }

    private fun showMatchingRows(ui: Chooser) {
        val number = ui.search.text.toString().trim().map { c ->
            c.digitToIntOrNull()?.digitToChar() ?: c
        }.joinToString("")
        var shown = 0
        var unavailable = false
        var selectable = 0
        val choices = ui.choices.associateBy { it.line }
        for ((line, button) in ui.rows) {
            val visible = line in choices && line.number.startsWith(number)
            val available = choices[line]?.available == true
            if (visible) {
                shown++
                if (available) selectable++ else unavailable = true
            }
            val visibility = if (visible) View.VISIBLE else View.GONE
            if (button.visibility != visibility) button.visibility = visibility
            if (button.isEnabled != available) {
                button.isEnabled = available
                button.alpha = if (available) 1f else 0.52f
            }
        }
        val count = if (selectable == 1) "קו אחד זמין לבחירה" else "$selectable קווים זמינים לבחירה"
        val detail = when {
            !ui.fresh -> "ממתין ל־GPS מדויק. אי אפשר לבחור לפי מיקום ישן."
            shown == 0 -> "לא נמצא קו שמתחיל במספר הזה."
            selectable == 0 -> "הקווים האלה לא זמינים לבחירה כרגע. ממתין להתאמה במסלול."
            !ui.moving -> "$count · לפי התנועה האחרונה"
            unavailable -> "$count · קווים באפור לא תואמים כרגע"
            else -> count
        }
        if (ui.status.text.toString() != detail) ui.status.text = detail
    }

    private fun draw(resetScroll: Boolean = false) {
        if (gone) return
        attachGps()
        val s = session
        val now = SystemClock.elapsedRealtime()
        val locationOn = enabled()
        val preciseOn = precise()
        val fresh = s?.isFresh(now) == true
        val dateOk = feedInRange()
        if (!dateOk || !preciseOn || !locationOn) { detachGps(); s?.forgetTracking() }
        val selected = s?.selected
        val next = s?.next(now)
        val moving = fresh && s?.moving == true
        val choices = if (selected == null) s?.choices(now).orEmpty() else emptyList()
        val choosing = feed != null && !dataError && dateOk && started && preciseOn && locationOn &&
            selected == null && choices.isNotEmpty()
        val existingChooser = chooser
        if (!resetScroll && choosing && existingChooser != null && existingChooser.source === s) {
            updateChooser(existingChooser, choices, fresh, moving)
            return
        }
        val key = listOf(feed?.snapshot, dateOk, dataError, started, preciseOn, locationOn, fresh, selected, next, moving, choosing)
        if (!resetScroll && lastRender == key) return
        lastRender = key
        val previousY = if (resetScroll || choosing) 0 else scroll.scrollY
        chooser = null
        body.removeAllViews()
        body.add(text("בדרך  /  ניסוי כפר סבא", 15f, green, true))
        when {
            dataError -> heading("נתוני המסלולים לא נטענו", "אין זיהוי קו או תחנה בגרסה הזו.")
            feed == null -> heading("טוען מסלולים", "נתוני משרד התחבורה כבר כלולים באפליקציה.")
            !dateOk -> heading("נתוני הניסוי מחוץ לטווח", "טווח הקובץ: ${feed!!.first} עד ${feed!!.last}. נדרשת גרסה מעודכנת. בדוק גם את תאריך הטלפון.")
            !started -> {
                heading("כבר באוטובוס?", "פתח את הניסוי כשהאוטובוס נוסע באזור כפר סבא ובחר את הקו לפי השלט באוטובוס.")
                note("המיקום נשאר בטלפון", "הניסוי משתמש ב־GPS מדויק רק כשהמסך הזה פתוח. המיקום לא נשלח ולא נשמר.")
                body.add(button("התחלת ניסוי GPS", true) {
                    started = true; locationGrant(); draw(true)
                }, 14)
            }
            !preciseOn -> {
                heading("צריך מיקום מדויק", "כדי להבדיל בין כיווני נסיעה ותחנות קרובות, בחר מיקום מדויק ורק בזמן השימוש באפליקציה.")
                body.add(button("מתן הרשאת מיקום", true) { locationGrant() }, 14)
            }
            !locationOn -> {
                heading("ה־GPS כבוי", "הפעל שירותי מיקום בטלפון וחזור לניסוי.")
                body.add(button("פתיחת הגדרות מיקום", true) { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }, 14)
            }
            selected != null -> {
                heading("קו ${selected.number}", "לכיוון ${selected.destination} · ${selected.operator}")
                when (next) {
                    is Match.Next.StopAhead -> note("התחנה הבאה", "${next.stop.name}\nמספר תחנה ${next.stop.code}")
                    Match.Next.AtEnd -> note("סוף מסלול", "לא נמצאה תחנה נוספת במסלול שנבחר.")
                    else -> note("התחנה עדיין לא ברורה", if (!fresh) "ממתין ל־GPS מדויק. התחנה הקודמת לא מוצגת." else "המסלולים האפשריים עדיין לא מסכימים על התחנה, או שהמיקום לא תואם לקו שבחרת.")
                }
                body.add(button("בחירת קו מחדש") { s.reset(); draw(true) }, 10)
            }
            choosing && s != null -> {
                val ui = buildChooser(s)
                chooser = ui
                updateChooser(ui, choices, fresh, moving)
            }
            else -> {
                heading(if (moving) "לא נמצא קו מתאים" else "ממתין לתנועה", if (moving) "ייתכן שהקו אינו כלול בניסוי, או שהמיקום לא תואם למסלול. בדוק שוב בהמשך." else "אפשר לקרב את הטלפון לחלון. האפשרויות יופיעו אחרי כמה מדידות GPS מדויקות בתנועה.")
                if (!fresh) note("ממתין ל־GPS מדויק", "אין עדיין מדידה טרייה ומדויקת מספיק.")
            }
        }
        if (started) body.add(button("סיום ניסוי GPS") {
            started = false; detachGps(); s?.reset(); draw(true)
        }, 12)
        feed?.let { body.add(text("מקור: משרד התחבורה · GTFS סטטי מ־${it.snapshot}. אין זמני הגעה חיים ואין מידע על שיבושים.", 13f, subtle), 15) }
        body.add(button("החלפה: סימולציה לפי לו״ז") {
            startActivity(Intent(this, TransferReplayActivity::class.java))
        }, 10)
        scroll.post { scroll.scrollTo(0, previousY) }
    }
}
