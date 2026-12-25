package app.hushmessenger.extension;

import android.app.Activity;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, shadows = InboxSwipeTest.Stock.class, instrumentedPackages = "app.hushmessenger.extension")
public class InboxSwipeTest {
    private static final class Manager { Object user = new Object(); }
    private static final class Item {
        boolean eligible = true, unread = true;
        Object key = new Object();
    }
    private static final class Action {
        final int role;
        Object callback = new Object();
        Action(int role) { this.role = role; }
    }
    private static final class Model {
        List<?> marks, options;
        Model(List<?> marks, List<?> options) { this.marks = marks; this.options = options; }
    }
    private static final class Wrapper extends FrameLayout {
        Model model, other;
        int closed;
        Wrapper(Context c) { super(c); }
        @Override public boolean hasWindowFocus() { return true; }
    }
    // Stand in for the typed DEX field readers only. The production policy, lifetime and dispatch guards run unchanged.
    @Implements(value=InboxSwipe.class, isInAndroidSdk=false)
    public static class Stock {
        @Implementation protected static boolean eligible(Object m,Object i) { return ((Item)i).eligible; }
        @Implementation protected static Object summary(Object i) { return i; }
        @Implementation protected static Object key(Object s) { return ((Item)s).key; }
        @Implementation protected static Object session(Object m) { return ((Manager)m).user; }
        @Implementation protected static Object marks(Object model) { return ((Model)model).marks; }
        @Implementation protected static Object options(Object model) { return ((Model)model).options; }
        @Implementation protected static Object callback(Object a) { return ((Action)a).callback; }
        @Implementation protected static int role(Object a,Object m,Object i) { return ((Action)a).role; }
        @Implementation protected static Object make(List<?> r,List<?> l) { return new Model(r,l); }
        @Implementation protected static Object provider(Object v) { return ((Wrapper)v).model; }
        @Implementation protected static Object handler(Object v) { return ((Wrapper)v).other; }
        @Implementation protected static Object fromProvider(Object v) { return v; }
        @Implementation protected static Object fromHandler(Object v) { return v; }
        @Implementation protected static Object coordinator(Object v) { return v; }
        @Implementation protected static Object owner(Object v) { return v; }
        @Implementation protected static Object homeSession(Object home) { return ((Manager)home).user; }
        @Implementation protected static boolean unread(Object s) { return ((Item)s).unread; }
        @Implementation protected static boolean isList(View v) { return v.getId() == 123; }
        @Implementation protected static boolean stable(View list,View holder) { return true; }
        @Implementation protected static int trayWidth(View v,int side) { return side == 0 ? 84 : 156; }
        @Implementation protected static void close(View v) { ((Wrapper)v).closed++; }
    }

    @Before public void start() {
        Settings.initialize(RuntimeEnvironment.getApplication());
        Settings.preferences.edit().clear().commit();
        Settings.inboxSwiping = null;
        CrashGuard.resetForTests();
    }
    @After public void stop() {
        Settings.preferences.edit().clear().commit();
        Settings.inboxSwiping = null;
        CrashGuard.resetForTests();
    }
    private static void enable() {
        Settings.preferences.edit().putBoolean(InboxSwipe.KEY,true).commit();
        Settings.inboxSwiping = null;
        assertTrue(InboxSwipe.install());
    }

    @Test public void s3RestartPauseSafeModeAndScope() {
        assertTrue(Settings.installed.contains(InboxSwipe.KEY));
        assertTrue(SettingsActivity.EXPERIMENTAL.contains(InboxSwipe.KEY));
        assertFalse(InboxSwipe.install());
        Settings.preferences.edit().putBoolean(InboxSwipe.KEY,true).commit();
        assertEquals(Boolean.FALSE,Settings.heldUntilRestart(InboxSwipe.KEY));
        assertFalse(InboxSwipe.install());
        enable();
        Item item = new Item();
        Manager m = new Manager();
        assertNotNull(InboxSwipe.begin(m,item));
        item.eligible = false;
        assertNull(InboxSwipe.begin(m,item));
        item.eligible = true;
        m.user = null;
        assertNull(InboxSwipe.begin(m,item));
        m.user = new Object();
        Settings.preferences.edit().putBoolean("paused",true).commit();
        assertFalse(Settings.inboxSwipe());
        assertNull(InboxSwipe.begin(m,item));
        Settings.preferences.edit().putBoolean("paused",false).putBoolean("safe_mode",true).commit();
        CrashGuard.onProcessStart(RuntimeEnvironment.getApplication());
        assertTrue(CrashGuard.isSafeMode());
        assertFalse(Settings.inboxSwipe());
        assertNull(InboxSwipe.begin(m,item));
    }

    @Test public void s3StockFlagsAndFinalLists() {
        Manager manager = new Manager();
        Item item = new Item();
        Action more = new Action(1), archive = new Action(2), read = new Action(3);
        for (int flags=0; flags<16; flags++) {
            boolean master = (flags & 1)!=0, reply = (flags & 2)!=0, mark = (flags & 4)!=0;
            Action suppliedMore = (flags & 8)==0 ? more : new Action(1);
            Model stock = new Model(master && mark ? List.of(read) : List.of(), master ?
                    reply ? List.of(suppliedMore,archive,new Action(5)) : List.of(suppliedMore,archive) : List.of());
            Settings.preferences.edit().putBoolean(InboxSwipe.KEY,false).commit();
            assertNull(InboxSwipe.begin(manager,item));
            enable();
            Object decision = InboxSwipe.begin(manager,item);
            assertNotNull(decision);
            Model original = new Model(List.of(read),List.of(suppliedMore,archive));
            Model filtered = (Model)InboxSwipe.finish(decision,original);
            assertNotSame(original,filtered);
            assertEquals(List.of(read),filtered.marks);
            assertEquals(List.of(suppliedMore,archive),filtered.options);
            if (!master || reply) assertNull(InboxSwipe.finish(decision,stock));
            for (int blocked : new int[]{5,6,7}) {
                Model unsafe = new Model(List.of(),List.of(suppliedMore,new Action(blocked)));
                Model safe = (Model)InboxSwipe.finish(decision,unsafe);
                assertEquals(List.of(suppliedMore),safe.options);
                assertEquals(2,unsafe.options.size());
            }
            assertEquals(List.of(suppliedMore),((Model)InboxSwipe.finish(decision,
                new Model(List.of(),List.of(suppliedMore)))).options);
        }
    }

    @Test public void s3PrivacyMatrixAndWeakIdentity() {
        for (int mask=0; mask<128; mask++) {
            Set<String> hidden = new HashSet<>();
            if ((mask & 16)!=0) hidden.add("archive");
            if ((mask & 32)!=0) hidden.add("mark read");
            if ((mask & 64)!=0) hidden.add("mark unread");
            InboxSwipe.Policy policy = new InboxSwipe.Policy((mask&1)!=0,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0,hidden);
            assertTrue(policy.permits(1));
            assertEquals((mask&16)==0,policy.permits(2));
            assertEquals((mask&47)==0,policy.permits(3));
            assertEquals((mask&64)==0,policy.permits(4));
            assertFalse(policy.permits(5));
        }
        InboxSwipe.Index<Integer> keys = new InboxSwipe.Index<>();
        String a = new String("a"), b = new String("a");
        keys.put(a,1);
        assertNull(keys.get(b));
        keys.put(b,2);
        assertEquals(Integer.valueOf(1),keys.get(a));
    }

    @Test public void s4NativeButtonRevalidatesOwnerAndActionAtDispatch() {
        enable();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Manager manager = new Manager();
        TabSwipe.SwipeFrame frame = new TabSwipe.SwipeFrame(activity,null,manager);
        FrameLayout list = new FrameLayout(activity);
        list.setId(123);
        Wrapper row = new Wrapper(activity);
        View button = new View(activity);
        row.addView(button);
        list.addView(row);
        frame.addView(list);
        activity.setContentView(frame);
        frame.measure(View.MeasureSpec.makeMeasureSpec(300,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(140,View.MeasureSpec.EXACTLY));
        frame.layout(0,0,300,140);
        for (int scenario=0;scenario<9;scenario++) {
            Item item = new Item();
            Action more = new Action(1), archive = new Action(2), read = new Action(3);
            Model raw = new Model(List.of(read),List.of(more,archive));
            row.model = row.other = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),raw);
            assertNotNull(row.model);
            InboxSwipe.unbind(row);
            InboxSwipe.bind(row);
            assertTrue(InboxSwipe.managed(row));
            assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,0,0,260,60,0)));
            assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,30,2,40,60,0)));
            assertEquals(1,InboxSwipe.touch(row,MotionEvent.obtain(0,40,1,40,60,0),1));
            assertTrue(InboxSwipe.opening(row,1));
            int[] xy = new int[2];
            row.getLocationOnScreen(xy);
            frame.inbox.before(MotionEvent.obtain(50,50,0,xy[0]+260,xy[1]+50,0),8);
            assertSame("tray hit",row,frame.inbox.opened.view.get());
            assertTrue(frame.inbox.opened.gesture.button);
            frame.inbox.before(MotionEvent.obtain(50,60,1,xy[0]+260,xy[1]+50,0),8);
            assertTrue(frame.inbox.released);
            Object callback = archive.callback;
            switch (scenario) {
                case 1: manager.user = new Object(); break;
                case 2: row.other = raw; break;
                case 3: archive.callback = new Object(); break;
                case 4: item.key = new Object(); break;
                case 5: InboxSwipe.unbind(row); InboxSwipe.bind(row); break;
                case 6: item.unread = false; break;
                case 7: item.eligible = false; break;
                case 8: Settings.preferences.edit().putBoolean("paused",true).commit(); break;
                default: break;
            }
            assertEquals("scenario "+scenario,scenario==0,InboxSwipe.permit(archive,callback,button));
            assertFalse(InboxSwipe.permit(archive,callback,button));
        }
        assertTrue(row.closed > 0);
        // A stale managed handler with a missing provider must still disable full-swipe.
        row.model = null;
        InboxSwipe.unbind(row);
        InboxSwipe.bind(row);
        assertTrue(InboxSwipe.managed(row));
        assertFalse(InboxSwipe.opening(row,1));
        row.other = null;
        InboxSwipe.unbind(row);
        InboxSwipe.bind(row);
        assertFalse(InboxSwipe.managed(row));
        assertTrue(InboxSwipe.permit(new Object(),new Object(),null));
    }
}
