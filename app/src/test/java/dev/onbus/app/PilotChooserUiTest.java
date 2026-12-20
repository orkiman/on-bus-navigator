package dev.onbus.app;

import android.Manifest;
import android.content.ComponentName;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowSystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=35, qualifiers="w360dp-h780dp-xxhdpi")
public class PilotChooserUiTest {
    // Public static GTFS shape 141895, westbound line 15. Not phone/ride data.
    private static final double[][] APPROACH = {
        {32.1758296,34.9062084},{32.1758759,34.9060032},{32.1759220,34.9057980},
        {32.1759686,34.9055929},{32.1760151,34.9053878},{32.1760617,34.9051827},
        {32.1761082,34.9049776}
    };
    private static final double[][] AFTER = {
        {32.1761780,34.9046699},{32.1762245,34.9044647},{32.1762697,34.9042592},
        {32.1763150,34.9040537},{32.1763603,34.9038482},{32.1764056,34.9036427},
        {32.1764508,34.9034372},{32.1764961,34.9032317},{32.1765454,34.9030275}
    };
    private static final String LINE_15 = "קו 15 · רעננה";
    private static final int WIDTH = 1080, HEIGHT = 2340;

    private static List<View> collect(View root, Predicate<View> filter) {
        var out = new ArrayList<View>();
        if (filter.test(root)) out.add(root);
        if (root instanceof ViewGroup g)
            for (int i=0; i<g.getChildCount(); ++i) out.addAll(collect(g.getChildAt(i), filter));
        return out;
    }
    private static View find(View root, Predicate<View> filter) {
        return collect(root,filter).stream().findFirst().orElse(null);
    }
    private static View text(View root, String s) {
        return find(root, v -> v instanceof TextView t && t.getText().toString().contains(s));
    }
    private static List<View> rows(View root) {
        return collect(root, v -> v instanceof Button b && b.getText().toString().startsWith("קו "));
    }
    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }
    private static void advance(long ms) { ShadowSystemClock.advanceBy(Duration.ofMillis(ms)); idle(); }
    private static void layout(View root) {
        root.measure(View.MeasureSpec.makeMeasureSpec(WIDTH,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(HEIGHT,View.MeasureSpec.EXACTLY));
        root.layout(0,0,WIDTH,HEIGHT);
    }
    private static void render(View root, String name) throws Exception {
        String dir = System.getenv("PILOT_SCREENSHOTS");
        if (dir == null) return;
        layout(root);
        Bitmap bmp = Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(bmp));
        try (FileOutputStream f = new FileOutputStream(new File(dir,"pilot-chooser-"+name+".png"))) {
            assertTrue(bmp.compress(Bitmap.CompressFormat.PNG,100,f));
        }
        bmp.recycle();
    }
    private static void sample(PilotActivity a, double lat, double lon, long dt) {
        advance(dt);
        sampleAt(a,lat,lon,SystemClock.elapsedRealtimeNanos());
    }
    private static void sampleAt(PilotActivity a, double lat, double lon, long nanos) {
        Location p = new Location(LocationManager.GPS_PROVIDER);
        p.setLatitude(lat); p.setLongitude(lon); p.setAccuracy(6f);
        p.setElapsedRealtimeNanos(nanos); p.setTime(System.currentTimeMillis());
        a.onLocationChanged(p); idle();
    }
    private static void touch(View root, int action, long down, float x, float y) {
        MotionEvent e = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        try { assertTrue(root.dispatchTouchEvent(e)); }
        finally { e.recycle(); }
    }

    @Test public void searchAndTapLine15DuringFreshRedLightThenAdvanceAndHideStaleStop() throws Exception {
        SystemClock.setCurrentTimeMillis(Instant.parse("2026-12-20T12:00:00Z").toEpochMilli());
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION);
        try (var controller = Robolectric.buildActivity(PilotActivity.class).setup()) {
            PilotActivity a = controller.get();
            View root = a.findViewById(android.R.id.content);
            shadowOf(a.getSystemService(LocationManager.class)).setProviderEnabled(LocationManager.GPS_PROVIDER,true);
            for (int i=0; i<150 && text(root,"התחלת ניסוי GPS")==null; ++i) {
                Thread.sleep(20); idle();
            }
            View start = text(root,"התחלת ניסוי GPS");
            assertNotNull(start); start.performClick(); idle();
            double[] begin = APPROACH[0];
            for (int i=0; i<7; i++) sample(a,begin[0]+(i%3-1)*0.000005,begin[1],1000);
            assertNotNull(text(root,"ממתין לתנועה"));
            assertTrue(rows(root).isEmpty());
            for (double[] p : APPROACH) sample(a,p[0],p[1],1900);
            assertNotNull(text(root,"באיזה קו אתה נוסע?"));
            View target = text(root,LINE_15);
            assertNotNull(target); assertTrue(target instanceof Button);
            List<View> originalRows = rows(root);
            assertTrue("shared corridor should offer multiple choices",originalRows.size()>5);
            EditText search = (EditText)find(root,v -> v instanceof EditText);
            assertNotNull(search);
            layout(root);
            ScrollView scroller = (ScrollView)find(root,v -> v instanceof ScrollView);
            scroller.scrollTo(0,400); int y = scroller.getScrollY(); assertTrue(y>0);
            double[] stop = APPROACH[APPROACH.length-1];
            for (int i=0;i<29;++i) sample(a,stop[0]+(i%3-1)*0.000010,stop[1],1000);
            assertEquals(y,scroller.getScrollY());
            assertEquals(originalRows,rows(root).subList(0,originalRows.size()));
            assertSame(target,text(root,LINE_15));
            scroller.scrollTo(0,0);
            search.requestFocus(); search.setText("1");
            sample(a,stop[0],stop[1],1000);
            assertSame(search,find(root,v -> v instanceof EditText));
            assertTrue(search.hasFocus());
            search.setText("99999"); assertNotNull(text(root,"לא נמצא קו"));
            search.setText("15"); assertEquals("15",search.getText().toString());
            for (int i=0;i<29;++i) sample(a,stop[0],stop[1]+(i%3-1)*0.000010,1000);
            assertSame(target,text(root,LINE_15));
            assertEquals(View.VISIBLE,target.getVisibility()); assertTrue(target.isEnabled());
            assertTrue(rows(root).stream().filter(v -> v.getVisibility()==View.VISIBLE)
                .allMatch(v -> ((Button)v).getText().toString().startsWith("קו 15")));
            assertNotNull(text(root,"לפי התנועה האחרונה"));
            render(root,"1-stopped-search");
            layout(root);
            int[] button = new int[2], parent = new int[2];
            target.getLocationOnScreen(button); root.getLocationOnScreen(parent);
            float x = button[0]-parent[0]+target.getWidth()/2f;
            float tapY = button[1]-parent[1]+target.getHeight()/2f;
            assertTrue(tapY>0 && tapY<HEIGHT);
            long down = SystemClock.uptimeMillis();
            touch(root,MotionEvent.ACTION_DOWN,down,x,tapY);
            sample(a,stop[0],stop[1],80);
            assertSame(target,text(root,LINE_15));
            touch(root,MotionEvent.ACTION_UP,down,x,tapY); idle();
            assertNull(find(root,v -> v instanceof EditText));
            assertNotNull(text(root,"מספר תחנה 37030"));
            render(root,"2-confirmed-at-light");
            for (double[] p : AFTER) sample(a,p[0],p[1],1900);
            assertNotNull(text(root,"מספר תחנה 37028"));
            render(root,"3-next-stop-advanced");
            advance(13000);
            assertNotNull(text(root,"התחנה עדיין לא ברורה"));
            assertNull(text(root,"מספר תחנה 37028"));
            render(root,"4-stale-stop-withheld");
        }
    }

    private static void waitForFeed(View root, String word) throws Exception {
        for (int i=0; i<150 && text(root,word)==null; ++i) { Thread.sleep(20); idle(); }
        assertNotNull(word,text(root,word));
    }

    @Test public void foregroundReturnKeepsLineNotOldProgressAndSavedTaskRestoresOnlyChoice() throws Exception {
        SystemClock.setCurrentTimeMillis(Instant.parse("2026-12-20T12:00:00Z").toEpochMilli());
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION);
        Bundle state = new Bundle();
        try (var controller = Robolectric.buildActivity(PilotActivity.class).setup()) {
            PilotActivity a = controller.get();
            View root = a.findViewById(android.R.id.content);
            shadowOf(a.getSystemService(LocationManager.class)).setProviderEnabled(LocationManager.GPS_PROVIDER,true);
            waitForFeed(root,"התחלת ניסוי GPS");
            text(root,"התחלת ניסוי GPS").performClick(); idle();
            for (double[] p : APPROACH) sample(a,p[0],p[1],1900);
            text(root,LINE_15).performClick(); idle();
            assertNotNull(text(root,"מספר תחנה 37030"));
            long old = SystemClock.elapsedRealtimeNanos();
            controller.pause().stop();
            advance(1200);
            controller.restart().start().resume().visible(); idle();
            assertNotNull(text(root,"קו 15"));
            assertNotNull(text(root,"התחנה עדיין לא ברורה"));
            assertNull(text(root,"מספר תחנה 37030"));
            render(root,"5-return-from-app-switch");
            sampleAt(a,APPROACH[6][0],APPROACH[6][1],old);
            assertNull(text(root,"מספר תחנה 37030"));
            for (double[] p : AFTER) sample(a,p[0],p[1],1900);
            assertNotNull(text(root,"מספר תחנה 37028"));
            render(root,"6-reacquired-after-app-switch");
            controller.saveInstanceState(state);
        }
        assertArrayEquals(new String[] {"15", "רעננה · א\"ת קריית אתגרים", "מטרופולין"}, state.getStringArray("selectedLine"));
        try (var controller = Robolectric.buildActivity(PilotActivity.class).setup(state)) {
            var a = controller.get();
            View root = a.findViewById(android.R.id.content);
            shadowOf(a.getSystemService(LocationManager.class)).setProviderEnabled(LocationManager.GPS_PROVIDER,true);
            waitForFeed(root,"התחנה עדיין לא ברורה");
            assertNotNull(text(root,"קו 15"));
            assertNull(text(root,"מספר תחנה 37028"));
            text(root,"בחירת קו מחדש").performClick(); idle();
            assertNotNull(text(root,"ממתין לתנועה"));
            assertNull(text(root,"קו 15"));
            text(root,"סיום ניסוי GPS").performClick(); idle();
            assertNotNull(text(root,"התחלת ניסוי GPS"));
            Bundle ended = new Bundle(); controller.saveInstanceState(ended);
            assertFalse(ended.getBoolean("started")); assertNull(ended.getStringArray("selectedLine"));
        }
    }

    @Test public void datedTimetableRendersAndTooTightOrMissedItineraryCannotBoard() throws Exception {
        try (var pilot = Robolectric.buildActivity(PilotActivity.class).setup()) {
            View root = pilot.get().findViewById(android.R.id.content);
            text(root,"החלפה: סימולציה לפי לו״ז").performClick();
            assertEquals(new ComponentName(pilot.get(),TransferReplayActivity.class),
                shadowOf(pilot.get()).getNextStartedActivity().getComponent());
        }
        try (var controller = Robolectric.buildActivity(TransferReplayActivity.class).setup()) {
            View root = controller.get().findViewById(android.R.id.content);
            assertNotNull(text(root,"לא זמן אמת"));
            assertNotNull(text(root,"20:04:59")); assertNotNull(text(root,"20:17:43"));
            assertNotNull(text(root,"12 דקות ו־44 שניות"));
            render(root,"7-timetable-replay");
            text(root,"התחלת הדמיה בקו 15").performClick();
            assertNotNull(text(root,"עלייה מדומה לקו 29"));
            text(root,"הדמיית איחור של 10 דקות").performClick();
            assertNotNull(text(root,"2 דקות ו־44 שניות"));
            assertNull(text(root,"עלייה מדומה לקו 29"));
            render(root,"8-too-tight-timetable-replay");
            text(root,"הדמיית איחור של 15 דקות").performClick();
            assertNotNull(text(root,"מועד היציאה המתוכנן של קו 29 כבר עבר"));
            assertNull(text(root,"עלייה מדומה לקו 29"));
            text(root,"חזרה לזמן לפי הלו״ז").performClick();
            text(root,"עלייה מדומה לקו 29").performClick();
            assertNotNull(text(root,"השונית/יורדי ים"));
            assertNotNull(text(root,"21:03:59"));
            text(root,"חזרה למסך הניסוי").performClick();
            assertTrue(controller.get().isFinishing());
        }
    }
}
