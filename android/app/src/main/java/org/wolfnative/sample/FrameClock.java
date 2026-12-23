package org.wolfnative.sample;

/** Fixed 60 Hz simulation on a display of any refresh rate. Timestamp the vsync, not the callback.
 * Balance is in nanoseconds times 60, with a half-step bias to round to the nearest tick. */
final class FrameClock {
    private static final long SECOND = 1_000_000_000L;
    private long last = -1, balance;
    void reset() { last = -1; balance = 0; }
    int advance(long vsync, int multiplier) {
        if (last < 0) { last = vsync; return 0; }
        if (vsync <= last) return 0;
        long elapsed = Math.min(100_000_000L, vsync - last);
        last = vsync;
        balance += elapsed * 60 * Math.min(8, Math.max(1, multiplier));
        int steps = (int)((balance + SECOND/2) / SECOND);
        balance -= steps * SECOND;
        return steps;
    }
}
