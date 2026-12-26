package app.hushmessenger.extension;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.os.Looper;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;
import java.time.Duration;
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
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, shadows = InboxSwipeTest.Stock.class, instrumentedPackages = "app.hushmessenger.extension")
public class InboxSwipeTest {
    private static final class Manager { Object user = new Object(); }
    private static final class Item {
        boolean eligible = true, unread = true, archived;
        Object key = new Object();
    }
    private static final class Action {
        final int role;
        Object callback = new Object();
        Action(int role) { this.role = role; }
    }
    private static final class Model {
        List<?> marks, options;
        int calls, dispatched;
        Runnable reentry;
        Model(List<?> marks, List<?> options) { this.marks = marks; this.options = options; }
    }
    private static class Wrapper extends FrameLayout {
        Model model, other;
        int closed;
        int pulses, feedback, flags, layouts, physicalSide;
        boolean acceptFeedback = true;
        Wrapper(Context c) { super(c); }
        @Override public boolean hasWindowFocus() { return true; }
        @Override public void requestLayout() { layouts++; super.requestLayout(); }
        @Override public boolean performHapticFeedback(int kind, int options) {
            pulses++;
            feedback = kind;
            flags = options;
            return acceptFeedback;
        }
    }
    // Stand in for the typed DEX field readers only. The production policy, lifetime and dispatch guards run unchanged.
    @Implements(value=InboxSwipe.class, isInAndroidSdk=false)
    public static class Stock {
        @Implementation protected static boolean eligible(Object m,Object i) { return ((Item)i).eligible; }
        @Implementation protected static boolean archived(Object s) { return ((Item)s).archived; }
        @Implementation protected static Object label(Object a) { return "Action "+((Action)a).role; }
        @Implementation protected static boolean nativeFull(Object h, Integer side) {
            Model model = (Model)h;
            model.calls++;
            List<?> buttons = side == 1 ? model.options : model.marks;
            model.dispatched = ((Action)buttons.get(buttons.size()-1)).role;
            if (model.reentry != null) model.reentry.run();
            return true;
        }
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
        @Implementation protected static Object content(View v) { return ((Wrapper)v).getChildAt(0); }
        @Implementation protected static Object animator(Object v) { return null; }
        @Implementation protected static Object mounted(View v, int index) {
            if (!(v instanceof ActionView)) return null;
            Drawable[] layers = ((ActionView)v).layers;
            return index < layers.length ? layers[index] : null;
        }
        @Implementation protected static Object unwrap(Object d) {
            return d instanceof InsetDrawable ? ((InsetDrawable)d).getDrawable() : d;
        }
        @Implementation protected static int dragOrigin(View v, Integer side) {
            ((Wrapper)v).physicalSide = side;
            return -84;
        }
        @Implementation protected static void close(View v) { ((Wrapper)v).closed++; }
        @Implementation protected static int resetTray(View v) {
            ((Wrapper)v).physicalSide = -1;
            return -84;
        }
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
        enable();
        Manager manager = new Manager();
        Item item = new Item();
        Action read = new Action(InboxSwipe.READ), more = new Action(InboxSwipe.MORE);
        for (int mask=0; mask<128; mask++) {
            Set<String> hidden = new HashSet<>();
            if ((mask & 16)!=0) hidden.add("archive");
            if ((mask & 32)!=0) hidden.add("mark read");
            if ((mask & 64)!=0) hidden.add("mark unread");
            Settings.preferences.edit().putBoolean("mark_read_action",(mask&1)!=0)
                    .putBoolean("hide_read_receipts",(mask&2)!=0)
                    .putBoolean(Settings.LOCAL_READ_KEY,(mask&4)!=0)
                    .putBoolean(Settings.LOCAL_MARK_KEY,(mask&8)!=0)
                    .putBoolean(ChatMenuItems.KEY,true)
                    .putString(ChatMenuItems.HIDDEN,String.join("\n",hidden)).commit();
            InboxSwipe.Policy policy = new InboxSwipe.Policy(hidden);
            assertTrue(policy.permits(1));
            assertEquals((mask&16)==0,policy.permits(2));
            assertTrue(policy.permits(InboxSwipe.READ));
            assertEquals((mask&64)==0,policy.permits(4));
            assertTrue(policy.permits(InboxSwipe.UNARCHIVE));
            assertFalse(policy.permits(6));
            for (boolean archived : new boolean[]{false,true}) {
                item.archived = archived;
                Model result = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),
                        new Model(List.of(read),List.of(more,new Action(archived ? 5 : 2))));
                assertSame("mask="+mask+" archived="+archived,read,result.marks.get(0));
                Model absent = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),
                        new Model(List.of(),List.of(more)));
                assertTrue(absent.marks.isEmpty());
            }
        }
        System.out.println("S3 MARK_READ: original action preserved; missing stock action stays absent; 128 masks x 2 folders");
        InboxSwipe.Index<Integer> keys = new InboxSwipe.Index<>();
        String a = new String("a"), b = new String("a");
        keys.put(a,1);
        assertNull(keys.get(b));
        keys.put(b,2);
        assertEquals(Integer.valueOf(1),keys.get(a));
    }

    @Test public void s3ArchivedScopeAndPrivacy() {
        enable();
        Manager manager = new Manager();
        Item item = new Item();
        item.archived = true;
        Action more = new Action(1), read = new Action(3), undo = new Action(InboxSwipe.UNARCHIVE);
        for (int role : new int[]{2,3,4,5,6,7}) {
            Action second = role == InboxSwipe.UNARCHIVE ? undo : new Action(role);
            Model m = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),
                    new Model(List.of(read),List.of(more,second)));
            assertEquals(List.of(read),m.marks);
            assertEquals(second == undo ? List.of(more,undo) : List.of(more),m.options);
        }
        assertFalse(new InboxSwipe.Policy(Set.of("unarchive")).permits(InboxSwipe.UNARCHIVE));
        Object stale = InboxSwipe.begin(manager,item);
        item.archived = false;
        assertNull(InboxSwipe.finish(stale,new Model(List.of(),List.of(more,undo))));
    }

    @Test public void s3ReadOpensAndCommitsWithAllPrivacySwitchesInBothFolders() {
        Settings.preferences.edit().putBoolean("hide_read_receipts",true)
                .putBoolean(Settings.LOCAL_READ_KEY,true).putBoolean(Settings.LOCAL_MARK_KEY,true)
                .putBoolean("mark_read_action",true).putBoolean(ChatMenuItems.KEY,true)
                .putString(ChatMenuItems.HIDDEN,"mark read").commit();
        enable();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Manager manager = new Manager();
        TabSwipe.SwipeFrame frame = new TabSwipe.SwipeFrame(activity,null,manager);
        FrameLayout list = new FrameLayout(activity);
        list.setId(123);
        frame.addView(list);
        activity.setContentView(frame);
        Wrapper row = mountedRow(activity,list,0);
        frame.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(120,View.MeasureSpec.EXACTLY));
        frame.layout(0,0,400,120);
        for (boolean archived : new boolean[]{false,true}) {
            Item item = new Item();
            item.archived = archived;
            bindRow(row,manager,item);
            assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,0,0,30,50,0)));
            assertEquals(2,InboxSwipe.touch(row,MotionEvent.obtain(0,12,2,170,50,0),2));
            assertTrue(InboxSwipe.drag(row));
            assertEquals(1,InboxSwipe.touch(row,MotionEvent.obtain(0,20,1,170,50,0),1));
            assertTrue(InboxSwipe.opening(row,0));
            InboxSwipe.finishRelease(row);
            assertEquals(0,row.model.calls);
            frame.inbox.reset();
            swipe(frame,row,30,50,0,InboxSwipe.READ);
            InboxSwipe.unbind(row);
        }
        System.out.println("S3 all privacy switches ON: short tray + single full MARK_READ passed in Inbox and Archive");
    }

    @Test public void s4ActionUpDispatchesEachOfFourValidatedActionsOnce() {
        enable();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Manager manager = new Manager();
        TabSwipe.SwipeFrame frame = new TabSwipe.SwipeFrame(activity,null,manager);
        FrameLayout list = new FrameLayout(activity);
        list.setId(123);
        Wrapper row = new Wrapper(activity);
        View strip = new View(activity);
        row.addView(strip);
        list.addView(row);
        frame.addView(list);
        activity.setContentView(frame);
        frame.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(140,View.MeasureSpec.EXACTLY));
        frame.layout(0,0,400,140);
        for (int scenario=0; scenario<16; scenario++) {
            Item item = new Item();
            int kind = scenario == 1 ? 5 : scenario == 2 || scenario == 15 ? 3 : scenario == 3 ? 4 : 2;
            int side = kind == 3 || kind == 4 || scenario == 14 ? 0 : 1;
            item.archived = kind == 5 || scenario == 14;
            item.unread = kind != 4;
            Action more = new Action(1), archive = new Action(item.archived ? 5 : 2);
            if (scenario == 15) Settings.preferences.edit().putBoolean("hide_read_receipts",true).commit();
            Model raw = new Model(scenario == 14 ? List.of() : List.of(new Action(item.unread ? 3 : 4)),
                    scenario == 4 ? List.of(more) : List.of(more,archive));
            Model action = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),raw);
            InboxSwipe.unbind(row);
            row.model = row.other = action;
            InboxSwipe.bind(row);
            int x = side == 1 ? 350 : 50, end = 400-x;
            assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,0,0,x,60,0)));
            boolean drag = InboxSwipe.intercept(row,MotionEvent.obtain(0,20,2,end,60,0));
            if (scenario == 14) {
                assertTrue(action.marks.isEmpty());
                assertFalse(drag);
                assertEquals(0,InboxSwipe.gate(row,0,300));
                continue;
            }
            assertTrue(drag);
            assertEquals(2,InboxSwipe.touch(row,MotionEvent.obtain(0,21,2,end,60,0),2));
            int pulses = row.pulses;
            assertTrue(InboxSwipe.drag(row));
            assertEquals(pulses + (scenario==4 ? 0 : 1),row.pulses);
            assertEquals(scenario==4 ? 0 : 1,InboxSwipe.gate(row,side,300));
            if (scenario == 5) {
                assertEquals(2,InboxSwipe.touch(row,MotionEvent.obtain(0,25,2,200,60,0),2));
                assertEquals(0,InboxSwipe.gate(row,side,150));
                end = 200;
            }
            if (scenario == 6) end = 200; // last UP has no matching MOVE
            // Simulate A02 remounting the strip before UP. Its offset no longer
            // describes the last MOVE. Only a real retreat can revoke the crossing.
            if (scenario < 4) {
                strip.setTranslationX(-84);
                strip.setHasTransientState(true);
            }
            switch (scenario) {
                case 7: manager.user = new Object(); break;
                case 8: archive.callback = new Object(); break;
                case 9: item.key = new Object(); break;
                case 10: item.archived = true; break;
                case 11: row.other = raw; break;
                case 12:
                    InboxSwipe.unbind(row);
                    row.model = row.other = raw;
                    InboxSwipe.bind(row);
                    InboxSwipe.unbind(row);
                    row.model = row.other = action;
                    InboxSwipe.bind(row);
                    break;
                case 13: item.unread = false; break;
                default: break;
            }
            action.reentry = () -> assertEquals(0,InboxSwipe.dispatch(row,action,side));
            int expected = scenario < 4 || scenario == 15 ? 1 : 0;
            MotionEvent up = MotionEvent.obtain(0,30,MotionEvent.ACTION_UP,end,60,0);
            boolean shortPull = scenario >= 4 && scenario <= 6;
            assertEquals("scenario "+scenario,shortPull ? MotionEvent.ACTION_UP : MotionEvent.ACTION_CANCEL,
                    InboxSwipe.touch(row,up,MotionEvent.ACTION_UP));
            assertEquals("dispatch on UP "+scenario,expected,action.calls);
            if (scenario < 4) {
                strip.setHasTransientState(false);
                assertEquals(pulses+1,row.pulses);
                assertEquals(MotionEvent.ACTION_CANCEL,InboxSwipe.touch(row,up,MotionEvent.ACTION_UP));
            }
            if (shortPull) assertTrue(InboxSwipe.opening(row,side));
            assertEquals(0, InboxSwipe.gate(row,side,300));
            assertEquals(0,InboxSwipe.dispatch(row,action,side));
            assertEquals(expected,action.calls);
            assertEquals(expected == 1 ? kind : 0,action.dispatched);
        }
    }

    // Pass real events through SwipeFrame and the list. Only the obfuscated
    // 7Yt calls to the extension are replaced, in their DEX order.
    private static Wrapper mountedRow(Activity activity, FrameLayout list, int top) {
        Wrapper row = new Wrapper(activity) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) return InboxSwipe.intercept(this,e);
                int action = InboxSwipe.touch(this,e,e.getActionMasked());
                if (action == MotionEvent.ACTION_MOVE) InboxSwipe.drag(this);
                if (action == MotionEvent.ACTION_UP) InboxSwipe.finishRelease(this);
                return true;
            }
        };
        row.addView(new View(activity));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(400,100);
        lp.topMargin = top;
        list.addView(row,lp);
        return row;
    }

    private static void bindRow(Wrapper row, Manager manager, Item item) {
        Model raw = new Model(List.of(new Action(item.unread ? InboxSwipe.READ : InboxSwipe.UNREAD)),
                List.of(new Action(InboxSwipe.MORE),new Action(item.archived ? InboxSwipe.UNARCHIVE : InboxSwipe.ARCHIVE)));
        row.model = row.other = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),raw);
        InboxSwipe.bind(row);
    }

    private static void swipe(TabSwipe.SwipeFrame frame, Wrapper row, long time, int y, int side, int expected) {
        int start = side == 1 ? 350 : 50, end = 400-start;
        int calls = row.model.calls, pulses = row.pulses;
        assertTrue(frame.dispatchTouchEvent(MotionEvent.obtain(time,time,0,start,y,0)));
        assertNotNull(frame.inbox.claimed);
        assertSame(row,frame.inbox.claimed.view.get());
        InboxSwipeGesture g = frame.inbox.claimed.gesture;
        assertTrue(frame.inbox.blocksTabs());
        assertTrue(frame.dispatchTouchEvent(MotionEvent.obtain(time,time+12,2,end,y,0)));
        assertEquals(expected != 0,g.crossed);
        if (expected != 0) {
            assertEquals(side,row.physicalSide);
            assertEquals(side == 1 ? -384 : 216,row.getChildAt(0).getTranslationX(),0);
        }
        assertTrue(frame.dispatchTouchEvent(MotionEvent.obtain(time,time+22,1,end,y,0)));
        assertEquals(calls + (expected == 0 ? 0 : 1),row.model.calls);
        assertEquals(pulses + (expected == 0 ? 0 : 1),row.pulses);
        if (expected != 0) assertEquals(expected,row.model.dispatched);
        assertFalse(frame.inbox.blocksTabs());
        assertNull(frame.inbox.opened);
        assertFalse(g.crossed);
        assertEquals(-1,g.pointer);
        assertEquals(-1,g.side);
        assertEquals(-1,g.down);
        assertEquals(-1,g.epoch);
        assertEquals(0,g.limit(),0);
    }

    @Test public void archiveDetachRecycleThenBothDirectionsOnNextRowsWithTabSwipe() {
        enable();
        Settings.preferences.edit().putBoolean(TabSwipe.KEY,true).commit();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Manager manager = new Manager();
        TabSwipe.SwipeFrame frame = new TabSwipe.SwipeFrame(activity,null,manager);
        FrameLayout list = new FrameLayout(activity);
        list.setId(123);
        frame.addView(list);
        activity.setContentView(frame);
        Wrapper first = mountedRow(activity,list,0), second = mountedRow(activity,list,100);
        Wrapper third = mountedRow(activity,list,200);
        int w = View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY);
        int h = View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY);
        frame.measure(w,h);
        frame.layout(0,0,400,320);
        Item read = new Item();
        read.unread = false;
        bindRow(first,manager,new Item());
        bindRow(second,manager,read);
        bindRow(third,manager,new Item());
        swipe(frame,first,0,50,1,InboxSwipe.ARCHIVE);
        list.removeView(first);
        InboxSwipe.unbind(first);
        assertEquals(-1,first.physicalSide);
        second.setTranslationY(-8);
        second.setHasTransientState(true);
        swipe(frame,second,30,150,0,InboxSwipe.UNREAD);
        swipe(frame,second,60,150,1,InboxSwipe.ARCHIVE);
        second.setHasTransientState(false);
        swipe(frame,third,90,250,1,InboxSwipe.ARCHIVE);
        swipe(frame,third,120,250,0,InboxSwipe.READ);
        list.addView(first);
        frame.measure(w,h);
        frame.layout(0,0,400,320);
        bindRow(first,manager,read);
        swipe(frame,first,150,50,0,InboxSwipe.UNREAD);
        swipe(frame,first,180,50,1,InboxSwipe.ARCHIVE);
        // Detach a crossed drag. Reattach without H2, then deliver a fresh DOWN.
        assertTrue(frame.dispatchTouchEvent(MotionEvent.obtain(220,220,0,50,50,0)));
        assertTrue(frame.dispatchTouchEvent(MotionEvent.obtain(220,235,2,350,50,0)));
        InboxSwipeGesture old = frame.inbox.claimed.gesture;
        assertTrue(old.crossed);
        list.removeView(first);
        assertFalse(frame.inbox.blocksTabs());
        assertFalse(old.crossed);
        assertEquals(-1,old.side);
        list.addView(first);
        frame.measure(w,h);
        frame.layout(0,0,400,320);
        swipe(frame,first,260,50,1,InboxSwipe.ARCHIVE);
        // Privacy switches and the long-press READ filter cannot revoke mounted rows.
        Settings.preferences.edit().putBoolean("hide_read_receipts",true)
                .putBoolean(Settings.LOCAL_READ_KEY,true).putBoolean(Settings.LOCAL_MARK_KEY,true)
                .putBoolean("mark_read_action",true).putBoolean(ChatMenuItems.KEY,true)
                .putString(ChatMenuItems.HIDDEN,"mark read").commit();
        swipe(frame,third,300,250,0,InboxSwipe.READ);
        swipe(frame,third,330,250,1,InboxSwipe.ARCHIVE);
        swipe(frame,second,360,150,0,InboxSwipe.UNREAD);
        System.out.println("archive -> detach/recycle -> rows 2/3 both directions OK; privacy isolated");
    }

    @Test public void dragFromRealOriginPulsesOnlyOnCrossingAndRetreat() {
        enable();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Manager manager = new Manager();
        TabSwipe.SwipeFrame frame = new TabSwipe.SwipeFrame(activity,null,manager);
        FrameLayout list = new FrameLayout(activity);
        list.setId(123);
        Wrapper row = new Wrapper(activity);
        View strip = new View(activity);
        row.addView(strip);
        list.addView(row);
        frame.addView(list);
        activity.setContentView(frame);
        frame.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100,View.MeasureSpec.EXACTLY));
        frame.layout(0,0,400,100);
        Item item = new Item();
        Model raw = new Model(List.of(new Action(3)),List.of(new Action(1),new Action(2)));
        row.model = row.other = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),raw);
        InboxSwipe.bind(row);
        row.setHapticFeedbackEnabled(false);
        assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,0,0,380,50,0)));
        int layouts = row.layouts;
        int[] pulls = {160,218,219,280,280,250,219,218,217,218,260,260};
        int[] counts = {0,0,1,1,1,1,1,2,2,2,3,3};
        for (int i=0; i<pulls.length; i++) {
            MotionEvent e = MotionEvent.obtain(0,10+i,2,380-pulls[i],50,0);
            assertEquals(2,InboxSwipe.touch(row,e,2));
            assertTrue(InboxSwipe.drag(row));
            assertEquals(-84-pulls[i],strip.getTranslationX(),0f);
            assertEquals(1,row.physicalSide);
            assertEquals(counts[i],row.pulses);
            if (counts[i] != 0) {
                assertEquals(counts[i] == 2 ? HapticFeedbackConstants.CLOCK_TICK :
                        HapticFeedbackConstants.CONFIRM,row.feedback);
                assertEquals(HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,row.flags);
            }
            assertEquals(layouts,row.layouts);
        }
        assertEquals(3,InboxSwipe.touch(row,MotionEvent.obtain(0,50,1,120,50,0),1));
        assertEquals(0,InboxSwipe.gate(row,1,260));
        assertEquals(0,InboxSwipe.dispatch(row,row.model,1));
        assertEquals(1,row.model.calls);
        assertEquals(InboxSwipe.ARCHIVE,row.model.dispatched);
        assertEquals(3,row.pulses);
        assertFalse(InboxSwipe.drag(new View(activity)));
    }

    @Test @Config(sdk=28) public void oldViewAndPermissionGatedVibratorFallback() {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Wrapper row = new Wrapper(app);
        Vibrator motor = app.getSystemService(Vibrator.class);
        shadowOf(motor).setHasVibrator(true);
        shadowOf(app).grantPermissions(android.Manifest.permission.VIBRATE);
        InboxSwipe.feedback(row,true);
        assertEquals(HapticFeedbackConstants.KEYBOARD_TAP,row.feedback);
        assertFalse(shadowOf(motor).isVibrating());
        row.acceptFeedback = false;
        shadowOf(app).denyPermissions(android.Manifest.permission.VIBRATE);
        InboxSwipe.feedback(row,true);
        assertFalse(shadowOf(motor).isVibrating());
        shadowOf(app).grantPermissions(android.Manifest.permission.VIBRATE);
        shadowOf(motor).setHasVibrator(false);
        InboxSwipe.feedback(row,true);
        assertFalse(shadowOf(motor).isVibrating());
        shadowOf(motor).setHasVibrator(true);
        InboxSwipe.feedback(row,false);
        assertTrue(shadowOf(motor).isVibrating());
        assertEquals(7,shadowOf(motor).getMilliseconds());
    }

    private static final class ActionView extends View {
        final ColorDrawable icon = new ColorDrawable(Color.WHITE) {
            @Override public void draw(Canvas c) {
                int saved = c.save();
                c.clipRect(25,23,35,33);
                super.draw(c);
                c.restoreToCount(saved);
            }
        };
        final Drawable[] layers = {null, new InsetDrawable(icon,2),
                new ColorDrawable(Color.WHITE)};
        ActionView(Context context) {
            super(context);
            setClickable(true);
            ShapeDrawable shape = new ShapeDrawable();
            shape.setColorFilter(0xff2864e8,android.graphics.PorterDuff.Mode.SRC_IN);
            layers[0] = new RippleDrawable(android.content.res.ColorStateList.valueOf(Color.GRAY),shape,null);
            layers[0].setBounds(6,4,54,52);
            layers[1].setBounds(12,10,48,46);
            layers[2].setBounds(10,57,50,62);
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers="mdpi")
    public void overlayActuallyDrawsWiderThanCircleForRectangularAndFlattenedMounts() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        for (boolean flat : new boolean[]{false,true}) for (int side : new int[]{0,1}) {
            Wrapper row = new Wrapper(activity);
            FrameLayout strip = new FrameLayout(activity);
            ActionView stock = new ActionView(activity);
            stock.layers[0].setBounds(0,4,60,52); // TQL: 100% of 60dp x 48dp
            View p = flat ? new View(activity) {
                @Override protected void onDraw(Canvas c) {
                    for (Drawable layer : stock.layers) layer.draw(c);
                }
            } : stock;
            p.setClickable(true);
            View more = new ActionView(activity);
            row.addView(strip);
            strip.addView(p);
            if (side == 1) strip.addView(more);
            activity.setContentView(row);
            row.layout(0,0,400,92);
            strip.layout(0,0,640,92);
            int x = side == 1 ? 568 : 12;
            p.layout(x,9,x+60,78);
            more.layout(496,9,556,78);
            InboxSwipePill pill = new InboxSwipePill(new WeakReference<>(row));
            pill.prepare();
            int tray = side == 1 ? 156 : 84, sign = side == 1 ? -1 : 1;
            Bitmap pixels = Bitmap.createBitmap(400,92,Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(pixels);
            int circleWidth = 0;
            for (int dx : new int[]{tray,190,250}) {
                strip.setTranslationX(-84 + sign*dx);
                pill.update(side,false,dx,tray,220,dx>=220);
                row.getViewTreeObserver().dispatchOnPreDraw();
                if (dx>=220) {
                    ValueAnimator transition = ReflectionHelpers.getField(pill,"transition");
                    transition.end();
                    row.getViewTreeObserver().dispatchOnPreDraw();
                }
                assertEquals(0,p.getAlpha(),0);
                pixels.eraseColor(0);
                row.draw(canvas); // Framework overlay, no direct call to pill.draw().
                int width=0, white=0;
                for (int i=0;i<400;i++) {
                    int pixel=pixels.getPixel(i,37);
                    if (Color.alpha(pixel)>127) width++;
                    if (pixel==Color.WHITE) white++;
                }
                assertEquals(10,white);
                assertEquals(width,pill.drawnWidth(),1f);
                if (dx==tray) {
                    circleWidth=width;
                    assertEquals(48,circleWidth);
                } else {
                    assertTrue(pill.stretchProgress()>0);
                    if (dx>=220) {
                        assertEquals(1,pill.stretchProgress(),.001f);
                        assertTrue(width>circleWidth);
                        assertEquals(side==1?.35f:1f,more.getAlpha(),.001f);
                    }
                }
                System.out.println("pill side="+side+" flat="+flat+" dx="+dx+" stretchProgress="+
                        pill.stretchProgress()+" circleWidth="+circleWidth+" pillWidth="+width);
            }
            pill.clear();
            assertEquals(1,p.getAlpha(),0);
            assertEquals(1,more.getAlpha(),0);
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers="mdpi")
    public void mountedButtonPixelsFollowBothSidesThroughReversalAndRelease() {
        Context context = RuntimeEnvironment.getApplication();
        for (boolean rtl : new boolean[]{false,true}) for (int side : new int[]{0,1}) {
            boolean right = (side == 1) ^ rtl;
            int sign = right ? -1 : 1, tray = side == 1 ? 120 : 60;
            Wrapper row = new Wrapper(context);
            FrameLayout strip = new FrameLayout(context);
            ActionView p = new ActionView(context), m = new ActionView(context);
            row.addView(strip);
            strip.addView(p);
            if (side == 1) strip.addView(m);
            row.layout(0,0,400,92);
            strip.layout(0,0,580,92);
            int origin = right ? -60 : -tray;
            int x = right ? 400-origin+tray-60 : 0;
            p.layout(x,9,x+60,78);
            m.layout(x+sign*60,9,x+sign*60+60,78);
            InboxSwipePill pill = new InboxSwipePill(new WeakReference<>(row));
            pill.prepare();
            int layouts = row.layouts;
            strip.setTranslationX(origin+sign*20);
            pill.update(side,rtl,20,tray,200,false);
            pill.onPreDraw();
            assertEquals(0,p.getAlpha(),0);
            assertEquals(1,m.getAlpha(),0);
            strip.setTranslationX(origin+sign*(tray+1));
            pill.update(side,rtl,tray+1,tray,200,false);
            pill.onPreDraw();
            Bitmap pixels = Bitmap.createBitmap(400,92,Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(pixels);
            pill.draw(canvas);
            int outer = right ? 370 : 30;
            assertEquals(Color.WHITE,pixels.getPixel(outer,37));
            assertTrue(Color.alpha(pixels.getPixel(outer,68)) > 240);
            strip.setTranslationX(origin+sign*250);
            pill.update(side,rtl,250,tray,200,true);
            pill.onPreDraw();
            assertEquals(1,m.getAlpha(),0);
            ValueAnimator transition = ReflectionHelpers.getField(pill,"transition");
            assertEquals(150,transition.getDuration());
            assertTrue(transition.isStarted());
            transition.setCurrentPlayTime(75);
            pill.onPreDraw();
            if (side == 1) assertEquals(1f-.65f*.75f,m.getAlpha(),.001f);
            transition.end();
            pill.onPreDraw();
            pixels.eraseColor(0);
            pill.draw(canvas);
            int inner = right ? 180 : 220;
            assertEquals(Color.WHITE,pixels.getPixel(inner,37));
            assertEquals(32,p.icon.getBounds().width());
            assertEquals(32,p.icon.getBounds().height());
            for (int offset=-6; offset<=6; offset++) {
                boolean inside = offset >= -5 && offset < 5;
                assertEquals(inside,pixels.getPixel(inner+offset,37) == Color.WHITE);
                assertEquals(inside,pixels.getPixel(inner,37+offset) == Color.WHITE);
            }
            assertEquals(0,pixels.getPixel(outer,68));
            assertEquals(0,pixels.getPixel(outer,17));
            assertEquals(0,pixels.getPixel(outer,56));
            assertEquals(0,pixels.getPixel(outer+sign*-17,20));
            for (int y=18; y<56; y++) assertEquals(0xff2864e8,pixels.getPixel(right ? 260 : 140,y));
            if (side == 1) assertEquals(.35f,m.getAlpha(),.001f);
            strip.setTranslationX(origin+sign*199);
            pill.update(side,rtl,199,tray,200,false);
            pill.onPreDraw();
            if (side == 1) assertEquals(.35f,m.getAlpha(),.001f);
            assertTrue(transition.isStarted());
            transition.setCurrentPlayTime(75);
            pill.onPreDraw();
            if (side == 1) assertEquals(1f-.65f*.25f,m.getAlpha(),.001f);
            transition.end();
            pill.onPreDraw();
            assertEquals(1,m.getAlpha(),0);
            assertEquals(0,p.getAlpha(),0);
            assertEquals(layouts,row.layouts);
            pill.release();
            assertEquals(0,p.getAlpha(),0);
            strip.setTranslationX(origin+sign*tray);
            pill.onPreDraw();
            assertEquals(1,p.getAlpha(),0);
            assertEquals(1,m.getAlpha(),0);
            assertEquals(1,m.getScaleX(),0);
            assertEquals(1,m.getScaleY(),0);
        }
    }

    @Test public void markReleaseAcrossFoldersWithRetreatAndPrivacy() {
        enable();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Manager manager = new Manager();
        TabSwipe.SwipeFrame frame = new TabSwipe.SwipeFrame(activity,null,manager);
        FrameLayout list = new FrameLayout(activity);
        list.setId(123);
        Wrapper row = new Wrapper(activity);
        View strip = new View(activity);
        row.addView(strip);
        list.addView(row);
        frame.addView(list);
        activity.setContentView(frame);
        frame.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100,View.MeasureSpec.EXACTLY));
        frame.layout(0,0,400,100);
        for (int n=0; n<6; n++) {
            Item item = new Item();
            item.archived = (n&1)!=0;
            item.unread = n==2 || n==3 || n==5;
            int kind = item.unread ? InboxSwipe.READ : InboxSwipe.UNREAD;
            if (n==5) Settings.preferences.edit().putBoolean("hide_read_receipts",true).commit();
            Model raw = new Model(List.of(new Action(kind)),List.of(new Action(1),new Action(item.archived?5:2)));
            Model model = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),raw);
            InboxSwipe.unbind(row);
            row.model = row.other = model;
            InboxSwipe.bind(row);
            assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,0,0,30,50,0)));
            assertSame(raw.marks.get(0),model.marks.get(0));
            int pulses = row.pulses;
            for (int x : new int[]{120,255,330,310}) {
                assertEquals(2,InboxSwipe.touch(row,MotionEvent.obtain(0,20,2,x,50,0),2));
                assertTrue(InboxSwipe.drag(row));
                assertEquals(x-30-84,strip.getTranslationX(),0);
                assertEquals(0,row.physicalSide);
            }
            assertEquals(pulses+1,row.pulses);
            assertEquals(n==4?1:3,InboxSwipe.touch(row,MotionEvent.obtain(0,40,1,n==4?100:310,50,0),1));
            assertEquals(0,InboxSwipe.dispatch(row,model,0));
            assertEquals(n==4?0:1,model.calls);
            assertEquals(n==4?0:kind,model.dispatched);
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers="mdpi")
    public void paddedStartSlotKeepsGlyphAndStretchesToRow() {
        Context context = RuntimeEnvironment.getApplication();
        for (boolean rtl : new boolean[]{false,true}) {
            Wrapper row = new Wrapper(context);
            FrameLayout strip = new FrameLayout(context);
            View p = new ActionView(context);
            row.addView(strip);
            strip.addView(p);
            row.layout(0,0,400,92);
            strip.layout(0,0,640,92);
            int x=rtl?568:12;
            p.layout(x,9,x+60,78);
            InboxSwipePill pill = new InboxSwipePill(new WeakReference<>(row));
            pill.prepare();
            strip.setTranslationX(rtl?-406:166);
            pill.update(0,rtl,250,84,200,true);
            pill.onPreDraw();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(190));
            pill.onPreDraw();
            Bitmap pixels = Bitmap.createBitmap(400,92,Bitmap.Config.ARGB_8888);
            pill.draw(new Canvas(pixels));
            assertEquals(Color.WHITE,pixels.getPixel(rtl?192:208,37));
            for (int i=42;i<190;i++) assertEquals(0xff2864e8,pixels.getPixel(rtl?400-i:i,37));
            pill.clear();
            assertEquals(1,p.getAlpha(),0);
        }
    }

    @Test public void s4SeparateArchiveScreenChecksLiveHomeAndAllowsMark() {
        enable();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Manager manager = new Manager();
        TabSwipe.SwipeFrame home = new TabSwipe.SwipeFrame(activity,null,manager);
        FrameLayout root = new FrameLayout(activity), list = new FrameLayout(activity);
        list.setId(123);
        Wrapper row = new Wrapper(activity);
        root.addView(home);
        root.addView(list);
        list.addView(row);
        activity.setContentView(root);
        root.measure(View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(140,View.MeasureSpec.EXACTLY));
        root.layout(0,0,400,140);
        Item item = new Item();
        item.archived = true;
        Model raw = new Model(List.of(new Action(3)),List.of(new Action(1),new Action(5)));
        Model model = (Model)InboxSwipe.finish(InboxSwipe.begin(manager,item),raw);
        row.model = row.other = model;
        InboxSwipe.bind(row);
        assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,0,0,20,60,0)));
        assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(0,20,2,350,60,0)));
        assertEquals(1,InboxSwipe.gate(row,0,330));
        InboxSwipe.touch(row,MotionEvent.obtain(0,25,3,350,60,0),3);
        assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(50,50,0,350,60,0)));
        assertTrue(InboxSwipe.intercept(row,MotionEvent.obtain(50,70,2,20,60,0)));
        assertEquals(1,InboxSwipe.gate(row,1,330));
        manager.user = new Object();
        assertEquals(3,InboxSwipe.touch(row,MotionEvent.obtain(50,90,1,20,60,0),1));
        assertEquals(0,InboxSwipe.dispatch(row,model,1));
        assertEquals(0,model.calls);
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
