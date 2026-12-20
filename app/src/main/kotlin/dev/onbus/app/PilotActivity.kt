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
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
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
    private var active = false
    private var gone = false
    private var allowPrompt = true
    private var more = false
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
        body = column().apply { setPadding(dp(20), 0, dp(20), 0) }
        scroll.addView(body)
        setContentView(scroll)
        if (Build.VERSION.SDK_INT >= 35) scroll.requestApplyInsets()
        started = savedInstanceState?.getBoolean("started") == true
        draw()
        thread(name = "pilot-static-data") {
            val loaded = runCatching { loadFeed() }.getOrNull()
            handler.post {
                if (!gone) {
                    feed = loaded
                    dataError = loaded == null
                    session = loaded?.let { Match.Session(it.patterns) }
                    attachGps(); draw()
                }
            }
        }
    }

    private fun loadFeed(): Feed {
        val j = GZIPInputStream(assets.open("kfar-saba.json.gz")).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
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
        session?.reset(); more = false; lastRender = null
        super.onStop()
    }
    override fun onDestroy() { gone = true; handler.removeCallbacks(tick); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putBoolean("started", started) }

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
        if (SystemClock.elapsedRealtime() - time !in 0L..5000L) return
        session?.fix(Match.Fix(Match.Point(location.latitude, location.longitude), time, location.accuracy.toDouble()))
        draw()
    }
    @Deprecated("Android 10 and later do not call this callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) { attachGps(); draw() }
    override fun onProviderDisabled(provider: String) { session?.reset(); draw() }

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
    private fun draw(resetScroll: Boolean = false) {
        if (gone) return
        attachGps()
        val s = session
        val locationOn = enabled()
        val fresh = s?.lastGood?.let { SystemClock.elapsedRealtime() - it <= 12_000L } == true
        val dateOk = feedInRange()
        if (!dateOk) detachGps()
        val viewCandidates = if (fresh) s?.candidates.orEmpty().map { it.line } else emptyList()
        val selected = s?.selected
        val next = if (fresh) s?.next else Match.Next.Unsure
        val moving = fresh && s?.moving == true
        val key = listOf(feed?.snapshot, dateOk, dataError, started, precise(), locationOn, listening, fresh, more, viewCandidates, selected, next, moving)
        if (!resetScroll && lastRender == key) return
        lastRender = key
        val previousY = if (resetScroll) 0 else scroll.scrollY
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
            !precise() -> {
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
                body.add(button("בחירת קו מחדש") { s.reset(); more = false; draw(true) }, 10)
            }
            viewCandidates.isEmpty() -> {
                heading(if (moving) "לא נמצא קו מתאים" else "ממתין לתנועה", if (moving) "ייתכן שהקו אינו כלול בניסוי, או שהמיקום לא תואם למסלול. בדוק שוב בהמשך." else "אפשר לקרב את הטלפון לחלון. האפשרויות יופיעו אחרי כמה מדידות GPS מדויקות בתנועה.")
                if (!fresh) note("ממתין ל־GPS מדויק", "אין עדיין מדידה טרייה ומדויקת מספיק.")
            }
            else -> {
                heading("איזה קו אתה נוסע בו?", "אפשרויות לפי ה־GPS, לא זיהוי ודאי. בדוק את מספר הקו ואת הכיוון לפני הבחירה.")
                for (line in if (more) viewCandidates else viewCandidates.take(5)) {
                    body.add(card().apply {
                        add(text("קו ${line.number} · ${line.destination}", 17f, ink, true))
                        add(text(line.operator, 14f, subtle), 2)
                        add(button("בחירה בקו ${line.number}") {
                            if (s?.confirm(line) == true) draw(true)
                        }, 6)
                    }, 8)
                }
                if (!more && viewCandidates.size > 5) body.add(button("כל הקווים האפשריים (${viewCandidates.size})") { more = true; draw() }, 10)
            }
        }
        if (started) body.add(button("סיום ניסוי GPS") {
            started = false; detachGps(); s?.reset(); more = false; draw(true)
        }, 12)
        feed?.let { body.add(text("מקור: משרד התחבורה · GTFS סטטי מ־${it.snapshot}. אין זמני הגעה חיים ואין מידע על שיבושים.", 13f, subtle), 15) }
        body.add(button("החלפה: סימולציה נפרדת") {
            detachGps(); started = false; s?.reset(); startActivity(Intent(this, MainActivity::class.java))
        }, 10)
        scroll.post { scroll.scrollTo(0, previousY) }
    }
}
