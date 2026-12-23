package org.wolfnative.sample;

import static org.junit.Assert.*;

import org.junit.Test;

public class InputMouseTest {
    /** 123 mouse flags: bits 4-6 the buttons asked for, high half the mode (2 pressed, 3 released, 4 frames held). */
    private static final int LEFT = 0x10, RIGHT = 0x20, MIDDLE = 0x40, ALL = 0x70;
    private final Input input = new Input();
    private long frame;
    private void frame() { input.frame(++frame); }

    @Test public void eachButtonHasItsResult() {
        int[] results = {20, 21, 22}, flags = {LEFT, RIGHT, MIDDLE};
        for (int b = 0; b < 3; b++) {
            input.mousePress(b); frame(); frame();
            assertEquals(results[b], input.readMouse(ALL));
            assertEquals(results[b], input.readMouse(flags[b]));
            assertEquals(0, input.readMouse(ALL & ~flags[b]));
            assertEquals(2, input.readMouse(4 << 16 | flags[b]));
            assertEquals(1, input.mouseButton(b));
            input.mouseRelease(b); frame();
            assertEquals(0, input.readMouse(ALL));
            assertEquals(results[b], input.readMouse(3 << 16 | flags[b]));
            assertEquals(0, input.mouseButton(b));
        }
    }

    @Test public void shortClickCountsOnce() {
        for (int b = 0; b < 3; b++) {
            input.mousePress(b); input.mouseRelease(b);
            frame();
            assertEquals(20 + b, input.readMouse(2 << 16 | ALL));
            assertEquals(2, input.mouseButton(b));
            frame();
            assertEquals(0, input.readMouse(ALL));
        }
    }

    @Test public void disabledMouseBlocksEveryButton() {
        input.toggle(0x10000101, 0);
        assertTrue(input.mouseOff);
        for (int b = 0; b < 3; b++) input.mousePress(b);
        frame();
        assertEquals(0, input.readMouse(ALL));
        for (int b = 0; b < 3; b++) assertEquals(0, input.mouseButton(b));
        input.automatic(0x20000002, 0); // the game's own automatic click still counts
        frame();
        assertEquals(21, input.readMouse(ALL));
    }

    @Test public void gamepadStickAndHat() {
        GamepadAxes axes = new GamepadAxes();
        assertFalse(axes.update(0, 0, 0.3f, 0.1f));
        assertTrue(axes.update(0, 0, 0.9f, 0.1f));
        assertEquals(1, axes.dx);
        assertFalse("release well inside the dead zone", axes.update(0, 0, 0.4f, 0));
        assertTrue(axes.update(0, -1, 0.4f, 0));
        assertEquals(0, axes.dx); assertEquals(-1, axes.dy);
        assertTrue(axes.update(0, 0, 0, 0));
        assertEquals(0, axes.dy);
    }
}
