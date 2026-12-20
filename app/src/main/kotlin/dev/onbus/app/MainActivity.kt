package dev.onbus.app

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.onbus.core.DemoRide
import dev.onbus.core.OnwardMode
import java.time.Duration
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private val paper = 0xfff4f7f5.toInt()
    private val ink = 0xff152c26.toInt()
    private val subtle = 0xff3e5d52.toInt()
    private val green = 0xff0c503c.toInt()
    private val mint = 0xffdaf0e4.toInt()
    private val white = 0xffffffff.toInt()
    private val motionStart = SystemClock.elapsedRealtime()
    private var line: String? = null
    private var delayed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        line = savedInstanceState?.getString("line")
        delayed = savedInstanceState?.getBoolean("delayed") == true
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        @Suppress("DEPRECATION")
        window.statusBarColor = paper
        @Suppress("DEPRECATION")
        window.navigationBarColor = paper
        show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("line", line)
        outState.putBoolean("delayed", delayed)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun box(color: Int, radius: Int = 18): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun label(copy: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = copy
        textSize = size
        setTextColor(color)
        gravity = Gravity.START
        textDirection = View.TEXT_DIRECTION_RTL
        setLineSpacing(dp(2).toFloat(), 1f)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun LinearLayout.add(view: View, top: Int = 0, height: Int = -2) {
        addView(view, LinearLayout.LayoutParams(-1, if (height > 0) dp(height) else height).apply { topMargin = dp(top) })
    }

    private fun card(color: Int) = column().apply {
        background = box(color)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun button(copy: String, primary: Boolean, action: () -> Unit) = Button(this).apply {
        isAllCaps = false
        text = copy
        textSize = 16f
        gravity = Gravity.CENTER
        textDirection = View.TEXT_DIRECTION_RTL
        setTextColor(if (primary) white else green)
        minHeight = dp(52)
        setPadding(dp(10), dp(9), dp(10), dp(9))
        background = RippleDrawable(ColorStateList.valueOf(0x223d7564), box(if (primary) green else mint, 14), null)
        setOnClickListener { action() }
    }

    private fun show(announce: String? = null) {
        val scroll = ScrollView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
            setBackgroundColor(paper)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            val normalPadding = dp(16)
            if (Build.VERSION.SDK_INT >= 35) setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top + normalPadding, bars.right, bars.bottom + normalPadding)
                insets
            } else setPadding(0, normalPadding, 0, normalPadding)
        }
        val body = column().apply { setPadding(dp(20), 0, dp(20), 0) }
        scroll.addView(body)
        body.add(label("בדרך  /  הדגמה", 15f, green, true))
        val selected = line
        if (selected == null) showLines(body) else showRide(body, selected)
        body.add(label("מסלול ויעד מדומים בלבד. אין שימוש במיקום או בנתוני תחבורה אמיתיים.", 13f, subtle), 16)
        setContentView(scroll)
        if (Build.VERSION.SDK_INT >= 35) scroll.requestApplyInsets()
        if (announce != null) scroll.post { @Suppress("DEPRECATION") scroll.announceForAccessibility(announce) }
    }

    private fun showLines(body: LinearLayout) {
        body.add(label("כבר בנסיעה", 34f, ink, true), 8)
        body.add(label("האוטובוס המדומה כבר בתנועה. בחר את הקו שלך כדי לבדוק איפה כדאי לרדת.", 16f, subtle), 4)
        val moving = card(mint).apply {
            val speed = ((DemoRide.movingFix.speedMetersPerSecond ?: 0.0) * 3.6).roundToInt()
            add(label("בתנועה · $speed קמ״ש בסימולציה", 15f, green, true))
            add(MotionStrip(), 3, 29)
        }
        body.add(moving, 16)
        body.add(label("קווים אפשריים", 21f, ink, true), 17)
        for ((index, candidate) in DemoRide.lines.withIndex()) {
            val row = card(white).apply {
                add(label("קו ${candidate.number} · ${candidate.direction}", 17f, ink, true))
                add(label(candidate.reason, 14f, subtle), 2)
                add(button("בחירה בקו ${candidate.number}", index == 0) {
                    line = candidate.number
                    delayed = false
                    show()
                }, 8)
            }
            body.add(row, 8)
        }
    }

    private fun showRide(body: LinearLayout, selected: String) {
        body.add(label("קו $selected · מערבה", 28f, ink, true), 8)
        body.add(label("יעד: פארק ההדגמה", 16f, subtle), 3)
        val plan = DemoRide.recommend(selected, delayed)
        if (plan == null) {
            body.add(card(white).apply {
                add(label("אין תחזית לקו הזה", 24f, ink, true))
                add(label("הקו חולק את קטע הדרך, אבל תרחיש העיכוב זמין רק בקו R1.", 16f, subtle), 5)
            }, 16)
        } else {
            val minutes = (Duration.between(DemoRide.movingFix.recordedAt, plan.onward.arrivesAtDestination).seconds / 60.0).roundToInt()
            val reason = if (plan.onward.mode == OnwardMode.TRANSIT) {
                "רד בתחנה א׳ והחלף לקו המשך. ההחלפה מביאה אותך ליעד מוקדם יותר."
            } else {
                "העיכוב גורם לפספוס ההחלפה בתחנה א׳. עדיף להישאר עד תחנה ב׳ ולהמשיך ברגל."
            }
            body.add(card(mint).apply {
                add(label(if (delayed) "המלצה מעודכנת" else "איפה לרדת", 15f, green, true))
                add(label("לרדת ב${plan.call.stop.name}", 27f, ink, true), 4)
                add(label(reason, 16f, ink), 6)
                add(label("כ־$minutes דקות ליעד מרגע פתיחת ההדגמה", 14f, subtle, true), 9)
            }, 16)
            body.add(card(white).apply {
                add(label("תרחיש נסיעה", 17f, ink, true))
                add(label(if (delayed) "עיכוב מדומה של 5 דקות פעיל" else "האוטובוס המדומה נוסע ללא עיכוב", 15f, subtle), 4)
                add(button(if (delayed) "ביטול העיכוב" else "הוספת עיכוב של 5 דקות", true) {
                    delayed = !delayed
                    val updated = DemoRide.recommend(selected, delayed)
                    show(updated?.let { "ההמלצה: לרדת ב${it.call.stop.name}" })
                }, 10)
            }, 12)
        }
        body.add(button("חזרה לבחירת קו", false) { line = null; delayed = false; show() }, 12)
    }

    private inner class MotionStrip : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val left = dp(7).toFloat()
            val right = width.toFloat() - left
            if (right <= left) return
            val y = height / 2f
            paint.color = 0xff83b49e.toInt()
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = dp(3).toFloat()
            canvas.drawLine(left, y, right, y, paint)
            canvas.drawCircle(left, y, dp(4).toFloat(), paint)
            canvas.drawCircle(right, y, dp(4).toFloat(), paint)
            val phase = (SystemClock.elapsedRealtime() - motionStart) % 4200L / 4200f
            val x = right - (right - left) * (0.18f + phase * 0.54f)
            paint.color = green
            canvas.drawRoundRect(x - dp(11), y - dp(6), x + dp(11), y + dp(6), dp(3).toFloat(), dp(3).toFloat(), paint)
            paint.color = white
            canvas.drawRect(x - dp(7), y - dp(3), x + dp(6), y, paint)
            paint.color = green
            canvas.drawCircle(x - dp(6), y + dp(6), dp(3).toFloat(), paint)
            canvas.drawCircle(x + dp(6), y + dp(6), dp(3).toFloat(), paint)
            if (isShown) postInvalidateDelayed(33)
        }
    }
}
