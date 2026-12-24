package org.wolfnative.sample;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Notices when the main thread stops answering and writes where it is to the log, from a thread of its own: a frozen
 * app is closed by Android or by the player, and nothing kept in memory would survive. It also puts the latest steps on
 * the disk every few seconds, for the same reason.
 */
final class FreezeWatch {
    static final int LIMIT = 2500, SAMPLES = 12, ALL_SAMPLES = 40, LOOK = 500, SAVE = 3000;

    private final GameLog log;
    private final Consumer<Runnable> main;
    private final Supplier<String> where;
    private volatile int answered;
    private int asked, samples, allSamples;
    private long askedAt, next, savedAt;
    private Thread thread;

    /** main: runs something on the main thread. where: what it is doing, called from the watching thread. */
    FreezeWatch(GameLog log, Consumer<Runnable> main, Supplier<String> where) { this.log = log; this.main = main; this.where = where; }

    static FreezeWatch of(GameLog log, Supplier<String> where) {
        Handler handler = new Handler(Looper.getMainLooper()); // its own: the game clears the messages of its handler
        return new FreezeWatch(log, handler::post, where);
    }

    /** One look, every LOOK ms. The first samples are close together, to tell a loop from a slow step. */
    synchronized void look(long now) {
        if (now - savedAt >= SAVE) { savedAt = now; log.save(); }
        if (answered == asked) {
            if (samples > 0) log.error("The game answers again after " + (now - askedAt) + " ms", null, null);
            samples = 0;
            askedAt = next = now;
            int question = ++asked;
            main.accept(() -> answered = question);
            return;
        }
        long late = now - askedAt;
        if (late < LIMIT || samples >= SAMPLES || allSamples >= ALL_SAMPLES || now < next) return; // the first ones say enough: the file has a limit
        allSamples++;
        next = now + (++samples < 5 ? 1000 : 10000);
        String place;
        try { place = where.get(); } catch (Throwable e) { place = "? " + e; } // read while it may be changing
        log.error("The game has not answered for " + late + " ms", place, null);
    }

    synchronized void start() {
        if (thread != null) return;
        answered = asked;
        samples = 0;
        Thread t = new Thread(() -> {
            try { while (!Thread.currentThread().isInterrupted()) { look(SystemClock.uptimeMillis()); Thread.sleep(LOOK); } }
            catch (InterruptedException stopped) { }
        }, "WolfriumWatch");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    /** In the background Android may hold the whole app still, which is not a freeze. */
    synchronized void stop() {
        if (thread == null) return;
        thread.interrupt();
        thread = null;
    }

    /** Where a thread is, as a Java stack. */
    static String stack(Thread thread) {
        StringBuilder s = new StringBuilder("Thread ").append(thread.getName()).append(' ').append(thread.getState()).append('\n');
        int n = 0;
        for (StackTraceElement e : thread.getStackTrace()) { if (++n > 60) { s.append("    …\n"); break; } s.append("    at ").append(e).append('\n'); }
        return s.toString();
    }
}
