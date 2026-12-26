package app.hushmessenger.extension;

/** One pointer and one permission to click per opening. No host objects or Android dependencies. */
final class InboxSwipeGesture {
    static final int WAIT = 0, YIELD = 1, DRAG = 2, RELEASE = 3, OPEN = 4, USED = 5;
    int state = YIELD;
    int pointer = -1, side = -1, openSide = -1;
    long down, epoch;
    float x, y;
    boolean button, crossed;
    private float pull, limit;

    void start(long generation, long time, int id, float rawX, float rawY) {
        epoch = generation;
        pointer = id;
        down = time;
        x = rawX;
        y = rawY;
        button = false;
        crossed = false;
        pull = limit = 0;
        side = openSide = -1;
        state = id >= 0 && Float.isFinite(x) && Float.isFinite(y) ? WAIT : YIELD;
    }

    static int direction(float dx, boolean rtl) {
        return (dx < 0) ^ rtl ? 1 : 0;
    }

    boolean move(long generation, long time, int id, int fingers, float rawX, float rawY,
                 int slop, int timeout, boolean rtl, boolean hasMark) {
        float dx = rawX - x, dy = rawY - y;
        if (generation != epoch || fingers != 1 || pointer != id || time < down ||
                !Float.isFinite(dx) || !Float.isFinite(dy) || state == WAIT && time - down >= timeout) {
            cancel();
        } else if (state == WAIT) {
            float ax = Math.abs(dx), ay = Math.abs(dy);
            if (ax > slop && ax > 1.5f * ay) {
                side = direction(dx, rtl);
                state = side == 1 || hasMark ? DRAG : YIELD;
            } else if (ay > slop) cancel();
        }
        if (state == DRAG) pull = direction(dx, rtl) == side ? Math.abs(dx) : 0;
        return state == DRAG;
    }

    static float threshold(int width, int tray) {
        // One limit for this gesture, independent of the native short-tray snap.
        return Math.max(101f, Math.max(width * .5f, tray * 1.4f));
    }

    void releaseAt(float rawX, boolean rtl) {
        float dx = rawX - x;
        // The last finger sample can retract a crossing, never create one on UP.
        if (!Float.isFinite(dx) || direction(dx,rtl) != side || Math.abs(dx) < limit) crossed = false;
    }

    float visiblePull(float distance) { return Math.min(distance,pull); }
    float limit() { return limit; }

    boolean gate(int actualSide, float distance, float threshold, boolean allowed) {
        if (state != DRAG) return false;
        if (limit == 0 && allowed && side == actualSide) limit = threshold;
        crossed = allowed && side == actualSide && limit > 0 && Float.isFinite(distance)
                && visiblePull(distance) >= limit;
        return crossed;
    }

    boolean up(long generation, int id, int fingers) {
        if (generation != epoch || id != pointer || fingers != 1 || state != DRAG) {
            cancel();
            return false;
        }
        state = RELEASE;
        pointer = -1;
        down = -1;
        return true;
    }

    boolean open(long generation, int actualSide, boolean verified) {
        if (generation != epoch || state != RELEASE || crossed || !verified || actualSide != side) {
            cancel();
            return false;
        }
        clearDrag();
        openSide = actualSide; // Tray taps have their own lifetime, independent of the drag.
        state = OPEN;
        return true;
    }

    boolean consume(long generation, int actionSide, boolean verified) {
        if ((state != OPEN && !(state == RELEASE && crossed))
                || epoch != generation || actionSide != (state == OPEN ? openSide : side) || !verified) return false;
        cancel();
        state = USED;
        return true;
    }

    private void clearDrag() {
        pointer = side = -1;
        down = -1;
        x = y = pull = limit = 0;
        button = false;
        crossed = false;
    }

    void cancel() {
        clearDrag();
        openSide = -1;
        epoch = -1;
        state = YIELD;
    }
}
