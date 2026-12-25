package app.hushmessenger.extension;

/** One pointer and one permission to click per opening. No host objects or Android dependencies. */
final class InboxSwipeGesture {
    static final int WAIT = 0, YIELD = 1, DRAG = 2, RELEASE = 3, OPEN = 4, USED = 5;
    int state = YIELD;
    int pointer, side;
    long down, epoch;
    float x, y;
    boolean button;

    void start(long generation, long time, int id, float rawX, float rawY) {
        epoch = generation;
        pointer = id;
        down = time;
        x = rawX;
        y = rawY;
        button = false;
        side = -1;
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
        return state == DRAG;
    }

    boolean up(long generation, int id, int fingers) {
        if (generation != epoch || id != pointer || fingers != 1 || state != DRAG) {
            cancel();
            return false;
        }
        state = RELEASE;
        return true;
    }

    boolean open(long generation, int actualSide, boolean verified) {
        if (generation != epoch || state != RELEASE || !verified || actualSide != side) {
            cancel();
            return false;
        }
        state = OPEN;
        return true;
    }

    boolean consume(long generation, int actionSide, boolean verified) {
        if (state != OPEN || epoch != generation || actionSide != side || !verified) return false;
        state = USED;
        button = false;
        return true;
    }

    void cancel() {
        state = YIELD;
        button = false;
    }
}
