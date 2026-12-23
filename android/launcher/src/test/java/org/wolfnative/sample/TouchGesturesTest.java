package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class TouchGesturesTest {
    private final List<String> log = new ArrayList<>();
    private final TouchGestures touch = new TouchGestures(new TouchGestures.Sink() {
        public void press(float x, float y) { log.add("press " + (int) x + " " + (int) y); }
        public void drag(float x, float y) { log.add("drag " + (int) x + " " + (int) y); }
        public void release() { log.add("release"); }
        public void move(float dx, float dy) { log.add("move " + (int) dx + " " + (int) dy); }
        public void button(int button, boolean down) { log.add((down ? "+" : "-") + button); }
        public void confirm() { log.add("confirm"); }
        public void cancel() { log.add("cancel"); }
        public void direction(int dx, int dy) { log.add("dir " + dx + " " + dy); }
    }, 1);

    private void expect(String events) { assertEquals(events, String.join(", ", log)); log.clear(); }

    @Test public void directIsTheMouseWithOneFinger() {
        touch.down(0, 100, 50, 0);
        expect("press 100 50");
        touch.move(0, 101, 50); touch.move(0, 200, 60);
        expect("drag 101 50, drag 200 60");
        touch.up(0, 5000);
        expect("release");
    }

    @Test public void directTwoFingerTapIsARightClick() {
        touch.down(0, 100, 50, 0); touch.down(1, 200, 50, 60); touch.up(0, 150); touch.up(1, 160);
        expect("press 100 50, release, +1, -1");
    }

    @Test public void directLaterFingerTakesOver() {
        touch.down(0, 100, 50, 0); touch.down(1, 200, 60, 1000); touch.up(0, 1100); touch.up(1, 1150);
        expect("press 100 50, press 200 60, release");
    }

    @Test public void directSlowOrMovedPairIsNoRightClick() {
        touch.down(0, 100, 50, 0); touch.down(1, 200, 50, 60); touch.up(1, 900); touch.up(0, 910);
        expect("press 100 50, release");
        touch.down(0, 100, 50, 2000); touch.down(1, 200, 50, 2060); touch.move(1, 240, 50); touch.up(1, 2100); touch.up(0, 2110);
        expect("press 100 50, release");
    }

    @Test public void trackpadMovesTheCursorAndClicks() {
        touch.setMode(TouchGestures.TRACKPAD);
        touch.down(0, 100, 100, 0); touch.move(0, 103, 100);
        expect("");
        touch.move(0, 120, 100); touch.move(0, 125, 90); touch.up(0, 200);
        expect("move 20 0, move 5 -10");
        touch.down(0, 100, 100, 1000); touch.up(0, 1100);
        expect("+0, -0");
        touch.down(0, 100, 100, 2000); touch.down(1, 150, 100, 2050); touch.up(1, 2150); touch.up(0, 2160);
        expect("+1, -1");
        touch.down(0, 100, 100, 3000); touch.up(0, 3900);
        expect("");
    }

    @Test public void trackpadTapThenDragHoldsTheButton() {
        touch.setMode(TouchGestures.TRACKPAD);
        touch.down(0, 100, 100, 0); touch.up(0, 80);
        touch.down(0, 100, 100, 200); touch.move(0, 150, 100);
        expect("+0, -0, +0, move 50 0");
        touch.up(0, 900);
        expect("-0");
        touch.down(0, 100, 100, 1000); // after a drag, not after a tap
        expect("");
    }

    @Test public void gesturesTapSwipeAndCancel() {
        touch.setMode(TouchGestures.GESTURES);
        touch.down(0, 100, 100, 0); touch.up(0, 100);
        expect("confirm");
        touch.down(0, 100, 100, 1000); touch.down(1, 200, 100, 1040); touch.up(0, 1100); touch.up(1, 1120);
        expect("cancel");
        touch.down(0, 100, 100, 2000); touch.move(0, 140, 105); touch.move(0, 300, 105);
        expect("dir 1 0");
        touch.move(0, 230, 105); // turning back needs only a short swipe
        expect("dir -1 0");
        touch.move(0, 230, 200);
        expect("dir 0 1");
        touch.up(0, 9000);
        expect("dir 0 0");
    }

    @Test public void offDoesNothing() {
        touch.setMode(TouchGestures.OFF);
        touch.down(0, 100, 100, 0); touch.move(0, 200, 100); touch.down(1, 5, 5, 10); touch.up(1, 20); touch.up(0, 30);
        expect("");
    }

    @Test public void cancelAndLostFingersReleaseEverything() {
        touch.down(0, 1, 1, 0); touch.cancel(); touch.up(0, 10);
        expect("press 1 1, release");
        touch.down(0, 1, 1, 100); touch.lost(0);
        expect("press 1 1, release");
        touch.setMode(TouchGestures.GESTURES);
        touch.down(0, 0, 0, 200); touch.move(0, 0, -50); touch.cancel();
        expect("dir 0 -1, dir 0 0");
        touch.setMode(TouchGestures.TRACKPAD);
        touch.down(0, 0, 0, 1000); touch.up(0, 1010); touch.down(0, 0, 0, 1100); touch.cancel();
        expect("+0, -0, +0, -0");
    }

    @Test public void unknownModeIsDirect() {
        assertEquals(TouchGestures.DIRECT, TouchGestures.mode("nonsense"));
        for (String name : TouchGestures.NAMES) assertEquals(name, TouchGestures.NAMES[TouchGestures.mode(name)]);
    }
}
