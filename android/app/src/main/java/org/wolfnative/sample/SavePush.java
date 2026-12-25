package org.wolfnative.sample;

import java.io.File;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Takes the saves of the game being played to its folder on a thread of its own, a moment after they change. */
final class SavePush {
    interface Work { SaveLink.Result run() throws Exception; }

    /** A game can write its System.sav many times in a row. */
    static final long DELAY = 1500;

    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "WolfriumSavePush");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean waiting = new AtomicBoolean();
    private final Work work;
    private final Consumer<String> log;
    private final long delay;

    SavePush(Work work, Consumer<String> log, long delay) { this.work = work; this.log = log; this.delay = delay; }

    /** Null when the game is not linked to a folder. */
    static SavePush of(android.content.Context c, File game, Consumer<String> log) {
        Set<String> opened = SaveLink.opened(game);
        SafSaves folder = SafSaves.of(c, game);
        return folder == null ? null : new SavePush(() -> folder.link(game).push(opened), log, DELAY);
    }

    void changed() {
        if (waiting.compareAndSet(false, true)) try { worker.schedule(this::run, delay, TimeUnit.MILLISECONDS); }
        catch (RejectedExecutionException closed) { waiting.set(false); }
    }

    /** The game leaves the screen: Android may end the app soon. */
    void now() { try { worker.execute(this::run); } catch (RejectedExecutionException closed) { } }

    void close() { worker.shutdown(); } // what is waiting still runs

    /** What fails is tried again with the next change, or when the game is opened again. */
    private void run() {
        waiting.set(false);
        try {
            String done = work.run().toString();
            if (!done.isEmpty()) log.accept("SAVE FOLDER " + done);
        } catch (Throwable e) { log.accept("SAVE FOLDER FAILED " + e); }
    }
}
