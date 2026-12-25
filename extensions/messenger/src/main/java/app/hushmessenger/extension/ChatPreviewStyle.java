package app.hushmessenger.extension;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * iOS Liquid Glass shell for Messenger's long-press chat preview (Light & Dark modes).
 *
 * - Keeps the outer Inbox background completely sharp: MenuBlur.shown() exits early for preview dialogs, and any
 *   stock FLAG_BLUR_BEHIND / blurBehindRadius set on the preview dialog Window is cleared and restored on release().
 * - Tracks the host Activity safely across MenuBlur.activity(menuContext), MenuBlur.activity(dialogContext), and
 *   Application.ActivityLifecycleCallbacks (WeakReference<Activity>), strictly refusing menu.getRootView().
 * - Captures the real underlying Inbox region at 1/4 scale using PixelCopy (handles HARDWARE bitmaps on Android 12+)
 *   with a software decorView.draw() fallback inside try/catch.
 * - Blurs at 1/4 scale with 3-pass separable BoxBlur (radius 6 -> ~24px real) and boosts saturation (1.25x) so avatar
 *   and badge colors glow cleanly through the translucent frosted glass. No top sheen band.
 * - Restores all modified Window/View properties and recycles Bitmaps safely on release().
 */
final class ChatPreviewStyle {
    static final String KEY = "chat_preview_ios";
    private static final String TAG = "HushPreview";

    static final String TAP_TAG = "InboxThreadPreviewDialogFragment.preview_tap";
    static final String LITHO_VIEW = "com.facebook.litho.LithoView";

    static final int CARD_CORNER_DP = 24;
    static final int MENU_CORNER_DP = 28;
    static final int GAP_DP = 10;
    static final int MIN_MENU_WIDTH_DP = 224;
    static final float MENU_WIDTH_SHARE = 0.625f;
    static final float LARGE_FONT_SCALE = 1.5f;
    static final float RIM_STROKE_DP = 1.2f;
    static final float LIGHT_ELEVATION_DP = 10f;
    static final float DARK_ELEVATION_DP = 8f;

    // Local backdrop blur parameters (1/4 scale, 3-pass BoxBlur r=6 -> ~24px real, preserving color vibrancy)
    static final float BACKDROP_SCALE = 0.25f;
    static final int BACKDROP_BLUR_RADIUS = 6;
    static final int BACKDROP_BLUR_PASSES = 3;
    static final float BACKDROP_SATURATION = 1.25f;
    static final int MAX_BACKDROP_CAPTURES = 2;
    static final int RECAPTURE_SHIFT_PX = 6;

    // Dark mode palette (vibrant translucent glass over blurred backdrop)
    static final int DARK_BASE_TOP = 0x7814161A;
    static final int DARK_BASE_BOTTOM = 0x8C0C0E12;
    static final int DARK_FALLBACK_TOP = 0xDC181A1F;
    static final int DARK_FALLBACK_BOTTOM = 0xE8101215;
    static final int DARK_RIM_TOP = 0x66FFFFFF;
    static final int DARK_RIM_MID = 0x1CFFFFFF;
    static final int DARK_RIM_BOTTOM = 0x33FFFFFF;

    // Light mode palette (subtle scrim tie-in + milky translucent frost)
    static final int LIGHT_SCRIM_TIE = 0x18000000;
    static final int LIGHT_BASE_TOP = 0x6EFFFFFF;
    static final int LIGHT_BASE_BOTTOM = 0x5CEEF2F7;
    static final int LIGHT_FALLBACK_TOP = 0xDEFFFFFF;
    static final int LIGHT_FALLBACK_BOTTOM = 0xE6F2F4F8;
    static final int LIGHT_RIM_TOP = 0xF5FFFFFF;
    static final int LIGHT_RIM_MID = 0x66FFFFFF;
    static final int LIGHT_RIM_BOTTOM = 0xC0FFFFFF;

    static final int MAX_MENU_NODES = 32;
    static final int MAX_MENU_WAIT_FRAMES = 30;

    /** At most one active session per preview tap layer. */
    static final Map<View, Session> sessions = new WeakHashMap<>();
    /** Saved stock Window blur state cleared for active preview dialogs. */
    static final Map<Window, BlurSnapshot> suppressedWindows = new WeakHashMap<>();
    private static final AtomicLong nextToken = new AtomicLong();
    private static final AtomicBoolean lifecycleRegistered = new AtomicBoolean();
    static WeakReference<Activity> currentResumedActivity = new WeakReference<>(null);
    private static WeakReference<Application> registeredApp = new WeakReference<>(null);

    /** Optional switch for tests to disable PixelCopy and exercise software draw fallback directly. */
    static boolean allowPixelCopy = true;

    private static final Application.ActivityLifecycleCallbacks activityTracker =
        new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}

            @Override public void onActivityStarted(Activity activity) {}

            @Override public void onActivityResumed(Activity activity) {
                currentResumedActivity = new WeakReference<>(activity);
            }

            @Override public void onActivityPaused(Activity activity) {}

            @Override public void onActivityStopped(Activity activity) {}

            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}

            @Override public void onActivityDestroyed(Activity activity) {
                if (currentResumedActivity.get() == activity) {
                    currentResumedActivity = new WeakReference<>(null);
                }
            }
        };

    private ChatPreviewStyle() {}

    private static void ensureLifecycleTracker(Context context) {
        if (context == null) return;
        if (lifecycleRegistered.get()) return;
        try {
            Context appCtx = context.getApplicationContext();
            if (!(appCtx instanceof Application)) return;
            if (lifecycleRegistered.compareAndSet(false, true)) {
                Application app = (Application) appCtx;
                app.registerActivityLifecycleCallbacks(activityTracker);
                registeredApp = new WeakReference<>(app);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Entry point called from ChatPreviewSize.tapLayer(layer), even when chat_preview_size or chat_preview_taps
     * handles/skips the layer. Attaches a weak lifecycle session directly to the tap layer.
     */
    public static void registerLayer(View layer) {
        try {
            if (layer == null || !onMainThread()) return;
            ensureLifecycleTracker(layer.getContext());
            if (!TAP_TAG.equals(layer.getTag())) return;
            if (!Settings.wouldUse(KEY)) return;

            Session existing = sessions.get(layer);
            if (existing != null) {
                if (!existing.released) {
                    existing.sync();
                    return;
                }
                existing.release();
            }

            Session session = new Session(layer, nextToken.incrementAndGet());
            Activity direct = MenuBlur.activity(layer.getContext());
            if (direct != null) session.hostActivityRef = new WeakReference<>(direct);
            sessions.put(layer, session);
            try {
                session.attachListeners();
                session.sync();
            } catch (Throwable error) {
                session.release();
                Settings.hookFailedPrivately(KEY, "Couldn't style the chat preview", error);
            }
        } catch (Throwable error) {
            Settings.hookFailedPrivately(KEY, "Couldn't register the chat preview layer", error);
        }
    }

    /**
     * Called from MenuBlur.shown(dialog). Returns true when this dialog is a registered chat preview while
     * chat_preview_ios is active, preventing MenuBlur from blurring behind it AND clearing any stock Window blur
     * so the Inbox background stays sharp. Also caches the host Activity from the dialog context.
     */
    static boolean suppressWindowBlur(Dialog dialog) {
        try {
            if (dialog == null || !onMainThread()) return false;
            ensureLifecycleTracker(dialog.getContext());
            if (!Settings.wouldUse(KEY)) return false;
            Window window = dialog.getWindow();
            if (window == null) return false;
            View decor = window.peekDecorView();
            if (decor == null) return false;
            View tapLayer = findRegisteredTapLayer(decor);
            if (tapLayer == null) return false;

            Session session = sessions.get(tapLayer);
            Activity fromDialog = MenuBlur.activity(dialog.getContext());
            if (session != null && fromDialog != null) {
                session.hostActivityRef = new WeakReference<>(fromDialog);
                currentResumedActivity = new WeakReference<>(fromDialog);
            }
            clearStockWindowBlur(window, session);
            return true;
        } catch (Throwable error) {
            Settings.hookFailedPrivately(KEY, "Couldn't keep the chat preview background sharp", error);
            return false;
        }
    }

    /** Clears stock FLAG_BLUR_BEHIND / blurBehindRadius on the preview dialog Window and remembers it for restore. */
    private static void clearStockWindowBlur(Window window, Session session) {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        WindowManager.LayoutParams attrs = window.getAttributes();
        if (attrs == null) return;
        boolean hadFlag = (attrs.flags & WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0;
        int prevRadius = Api31.getBlurRadius(attrs);
        if (!hadFlag && prevRadius <= 0) return;

        BlurSnapshot snapshot = suppressedWindows.get(window);
        if (snapshot == null) {
            snapshot = new BlurSnapshot(hadFlag, prevRadius);
            suppressedWindows.put(window, snapshot);
        }
        Api31.clearBlur(window, attrs);
        if (session != null) session.windowRef = new WeakReference<>(window);
    }

    /** Restores stock Window blur previously cleared by suppressWindowBlur(). */
    private static void restoreStockWindowBlur(Window window) {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        BlurSnapshot snapshot = suppressedWindows.remove(window);
        if (snapshot == null) return;
        Api31.restoreBlur(window, snapshot.hadFlag, snapshot.originalRadius);
    }

    /** Releases any active style session owned by this tap layer. Safe to call repeatedly. */
    static void release(View tapLayer) {
        try {
            if (tapLayer == null) return;
            Session session = sessions.get(tapLayer);
            if (session != null) session.release();
        } catch (Throwable error) {
            Settings.hookFailedPrivately(KEY, "Couldn't release the chat preview style", error);
        }
    }

    /** Returns the registered tap layer inside a parent container. */
    static View findRegisteredTapLayer(View container) {
        if (container == null || sessions.isEmpty()) return null;
        for (View layer : sessions.keySet()) {
            if (layer != null && isWithin(layer, container)) return layer;
        }
        return null;
    }

    /** Resolves the preview hierarchy by walking strictly upward from tapLayer.getParent(). */
    static Parts resolveParts(View tapLayer) {
        if (tapLayer == null || !TAP_TAG.equals(tapLayer.getTag())) return null;
        ViewParent cardParent = tapLayer.getParent();
        if (!(cardParent instanceof FrameLayout)) return null;
        FrameLayout card = (FrameLayout) cardParent;

        ViewParent stackParent = card.getParent();
        if (!(stackParent instanceof LinearLayout)) return null;
        LinearLayout stack = (LinearLayout) stackParent;
        if (stack.getOrientation() != LinearLayout.VERTICAL) return null;

        ViewParent rootParent = stack.getParent();
        if (!(rootParent instanceof FrameLayout)) return null;
        FrameLayout root = (FrameLayout) rootParent;

        FrameLayout menu = findMenuFrame(stack, card);
        return new Parts(root, stack, card, tapLayer, menu);
    }

    /** Finds the single sibling FrameLayout of card in stack that contains a ScrollView holding a LithoView. */
    static FrameLayout findMenuFrame(LinearLayout stack, FrameLayout card) {
        FrameLayout found = null;
        for (int i = 0; i < stack.getChildCount(); i++) {
            View child = stack.getChildAt(i);
            if (child == card || !(child instanceof FrameLayout)) continue;
            FrameLayout candidate = (FrameLayout) child;
            if (!containsScrollableLitho(candidate)) continue;
            if (found != null) return null; // ambiguous
            found = candidate;
        }
        return found;
    }

    private static boolean containsScrollableLitho(ViewGroup container) {
        ArrayDeque<View> queue = new ArrayDeque<>();
        queue.add(container);
        for (int seen = 0; !queue.isEmpty() && seen < MAX_MENU_NODES; seen++) {
            View view = queue.poll();
            if (view instanceof ScrollView && containsLithoView((ScrollView) view)) return true;
            if (!(view instanceof ViewGroup)) continue;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != null) queue.add(child);
            }
        }
        return false;
    }

    private static boolean containsLithoView(ScrollView scrollView) {
        ArrayDeque<View> queue = new ArrayDeque<>();
        for (int i = 0; i < scrollView.getChildCount(); i++) {
            View child = scrollView.getChildAt(i);
            if (child != null) queue.add(child);
        }
        for (int seen = 0; !queue.isEmpty() && seen < MAX_MENU_NODES; seen++) {
            View view = queue.poll();
            if (LITHO_VIEW.equals(view.getClass().getName())) return true;
            if (!(view instanceof ViewGroup)) continue;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != null) queue.add(child);
            }
        }
        return false;
    }

    /** Finds ScrollView and LithoView instances inside the menu container (never enters LithoView children). */
    private static List<View> findInnerBackgroundTargets(FrameLayout menu) {
        List<View> targets = new ArrayList<>();
        ArrayDeque<View> queue = new ArrayDeque<>();
        for (int i = 0; i < menu.getChildCount(); i++) {
            View child = menu.getChildAt(i);
            if (child != null) queue.add(child);
        }
        for (int seen = 0; !queue.isEmpty() && seen < MAX_MENU_NODES; seen++) {
            View view = queue.poll();
            if (LITHO_VIEW.equals(view.getClass().getName())) {
                targets.add(view);
                continue; // Do not inspect inside LithoView
            }
            if (view instanceof ScrollView) targets.add(view);
            if (!(view instanceof ViewGroup)) continue;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != null) queue.add(child);
            }
        }
        return targets;
    }

    /** Computes the menu width, falling back to stockWidth on narrow viewports or large font scales. */
    static int menuWidth(int stockWidth, int stackWidth, int usableWidth, float density, float fontScale) {
        if (stackWidth <= 0 || usableWidth <= 0 || density <= 0f) return stockWidth;
        if (fontScale >= LARGE_FONT_SCALE) return stockWidth;
        int minWidth = Math.round(MIN_MENU_WIDTH_DP * density);
        if (usableWidth < minWidth) return stockWidth;
        int target = Math.round(MENU_WIDTH_SHARE * usableWidth);
        return Math.min(stackWidth, Math.max(minWidth, target));
    }

    /**
     * Detects Messenger's in-app Light/Dark mode by inspecting the original opaque background luminance of the menu,
     * its ScrollView/LithoView, the preview card, and the host Activity decorView, falling back to system uiMode.
     */
    static boolean detectDarkMode(Context context, Drawable originalMenuBg, Drawable cardBg,
            List<Drawable> innerBgs, View hostDecor) {
        Boolean fromMenu = isDarkDrawable(originalMenuBg);
        if (fromMenu != null) return fromMenu;
        if (innerBgs != null) {
            for (Drawable d : innerBgs) {
                Boolean fromInner = isDarkDrawable(d);
                if (fromInner != null) return fromInner;
            }
        }
        Boolean fromCard = isDarkDrawable(cardBg);
        if (fromCard != null) return fromCard;
        if (hostDecor != null) {
            Boolean fromHost = isDarkDrawable(hostDecor.getBackground());
            if (fromHost != null) return fromHost;
        }
        return isSystemDarkMode(context);
    }

    static boolean isSystemDarkMode(Context context) {
        if (context == null || context.getResources() == null) return false;
        Configuration config = context.getResources().getConfiguration();
        return config != null
            && (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Returns true for a dark opaque drawable, false for a light one, or null when color cannot be determined. */
    static Boolean isDarkDrawable(Drawable drawable) {
        Integer color = extractSolidColor(drawable);
        if (color == null || Color.alpha(color) < 128) return null;
        double luminance = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0;
        return luminance < 0.5;
    }

    private static Integer extractSolidColor(Drawable drawable) {
        if (drawable == null) return null;
        if (drawable instanceof ColorDrawable) return ((ColorDrawable) drawable).getColor();
        if (drawable instanceof GradientDrawable) {
            GradientDrawable gd = (GradientDrawable) drawable;
            ColorStateList csl = gd.getColor();
            if (csl != null) return csl.getDefaultColor();
            int[] colors = gd.getColors();
            if (colors != null && colors.length > 0) return colors[0];
        }
        return null;
    }

    /**
     * Resolves the underlying host Activity Window (never the preview dialog's own Window/DecorView).
     * Checks session-saved dialog host, menu context, and Application.ActivityLifecycleCallbacks fallback.
     */
    static Activity resolveHostActivity(View menu, Session session) {
        View menuRoot = menu == null ? null : menu.getRootView();
        Activity[] candidates = new Activity[] {
            session == null ? null : session.hostActivityRef.get(),
            menu == null ? null : MenuBlur.activity(menu.getContext()),
            currentResumedActivity.get(),
        };
        for (Activity candidate : candidates) {
            if (candidate == null || candidate.isFinishing() || candidate.isDestroyed()) continue;
            Window w = candidate.getWindow();
            View decor = w == null ? null : w.peekDecorView();
            if (decor == null || decor == menuRoot) continue;
            return candidate;
        }
        return null;
    }

    /**
     * Captures the region behind menu from the host Activity decorView at 1/4 scale via software Canvas draw
     * (fallback when PixelCopy isn't available or fails) and runs 3-pass BoxBlur r=6.
     */
    static Bitmap captureBlurredBackdropSoftware(View menu, View hostDecor, int[] relOut) {
        Bitmap bitmap = null;
        try {
            if (menu == null || hostDecor == null || hostDecor == menu.getRootView()) return null;
            int mw = menu.getWidth();
            int mh = menu.getHeight();
            if (mw <= 0 || mh <= 0 || hostDecor.getWidth() <= 0 || hostDecor.getHeight() <= 0) return null;

            int[] menuLoc = new int[2];
            int[] hostLoc = new int[2];
            menu.getLocationOnScreen(menuLoc);
            hostDecor.getLocationOnScreen(hostLoc);
            int relX = menuLoc[0] - hostLoc[0];
            int relY = menuLoc[1] - hostLoc[1];
            if (relOut != null && relOut.length >= 2) {
                relOut[0] = relX;
                relOut[1] = relY;
            }

            int bw = Math.max(1, Math.round(mw * BACKDROP_SCALE));
            int bh = Math.max(1, Math.round(mh * BACKDROP_SCALE));
            bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            Drawable hostBg = hostDecor.getBackground();
            Integer bgColor = extractSolidColor(hostBg);
            if (bgColor != null && Color.alpha(bgColor) > 0) canvas.drawColor(bgColor);
            canvas.scale(BACKDROP_SCALE, BACKDROP_SCALE);
            canvas.translate(-relX, -relY);
            hostDecor.draw(canvas);

            boxBlur(bitmap, BACKDROP_BLUR_RADIUS, BACKDROP_BLUR_PASSES);
            return bitmap;
        } catch (Throwable error) {
            log("software backdrop failed: " + error.getClass().getSimpleName() + ": " + error.getMessage());
            if (bitmap != null && !bitmap.isRecycled()) {
                try { bitmap.recycle(); } catch (Throwable ignored) {}
            }
            return null;
        }
    }

    /**
     * Captures the real GPU-rendered Inbox window region behind menu via PixelCopy (API 26+, handles HARDWARE
     * bitmaps seamlessly). On failure or unsupported environment, falls back to software decorView.draw().
     */
    private static void requestBackdropCapture(Session session, FrameLayout menu, Activity host, GlassDrawable target) {
        if (session == null || menu == null || host == null || target == null) return;
        Window hostWindow = host.getWindow();
        View hostDecor = hostWindow == null ? null : hostWindow.peekDecorView();
        if (hostDecor == null || hostDecor == menu.getRootView()) {
            log("skip capture: hostDecor invalid or equals menuRoot");
            return;
        }
        int mw = menu.getWidth();
        int mh = menu.getHeight();
        int hw = hostDecor.getWidth();
        int hh = hostDecor.getHeight();
        if (mw <= 0 || mh <= 0 || hw <= 0 || hh <= 0) return;

        int[] menuLoc = new int[2];
        int[] hostLoc = new int[2];
        menu.getLocationOnScreen(menuLoc);
        hostDecor.getLocationOnScreen(hostLoc);
        int relX = menuLoc[0] - hostLoc[0];
        int relY = menuLoc[1] - hostLoc[1];
        session.lastRelX = relX;
        session.lastRelY = relY;

        if (allowPixelCopy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            int left = clamp(relX, 0, Math.max(0, hw - 1));
            int top = clamp(relY, 0, Math.max(0, hh - 1));
            int right = clamp(relX + mw, left + 1, hw);
            int bottom = clamp(relY + mh, top + 1, hh);
            int bw = Math.max(1, Math.round((right - left) * BACKDROP_SCALE));
            int bh = Math.max(1, Math.round((bottom - top) * BACKDROP_SCALE));
            Rect srcRect = new Rect(left, top, right, bottom);
            Bitmap dst = null;
            try {
                dst = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                final Bitmap copyTarget = dst;
                final long token = session.token;
                session.backdropCaptures++;
                Api26.pixelCopy(hostWindow, srcRect, copyTarget, result -> {
                    if (!isActiveSession(session) || session.token != token || session.appliedMenuBackground != target) {
                        if (!copyTarget.isRecycled()) {
                            try { copyTarget.recycle(); } catch (Throwable ignored) {}
                        }
                        return;
                    }
                    if (result == PixelCopy.SUCCESS) {
                        try {
                            boxBlur(copyTarget, BACKDROP_BLUR_RADIUS, BACKDROP_BLUR_PASSES);
                            target.setBackdropBitmap(copyTarget);
                            menu.invalidate();
                            log("pixelCopy ok dark=" + target.dark + " bmp=" + bw + "x" + bh
                                + " rel=" + relX + "," + relY);
                            return;
                        } catch (Throwable error) {
                            log("pixelCopy blur error: " + error.getClass().getSimpleName());
                        }
                    } else {
                        log("pixelCopy result=" + result + ", trying software fallback");
                    }
                    if (!copyTarget.isRecycled()) {
                        try { copyTarget.recycle(); } catch (Throwable ignored) {}
                    }
                    Bitmap sw = captureBlurredBackdropSoftware(menu, hostDecor, null);
                    if (sw != null && isActiveSession(session) && session.appliedMenuBackground == target) {
                        target.setBackdropBitmap(sw);
                        menu.invalidate();
                        log("software fallback ok dark=" + target.dark + " bmp=" + sw.getWidth() + "x" + sw.getHeight());
                    } else if (sw != null && !sw.isRecycled()) {
                        sw.recycle();
                    }
                });
                return;
            } catch (Throwable error) {
                log("pixelCopy threw: " + error.getClass().getSimpleName() + ": " + error.getMessage());
                if (dst != null && !dst.isRecycled()) {
                    try { dst.recycle(); } catch (Throwable ignored) {}
                }
            }
        }

        // Direct software fallback (used in Robolectric and pre-PixelCopy failure paths)
        int[] rel = new int[2];
        Bitmap sw = captureBlurredBackdropSoftware(menu, hostDecor, rel);
        session.backdropCaptures++;
        session.lastRelX = rel[0];
        session.lastRelY = rel[1];
        if (sw != null) {
            target.setBackdropBitmap(sw);
            log("software capture ok dark=" + target.dark + " bmp=" + sw.getWidth() + "x" + sw.getHeight()
                + " rel=" + rel[0] + "," + rel[1]);
        } else {
            log("backdrop unavailable, using fallback tint dark=" + target.dark);
        }
    }

    /** Fast separable multi-pass BoxBlur with clamped edges, operating directly in ARGB_8888 pixel space. */
    static void boxBlur(Bitmap bitmap, int radius, int passes) {
        if (bitmap == null || radius <= 0 || passes <= 0) return;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 1 || h <= 1) return;
        int[] src = new int[w * h];
        int[] dst = new int[w * h];
        bitmap.getPixels(src, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < passes; pass++) {
            boxBlurHorizontal(src, dst, w, h, radius);
            boxBlurVertical(dst, src, w, h, radius);
        }
        bitmap.setPixels(src, 0, w, 0, 0, w, h);
    }

    private static void boxBlurHorizontal(int[] src, int[] dst, int w, int h, int r) {
        int window = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int sa = 0, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = src[row + clamp(i, 0, w - 1)];
                sa += (c >>> 24) & 0xFF;
                sr += (c >>> 16) & 0xFF;
                sg += (c >>> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int x = 0; x < w; x++) {
                dst[row + x] = ((sa / window) << 24) | ((sr / window) << 16) | ((sg / window) << 8) | (sb / window);
                int outC = src[row + clamp(x - r, 0, w - 1)];
                int inC = src[row + clamp(x + r + 1, 0, w - 1)];
                sa += ((inC >>> 24) & 0xFF) - ((outC >>> 24) & 0xFF);
                sr += ((inC >>> 16) & 0xFF) - ((outC >>> 16) & 0xFF);
                sg += ((inC >>> 8) & 0xFF) - ((outC >>> 8) & 0xFF);
                sb += (inC & 0xFF) - (outC & 0xFF);
            }
        }
    }

    private static void boxBlurVertical(int[] src, int[] dst, int w, int h, int r) {
        int window = 2 * r + 1;
        for (int x = 0; x < w; x++) {
            int sa = 0, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = src[clamp(i, 0, h - 1) * w + x];
                sa += (c >>> 24) & 0xFF;
                sr += (c >>> 16) & 0xFF;
                sg += (c >>> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int y = 0; y < h; y++) {
                dst[y * w + x] = ((sa / window) << 24) | ((sr / window) << 16) | ((sg / window) << 8) | (sb / window);
                int outC = src[clamp(y - r, 0, h - 1) * w + x];
                int inC = src[clamp(y + r + 1, 0, h - 1) * w + x];
                sa += ((inC >>> 24) & 0xFF) - ((outC >>> 24) & 0xFF);
                sr += ((inC >>> 16) & 0xFF) - ((outC >>> 16) & 0xFF);
                sg += ((inC >>> 8) & 0xFF) - ((outC >>> 8) & 0xFF);
                sb += (inC & 0xFF) - (outC & 0xFF);
            }
        }
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static void log(String message) {
        try { Log.d(TAG, message); } catch (Throwable ignored) {}
    }

    private static boolean isWithin(View view, View ancestor) {
        View current = view;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current == ancestor) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static boolean onMainThread() {
        Looper main = Looper.getMainLooper();
        return main == null || Looper.myLooper() == main;
    }

    static boolean isActiveSession(Session session) {
        if (session == null || session.released) return false;
        View tapLayer = session.tapLayerRef.get();
        return tapLayer != null && sessions.get(tapLayer) == session;
    }

    /** Clears all tracked sessions and blur snapshots, for tests. */
    static void resetForTests() {
        for (Session session : new ArrayList<>(sessions.values())) {
            try { session.release(); } catch (Throwable ignored) {}
        }
        sessions.clear();
        for (Window w : new ArrayList<>(suppressedWindows.keySet())) {
            try { restoreStockWindowBlur(w); } catch (Throwable ignored) {}
        }
        suppressedWindows.clear();
        currentResumedActivity = new WeakReference<>(null);
        allowPixelCopy = true;
    }

    static final class BlurSnapshot {
        final boolean hadFlag;
        final int originalRadius;

        BlurSnapshot(boolean hadFlag, int originalRadius) {
            this.hadFlag = hadFlag;
            this.originalRadius = originalRadius;
        }
    }

    static final class Parts {
        final FrameLayout root;
        final LinearLayout stack;
        final FrameLayout card;
        final View tapLayer;
        final FrameLayout menu;

        Parts(FrameLayout root, LinearLayout stack, FrameLayout card, View tapLayer, FrameLayout menu) {
            this.root = root;
            this.stack = stack;
            this.card = card;
            this.tapLayer = tapLayer;
            this.menu = menu;
        }
    }

    private static final class SavedBackground {
        final WeakReference<View> viewRef;
        final Drawable original;

        SavedBackground(View view, Drawable original) {
            this.viewRef = new WeakReference<>(view);
            this.original = original;
        }
    }

    private static final class RoundedOutline extends ViewOutlineProvider {
        private final float radiusPx;

        RoundedOutline(float radiusPx) {
            this.radiusPx = radiusPx;
        }

        @Override public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
        }
    }

    /**
     * Custom iOS Liquid Glass drawable (no top sheen band):
     *   1. Blurred 1/4-scale backdrop clipped inside 28dp rounded corners with saturation 1.25x
     *   2. Subtle scrim tie-in (light mode only: #18000000) + translucent glass gradient fill
     *   3. 1.2dp vertical directional refractive rim gradient
     */
    static final class GlassDrawable extends Drawable {
        final boolean dark;
        final float radiusPx;
        final float strokePx;
        private Bitmap blurBitmap;
        private BitmapShader blurShader;
        private final Matrix shaderMatrix = new Matrix();
        private final RectF fillRect = new RectF();
        private final RectF strokeRect = new RectF();
        private final Paint blurPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint tiePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int lastW = -1;
        private int lastH = -1;

        GlassDrawable(boolean dark, float radiusPx, float density, Bitmap blurBitmap) {
            this.dark = dark;
            this.radiusPx = radiusPx;
            this.strokePx = Math.max(1f, RIM_STROKE_DP * density);

            ColorMatrix saturation = new ColorMatrix();
            saturation.setSaturation(BACKDROP_SATURATION);
            this.blurPaint.setColorFilter(new ColorMatrixColorFilter(saturation));

            this.tiePaint.setColor(LIGHT_SCRIM_TIE);
            this.rimPaint.setStyle(Paint.Style.STROKE);
            this.rimPaint.setStrokeWidth(this.strokePx);
            setBackdropBitmap(blurBitmap);
        }

        boolean hasBackdrop() {
            return blurBitmap != null && !blurBitmap.isRecycled();
        }

        Bitmap getBackdropBitmap() {
            return blurBitmap;
        }

        void setBackdropBitmap(Bitmap next) {
            Bitmap old = this.blurBitmap;
            this.blurBitmap = next;
            this.blurShader = (next != null && !next.isRecycled())
                ? new BitmapShader(next, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                : null;
            this.blurPaint.setShader(this.blurShader);
            this.lastW = -1;
            this.lastH = -1;
            if (old != null && old != next && !old.isRecycled()) {
                try { old.recycle(); } catch (Throwable ignored) {}
            }
            invalidateSelf();
        }

        void recycle() {
            Bitmap old = this.blurBitmap;
            this.blurBitmap = null;
            this.blurShader = null;
            this.blurPaint.setShader(null);
            if (old != null && !old.isRecycled()) {
                try { old.recycle(); } catch (Throwable ignored) {}
            }
        }

        private void ensureShaders(int w, int h) {
            if (w <= 0 || h <= 0) return;
            if (w == lastW && h == lastH) return;
            lastW = w;
            lastH = h;

            fillRect.set(0f, 0f, w, h);
            float half = strokePx * 0.5f;
            strokeRect.set(half, half, w - half, h - half);

            if (blurShader != null && blurBitmap != null && !blurBitmap.isRecycled()) {
                shaderMatrix.reset();
                shaderMatrix.setScale((float) w / blurBitmap.getWidth(), (float) h / blurBitmap.getHeight());
                blurShader.setLocalMatrix(shaderMatrix);
            }

            boolean withBlur = hasBackdrop();
            int baseTop = dark
                ? (withBlur ? DARK_BASE_TOP : DARK_FALLBACK_TOP)
                : (withBlur ? LIGHT_BASE_TOP : LIGHT_FALLBACK_TOP);
            int baseBottom = dark
                ? (withBlur ? DARK_BASE_BOTTOM : DARK_FALLBACK_BOTTOM)
                : (withBlur ? LIGHT_BASE_BOTTOM : LIGHT_FALLBACK_BOTTOM);
            fillPaint.setShader(new LinearGradient(0f, 0f, 0f, h, baseTop, baseBottom, Shader.TileMode.CLAMP));

            int[] rimColors = dark
                ? new int[] {DARK_RIM_TOP, DARK_RIM_MID, DARK_RIM_BOTTOM}
                : new int[] {LIGHT_RIM_TOP, LIGHT_RIM_MID, LIGHT_RIM_BOTTOM};
            float[] rimStops = dark ? new float[] {0f, 0.45f, 1f} : new float[] {0f, 0.5f, 1f};
            rimPaint.setShader(new LinearGradient(0f, 0f, 0f, h, rimColors, rimStops, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            int w = bounds.width();
            int h = bounds.height();
            if (w <= 0 || h <= 0) return;
            ensureShaders(w, h);

            int saved = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            boolean withBlur = blurShader != null && blurBitmap != null && !blurBitmap.isRecycled();
            if (withBlur) {
                canvas.drawRoundRect(fillRect, radiusPx, radiusPx, blurPaint);
                if (!dark) canvas.drawRoundRect(fillRect, radiusPx, radiusPx, tiePaint);
            }
            canvas.drawRoundRect(fillRect, radiusPx, radiusPx, fillPaint);

            float rimRadius = Math.max(0f, radiusPx - strokePx * 0.5f);
            canvas.drawRoundRect(strokeRect, rimRadius, rimRadius, rimPaint);
            canvas.restoreToCount(saved);
        }

        @Override public void setAlpha(int alpha) {
            blurPaint.setAlpha(alpha);
            tiePaint.setAlpha(Math.round(Color.alpha(LIGHT_SCRIM_TIE) * (alpha / 255f)));
            fillPaint.setAlpha(alpha);
            rimPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            rimPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    static final class Session {
        final long token;
        final WeakReference<View> tapLayerRef;
        WeakReference<Window> windowRef = new WeakReference<>(null);
        WeakReference<Activity> hostActivityRef = new WeakReference<>(null);

        boolean released;
        boolean layoutApplied;

        WeakReference<FrameLayout> cardRef = new WeakReference<>(null);
        boolean cardCaptured;
        ViewOutlineProvider originalCardOutline;
        boolean originalCardClip;
        ViewOutlineProvider appliedCardOutline;

        WeakReference<FrameLayout> menuRef = new WeakReference<>(null);
        boolean menuCaptured;
        boolean menuOutlineCaptured;
        boolean menuBackgroundCaptured;
        boolean menuElevationCaptured;
        boolean menuDarkMode;
        boolean modeDetected;
        Drawable originalMenuBackground;
        GlassDrawable appliedMenuBackground;
        ViewOutlineProvider originalMenuOutline;
        boolean originalMenuClip;
        ViewOutlineProvider appliedMenuOutline;
        float originalMenuElevation;
        float appliedMenuElevation;
        int originalMenuWidth;
        int appliedMenuWidth;
        boolean menuWidthModified;
        int originalMenuTopMargin;
        int appliedMenuTopMargin;
        boolean menuMarginModified;

        int backdropCaptures;
        int lastRelX = Integer.MIN_VALUE;
        int lastRelY = Integer.MIN_VALUE;

        final List<SavedBackground> savedInnerBackgrounds = new ArrayList<>();

        WeakReference<View> layoutRootRef = new WeakReference<>(null);
        WeakReference<View> layoutStackRef = new WeakReference<>(null);
        WeakReference<View> observerViewRef = new WeakReference<>(null);
        private int menuWaitFrames;
        private boolean preDrawAttached;

        private final View.OnAttachStateChangeListener detachListener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                if (!isActiveSession(Session.this)) return;
                try {
                    ensurePreDrawListener(view);
                    sync();
                } catch (Throwable error) {
                    release();
                    Settings.hookFailedPrivately(KEY, "Couldn't attach chat preview style", error);
                }
            }

            @Override public void onViewDetachedFromWindow(View view) {
                release();
            }
        };

        private final View.OnLayoutChangeListener layoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (!isActiveSession(Session.this)) return;
                if (left == oldLeft && top == oldTop && right == oldRight && bottom == oldBottom) return;
                try {
                    sync();
                } catch (Throwable error) {
                    release();
                    Settings.hookFailedPrivately(KEY, "Couldn't update chat preview layout", error);
                }
            };

        private final ViewTreeObserver.OnPreDrawListener preDrawListener = new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (!isActiveSession(Session.this)) {
                    removePreDrawListener();
                    return true;
                }
                try {
                    sync();
                    if (shouldStopPreDraw()) removePreDrawListener();
                } catch (Throwable error) {
                    release();
                    Settings.hookFailedPrivately(KEY, "Couldn't prepare chat preview style", error);
                }
                return true;
            }
        };

        Session(View tapLayer, long token) {
            this.token = token;
            this.tapLayerRef = new WeakReference<>(tapLayer);
        }

        void attachListeners() {
            View tapLayer = tapLayerRef.get();
            if (tapLayer == null) return;
            tapLayer.addOnAttachStateChangeListener(detachListener);
            tapLayer.addOnLayoutChangeListener(layoutListener);
            ensurePreDrawListener(tapLayer);
        }

        private void ensurePreDrawListener(View anchor) {
            if (preDrawAttached || anchor == null) return;
            ViewTreeObserver observer = anchor.getViewTreeObserver();
            if (observer != null && observer.isAlive()) {
                observer.addOnPreDrawListener(preDrawListener);
                observerViewRef = new WeakReference<>(anchor);
                preDrawAttached = true;
            }
        }

        void sync() {
            if (!isActiveSession(this)) return;
            View tapLayer = tapLayerRef.get();
            if (tapLayer == null) {
                release();
                return;
            }
            if (!Settings.wouldUse(KEY)) {
                release();
                return;
            }

            Parts parts = resolveParts(tapLayer);
            if (parts == null) return;

            observeLayout(parts.root, parts.stack);
            ensurePreDrawListener(parts.root);

            boolean cardReady = parts.card.getVisibility() == View.VISIBLE
                && parts.card.getWidth() > 0 && parts.card.getHeight() > 0;
            boolean menuReady = parts.menu != null;
            if (cardReady || menuReady) {
                applyLayout(parts);
                layoutApplied = true;
                if (menuReady) Settings.enabled(KEY);
            }
        }

        private void observeLayout(View root, View stack) {
            View prevRoot = layoutRootRef.get();
            if (prevRoot != root) {
                if (prevRoot != null) prevRoot.removeOnLayoutChangeListener(layoutListener);
                if (root != null) root.addOnLayoutChangeListener(layoutListener);
                layoutRootRef = new WeakReference<>(root);
            }
            View prevStack = layoutStackRef.get();
            if (prevStack != stack) {
                if (prevStack != null) prevStack.removeOnLayoutChangeListener(layoutListener);
                if (stack != null) stack.addOnLayoutChangeListener(layoutListener);
                layoutStackRef = new WeakReference<>(stack);
            }
        }

        /** Applies iOS proportions, in-app theme detection, local backdrop blur, GlassDrawable, and elevation. */
        void applyLayout(Parts parts) {
            Context context = parts.root.getContext();
            if (context == null) return;
            float density = context.getResources().getDisplayMetrics().density;
            float fontScale = context.getResources().getConfiguration().fontScale;
            if (density <= 0f) return;

            if (parts.card.getWidth() > 0 && parts.card.getHeight() > 0) {
                applyCardOutline(parts.card, CARD_CORNER_DP * density);
            }

            FrameLayout menu = parts.menu;
            if (menu == null) return;

            if (menuRef.get() != menu) {
                restoreMenuLayout();
                menuRef = new WeakReference<>(menu);
            }

            // Capture original menu background & detect Messenger's in-app theme BEFORE clearing anything.
            if (!menuBackgroundCaptured) {
                originalMenuBackground = menu.getBackground();
                menuBackgroundCaptured = true;
            }
            List<View> innerTargets = findInnerBackgroundTargets(menu);
            Activity host = resolveHostActivity(menu, this);
            View hostDecor = (host == null || host.getWindow() == null) ? null : host.getWindow().peekDecorView();
            if (!modeDetected) {
                List<Drawable> innerBgs = new ArrayList<>();
                for (View v : innerTargets) {
                    if (v.getBackground() != null) innerBgs.add(v.getBackground());
                }
                menuDarkMode = detectDarkMode(context, originalMenuBackground, parts.card.getBackground(), innerBgs, hostDecor);
                modeDetected = true;
                log("detected dark=" + menuDarkMode + " host=" + (host != null ? host.getClass().getSimpleName() : "null"));
            }

            float menuRadiusPx = MENU_CORNER_DP * density;
            if (menu.getWidth() > 0 && menu.getHeight() > 0) {
                applyMenuOutline(menu, menuRadiusPx);
            }
            applyLiquidGlass(menu, parts.stack, menuDarkMode, menuRadiusPx, density, host);
            applyMenuElevation(menu, menuDarkMode, density);
            clearInnerBackgrounds(innerTargets);

            ViewGroup.LayoutParams rawParams = menu.getLayoutParams();
            if (!(rawParams instanceof LinearLayout.LayoutParams)) return;
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) rawParams;

            if (!menuCaptured) {
                originalMenuWidth = params.width;
                originalMenuTopMargin = params.topMargin;
                menuCaptured = true;
            }

            int usableWidth = parts.root.getWidth() - parts.root.getPaddingLeft() - parts.root.getPaddingRight();
            int stackWidth = parts.stack.getWidth();
            int stockWidth = menuWidthModified ? originalMenuWidth : params.width;
            int desiredWidth = menuWidth(stockWidth, stackWidth, usableWidth, density, fontScale);
            int desiredGap = Math.round(GAP_DP * density);
            boolean changed = false;

            if (desiredWidth > 0 && params.width != desiredWidth) {
                params.width = desiredWidth;
                appliedMenuWidth = desiredWidth;
                menuWidthModified = true;
                changed = true;
            } else if (desiredWidth == stockWidth && menuWidthModified && params.width != originalMenuWidth) {
                params.width = originalMenuWidth;
                menuWidthModified = false;
                changed = true;
            }

            if (params.topMargin != desiredGap) {
                params.topMargin = desiredGap;
                appliedMenuTopMargin = desiredGap;
                menuMarginModified = true;
                changed = true;
            }

            if (params.gravity == Gravity.NO_GRAVITY) {
                params.gravity = Gravity.START;
            }

            if (changed) menu.setLayoutParams(params);
        }

        private void applyLiquidGlass(FrameLayout menu, View stack, boolean dark, float radiusPx, float density, Activity host) {
            if (appliedMenuBackground == null || appliedMenuBackground.dark != dark) {
                GlassDrawable old = appliedMenuBackground;
                appliedMenuBackground = new GlassDrawable(dark, radiusPx, density, null);
                menu.setBackground(appliedMenuBackground);
                if (old != null) old.recycle();
            } else if (menu.getBackground() != appliedMenuBackground) {
                menu.setBackground(appliedMenuBackground);
            }

            if (host == null || !menu.isAttachedToWindow() || menu.getWidth() <= 0 || menu.getHeight() <= 0) return;
            View hostDecor = host.getWindow() == null ? null : host.getWindow().peekDecorView();
            if (hostDecor == null || hostDecor == menu.getRootView()) return;

            boolean needCapture = false;
            if (backdropCaptures == 0) {
                needCapture = true;
            } else if (backdropCaptures < MAX_BACKDROP_CAPTURES && Math.abs(stack.getScaleX() - 1f) < 0.005f) {
                int[] menuLoc = new int[2];
                int[] hostLoc = new int[2];
                menu.getLocationOnScreen(menuLoc);
                hostDecor.getLocationOnScreen(hostLoc);
                int relX = menuLoc[0] - hostLoc[0];
                int relY = menuLoc[1] - hostLoc[1];
                if (Math.abs(relX - lastRelX) > RECAPTURE_SHIFT_PX || Math.abs(relY - lastRelY) > RECAPTURE_SHIFT_PX) {
                    needCapture = true;
                }
            }
            if (needCapture) {
                requestBackdropCapture(this, menu, host, appliedMenuBackground);
            }
        }

        private void applyMenuElevation(FrameLayout menu, boolean dark, float density) {
            if (!menuElevationCaptured) {
                originalMenuElevation = menu.getElevation();
                menuElevationCaptured = true;
            }
            float target = (dark ? DARK_ELEVATION_DP : LIGHT_ELEVATION_DP) * density;
            if (Math.abs(menu.getElevation() - target) > 0.01f) {
                menu.setElevation(target);
            }
            appliedMenuElevation = target;
        }

        private void clearInnerBackgrounds(List<View> targets) {
            for (View target : targets) {
                Drawable bg = target.getBackground();
                if (bg == null) continue;
                if (!isInnerViewSaved(target)) {
                    savedInnerBackgrounds.add(new SavedBackground(target, bg));
                }
                target.setBackground(null);
            }
        }

        private boolean isInnerViewSaved(View target) {
            for (SavedBackground saved : savedInnerBackgrounds) {
                if (saved.viewRef.get() == target) return true;
            }
            return false;
        }

        private void applyCardOutline(FrameLayout card, float radiusPx) {
            if (cardRef.get() != card) {
                restoreCardOutline();
                cardRef = new WeakReference<>(card);
                cardCaptured = false;
            }
            if (!cardCaptured) {
                originalCardOutline = card.getOutlineProvider();
                originalCardClip = card.getClipToOutline();
                cardCaptured = true;
            }
            if (appliedCardOutline == null) appliedCardOutline = new RoundedOutline(radiusPx);
            if (card.getOutlineProvider() != appliedCardOutline) card.setOutlineProvider(appliedCardOutline);
            if (!card.getClipToOutline()) card.setClipToOutline(true);
        }

        private void applyMenuOutline(FrameLayout menu, float radiusPx) {
            if (!menuOutlineCaptured) {
                originalMenuOutline = menu.getOutlineProvider();
                originalMenuClip = menu.getClipToOutline();
                menuOutlineCaptured = true;
            }
            if (appliedMenuOutline == null) appliedMenuOutline = new RoundedOutline(radiusPx);
            if (menu.getOutlineProvider() != appliedMenuOutline) menu.setOutlineProvider(appliedMenuOutline);
            if (!menu.getClipToOutline()) menu.setClipToOutline(true);
        }

        private boolean shouldStopPreDraw() {
            if (!layoutApplied) return false;
            if (menuRef.get() == null) {
                menuWaitFrames++;
                return menuWaitFrames >= MAX_MENU_WAIT_FRAMES;
            }
            if (backdropCaptures == 0) {
                menuWaitFrames++;
                return menuWaitFrames >= MAX_MENU_WAIT_FRAMES;
            }
            View stack = layoutStackRef.get();
            if (stack != null && Math.abs(stack.getScaleX() - 1f) >= 0.005f && menuWaitFrames < MAX_MENU_WAIT_FRAMES) {
                menuWaitFrames++;
                return false;
            }
            return true;
        }

        private void restoreCardOutline() {
            if (!cardCaptured) return;
            try {
                FrameLayout card = cardRef.get();
                if (card != null && appliedCardOutline != null && card.getOutlineProvider() == appliedCardOutline) {
                    card.setOutlineProvider(originalCardOutline);
                    card.setClipToOutline(originalCardClip);
                }
            } finally {
                cardCaptured = false;
                originalCardOutline = null;
                appliedCardOutline = null;
            }
        }

        private void restoreMenuLayout() {
            FrameLayout menu = menuRef.get();
            GlassDrawable toRecycle = appliedMenuBackground;
            try {
                for (SavedBackground saved : savedInnerBackgrounds) {
                    try {
                        View view = saved.viewRef.get();
                        if (view != null && view.getBackground() == null) {
                            view.setBackground(saved.original);
                        }
                    } catch (Throwable ignored) {}
                }
                if (menu != null && menuBackgroundCaptured && menu.getBackground() == appliedMenuBackground) {
                    menu.setBackground(originalMenuBackground);
                }
                if (menu != null && menuElevationCaptured && Math.abs(menu.getElevation() - appliedMenuElevation) < 0.01f) {
                    menu.setElevation(originalMenuElevation);
                }
                if (menu != null && menuOutlineCaptured && appliedMenuOutline != null
                        && menu.getOutlineProvider() == appliedMenuOutline) {
                    menu.setOutlineProvider(originalMenuOutline);
                    menu.setClipToOutline(originalMenuClip);
                }
                if (menu != null && menuCaptured) {
                    ViewGroup.LayoutParams rawParams = menu.getLayoutParams();
                    if (rawParams instanceof LinearLayout.LayoutParams) {
                        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) rawParams;
                        boolean changed = false;
                        if (menuWidthModified && params.width == appliedMenuWidth) {
                            params.width = originalMenuWidth;
                            changed = true;
                        }
                        if (menuMarginModified && params.topMargin == appliedMenuTopMargin) {
                            params.topMargin = originalMenuTopMargin;
                            changed = true;
                        }
                        if (changed) menu.setLayoutParams(params);
                    }
                }
            } finally {
                // Recycle bitmap strictly AFTER detaching GlassDrawable from menu.
                if (toRecycle != null) {
                    try { toRecycle.recycle(); } catch (Throwable ignored) {}
                }
                savedInnerBackgrounds.clear();
                menuCaptured = false;
                menuOutlineCaptured = false;
                menuBackgroundCaptured = false;
                menuElevationCaptured = false;
                modeDetected = false;
                menuWidthModified = false;
                menuMarginModified = false;
                backdropCaptures = 0;
                lastRelX = Integer.MIN_VALUE;
                lastRelY = Integer.MIN_VALUE;
                originalMenuBackground = null;
                appliedMenuBackground = null;
                originalMenuOutline = null;
                appliedMenuOutline = null;
            }
        }

        private void removePreDrawListener() {
            if (!preDrawAttached) return;
            preDrawAttached = false;
            View anchor = observerViewRef.get();
            observerViewRef = new WeakReference<>(null);
            if (anchor == null) return;
            ViewTreeObserver observer = anchor.getViewTreeObserver();
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(preDrawListener);
        }

        void release() {
            if (released) return;
            released = true;

            try { removePreDrawListener(); } catch (Throwable ignored) {}
            try {
                View root = layoutRootRef.get();
                if (root != null) root.removeOnLayoutChangeListener(layoutListener);
                View stack = layoutStackRef.get();
                if (stack != null) stack.removeOnLayoutChangeListener(layoutListener);
            } catch (Throwable ignored) {}
            try {
                View tapLayer = tapLayerRef.get();
                if (tapLayer != null) {
                    tapLayer.removeOnAttachStateChangeListener(detachListener);
                    tapLayer.removeOnLayoutChangeListener(layoutListener);
                }
            } catch (Throwable ignored) {}
            try { restoreMenuLayout(); } catch (Throwable ignored) {}
            try { restoreCardOutline(); } catch (Throwable ignored) {}
            try {
                Window window = windowRef.get();
                if (window != null) restoreStockWindowBlur(window);
            } catch (Throwable ignored) {}
            try {
                View tapLayer = tapLayerRef.get();
                if (tapLayer != null && sessions.get(tapLayer) == this) sessions.remove(tapLayer);
            } catch (Throwable ignored) {}
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private static final class Api26 {
        private Api26() {}

        static void pixelCopy(Window window, Rect srcRect, Bitmap dst, PixelCopy.OnPixelCopyFinishedListener listener) {
            PixelCopy.request(window, srcRect, dst, listener, new Handler(Looper.getMainLooper()));
        }
    }

    /** Isolates Android 12+ (API 31) Window blur flag/radius access from API 28-30. */
    @TargetApi(Build.VERSION_CODES.S)
    private static final class Api31 {
        private Api31() {}

        static int getBlurRadius(WindowManager.LayoutParams attributes) {
            return attributes == null ? 0 : attributes.getBlurBehindRadius();
        }

        static void clearBlur(Window window, WindowManager.LayoutParams current) {
            WindowManager.LayoutParams changed = new WindowManager.LayoutParams();
            changed.copyFrom(current);
            changed.flags &= ~WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            changed.setBlurBehindRadius(0);
            window.setAttributes(changed);
        }

        static void restoreBlur(Window window, boolean hadFlag, int originalRadius) {
            WindowManager.LayoutParams current = window.getAttributes();
            if (current == null) return;
            WindowManager.LayoutParams changed = new WindowManager.LayoutParams();
            changed.copyFrom(current);
            if (hadFlag) changed.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            changed.setBlurBehindRadius(originalRadius);
            window.setAttributes(changed);
        }
    }
}
