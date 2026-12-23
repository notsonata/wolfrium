package org.wolfnative.sample;

/** Direction of a hardware gamepad's analog stick or HAT (D-pad reported as axes), one axis at a time like the touch pad. */
final class GamepadAxes {
    int dx, dy;

    void reset() { dx = dy = 0; }

    /** New axis values (-1..1); true when the direction changed. The HAT wins over the stick. */
    boolean update(float hatX, float hatY, float stickX, float stickY) {
        boolean hat = Math.abs(hatX) > 0.5f || Math.abs(hatY) > 0.5f, held = dx != 0 || dy != 0;
        float x = hat ? hatX : stickX, y = hat ? hatY : stickY, ax = Math.abs(x), ay = Math.abs(y);
        int nx = 0, ny = 0;
        if (Math.hypot(x, y) >= (held ? 0.35f : 0.5f)) {
            boolean horizontal = dx != 0 ? ay < ax * 1.4f : dy != 0 ? ax > ay * 1.4f : ax > ay;
            if (horizontal) nx = x < 0 ? -1 : 1; else ny = y < 0 ? -1 : 1;
        }
        boolean changed = nx != dx || ny != dy;
        dx = nx; dy = ny;
        return changed;
    }
}
