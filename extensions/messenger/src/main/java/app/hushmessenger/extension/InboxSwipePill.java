package app.hushmessenger.extension;

import android.animation.Animator;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import java.lang.ref.WeakReference;

/** A decoration of the mounted 7Yt tray. It never owns input or changes layout. */
final class InboxSwipePill extends Drawable implements ViewTreeObserver.OnPreDrawListener {
    private final WeakReference<View> host;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect circle = new Rect();
    private final Path iconClip = new Path();
    // Shared only on the UI thread. A single column is enough to locate the
    // top of an opaque flattened button. Never rasterize or rescale the glyph.
    private static Bitmap column;
    private static Canvas probe;
    private ValueAnimator transition;
    private float from, to, fraction, target;
    private boolean attached, settling, right, options;
    private float density, distance, threshold, origin;
    private float stretchProgress, drawnWidth;
    float stretchProgress() { return stretchProgress; }
    float drawnWidth() { return drawnWidth; }
    private int tray;
    private WeakReference<View> primary, more;
    private WeakReference<Drawable> glyph, caption;
    private float primaryAlpha, moreAlpha, labelX, labelY;

    InboxSwipePill(WeakReference<View> view) { host = view; }

    void prepare() {
        clear();
        View view = host.get();
        if (view == null) return;
        if (transition == null) {
            transition = ValueAnimator.ofFloat(0f, 1f);
            transition.setDuration(150);
            transition.setInterpolator(new DecelerateInterpolator());
            transition.addUpdateListener(a -> {
                fraction = from + (to - from) * a.getAnimatedFraction();
                invalidateSelf();
            });
        }
        density = view.getResources().getDisplayMetrics().density;
        setBounds(0, 0, view.getWidth(), view.getHeight());
        view.getOverlay().add(this);
        view.getViewTreeObserver().addOnPreDrawListener(this);
        attached = true;
    }

    static float blend(float distance, int tray, float threshold) {
        if (!Float.isFinite(distance) || tray <= 0 || distance <= tray || threshold <= tray) return 0;
        float t = Math.min(1f, (distance - tray) / (threshold - tray));
        return t * t * (3 - 2 * t);
    }

    private void animateTo(float target) {
        if (target == to) return;
        transition.cancel();
        from = fraction;
        to = target;
        // A reused animator can retain its last seek position. Start this leg at
        // the current rendered value, even if the prior leg ended mid-frame.
        transition.setCurrentFraction(0f);
        transition.start();
    }

    void update(int side, boolean rtl, float pull, int width, float limit, boolean crossed) {
        if (!attached || settling) return;
        options = side == 1;
        right = options ^ rtl;
        distance = pull;
        tray = width;
        threshold = limit;
        target = crossed ? 1f : 0f;
        invalidateSelf();
    }

    void release() {
        if (primary == null) {
            clear();
            return;
        }
        // Follow A0F during 7Yt's snap back to its open or closed resting position.
        settling = true;
        target = 0;
        invalidateSelf();
    }

    private void restore() {
        View p = primary == null ? null : primary.get();
        View m = more == null ? null : more.get();
        if (p != null) p.setAlpha(primaryAlpha);
        if (m != null) m.setAlpha(moreAlpha);
        primary = more = null;
        glyph = caption = null;
        circle.setEmpty();
        paint.setColorFilter(null);
        stretchProgress = drawnWidth = 0;
        iconClip.rewind();
    }

    void clear() {
        if (!attached) return;
        attached = settling = false;
        transition.cancel();
        from = to = fraction = target = distance = 0;
        tray = 0;
        restore();
        View view = host.get();
        if (view != null) {
            view.getViewTreeObserver().removeOnPreDrawListener(this);
            view.getOverlay().remove(this);
        }
    }

    // TQL creates a clickable host per action, including when Litho flattens its
    // drawables. Walk only the measured tray slot, in the row's coordinate system.
    private static View actionAt(View node, float localX, float slot) {
        if (node.getVisibility() != View.VISIBLE || localX < 0 || localX >= node.getWidth()) return null;
        if (node.isClickable() && node.getWidth() >= slot * .55f && node.getWidth() <= slot * 1.25f) return node;
        if (node instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)node;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                View found = actionAt(child, localX + node.getScrollX() - child.getX(), slot);
                if (found != null) return found;
            }
        }
        return null;
    }

    // TQL uses a 48dp RippleDrawable, a square 2vi icon (often wrapped by 1WN)
    // and a separate text mount. Read those objects without changing their bounds,
    // tint, callback or state. Positions are local to the clickable action host.
    private void layer(Drawable mount, int dx, int dy) {
        if (mount == null) return;
        Rect bounds = mount.getBounds();
        Drawable raw = (Drawable)InboxSwipe.unwrap(mount);
        if (bounds.isEmpty() || raw == null) return;
        float size = bounds.height() / density;
        // TQL.render -> 2Ke.A02 (100% width), 2Ke.A09 (48dp height).
        // A 60x48 background is normal. Only the icon should be square.
        if (bounds.width() >= 40 * density && size >= 44 && size <= 52) {
            Drawable fill = raw;
            if (fill instanceof LayerDrawable && ((LayerDrawable)fill).getNumberOfLayers() > 0)
                fill = ((LayerDrawable)fill).getDrawable(0);
            ColorFilter tint = fill.getColorFilter();
            int color = Color.WHITE;
            if (fill instanceof ShapeDrawable) {
                Paint shape = ((ShapeDrawable)fill).getPaint();
                if (tint == null) tint = shape.getColorFilter();
                color = shape.getColor();
            } else if (fill instanceof ColorDrawable) color = ((ColorDrawable)fill).getColor();
            else if (tint == null) return;
            paint.setColor(color);
            paint.setColorFilter(tint);
            int left = Math.round(bounds.exactCenterX() - bounds.height() * .5f);
            circle.set(left, bounds.top, left + bounds.height(), bounds.bottom);
            circle.offset(dx, dy);
        } else if (size >= 24 && size <= 40 && bounds.width() >= 20 * density) {
            Rect icon = raw.getBounds();
            if (icon.width() == icon.height() && !icon.isEmpty() && icon.width() <= 38 * density)
                glyph = new WeakReference<>(raw);
        } else if (size < 24 && bounds.width() > bounds.height()) {
            caption = new WeakReference<>(mount);
            labelX = dx;
            labelY = dy;
        }
    }

    private void scan(View node, int dx, int dy) {
        layer(node.getBackground(), dx, dy);
        if (node instanceof ImageView) layer(((ImageView)node).getDrawable(), dx, dy);
        for (int i = 0; ; i++) {
            Object item = InboxSwipe.mounted(node,i);
            if (item == null) break;
            if (item instanceof Drawable) layer((Drawable)item, dx, dy);
        }
        if (node instanceof ViewGroup) {
            ViewGroup children = (ViewGroup)node;
            for (int i = 0; i < children.getChildCount(); i++) {
                View child = children.getChildAt(i);
                scan(child, dx + Math.round(child.getX()) - node.getScrollX(), dy + Math.round(child.getY()) - node.getScrollY());
            }
        }
    }

    private boolean measureFlattened(View p) {
        int h = p.getHeight(), diameter = Math.round(48 * density);
        if (h < diameter || diameter <= 0) return false;
        if (column == null || column.getHeight() < h) {
            column = Bitmap.createBitmap(1,h,Bitmap.Config.ARGB_8888);
            probe = new Canvas(column);
        }
        column.eraseColor(Color.TRANSPARENT);
        int center = p.getWidth()/2;
        int save = probe.save();
        try {
            probe.translate(-center,0);
            p.draw(probe);
        } finally {
            probe.restoreToCount(save);
        }
        int top = 0;
        while (top < h && Color.alpha(column.getPixel(0,top)) < 192) top++;
        if (top + diameter > h + 1) return false;
        int fill = column.getPixel(0,top + diameter/12);
        if (Color.alpha(fill) < 192) return false;
        paint.setColorFilter(null);
        paint.setColor(fill);
        int left = center - diameter/2;
        circle.set(left,top,left+diameter,top+diameter);
        return true;
    }

    private boolean bind(View strip) {
        float slot = options ? tray / 2f : tray;
        float edge = right ? getBounds().width() - distance : distance;
        float step = right ? slot : -slot;
        float x = edge - strip.getX() + step * .5f;
        View p = actionAt(strip, options ? x + step : x, slot);
        View m = options ? actionAt(strip, x, slot) : null;
        if (p == null || options && (m == null || m == p) || p.getHeight() == 0) return false;
        scan(p, 0, 0);
        if (circle.isEmpty() && !measureFlattened(p)) {
            restore(); // An incomplete mount stays entirely native.
            return false;
        }
        iconClip.addCircle(circle.exactCenterX(),circle.exactCenterY(),18 * density,Path.Direction.CW);
        primary = new WeakReference<>(p);
        primaryAlpha = p.getAlpha();
        if (m != null) {
            more = new WeakReference<>(m);
            moreAlpha = m.getAlpha();
        }
        p.setAlpha(0);
        return true;
    }

    @Override public boolean onPreDraw() {
        if (!attached || tray <= 0) return true;
        try {
            View view = host.get();
            View strip = view == null ? null : (View)InboxSwipe.content(view);
            if (strip == null || strip.getParent() != view) {
                clear();
                return true;
            }
            if (settling) {
                distance = Math.abs(strip.getTranslationX() - origin);
                Object snap = InboxSwipe.animator(view);
                if (distance <= .5f || !(snap instanceof Animator && ((Animator)snap).isStarted())) {
                    clear();
                    return true;
                }
            } else origin = strip.getTranslationX() + (right ? distance : -distance);
            // Animator startup and mount lookup stay out of ACTION_MOVE.
            animateTo(target);
            if (primary == null && !bind(strip)) return true;
            View p = primary.get(), m = more == null ? null : more.get();
            if (p == null || !inside(p, strip) ||
                    options && (m == null || !inside(m, strip))) {
                restore();
                return true;
            }
            if (p.getAlpha() != 0) p.setAlpha(0);
            stretchProgress = blend(distance, tray, threshold) * (.35f + .65f * fraction);
            if (m != null) m.setAlpha(moreAlpha * (1f - .65f * fraction));
            if (settling) invalidateSelf(); // A0B animates the strip, not our overlay.
        } catch (RuntimeException | LinkageError ignored) {
            clear();
        }
        return true;
    }

    private static boolean inside(View node, View strip) {
        while (node != strip && node.getParent() instanceof View) node = (View)node.getParent();
        return node == strip;
    }

    @Override public void draw(Canvas canvas) {
        View view = host.get(), p = primary == null ? null : primary.get();
        Drawable icon = glyph == null ? null : glyph.get();
        if (view == null || p == null) return;
        float x = circle.exactCenterX(), y = circle.exactCenterY();
        for (View node = p; node != view; ) {
            if (!(node.getParent() instanceof View)) return;
            View parent = (View)node.getParent();
            x += node.getX() - parent.getScrollX();
            y += node.getY() - parent.getScrollY();
            node = parent;
        }
        float sign = right ? 1 : -1;
        float excess = Math.max(0, distance - tray);
        float outer = x + sign * excess;
        float inner = outer - sign * (excess + (options ? tray * .5f : 0)) * stretchProgress;
        float nativeRadius = circle.height() / 2f;
        float radius = nativeRadius + (19 * density - nativeRadius) * Math.min(1, stretchProgress / .35f);
        paint.setAlpha(Math.round(255 * primaryAlpha));
        canvas.drawRoundRect(Math.min(inner, outer) - radius, y - radius,
                Math.max(inner, outer) + radius, y + radius, radius, radius, paint);
        drawnWidth = Math.abs(inner - outer) + 2 * radius;

        // Only translation. Preserve the icon's original square, even at maximum pull.
        int save = canvas.save();
        try {
            if (icon != null && !icon.getBounds().isEmpty()) {
                Rect bounds = icon.getBounds();
                canvas.translate(inner - bounds.exactCenterX(), y - bounds.exactCenterY());
                icon.draw(canvas);
            } else {
                // No standalone icon mount: draw only the live action's centre
                // at its original size. The parent still sees a single hidden view.
                canvas.translate(inner - circle.exactCenterX(), y - circle.exactCenterY());
                canvas.clipPath(iconClip);
                p.draw(canvas);
            }
        } finally {
            canvas.restoreToCount(save);
        }
        Drawable label = caption == null ? null : caption.get();
        if (stretchProgress < 1 && (label != null || p.getHeight() > circle.bottom)) {
            save = canvas.save();
            try {
                canvas.translate(outer - circle.exactCenterX(), y - circle.exactCenterY());
                canvas.clipRect(0,circle.bottom,p.getWidth(),p.getHeight());
                if (stretchProgress > 0) canvas.saveLayerAlpha(0,circle.bottom,p.getWidth(),p.getHeight(),
                        Math.round(255 * (1-stretchProgress)));
                if (label == null) p.draw(canvas);
                else {
                    canvas.translate(labelX,labelY);
                    label.draw(canvas);
                }
            } finally {
                canvas.restoreToCount(save);
            }
        }
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
