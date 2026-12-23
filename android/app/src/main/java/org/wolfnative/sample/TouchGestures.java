package org.wolfnative.sample;

/**
 * What the fingers on the game picture mean (TouchPad gives it only those not on a control), as plain ids, view
 * coordinates and milliseconds.
 * DIRECT: the finger is the mouse with the left button down; two-finger tap = right click.
 * TRACKPAD: a drag moves the cursor, tap = left click, two-finger tap = right click, tap then drag holds the left button.
 * GESTURES: tap = Confirm, two-finger tap = Cancel, swipe and hold = direction until release.
 * OFF: nothing.
 */
final class TouchGestures {
    static final int DIRECT = 0, TRACKPAD = 1, GESTURES = 2, OFF = 3;
    static final String[] NAMES = {"direct", "trackpad", "gestures", "off"};
    /** Longest tap, longest time between the two fingers of a pair, and between a tap and the drag that follows. */
    static final long TAP = 300, PAIR = 250, AGAIN = 300;

    interface Sink {
        /** Left button at a place of the picture: down, moved, up. */
        void press(float x, float y);
        void drag(float x, float y);
        void release();
        /** Cursor moved by this much, and a mouse button (0 left, 1 right) at the cursor. */
        void move(float dx, float dy);
        void button(int button, boolean down);
        void confirm();
        void cancel();
        void direction(int dx, int dy);
    }

    private final Sink sink;
    /** Movement that is still a tap, and swipe length that gives a direction. */
    private final float slop, swipe;
    private int mode = DIRECT;
    private int first = -1, second = -1;
    private float firstX, firstY, secondX, secondY, lastX, lastY;
    private long firstAt, secondAt, lastTap = -AGAIN - 1;
    /** The gesture can still be a one-finger tap / a two-finger tap. */
    private boolean tap, pair;
    /** DIRECT: the finger that holds the left button (-1 none). TRACKPAD: left button held by tap and drag. */
    private int main = -1;
    private boolean held;
    private int dirX, dirY;

    TouchGestures(Sink sink, float density) { this.sink = sink; slop = 10 * density; swipe = 22 * density; }

    int mode() { return mode; }
    void setMode(int mode) { cancel(); this.mode = mode; }
    static int mode(String name) { for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return i; return DIRECT; }

    /** Fingers in use (-1 none), so the caller can report the ones that disappeared. */
    int[] fingers() { return new int[]{first, second, main}; }

    void down(int id, float x, float y, long t) {
        if (mode == OFF) return;
        if (first < 0 && second < 0) {
            first = id; firstX = lastX = x; firstY = lastY = y; firstAt = t;
            tap = true; pair = false;
            if (mode == DIRECT) { main = id; sink.press(x, y); }
            else if (mode == TRACKPAD && t - lastTap <= AGAIN) { held = true; sink.button(0, true); }
            return;
        }
        boolean two = tap && second < 0 && t - firstAt <= PAIR;
        tap = false; pair = two;
        if (second < 0) { second = id; secondX = x; secondY = y; secondAt = t; }
        else if (first < 0) { first = id; firstX = lastX = x; firstY = lastY = y; }
        if (mode == DIRECT && !two) { main = id; sink.press(x, y); } // a later finger takes over the mouse
    }

    void move(int id, float x, float y) {
        if (id == first && Math.hypot(x - firstX, y - firstY) > slop || id == second && Math.hypot(x - secondX, y - secondY) > slop) tap = pair = false;
        if (id == main) sink.drag(x, y);
        if (id != first) return;
        if (mode == TRACKPAD && !tap && !pair) { sink.move(x - lastX, y - lastY); lastX = x; lastY = y; }
        if (mode == GESTURES && !pair) swipe(x, y);
    }

    /** The direction follows the finger from an anchor that it drags along, so turning back takes a short swipe. */
    private void swipe(float x, float y) {
        float dx = x - firstX, dy = y - firstY, d = (float) Math.hypot(dx, dy);
        if (d < swipe) return;
        float ax = Math.abs(dx), ay = Math.abs(dy);
        boolean horizontal = dirX != 0 ? ay < ax * 1.4f : dirY != 0 ? ax > ay * 1.4f : ax > ay;
        setDirection(horizontal ? (dx < 0 ? -1 : 1) : 0, horizontal ? 0 : dy < 0 ? -1 : 1);
        float max = swipe * 1.5f;
        if (d > max) { firstX = x - dx / d * max; firstY = y - dy / d * max; }
    }

    private void setDirection(int dx, int dy) {
        if (dx == dirX && dy == dirY) return;
        dirX = dx; dirY = dy;
        sink.direction(dx, dy);
    }

    void up(int id, long t) {
        if (id == main) { main = -1; sink.release(); }
        if (id != first && id != second) return;
        if (id == first) {
            boolean tapped = tap && t - firstAt <= TAP;
            first = -1; tap = false;
            setDirection(0, 0);
            if (held) { held = false; sink.button(0, false); }
            else if (tapped && mode == TRACKPAD) click(0);
            else if (tapped && mode == GESTURES) sink.confirm();
            if (tapped) lastTap = t;
        } else second = -1;
        if (first < 0 && second < 0 && pair) {
            pair = false;
            if (t - secondAt > TAP) return;
            if (mode == GESTURES) sink.cancel(); else click(1);
        }
    }

    private void click(int button) { sink.button(button, true); sink.button(button, false); }

    /** The finger disappeared without an UP: release what it held, no tap. */
    void lost(int id) { tap = pair = false; up(id, 0); }

    /** Releases everything held. */
    void cancel() {
        first = second = -1; tap = pair = false;
        if (main >= 0) { main = -1; sink.release(); }
        if (held) { held = false; sink.button(0, false); }
        setDirection(0, 0);
    }
}
