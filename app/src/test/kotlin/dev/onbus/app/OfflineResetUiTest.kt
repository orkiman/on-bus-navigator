package dev.onbus.app

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class OfflineResetUiTest {
    private fun labels(v: View): List<TextView> =
        (if (v is TextView) listOf(v) else emptyList()) +
        (if (v is ViewGroup) (0 until v.childCount).flatMap { labels(v.getChildAt(it)) } else emptyList())

    @Test fun previousAlightingCannotLeakIntoNewSimulationOrWrongDirection() {
        Robolectric.buildActivity(IntegratedPreflightActivity::class.java).setup().use { controller ->
            fun labels() = labels(controller.get().findViewById(android.R.id.content))
            fun has(s: String) = labels().any { it.text.toString().contains(s) }
            fun click(s: String) = assertTrue(labels().filterIsInstance<Button>().single { it.text.toString() == s }.performClick())
            fun chooseDestination() {
                labels().filterIsInstance<EditText>().single().setText("השונית")
                click("השונית/יורדי ים")
            }
            fun noExerciseSignal() {
                assertFalse(has("הודעת ירידה בסימולציה"))
                assertFalse(has("מרווח מדומה"))
            }
            fun onlyTimetable() {
                assertTrue(has("לוח זמנים מתוכנן בלבד"))
                assertTrue(has("2026-12-23"))
                assertTrue(has("לא ניתן לדעת אם תספיקו להחליף"))
                noExerciseSignal()
            }
            click("קו 15 לרעננה")
            chooseDestination()
            click("הפעלת תחזיות מדומות")
            click("הגעה מדומה לתחנת הירידה")
            assertTrue(has("הודעת ירידה בסימולציה"))
            click("הסרת תחזית היציאה המדומה")
            onlyTimetable()
            controller.recreate()
            onlyTimetable()
            click("הפעלת תחזיות מדומות")
            assertTrue(has("תחנת הירידה בתרגול"))
            assertFalse(has("הודעת ירידה בסימולציה"))
            click("הגעה מדומה לתחנת הירידה")
            assertTrue(has("הודעת ירידה בסימולציה"))
            click("איפוס למצב לוח זמנים")
            onlyTimetable()
            click("חזרה לבחירת קו")
            click("קו 15 לכפר סבא")
            assertTrue(has("הכיוון שנבחר לא כלול בבדיקה"))
            assertFalse(has("37030"))
            noExerciseSignal()
            click("חזרה לבחירת קו")
            click("קו 15 לרעננה")
            chooseDestination()
            onlyTimetable()
        }
    }
}
