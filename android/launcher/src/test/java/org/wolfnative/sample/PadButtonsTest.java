package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class PadButtonsTest {
    private final List<String> log = new ArrayList<>();
    private final PadButtons pad = new PadButtons((a, down) -> log.add((down ? "+" : "-") + a));

    private void frames(int n) { for (int i = 0; i < n; i++) pad.frame(); }

    @Test public void savesAndLoads() {
        PadButtons.Button a = pad.add("ok"), b = pad.add("key:130");
        a.x = 0.25f; a.y = 0.5f; a.size = 1.5f; a.mode = PadButtons.TURBO;
        b.mode = PadButtons.TOGGLE;
        PadButtons.Button moved = pad.key(131);
        moved.x = 0.3f; moved.y = 0.4f; moved.size = 2;
        pad.key(132).visible = false;

        PadButtons copy = new PadButtons((x, d) -> { });
        copy.load(pad.saveCustom(), pad.saveKeys());
        assertEquals(pad.saveCustom(), copy.saveCustom());
        assertEquals(pad.saveKeys(), copy.saveKeys());
        assertEquals("ok", copy.custom.get(0).action);
        assertEquals(0.25f, copy.custom.get(0).x, 0);
        assertEquals(1.5f, copy.custom.get(0).size, 0);
        assertEquals(PadButtons.TURBO, copy.custom.get(0).mode);
        assertTrue(copy.keys.get(131).placed() && copy.keys.get(131).visible);
        assertFalse("a key only hidden keeps its automatic place", copy.keys.get(132).placed());
        assertFalse(copy.keys.get(132).visible);
    }

    @Test public void skipsMalformedEntries() {
        pad.load("ok,0.5,0.5,1,0;;,,,,;bad,0.5,0.5,1,0;ok,x,0.5,1,0;ok,NaN,0.5,1,0;ok,0.5,Infinity,1,0;ok,0.5;key:,1,1,1,0;key:9999,0,0,1,0;"
            + "key:130,-3,7,99,8;menu,0.5,0.5,1,1", "130,0.5,0.5,1,1;abc,0,0,1,1;131,NaN,0,1,1;132;999,0,0,1,1;133,-1,-1,1,0");
        assertEquals("ok,0.5,0.5,1.0,0;key:130,0.0,1.0,2.5,0;menu,0.5,0.5,1.0,0;", pad.saveCustom());
        assertEquals("[130, 133]", pad.keys.keySet().toString());
        pad.load(null, null);
        assertTrue(pad.custom.isEmpty() && pad.keys.isEmpty());
    }

    @Test public void limitsTheNumberOfButtons() {
        for (int i = 0; i < PadButtons.LIMIT; i++) assertNotNull(pad.add("ok"));
        assertNull(pad.add("ok"));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 100; i++) many.append("ok,0.5,0.5,1,0;");
        pad.load(many.toString(), "");
        assertEquals(PadButtons.LIMIT, pad.custom.size());
        assertNull(new PadButtons((a, d) -> { }).add("__dismiss"));
    }

    @Test public void holdFollowsTheFinger() {
        PadButtons.Button b = pad.add("key:130");
        pad.press(b, 3);
        frames(20);
        assertTrue(pad.isOn("key:130"));
        pad.release(b);
        assertEquals(Arrays.asList("+key:130", "-key:130"), log);
    }

    @Test public void toggleStaysUntilTheSecondPressOrReset() {
        PadButtons.Button b = pad.add("ok");
        b.mode = PadButtons.TOGGLE;
        pad.press(b, 0); pad.release(b); pad.releaseAll(false);
        assertTrue(pad.isOn("ok"));
        pad.press(b, 0); pad.release(b);
        assertFalse(pad.isOn("ok"));
        pad.press(b, 0); pad.release(b); pad.reset();
        assertFalse(pad.isOn("ok"));
        assertEquals(Arrays.asList("+ok", "-ok", "+ok", "-ok"), log);
    }

    @Test public void turboRepeatsAboutEightTimesASecond() {
        PadButtons.Button b = pad.add("cancel");
        b.mode = PadButtons.TURBO;
        pad.press(b, 0);
        frames(59);
        long presses = log.stream().filter("+cancel"::equals).count();
        assertTrue("presses " + presses, presses >= 7 && presses <= 9);
        pad.reset();
        assertFalse(pad.isOn("cancel"));
        int size = log.size();
        assertEquals("-cancel", log.get(size - 1));
        frames(60);
        assertEquals("nothing after the release", size, log.size());
    }

    @Test public void turboStopsWhenItsPressOpensAScreen() {
        PadButtons[] self = new PadButtons[1];
        int[] downs = {0};
        self[0] = new PadButtons((a, down) -> { if (down && ++downs[0] == 2) self[0].reset(); });
        PadButtons.Button b = self[0].add("ok");
        b.mode = PadButtons.TURBO;
        self[0].press(b, 0);
        for (int i = 0; i < 60; i++) self[0].frame();
        assertEquals(2, downs[0]);
        assertFalse(b.on);
    }

    @Test public void twoButtonsOfOneActionReleaseTogether() {
        PadButtons.Button a = pad.add("ok"), b = pad.add("ok");
        pad.press(a, 0); pad.press(b, 1); pad.release(a);
        assertFalse(log.contains("-ok"));
        pad.remove(b);
        assertEquals("-ok", log.get(log.size() - 1));
    }

    @Test public void gameIdFallsBack() {
        assertEquals("Yukino", PadButtons.gameId("Yukino", "app"));
        assertEquals("app", PadButtons.gameId(null, "app"));
        assertEquals("app", PadButtons.gameId(" ", "app"));
    }
}
