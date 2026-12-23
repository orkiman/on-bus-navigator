package dev.onbus.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35], qualifiers="w360dp-h780dp-xxhdpi")
class IntegratedPreflightUiTest {
    private fun labels(v: View): List<TextView> = (if(v is TextView) listOf(v) else emptyList()) +
        (if(v is ViewGroup) (0 until v.childCount).flatMap { labels(v.getChildAt(it)) } else emptyList())
    private fun capture(root: View, name: String) {
        val dir = System.getenv("PILOT_SCREENSHOTS") ?: return
        val width = 1080; val height = 2340
        root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
        root.layout(0,0,width,height)
        val im = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(im)); File(dir,"integrated-jvm-$name.png").outputStream().use {
            assertTrue(im.compress(Bitmap.CompressFormat.PNG,100,it))
        }; im.recycle()
    }

    @Test fun oneFlowKeepsTimetableAndFixtureApart() {
        assumeTrue(BuildConfig.INTEGRATED_PREFLIGHT)
        Robolectric.buildActivity(IntegratedPreflightActivity::class.java).setup().use { controller ->
            fun root() = controller.get().findViewById<View>(android.R.id.content)
            fun exists(s: String) = labels(root()).any { it.text.toString().contains(s) }
            fun click(s: String) = assertTrue(labels(root()).filterIsInstance<Button>().single { it.text.toString() == s }.performClick())
            fun enter(s: String) {
                val edit = labels(root()).filterIsInstance<EditText>().single()
                edit.requestFocus(); edit.setText(s)
                assertEquals(s,edit.text.toString())
            }
            fun snap(s: String) = capture(root(),s)
            assertTrue(exists("אין נתוני זמן אמת"))
            snap("01-line")
            click("קו 15 לכפר סבא")
            assertTrue(exists("הכיוון שנבחר לא כלול בבדיקה")); assertFalse(exists("37030"))
            click("חזרה לבחירת קו")
            click("קו 15 לרעננה")
            enter("השונית 99")
            assertTrue(exists("היעד לא זמין")); assertFalse(exists("לוח זמנים מתוכנן בלבד"))
            enter("השונית")
            assertTrue(exists("השונית/יורדי ים"))
            snap("02-destination")
            click("השונית/יורדי ים")
            assertTrue(exists("לוח זמנים מתוכנן בלבד"))
            assertTrue(exists("20:04")); assertTrue(exists("20:17")); assertTrue(exists("2026-12-23"))
            assertFalse(exists("הודעת ירידה בסימולציה")); assertFalse(exists("מרווח מדומה"))
            click("הפעלת תחזיות מדומות")
            assertTrue(exists("תחנת הירידה בתרגול")); assertFalse(exists("לוח זמנים מתוכנן בלבד"))
            click("הגעה מדומה לתחנת הירידה")
            assertTrue(exists("הודעת ירידה בסימולציה")); assertTrue(exists("37030")); assertTrue(exists("549"))
            snap("03-alight")
            click("הסרת תחזית היציאה המדומה")
            assertTrue(exists("לוח זמנים מתוכנן בלבד")); assertTrue(exists("אין תחזית יציאה לקו 29"))
            assertTrue(exists("20:17")); assertFalse(exists("הודעת ירידה בסימולציה")); assertFalse(exists("549"))
            snap("04-no-departure")
            controller.recreate()
            assertTrue(exists("אין תחזית יציאה לקו 29")); assertFalse(exists("הודעת ירידה בסימולציה"))
            click("בחירת יעד אחר")
            enter("תל אביב")
            assertTrue(exists("היעד לא זמין")); assertFalse(exists("37030"))
        }
    }
}
