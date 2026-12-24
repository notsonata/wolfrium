package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FreezeWatchTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final ArrayDeque<Runnable> main = new ArrayDeque<>();
    private File file;
    private GameLog log;

    @Before public void log() { file = new File(temp.getRoot(), "log.txt"); log = new GameLog(file); }

    private String text() throws Exception { return file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : ""; }
    private static int count(String text, String part) { return text.split(java.util.regex.Pattern.quote(part), -1).length - 1; }

    @Test public void aFrozenGameIsWrittenWhileItIsFrozen() throws Exception {
        FreezeWatch watch = new FreezeWatch(log, main::add, () -> "in the endless event");
        for (long t = 10000; t <= 200000; t += FreezeWatch.LOOK) watch.look(t);
        assertTrue(text(), text().contains("in the endless event"));
        assertEquals(FreezeWatch.SAMPLES, count(text(), "has not answered"));
        while (!main.isEmpty()) main.poll().run();
        watch.look(201000);
        assertEquals(1, count(text(), "answers again"));
    }

    @Test public void aGameThatAnswersIsNotReported() throws Exception {
        FreezeWatch watch = new FreezeWatch(log, main::add, () -> "?");
        for (long t = 10000; t <= 100000; t += FreezeWatch.LOOK) {
            watch.look(t);
            if (t % 2000 == 0) while (!main.isEmpty()) main.poll().run();
        }
        assertFalse(text(), text().contains("answer"));
    }

    @Test public void aFailureWhileLookingDoesNotEndTheWatch() throws Exception {
        FreezeWatch watch = new FreezeWatch(log, main::add, () -> { throw new java.util.ConcurrentModificationException(); });
        for (long t = 10000; t <= 15000; t += FreezeWatch.LOOK) watch.look(t);
        assertTrue(text(), count(text(), "has not answered") > 1);
    }

    @Test public void stepsReachTheDiskWithoutAnError() throws Exception {
        FreezeWatch watch = new FreezeWatch(log, Runnable::run, () -> "?");
        log.about("GAME test");
        log.step("MAP 1");
        watch.look(10000);
        log.step("MAP 2");
        watch.look(10500);
        assertFalse(text(), text().contains("MAP 2"));
        watch.look(10000 + FreezeWatch.SAVE);
        assertTrue(text(), text().contains("MAP 1") && text().contains("MAP 2"));
        assertEquals("the game's details once", 1, count(text(), "GAME test"));
    }

    @Test public void theThreadWatchesUntilItIsStopped() throws Exception {
        CountDownLatch seen = new CountDownLatch(1);
        FreezeWatch watch = new FreezeWatch(log, r -> { seen.countDown(); r.run(); }, () -> "?");
        watch.start();
        assertTrue(seen.await(5, java.util.concurrent.TimeUnit.SECONDS));
        watch.stop();
        watch.start(); // the game comes back to the front
        watch.stop();
    }

    @Test public void onlyOurThreadsAreKeptFromAndroidsReport() throws Exception {
        String trace = "Subject: Input dispatching timed out\n\nDALVIK THREADS (30):\n\"main\" prio=5 tid=1 Runnable\n  at org.wolfnative.sample.Interpreter.run(Interpreter.java:1)\n\n"
            + "\"Binder:1\" prio=5\n  at other.Code\n\n\"WolfriumLoad\" prio=5\n  at our.Code\n\n";
        String kept = GameLog.ourThreads(new ByteArrayInputStream(trace.getBytes(StandardCharsets.UTF_8)));
        assertTrue(kept, kept.contains("Input dispatching") && kept.contains("Interpreter.run") && kept.contains("our.Code"));
        assertFalse(kept, kept.contains("other.Code"));
    }
}
