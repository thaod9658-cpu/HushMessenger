package app.hushmessenger.extension;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import com.facebook.litho.LithoView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 36})
public class ChatPreviewStyleTest {
    private final Predicate<Window> stockAvailable = MenuBlur.available;
    private final BiConsumer<View, Float> stockEffect = MenuBlur.screenEffect;
    private final List<Float> screenEffects = new ArrayList<>();
    private Activity activity;

    @Before public void reset() {
        Settings.initialize(RuntimeEnvironment.getApplication());
        Settings.preferences.edit().clear().commit();
        Settings.activeAt.clear();
        Settings.hookErrors.clear();
        Settings.hookErrorLogged.clear();
        CrashGuard.resetForTests();
        CrashGuard.onProcessStart(RuntimeEnvironment.getApplication());
        PreviewTaps.resetForTests();
        MenuBlur.resetForTests();
        ChatPreviewStyle.resetForTests();
        ChatPreviewStyle.allowPixelCopy = false; // Robolectric has no hardware window surface for PixelCopy.
        MenuBlur.available = window -> true;
        MenuBlur.screenEffect = (screen, radius) -> screenEffects.add(radius);
        screenEffects.clear();
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        activity.getWindow().getDecorView().setBackground(new ColorDrawable(Color.WHITE));
        layout(activity.getWindow().getDecorView(), 0, 0, 1080, 2256);
    }

    @After public void restore() {
        ChatPreviewStyle.resetForTests();
        MenuBlur.available = stockAvailable;
        MenuBlur.screenEffect = stockEffect;
        MenuBlur.resetForTests();
        Settings.hookErrors.clear();
        Settings.hookErrorLogged.clear();
    }

    private static final class PreviewHolder {
        final Dialog dialog;
        final FrameLayout root;
        final View scrim;
        final LinearLayout stack;
        final FrameLayout card;
        final View tapLayer;
        final FrameLayout menu;
        final ScrollView scroll;
        final LithoView litho;

        PreviewHolder(Dialog dialog, FrameLayout root, View scrim, LinearLayout stack,
                FrameLayout card, View tapLayer, FrameLayout menu, ScrollView scroll, LithoView litho) {
            this.dialog = dialog;
            this.root = root;
            this.scrim = scrim;
            this.stack = stack;
            this.card = card;
            this.tapLayer = tapLayer;
            this.menu = menu;
            this.scroll = scroll;
            this.litho = litho;
        }
    }

    private PreviewHolder buildPreview(int menuColor, boolean innerBackgrounds, float origElevation) {
        Dialog dialog = new Dialog(activity);
        FrameLayout root = new FrameLayout(activity);

        View scrim = new View(activity);
        scrim.setBackground(new ColorDrawable(Color.BLACK));
        scrim.setAlpha(0.5f);
        root.addView(scrim, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout stack = new LinearLayout(activity);
        stack.setOrientation(LinearLayout.VERTICAL);

        FrameLayout card = new FrameLayout(activity);
        card.addView(new FrameLayout(activity), new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View tapLayer = new View(activity);
        tapLayer.setTag(ChatPreviewStyle.TAP_TAG);
        card.addView(tapLayer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stack.addView(card, new LinearLayout.LayoutParams(936, 1359));

        FrameLayout menu = new FrameLayout(activity);
        GradientDrawable stockBg = new GradientDrawable();
        stockBg.setColor(menuColor);
        stockBg.setCornerRadius(48f);
        menu.setBackground(stockBg);
        menu.setElevation(origElevation);
        ScrollView scroll = new ScrollView(activity);
        LithoView litho = new LithoView(activity);
        if (innerBackgrounds) {
            scroll.setBackground(new ColorDrawable(Color.GRAY));
            litho.setBackground(new ColorDrawable(menuColor));
        }
        scroll.addView(litho, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        menu.addView(scroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams menuParams = new LinearLayout.LayoutParams(720, 695);
        menuParams.topMargin = 36;
        menuParams.gravity = Gravity.START;
        stack.addView(menu, menuParams);

        root.addView(stack, new FrameLayout.LayoutParams(936, 2090));
        dialog.setContentView(root);
        dialog.getWindow().setDimAmount(0f);
        dialog.show();
        shadowOf(Looper.getMainLooper()).idle();

        layout(root, 0, 0, 1080, 2256);
        layout(scrim, 0, 0, 1080, 2256);
        layout(stack, 72, 83, 1008, 2173);
        layout(card, 0, 0, 936, 1359);
        layout(tapLayer, 0, 0, 936, 1359);
        layout(menu, 0, 1395, 720, 2090);
        layout(scroll, 0, 0, 720, 695);
        layout(litho, 0, 0, 720, 695);

        return new PreviewHolder(dialog, root, scrim, stack, card, tapLayer, menu, scroll, litho);
    }

    private static void layout(View view, int l, int t, int r, int b) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(r - l, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(b - t, View.MeasureSpec.EXACTLY));
        view.layout(l, t, r, b);
    }

    private static boolean hasBlurFlag(Dialog dialog) {
        return (dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0;
    }

    private void setSystemNightMode(boolean dark) {
        Configuration config = activity.getResources().getConfiguration();
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
            | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
    }

    @Test public void switchSitsUnderChatMenuStartsOffAndIsExperimental() {
        assertTrue(Settings.installed.contains(ChatPreviewStyle.KEY));
        String[] row = Arrays.stream(SettingsActivity.CONTROLS)
            .filter(c -> c[0].equals(ChatPreviewStyle.KEY)).findFirst().orElseThrow();
        assertEquals("iOS-style chat preview", row[1]);
        assertEquals("chat_menu", row[3]);
        assertTrue(SettingsActivity.EXPERIMENTAL.contains(ChatPreviewStyle.KEY));
        assertFalse(Settings.preferences.contains(ChatPreviewStyle.KEY));
        assertFalse(Settings.wouldUse(ChatPreviewStyle.KEY));
    }

    @Test public void proportionsMatchIosSpec() {
        assertEquals(24, ChatPreviewStyle.CARD_CORNER_DP);
        assertEquals(28, ChatPreviewStyle.MENU_CORNER_DP);
        assertEquals(10, ChatPreviewStyle.GAP_DP);
        assertEquals(675, ChatPreviewStyle.menuWidth(720, 936, 1080, 3f, 1.0f));
        assertEquals(720, ChatPreviewStyle.menuWidth(720, 936, 600, 3f, 1.0f));
        assertEquals(720, ChatPreviewStyle.menuWidth(720, 936, 1080, 3f, 1.5f));
    }

    @Test public void detectsInAppDarkAndLightEvenWhenSystemModeDisagrees() {
        // System is Light, Messenger menu background is Dark -> must pick Dark glass!
        setSystemNightMode(false);
        GradientDrawable darkBg = new GradientDrawable();
        darkBg.setColor(0xFF1F2125);
        assertTrue(ChatPreviewStyle.detectDarkMode(activity, darkBg, null, null, null));

        // System is Dark, Messenger menu background is Light -> must pick Light glass!
        setSystemNightMode(true);
        GradientDrawable lightBg = new GradientDrawable();
        lightBg.setColor(0xFFFFFFFF);
        assertFalse(ChatPreviewStyle.detectDarkMode(activity, lightBg, null, null, null));

        // Transparent/unknown backgrounds fall back to system uiMode
        assertTrue(ChatPreviewStyle.detectDarkMode(activity, new ColorDrawable(Color.TRANSPARENT), null, null, null));
        setSystemNightMode(false);
        assertFalse(ChatPreviewStyle.detectDarkMode(activity, null, null, null, null));
    }

    @Test public void darkModeGlassElevationGeometryAndFullRestoreIncludingBitmapRecycle() {
        Settings.preferences.edit().putBoolean(ChatPreviewStyle.KEY, true).commit();
        activity.getResources().getDisplayMetrics().density = 3f;
        activity.getResources().getConfiguration().fontScale = 1.0f;
        setSystemNightMode(false); // Disagree with Messenger's dark menu!

        PreviewHolder holder = buildPreview(0xFF1F2125, true, 12f);
        ViewOutlineProvider origCardOutline = holder.card.getOutlineProvider();
        ViewOutlineProvider origMenuOutline = holder.menu.getOutlineProvider();
        Drawable origMenuBg = holder.menu.getBackground();
        Drawable origScrollBg = holder.scroll.getBackground();
        Drawable origLithoBg = holder.litho.getBackground();
        float origDim = holder.dialog.getWindow().getAttributes().dimAmount;

        ChatPreviewStyle.registerLayer(holder.tapLayer);
        assertTrue(Settings.lastActive(ChatPreviewStyle.KEY) > 0);
        assertEquals("dimAmount untouched", origDim, holder.dialog.getWindow().getAttributes().dimAmount, 0f);
        assertEquals("scrim untouched", 0.5f, holder.scrim.getAlpha(), 0.0001f);

        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) holder.menu.getLayoutParams();
        assertEquals(675, params.width);
        assertEquals(30, params.topMargin); // 10dp @ 3px/dp
        assertEquals(24f, holder.menu.getElevation(), 0.01f); // 8dp @ 3px/dp

        assertTrue(holder.menu.getBackground() instanceof ChatPreviewStyle.GlassDrawable);
        ChatPreviewStyle.GlassDrawable glass = (ChatPreviewStyle.GlassDrawable) holder.menu.getBackground();
        assertTrue("In-app dark menu must get dark glass even when system is light", glass.dark);
        assertEquals(84f, glass.radiusPx, 0.01f); // 28dp @ 3px/dp
        assertEquals(3.6f, glass.strokePx, 0.01f); // 1.2dp @ 3px/dp
        assertTrue("Local blurred backdrop captured", glass.hasBackdrop());
        Bitmap captured = glass.getBackdropBitmap();
        assertNotNull(captured);
        assertEquals(Math.round(720 * 0.25f), captured.getWidth());
        assertEquals(Math.round(695 * 0.25f), captured.getHeight());
        assertFalse(captured.isRecycled());

        // Exercise draw() with shaders safely
        Bitmap target = Bitmap.createBitmap(675, 695, Bitmap.Config.ARGB_8888);
        glass.setBounds(0, 0, 675, 695);
        glass.draw(new Canvas(target));
        target.recycle();

        assertNull(holder.scroll.getBackground());
        assertNull(holder.litho.getBackground());

        // Release recycles bitmap and restores every property cleanly
        ChatPreviewStyle.release(holder.tapLayer);
        ChatPreviewStyle.release(holder.tapLayer);
        assertTrue("Backdrop bitmap must be recycled on release()", captured.isRecycled());
        assertSame(origMenuBg, holder.menu.getBackground());
        assertSame(origScrollBg, holder.scroll.getBackground());
        assertSame(origLithoBg, holder.litho.getBackground());
        assertEquals(12f, holder.menu.getElevation(), 0.01f);
        assertEquals(720, ((LinearLayout.LayoutParams) holder.menu.getLayoutParams()).width);
        assertEquals(36, ((LinearLayout.LayoutParams) holder.menu.getLayoutParams()).topMargin);
        assertSame(origCardOutline, holder.card.getOutlineProvider());
        assertSame(origMenuOutline, holder.menu.getOutlineProvider());
        assertTrue(ChatPreviewStyle.sessions.isEmpty());
    }

    @Test public void lightModeUsesLightGlassAnd10dpElevationEvenWhenSystemIsDark() {
        Settings.preferences.edit().putBoolean(ChatPreviewStyle.KEY, true).commit();
        activity.getResources().getDisplayMetrics().density = 3f;
        setSystemNightMode(true); // Disagree with Messenger's white menu!

        PreviewHolder holder = buildPreview(0xFFFFFFFF, false, 6f);
        ChatPreviewStyle.registerLayer(holder.tapLayer);

        assertTrue(holder.menu.getBackground() instanceof ChatPreviewStyle.GlassDrawable);
        ChatPreviewStyle.GlassDrawable glass = (ChatPreviewStyle.GlassDrawable) holder.menu.getBackground();
        assertFalse("In-app light menu must get light glass even when system is dark", glass.dark);
        assertEquals(30f, holder.menu.getElevation(), 0.01f); // 10dp @ 3px/dp

        ChatPreviewStyle.release(holder.tapLayer);
        assertEquals(6f, holder.menu.getElevation(), 0.01f);
    }

    @Test public void blocksMenuBlurAndTemporarilyClearsStockWindowBlurThenRestores() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S);
        Settings.preferences.edit()
            .putBoolean(ChatPreviewStyle.KEY, true)
            .putBoolean(MenuBlur.KEY, true)
            .commit();
        MenuBlur.available = window -> false;

        PreviewHolder holder = buildPreview(0xFFFFFFFF, true, 0f);
        WindowManager.LayoutParams existing = new WindowManager.LayoutParams();
        existing.copyFrom(holder.dialog.getWindow().getAttributes());
        existing.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
        existing.setBlurBehindRadius(72);
        holder.dialog.getWindow().setAttributes(existing);

        ChatPreviewStyle.registerLayer(holder.tapLayer);
        MenuBlur.shown(holder.dialog);

        assertFalse("Stock FLAG_BLUR_BEHIND must be cleared for sharp backdrop", hasBlurFlag(holder.dialog));
        assertEquals(0, holder.dialog.getWindow().getAttributes().getBlurBehindRadius());
        assertTrue("MenuBlur RenderEffect fallback must not run", screenEffects.isEmpty());
        assertTrue(MenuBlur.blurredScreens.isEmpty());

        ChatPreviewStyle.release(holder.tapLayer);
        assertTrue("Stock FLAG_BLUR_BEHIND restored on release()", hasBlurFlag(holder.dialog));
        assertEquals(72, holder.dialog.getWindow().getAttributes().getBlurBehindRadius());
    }

    @Test public void boxBlurSmoothsSharpEdgeWithoutCrashing() {
        int size = 40;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                pixels[y * size + x] = x < 20 ? Color.BLACK : Color.WHITE;
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size);

        ChatPreviewStyle.boxBlur(bmp, ChatPreviewStyle.BACKDROP_BLUR_RADIUS, ChatPreviewStyle.BACKDROP_BLUR_PASSES);
        int mid = bmp.getPixel(20, 20);
        int r = Color.red(mid);
        assertTrue("Expected softened gray pixel at edge, got r=" + r, r > 40 && r < 220);
        bmp.recycle();
    }

    @Test public void vibrantOpticalConstantsMatchSpec() {
        assertEquals(6, ChatPreviewStyle.BACKDROP_BLUR_RADIUS);
        assertEquals(3, ChatPreviewStyle.BACKDROP_BLUR_PASSES);
        assertEquals(1.25f, ChatPreviewStyle.BACKDROP_SATURATION, 0.001f);
        assertEquals(1.2f, ChatPreviewStyle.RIM_STROKE_DP, 0.001f);
        assertEquals(0x7814161A, ChatPreviewStyle.DARK_BASE_TOP);
        assertEquals(0x8C0C0E12, ChatPreviewStyle.DARK_BASE_BOTTOM);
        assertEquals(0x6EFFFFFF, ChatPreviewStyle.LIGHT_BASE_TOP);
        assertEquals(0x5CEEF2F7, ChatPreviewStyle.LIGHT_BASE_BOTTOM);
        assertEquals(0x18000000, ChatPreviewStyle.LIGHT_SCRIM_TIE);
    }

    @Test public void resolveHostActivityFallsBackToTrackedActivityAndNeverReturnsDialogRoot() {
        // Wrap application context so MenuBlur.activity(menu.getContext()) returns null.
        android.view.ContextThemeWrapper nonActivityCtx =
            new android.view.ContextThemeWrapper(RuntimeEnvironment.getApplication(), android.R.style.Theme_Material);
        FrameLayout orphanMenu = new FrameLayout(nonActivityCtx);
        ChatPreviewStyle.currentResumedActivity = new java.lang.ref.WeakReference<>(activity);
        assertSame(activity, ChatPreviewStyle.resolveHostActivity(orphanMenu, null));

        // When menu lives inside the Activity's own DecorView, resolveHostActivity must refuse it.
        FrameLayout insideActivity = new FrameLayout(activity);
        ((ViewGroup) activity.getWindow().getDecorView()).addView(insideActivity);
        assertNull("Must never capture menu's own rootView", ChatPreviewStyle.resolveHostActivity(insideActivity, null));
        ((ViewGroup) activity.getWindow().getDecorView()).removeView(insideActivity);
    }

    @Test public void offPauseSafeModeAndMissingCapabilityLeaveDialogUntouched() {
        for (String state : new String[] {"off", "paused", "safe", "missing"}) {
            Settings.initialize(RuntimeEnvironment.getApplication());
            Settings.preferences.edit().clear()
                .putBoolean(ChatPreviewStyle.KEY, !state.equals("off"))
                .putBoolean("paused", state.equals("paused"))
                .putBoolean("safe_mode", state.equals("safe"))
                .commit();
            CrashGuard.resetForTests();
            CrashGuard.onProcessStart(RuntimeEnvironment.getApplication());
            if (state.equals("missing")) Settings.installed = Collections.emptySet();
            PreviewHolder holder = buildPreview(0xFFFFFFFF, true, 4f);
            Drawable origMenuBg = holder.menu.getBackground();
            ChatPreviewStyle.registerLayer(holder.tapLayer);
            assertSame(state, origMenuBg, holder.menu.getBackground());
            assertEquals(state, 4f, holder.menu.getElevation(), 0.01f);
            assertTrue(state, ChatPreviewStyle.sessions.isEmpty());
        }
    }
}
