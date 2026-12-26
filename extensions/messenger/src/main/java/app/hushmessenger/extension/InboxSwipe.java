package app.hushmessenger.extension;

import android.animation.Animator;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityManager;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** Native Inbox trays. Construction can run on a Litho worker. All mount and gesture state belongs to the UI thread. */
public final class InboxSwipe {
    static final String KEY = "inbox_swipe_ios";
    static final int MORE = 1, ARCHIVE = 2, READ = 3, UNREAD = 4, UNARCHIVE = 5;
    private static volatile Policy policy;
    private static volatile boolean published;
    private static long epoch;
    private static long reportAfter;
    private InboxSwipe() {}

    // Typed bodies are supplied by the patch after checking the exact stock graph. No reflective access on touch.
    static Object summary(Object item) { return null; }
    static Object key(Object summary) { return null; }
    static Object session(Object manager) { return null; }
    static Object marks(Object model) { return null; }
    static Object options(Object model) { return null; }
    static Object callback(Object action) { return null; }
    static Object label(Object action) { return null; }
    static boolean archived(Object summary) { return false; }
    static boolean nativeFull(Object handler, Integer side) { return false; }
    static void mirrorTray(View view, boolean rtl) {}
    static Object provider(Object row) { return null; }
    static Object handler(Object row) { return null; }
    static Object coordinator(Object row) { return null; }
    static Object owner(Object controller) { return null; }
    static Object fromProvider(Object provider) { return null; }
    static Object fromHandler(Object handler) { return null; }
    static Object animator(Object row) { return null; }
    static Object content(View row) { return null; }
    static Object mounted(View host, int index) { return null; }
    static Object unwrap(Object drawable) { return null; }
    static int dragOrigin(View row, Integer physicalSide) { return 0; }
    static Object make(List<?> marks, List<?> options) { return null; }
    static Object homeSession(Object home) { return null; }
    static boolean unread(Object summary) { return false; }
    static boolean eligible(Object manager, Object item) { return false; }
    static int role(Object action, Object manager, Object item) { return 0; }
    static void close(View view) {}
    static int resetTray(View view) { return 0; }
    static boolean mirrored(View view) { return false; }
    static boolean isList(View view) { return false; }
    static boolean stable(View list, View holder) { return false; }
    static int trayWidth(View view, int side) { return 0; }

    private static synchronized void fail(Throwable error) {
        if (error instanceof VirtualMachineError) throw (VirtualMachineError)error;
        if (error instanceof ThreadDeath) throw (ThreadDeath)error;
        long now = SystemClock.elapsedRealtime();
        if (now < reportAfter) return;
        reportAfter = now + 60000;
        Settings.hookFailedPrivately(KEY, "Can't verify the conversation swipe", error);
    }

    // A weak *identity* key is important here. Kotlin models can compare equal across two binds.
    private static final class Identity extends WeakReference<Object> {
        final int hash;
        Identity(Object value, ReferenceQueue<Object> queue) {
            super(value, queue);
            hash = System.identityHashCode(value);
        }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            Object value = get();
            return value != null && other instanceof Identity && value == ((Identity)other).get();
        }
    }

    static final class Index<T> {
        private final ReferenceQueue<Object> dead = new ReferenceQueue<>();
        private final HashMap<Identity,T> values = new HashMap<>();
        synchronized void put(Object key, T value) {
            Object old;
            while ((old = dead.poll()) != null) values.remove(old);
            values.put(new Identity(key, dead), value);
        }
        synchronized T get(Object key) {
            return key == null ? null : values.get(new Identity(key, null));
        }
    }

    static final class Policy {
        final boolean archive, unarchive, unread;
        Policy(Set<String> hidden) {
            archive = !hidden.contains("archive");
            unarchive = !hidden.contains("unarchive");
            unread = !hidden.contains("mark unread");
        }
        boolean permits(int role) {
            // Keep Messenger's READ callback. The mark_threads handler decides local delivery.
            return role == MORE || role == READ || role == ARCHIVE && archive
                    || role == UNARCHIVE && unarchive || role == UNREAD && unread;
        }
    }

    private static final SharedPreferences.OnSharedPreferenceChangeListener changes = (prefs, key) -> {
        if (key == null || KEY.equals(key) || "paused".equals(key) || "safe_mode".equals(key)
                || ChatMenuItems.KEY.equals(key) || ChatMenuItems.HIDDEN.equals(key)) {
            Policy previous = policy;
            refresh();
            if (policy == previous) return;
            for (Row row : InboxSwipe.rows.values().toArray(new Row[0])) row.revoke();
        }
    };

    static boolean install() {
        try {
            if (!Settings.inboxSwipe()) return false;
            Settings.preferences.registerOnSharedPreferenceChangeListener(changes);
            refresh();
            return policy != null;
        } catch (RuntimeException | LinkageError e) {
            policy = null;
            fail(e);
            return false;
        }
    }

    private static void refresh() {
        try {
            Policy next = Settings.wouldUse(KEY) ? new Policy(
                    Settings.wouldUse(ChatMenuItems.KEY) ? ChatMenuItems.hidden() : Collections.emptySet()) : null;
            // Changing only the long-press "mark read" item must not revoke a mounted swipe tray.
            Policy current = policy;
            if (next == null || current == null || next.archive != current.archive
                    || next.unarchive != current.unarchive || next.unread != current.unread) policy = next;
        } catch (RuntimeException | LinkageError e) {
            policy = null;
            fail(e);
        }
    }

    // Only this temporary builder snapshot holds host objects strongly. It never leaves case 85.
    private static final class Decision {
        final Object manager, item, summary, key, session;
        final boolean inArchive;
        final Policy policy;
        Decision(Object manager, Object item, Policy policy) {
            this.manager = manager;
            this.item = item;
            this.policy = policy;
            summary = summary(item);
            inArchive = archived(summary);
            key = key(summary);
            session = session(manager);
        }
    }

    public static Object begin(Object manager, Object item) {
        Policy snapshot = policy;
        if (snapshot == null || manager == null || item == null || CrashGuard.isSafeMode()) return null;
        try {
            if (!eligible(manager, item)) return null;
            Decision d = new Decision(manager, item, snapshot);
            return d.session != null && d.key != null ? d : null;
        } catch (RuntimeException | LinkageError e) {
            fail(e);
            return null;
        }
    }

    private static final Index<Source> models = new Index<>();
    private static final Index<Source> actions = new Index<>();
    // Views use identity equality. Every host object reachable from a Row is weak.
    private static final WeakHashMap<View, Row> rows = new WeakHashMap<>();

    private static final class Button {
        final WeakReference<Object> instance, function;
        final int kind;
        Button(Object action, int kind) {
            this.kind = kind;
            instance = new WeakReference<>(action);
            function = new WeakReference<>(callback(action));
        }
        boolean matches(Object action, Object manager, Object item) {
            return action != null && action == instance.get() && function.get() != null && function.get() == callback(action)
                    && role(action, manager, item) == kind;
        }
    }

    private static final class Source {
        final WeakReference<Object> manager, item, summary, key, session, model;
        final Button more, archive, mark;
        final boolean inArchive;
        final Policy snapshot;
        Source(Decision d, Object result, List<?> left, List<?> right, int kind) {
            manager = new WeakReference<>(d.manager);
            item = new WeakReference<>(d.item);
            summary = new WeakReference<>(d.summary);
            key = new WeakReference<>(d.key);
            session = new WeakReference<>(d.session);
            model = new WeakReference<>(result);
            snapshot = d.policy;
            more = new Button(left.get(0), MORE);
            inArchive = d.inArchive;
            archive = left.size() == 2 ? new Button(left.get(1), inArchive ? UNARCHIVE : ARCHIVE) : null;
            mark = right.isEmpty() ? null : new Button(right.get(0), kind);
        }
        Button find(Object action) {
            return action == more.instance.get() ? more :
                archive != null && action == archive.instance.get() ? archive :
                mark != null && action == mark.instance.get() ? mark : null;
        }
        boolean valid(Object current, Object home) {
            Object m = manager.get(), i = item.get(), s = summary.get(), k = key.get(), user = session.get();
            if (snapshot != policy || !Settings.wouldUse(KEY) || current == null || current != model.get() ||
                    m == null || i == null || s == null || k == null || user == null || !eligible(m,i) ||
                    summary(i) != s || archived(s) != inArchive || !k.equals(key(s))
                    || session(m) != user || homeSession(home) != user) return false;
            List<?> left = (List<?>) options(current), right = (List<?>) marks(current);
            return left.size() == (archive == null ? 1 : 2) && more.matches(left.get(0),m,i)
                && (archive == null || archive.matches(left.get(1),m,i) && snapshot.permits(archive.kind))
                && right.size() == (mark == null ? 0 : 1)
                && (mark == null || mark.matches(right.get(0),m,i) && snapshot.permits(mark.kind)
                    && (mark.kind == READ) == unread(s));
        }
    }

    public static Object finish(Object decision, Object original) {
        try {
            Decision d = (Decision)decision;
            if (d.policy != policy || CrashGuard.isSafeMode()) return null;
            List<?> left = (List<?>)options(original), right = (List<?>)marks(original);
            if (left.isEmpty() || left.size() > 2 || role(left.get(0),d.manager,d.item) != MORE || right.size() > 1)
                return null;
            if (archived(d.summary) != d.inArchive) return null;
            int expected = d.inArchive ? UNARCHIVE : ARCHIVE;
            boolean archive = left.size() == 2 && role(left.get(1),d.manager,d.item) == expected && d.policy.permits(expected);
            List<?> allowed = archive ? Collections.unmodifiableList(Arrays.asList(left.get(0),left.get(1)))
                    : Collections.singletonList(left.get(0));
            int kind = right.isEmpty() ? 0 : role(right.get(0),d.manager,d.item);
            if (!right.isEmpty() && kind != READ && kind != UNREAD) return null;
            List<?> mark = d.policy.permits(kind) ? Collections.singletonList(right.get(0)) : Collections.emptyList();
            Object result = make(mark, allowed);
            if (result == null) return null;
            Source source = new Source(d, result, allowed, mark, kind);
            for (Object action : allowed) actions.put(action, source);
            for (Object action : mark) actions.put(action, source);
            models.put(result, source);
            published = true;
            return result;
        } catch (RuntimeException | LinkageError e) {
            fail(e);
            return null; // H1 substitutes the stock empty singleton. Never mutate it.
        }
    }

    private static WeakReference<TabSwipe.SwipeFrame> lastHome = new WeakReference<>(null);

    static void rememberHome(TabSwipe.SwipeFrame home) {
        if (policy != null) lastHome = new WeakReference<>(home);
    }

    private static TabSwipe.SwipeFrame frame(View child) {
        for (ViewParent p = child.getParent(); p != null; p = p.getParent())
            if (p instanceof TabSwipe.SwipeFrame) return (TabSwipe.SwipeFrame)p;
        return null;
    }

    private static boolean attachedTo(View anchor, View row) {
        if (anchor == row) return true;
        for (ViewParent p = anchor.getParent(); p != null; p = p.getParent()) if (p == row) return true;
        return false;
    }

    private static boolean exploring(View view) {
        AccessibilityManager service = (AccessibilityManager)view.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        return service != null && service.isTouchExplorationEnabled();
    }

    static final class Row implements View.OnAttachStateChangeListener {
        final long generation = ++epoch;
        final WeakReference<View> view;
        final WeakReference<Object> provider, handler, coordinator;
        final Source source;
        final InboxSwipeGesture gesture = new InboxSwipeGesture();
        final int slop;
        boolean revoked, rtl, forcedMirror;
        WeakReference<View> holder;
        final InboxSwipePill pill;
        WeakReference<TabSwipe.SwipeFrame> frame = new WeakReference<>(null);
        WeakReference<View> archiveRoot;
        Row(View v, Source source, Object p, Object h, Object controller) {
            this.source = source;
            view = new WeakReference<>(v);
            pill = new InboxSwipePill(view);
            provider = new WeakReference<>(p);
            handler = new WeakReference<>(h);
            coordinator = new WeakReference<>(controller);
            slop = ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
        }
        @Override public void onViewAttachedToWindow(View v) { }
        // RecyclerView can detach and reattach the very same bind without H2.
        // H3 (or an invalidated policy) is what permanently revokes a binding.
        @Override public void onViewDetachedFromWindow(View v) { endBinding(v); }
        private void endBinding(View v) {
            cancel(false);
            if (v != null && rows.get(v) == this && source != null) {
                try {
                    Object animation = animator(v);
                    if (animation instanceof Animator) ((Animator)animation).cancel();
                    int origin = resetTray(v);
                    View strip = (View)content(v);
                    if (strip != null) strip.setTranslationX(origin);
                    if (forcedMirror) mirrorTray(v,false);
                } catch (RuntimeException | LinkageError e) { fail(e); }
            }
            rtl = forcedMirror = false;
            archiveRoot = null;
            frame.clear();
        }
        void revoke() {
            if (revoked) return;
            revoked = true;
            View v = view.get();
            if (v != null) v.removeOnAttachStateChangeListener(this);
            endBinding(v);
        }
        void cancel(boolean dismiss) {
            cancel(dismiss, false);
        }
        void cancel(boolean dismiss, boolean settling) {
            View v = view.get();
            TabSwipe.SwipeFrame f = frame.get();
            boolean active = gesture.state >= InboxSwipeGesture.DRAG;
            gesture.cancel();
            holder = null;
            if (f != null) f.inbox.forget(this);
            try {
                if (!settling) pill.clear();
                if (dismiss && active && v != null && rows.get(v) == this) close(v);
            } catch (RuntimeException | LinkageError e) {
                fail(e);
            } finally {
                if (v != null && active && rows.get(v) == this && v instanceof android.view.ViewGroup)
                    ((android.view.ViewGroup)v).requestDisallowInterceptTouchEvent(false);
            }
        }
        boolean validate(View v, TabSwipe.SwipeFrame f, boolean clicking) {
            if (revoked || source == null || rows.get(v) != this || view.get() != v || f == null || f != frame.get()
                    || !v.isAttachedToWindow() || !v.isShown() || !v.hasWindowFocus()
                    || (archiveRoot == null ? f != frame(v) || v.getWindowToken() != f.getWindowToken()
                            : !source.inArchive || f != lastHome.get() || archiveRoot.get() != v.getRootView() || frame(v) != null)
                    || provider.get() == null || provider(v) != provider.get() || handler.get() == null || handler(v) != handler.get()
                    || coordinator.get() == null || coordinator(v) != coordinator.get()
                    || clicking && owner(coordinator.get()) != v) return false;
            Object model = fromProvider(provider.get());
            if (model == null || fromHandler(handler.get()) != model || !source.valid(model, f.inboxHome())) return false;
            Object animation = animator(v);
            if (animation instanceof Animator && ((Animator)animation).isRunning()) return false;
            View child = v;
            while (child.getParent() instanceof View && child != f) {
                View parent = (View)child.getParent();
                if (isList(parent)) {
                    // A removal animates the remaining holders vertically. Their translation
                    // and transient flags don't change the conversation bound to them.
                    if (parent.isInLayout() || !stable(parent,child)) return false;
                    if (clicking || gesture.state == InboxSwipeGesture.RELEASE)
                        return holder != null && holder.get() == child;
                    holder = new WeakReference<>(child);
                    return true;
                }
                child = parent;
            }
            return false;
        }
    }

    public static void unbind(Object host) {
        if (!(host instanceof View)) return;
        Row old = rows.get(host);
        if (old != null) old.revoke(); // Tombstone until a fresh stock or managed bind is proven.
    }

    public static void bind(View v) {
        if (!published) return;
        try {
            Row previous = rows.get(v);
            if (previous != null && !previous.revoked) previous.revoke();
            Object p = provider(v), h = handler(v), c = coordinator(v);
            Object model = p == null ? null : fromProvider(p);
            Object other = h == null ? null : fromHandler(h);
            Source source = models.get(model);
            // A partial bind must not let a managed FDh callback masquerade as a stock row.
            if (source == null && model != other) source = models.get(other);
            if (source == null) {
                rows.remove(v);
                return;
            }
            Row row = new Row(v, source, p, h, c);
            rows.put(v, row);
            if (c == null || h == null || other != model || source.snapshot != policy) row.revoke();
            else v.addOnAttachStateChangeListener(row);
        } catch (RuntimeException | LinkageError e) {
            Row invalid = new Row(v, null, null, null, null);
            rows.put(v, invalid);
            invalid.revoke();
            fail(e);
        }
    }

    public static boolean managed(View v) { return rows.containsKey(v); }

    private static boolean moving(Row row, MotionEvent e) {
        return !row.revoked && row.source != null && row.source.snapshot == policy && !CrashGuard.isSafeMode()
            && e.getDownTime() == row.gesture.down && row.gesture.move(row.generation, e.getEventTime(),
                e.getPointerId(0), e.getPointerCount(), e.getRawX(), e.getRawY(), row.slop,
                ViewConfiguration.getLongPressTimeout(), row.rtl, row.source.mark != null);
    }

    public static boolean intercept(View v, MotionEvent e) {
        Row row = rows.get(v);
        if (row == null) return true;
        try {
            int action = e.getActionMasked();
            // A separate archive screen may sit outside the tab wrapper. Use the last live
            // home only for session proof and the single-use ledger. Pin this window at DOWN.
            if (action != MotionEvent.ACTION_DOWN && row.archiveRoot != null && row.gesture.button) {
                TabSwipe.SwipeFrame host = row.frame.get();
                if (host != null) host.inbox.before(e,row.slop);
            }
            if (action == MotionEvent.ACTION_DOWN) {
                TabSwipe.SwipeFrame f = frame(v);
                if (row.revoked) return false;
                row.archiveRoot = null;
                if (f == null && row.source != null && row.source.inArchive) {
                    f = lastHome.get();
                    if (f == null || !f.isAttachedToWindow()) return false;
                    row.archiveRoot = new WeakReference<>(v.getRootView());
                    f.inbox.before(e,row.slop);
                }
                if (f == null) return false;
                if (f.inbox.claimed != null && f.inbox.claimed != row) f.inbox.claimed.cancel(true);
                row.frame = new WeakReference<>(f);
                if (f.inbox.opened == row && row.gesture.button) return false;
                if (row.gesture.state != InboxSwipeGesture.YIELD) row.cancel(true);
                if (!row.validate(v,f,false) || e.getPointerCount()!=1 || exploring(v) || e.getEdgeFlags()!=0
                        || f.inboxNestedScroll(e.getRawX(), e.getRawY(), v)) {
                    row.cancel(true);
                    return false;
                }
                row.rtl = v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                // Stock only sets A0U when marks is nonempty. A single options tray still needs A01's RTL mapping.
                if (row.forcedMirror && !row.rtl) {
                    mirrorTray(v,false);
                    row.forcedMirror = false;
                } else if (row.rtl && !mirrored(v)) {
                    mirrorTray(v,true);
                    row.forcedMirror = true;
                }
                if (row.source.archive != null || row.source.mark != null) row.pill.prepare();
                row.gesture.start(row.generation, e.getDownTime(), e.getPointerId(0), e.getRawX(), e.getRawY());
                f.inbox.claimed = row;
                return true;
            }
            if (row.gesture.button) return false;
            if (action == MotionEvent.ACTION_UP) row.cancel(false);
            if (action == MotionEvent.ACTION_MOVE) return moving(row, e);
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN ||
                    action == MotionEvent.ACTION_POINTER_UP) row.cancel(true);
            return false;
        } catch (RuntimeException | LinkageError error) {
            row.cancel(true);
            fail(error);
            return false;
        }
    }

    public static int touch(View v, MotionEvent e, int stock) {
        Row row = rows.get(v);
        if (row == null) return stock;
        try {
            if (stock == MotionEvent.ACTION_DOWN) return stock;
            if (stock == MotionEvent.ACTION_MOVE && moving(row,e)) return stock;
            if (stock == MotionEvent.ACTION_UP && !row.revoked && e.getDownTime() == row.gesture.down &&
                    row.gesture.up(row.generation,e.getPointerId(0),e.getPointerCount())) {
                InboxSwipeGesture g = row.gesture;
                g.releaseAt(e.getRawX(),row.rtl);
                if (g.crossed) {
                    // Commit before A09 can remeasure the mounted strip or reinterpret A0O.
                    // Return CANCEL to 7Yt only: A09(true) animates back without a second FDh.
                    dispatch(v,row.handler.get(),g.side);
                    if (rows.get(v) == row) row.pill.release();
                    return MotionEvent.ACTION_CANCEL;
                }
                row.pill.release();
                return stock;
            }
            row.cancel(false);
        } catch (RuntimeException | LinkageError error) {
            row.cancel(true);
            fail(error);
        }
        return MotionEvent.ACTION_CANCEL;
    }

    // A09(false) sometimes closes a short pull without calling opening(). The
    // archive screen may have no SwipeFrame dispatch tail to release its claim.
    public static void finishRelease(View v) {
        Row row = rows.get(v);
        if (row != null && row.gesture.state == InboxSwipeGesture.RELEASE) row.cancel(false,true);
    }

    // Called after 7Yt has mounted its tray. A0O is a physical direction, while A0C
    // and FDh take the logical side. A tiny reversal must not switch actions.
    public static boolean drag(View v) {
        Row row = rows.get(v);
        if (row == null) return false;
        try {
            InboxSwipeGesture g = row.gesture;
            if (row.revoked || g.state != InboxSwipeGesture.DRAG) return true;
            View strip = (View)content(v);
            boolean right = (g.side == 1) ^ row.rtl;
            int origin = dragOrigin(v, right ? 1 : 0);
            int limit = g.side == 1 && row.source.archive == null ? trayWidth(v, 1) : v.getWidth();
            float pull = g.visiblePull(limit);
            strip.setTranslationX(origin + (right ? -pull : pull));
            gate(v, g.side, pull);
        } catch (RuntimeException | LinkageError error) {
            row.cancel(true);
            fail(error);
        }
        return true;
    }

    // A negative value means the row belongs to Messenger. Never grant a stale managed row its stock FDh.
    public static int gate(View v, Integer side, float distance) {
        Row row = rows.get(v);
        if (row == null) return -1;
        try {
            InboxSwipeGesture g = row.gesture;
            int dir = side == null ? -1 : side;
            if (g.state != InboxSwipeGesture.DRAG) return 0;
            Button target = row.source == null ? null : dir == 1 ? row.source.archive : dir == 0 ? row.source.mark : null;
            int tray = target == null ? 0 : trayWidth(v,dir);
            int width = v.getWidth();
            boolean allowed = target != null && !row.revoked && row.source.snapshot == policy
                    && !CrashGuard.isSafeMode() && tray > 0 && width > 0 && row.rtl == (v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
            float threshold = InboxSwipeGesture.threshold(width,tray);
            boolean before = g.crossed;
            g.gate(dir,distance,threshold,allowed);
            if (allowed && dir == g.side) {
                if (g.crossed != before) feedback(v, g.crossed);
                row.pill.update(dir, row.rtl, g.visiblePull(distance), tray, g.limit(), g.crossed);
            }
            return g.crossed ? 1 : 0;
        } catch (RuntimeException | LinkageError error) {
            row.cancel(true);
            fail(error);
            return 0;
        }
    }

    // Prebuild both effects off the MOVE path. A successful View call owns the pulse.
    private static final VibrationEffect CLICK = effect(true), TICK = effect(false);

    private static VibrationEffect effect(boolean confirm) {
        try {
            if (Build.VERSION.SDK_INT >= 29)
                return VibrationEffect.createPredefined(confirm ? VibrationEffect.EFFECT_CLICK : VibrationEffect.EFFECT_TICK);
            return VibrationEffect.createOneShot(confirm ? 16 : 7, confirm ? 130 : 45);
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    static void feedback(View v, boolean confirm) {
        int kind = !confirm ? HapticFeedbackConstants.CLOCK_TICK :
                Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.KEYBOARD_TAP;
        try {
            if (v.performHapticFeedback(kind, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)) return;
        } catch (RuntimeException | LinkageError ignored) { }
        try {
            Context context = v.getContext();
            VibrationEffect effect = confirm ? CLICK : TICK;
            if (effect == null || context.checkSelfPermission(android.Manifest.permission.VIBRATE)
                    != PackageManager.PERMISSION_GRANTED) return;
            Vibrator vibrator = context.getSystemService(Vibrator.class);
            if (vibrator != null && vibrator.hasVibrator()) vibrator.vibrate(effect);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    // H5 owns full releases. H7's interception remains a guard against stock replay.
    public static int dispatch(View v, Object h, Integer side) {
        Row row = rows.get(v);
        if (row == null) return -1;
        if (row.gesture.state != InboxSwipeGesture.RELEASE || !row.gesture.crossed
                || side == null || side != row.gesture.side) return 0;
        boolean consumed = false;
        try {
            TabSwipe.SwipeFrame f = row.frame.get();
            if (f == null || f.inbox.claimed != row || row.handler.get() != h || CrashGuard.isSafeMode()
                    || row.rtl != (v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL)
                    || !row.validate(v,f,false)) return 0;
            Source source = row.source;
            Button button = side == 1 ? source.archive : side == 0 ? source.mark : null;
            if (button == null || !source.snapshot.permits(button.kind)
                    || (side == 1 ? button.kind != (source.inArchive ? UNARCHIVE : ARCHIVE)
                            : button.kind != READ && button.kind != UNREAD)) return 0;
            Object model = fromHandler(h);
            List<?> buttons = (List<?>)(side == 1 ? options(model) : marks(model));
            if (buttons.size() != (side == 1 ? 2 : 1)
                    || !button.matches(buttons.get(buttons.size()-1),source.manager.get(),source.item.get())
                    || !row.gesture.consume(row.generation,side,true)) return 0;
            f.inbox.sent(source);
            f.inbox.forget(row);
            consumed = true;
            return nativeFull(h,side) ? 1 : 0;
        } catch (RuntimeException | LinkageError error) {
            fail(error);
            return 0;
        } finally {
            if (!consumed || rows.get(v) == row) row.cancel(false, consumed);
        }
    }

    public static boolean opening(View v, Integer side) {
        Row row = rows.get(v);
        if (row == null) return true;
        boolean opened = false;
        try {
            TabSwipe.SwipeFrame f = row.frame.get();
            if (side == null || f == null || f.inbox.claimed != row || row.source == null ||
                    (side == 0 && row.source.mark == null) || row.rtl != (v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) ||
                    !row.gesture.open(row.generation,side,row.validate(v,f,false)) || trayWidth(v,side) <= 0) return false;
            if (f.inbox.opened != null && f.inbox.opened != row) f.inbox.opened.cancel(true);
            f.inbox.opened = row;
            f.inbox.openEpoch = row.generation;
            f.inbox.claimed = null;
            opened = true;
            return true;
        } catch (RuntimeException | LinkageError error) {
            fail(error);
            return false;
        } finally {
            if (!opened) row.cancel(false);
        }
    }

    private static boolean hit(View view, float x, float y) {
        Rect rect = new Rect();
        if (!view.getGlobalVisibleRect(rect)) return false;
        int[] origin = new int[2];
        view.getRootView().getLocationOnScreen(origin);
        return rect.contains((int)x-origin[0],(int)y-origin[1]);
    }

    public static boolean permit(Object action, Object fn, View anchor) {
        Source source = actions.get(action);
        if (source == null) return true;
        Row row = null;
        boolean accepted = false;
        try {
            if (anchor == null || !anchor.isAttachedToWindow() || !anchor.isShown()) return false;
            TabSwipe.SwipeFrame f = frame(anchor);
            if (f == null && source.inArchive) f = lastHome.get();
            if (f == null) return false;
            Frame state = f.inbox;
            row = state.opened;
            if (row == null || row.source != source) return false;
            View v = row.view.get();
            Button button = source.find(action);
            if (v == null || button == null || button.function.get() != fn || !attachedTo(anchor,v)
                    || !row.validate(v,f,true) || row.generation != state.openEpoch) return false;
            if (!exploring(anchor) && (!row.gesture.button || !state.released ||
                    !hit(anchor, state.x, state.y) || !hit(anchor, state.upX, state.upY))) return false;
            if (!state.available(source) || !row.gesture.consume(row.generation, button == source.mark ? 0 : 1, true))
                return false;
            state.sent(source);
            state.forget(row);
            // Do not tear down the real anchor: the native More menu still needs it.
            accepted = true;
            return true;
        } catch (RuntimeException | LinkageError error) {
            fail(error);
            return false;
        } finally {
            if (!accepted && row != null && row.source == source) row.cancel(true);
        }
    }

    /** Owned by a SwipeFrame, never held globally. A tap outside consumes the underlying click only. */
    static final class Frame {
        Row opened, claimed;
        long openEpoch, down;
        float x, y, upX, upY;
        boolean released, outside, swallow;
        private WeakReference<Object> sentSession, sentKey;
        private long until;
        boolean available(Source source) {
            return sentSession == null || SystemClock.uptimeMillis() >= until || sentSession.get() != source.session.get()
                    || !source.key.get().equals(sentKey.get());
        }
        void sent(Source source) {
            sentSession = source.session;
            sentKey = source.key;
            until = SystemClock.uptimeMillis()+2000;
        }
        void forget(Row row) {
            if (claimed == row) claimed = null;
            if (opened == row) {
                opened = null;
                openEpoch = 0;
                released = false;
            }
        }
        // Run after child dispatch. A09 can reject a short pull without ever
        // entering opening(), and a child click can be posted after this UP.
        void finishTouch() {
            Row row = claimed;
            claimed = null;
            if (row != null && row != opened) row.cancel(false);
            outside = swallow = false;
            down = -1;
        }
        void reset() {
            if (opened != null) opened.cancel(true);
            if (claimed != null) claimed.cancel(true);
            opened = claimed = null;
            openEpoch = 0;
            down = -1;
            released = outside = swallow = false;
        }
        boolean blocksTabs() { return claimed != null || outside || swallow; }
        void before(MotionEvent event, int slop) {
            int a = event.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                if (claimed != null && claimed != opened) claimed.cancel(true);
                down = event.getDownTime();
                x = event.getRawX();
                y = event.getRawY();
                claimed = null;
                outside = swallow = released = false;
                if (opened == null) return;
                Row row = opened;
                View v = row.view.get();
                boolean tray = false;
                if (v != null && hit(v,x,y) && row.gesture.state == InboxSwipeGesture.OPEN) {
                    int[] xy = new int[2];
                    v.getLocationOnScreen(xy);
                    int width = trayWidth(v,row.gesture.openSide);
                    boolean right = (row.gesture.openSide == 1) ^ row.rtl;
                    tray = right ? x >= xy[0]+v.getWidth()-width : x < xy[0]+width;
                }
                if (tray) {
                    row.gesture.button = true;
                    claimed = row;
                } else {
                    row.cancel(true);
                    outside = true;
                }
            } else if (a == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1 || event.getDownTime() != down) {
                if (claimed != null) claimed.cancel(true);
                if (opened != null) opened.cancel(true);
            } else if (a == MotionEvent.ACTION_MOVE) {
                if (Math.abs(event.getRawX()-x) > slop || Math.abs(event.getRawY()-y) > slop) {
                    outside = false;
                    if (opened != null && opened.gesture.button) opened.cancel(true);
                }
            } else if (a == MotionEvent.ACTION_UP && opened != null && opened.gesture.button) {
                upX = event.getRawX();
                upY = event.getRawY();
                released = true;
            }
        }
    }
}
