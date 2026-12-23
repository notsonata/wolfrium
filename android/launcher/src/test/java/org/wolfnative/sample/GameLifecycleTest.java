package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** What must not survive a new or loaded game, and events of a map the hero left. */
public class GameLifecycleTest {
    @Test public void anotherGameEnablesTheInputAgain() {
        Input in = new Input();
        assertTrue(in.toggle(0x02FF, 0)); // every basic key: movement and input off
        assertTrue(in.toggle(0x10000103, 0)); // keyboard, mouse and pad off
        assertTrue(in.toggle(0x10000100, 130)); // one key off
        in.automatic(Input.OK, 0); in.press(Input.OK);
        in.reset();
        assertEquals(0, in.disabled(1));
        assertTrue(in.movementAllowed(Input.LEFT));
        assertFalse(in.keyboardOff || in.mouseOff || in.padOff);
        assertTrue(in.keysOff.isEmpty());
        in.release(Input.OK); in.frame(1);
        assertEquals("a press or automatic key of the previous game", 0, in.now);
        in.press(Input.OK); in.frame(2);
        assertEquals(Input.OK, in.now);
    }

    @Test public void anotherGameResetsTheHero() {
        MainActivity.Actor hero = new MainActivity.Actor(-2);
        hero.option(8, true); hero.option(4, true); // slip through, fixed direction
        hero.height = 16; hero.moveFrequency = 5; hero.nextRoute = 500; hero.forced = new JSONArray();
        hero.jump.start(0, 0, 8);
        hero.resetGame();
        assertEquals(2, hero.flags());
        assertEquals(0, hero.elevation(16));
        assertEquals(-1, hero.moveFrequency);
        assertEquals(0, hero.nextRoute);
        assertFalse(hero.jump.active());
        assertNull(hero.forced);
    }

    private static MainActivity.Actor parallel(int id, int command) throws Exception {
        MainActivity.Actor a = new MainActivity.Actor(id);
        a.event = new JSONObject().put("name", "ev" + id);
        JSONArray commands = new JSONArray().put(new JSONObject().put("code", command).put("indent", 0)
            .put("args", new JSONArray().put(1)).put("strings", new JSONArray()));
        a.page = new JSONObject().put("trigger", 2).put("commands", commands);
        return a;
    }

    @Test public void eventsOfTheMapLeftDoNotRunOnTheNewOne() throws Exception {
        MainActivity a = SaveTest.engine();
        a.map = new JSONObject().put("file", "Old");
        List<Integer> ran = new ArrayList<>();
        Map<Integer, MainActivity.Actor> next = new HashMap<>();
        for (int id = 1; id <= 3; id++) { a.actors.put(id, parallel(id, 180)); next.put(id, parallel(id, 180)); }
        MainActivity left = new MainActivity() {
            @Override void runInterpreter(Interpreter in) {
                ran.add(in.stack.peek().ctx.eventId);
                if (ran.size() == 2) { actors.clear(); parallelMap.clear(); actors.putAll(next); } // as loadMap in event 2
            }
        };
        left.config = a.config; left.memory = a.memory; left.map = a.map; left.actors.putAll(a.actors);
        left.runParallelMap();
        assertEquals("[1, 2]", ran.toString());
        assertTrue("interpreters of the old map under the new one's ids", left.parallelMap.isEmpty());
    }

    private static TouchPad pad(Map<String, String> stored) {
        return new TouchPad(new MainActivity(), 1, new TouchPad.Store() {
            public String get(String key, String fallback) { return stored.getOrDefault(key, fallback); }
            public void put(String key, String value) { stored.put(key, value); }
        });
    }

    @Test public void restartReleasesToggledButtons() {
        MainActivity a = new MainActivity();
        a.pad = pad(new HashMap<>());
        a.pad.addButton("ok");
        PadButtons.Button ok = a.pad.buttons.custom.get(0);
        a.pad.buttons.nextMode(ok); // toggle
        a.pad.buttons.press(ok, 0); a.pad.buttons.release(ok);
        assertTrue(a.pad.confirmHeld());
        try { a.restart(); } catch (RuntimeException noGame) { }
        assertFalse("Confirm stays held on the title screen", a.pad.confirmHeld());
    }

    @Test public void sharedButtonsAreForGamesWithoutTheirOwn() {
        Map<String, String> stored = new HashMap<>();
        TouchPad one = pad(stored);
        one.setGame("one"); one.addButton("ok"); one.finishEditing(); one.shareButtons();
        TouchPad two = pad(stored);
        two.setGame("two");
        assertEquals("ok", two.buttons.custom.get(0).action);
        two.finishEditing();
        assertFalse("nothing of its own was changed", stored.containsKey("game.two.buttons"));
        two.buttons.remove(two.buttons.custom.get(0)); two.finishEditing();
        two.setGame("two");
        assertTrue("its own empty layout", two.buttons.custom.isEmpty());
        one.setGame("one");
        assertEquals(1, one.buttons.custom.size());
    }

    @Test public void theButtonPanelOffersEveryActionAndKeyOnce() throws Exception {
        JSONObject spec = PadSheets.picker(new java.util.HashSet<>(java.util.Arrays.asList("ok", "key:130")), 2, new HashMap<>(), true, "mando");
        assertEquals("nothing hidden to open on", "actions", spec.getString("tab"));
        List<String> ids = new ArrayList<>(), on = new ArrayList<>();
        collect(spec.getJSONArray("actions"), ids, on);
        assertEquals(java.util.Arrays.asList(PadButtons.ACTIONS), ids);
        collect(spec.getJSONArray("keyboard"), ids, on);
        for (String id : ids) assertTrue(id, PadButtons.known(id));
        assertEquals(PadButtons.ACTIONS.length + WolfKeys.named().size(), ids.size());
        assertEquals(ids.size(), new java.util.HashSet<>(ids).size());
        assertEquals("[ok, key:130]", on.toString());
    }
    /** The buttons inside groups and rows. */
    private static void collect(JSONArray list, List<String> ids, List<String> on) throws Exception {
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) collect(list.getJSONArray(i), ids, on);
            else if (!o.has("id")) collect(o.getJSONArray(o.has("rows") ? "rows" : "items"), ids, on);
            else { ids.add(o.getString("id")); if (o.getBoolean("on")) on.add(o.getString("id")); }
        }
    }

    @Test public void backKeepsTheEditedPad() {
        Map<String, String> stored = new HashMap<>();
        TouchPad pad = new TouchPad(new MainActivity(), 1, new TouchPad.Store() {
            public String get(String key, String fallback) { return fallback; }
            public void put(String key, String value) { stored.put(key, value); }
        });
        pad.startEditing();
        pad.finishEditing();
        assertFalse(pad.editing());
        assertFalse("the layout is saved", stored.isEmpty());
    }

    /**
     * Changelog of the official 3.396 editor: "Sys119: basic screen magnification. 2 when 320x240 is shown doubled, otherwise 1".
     * The WOLF 3 base system multiplies its \\ax columns by it: with 1, "HP" and "60/60" overlapped in 320x240 games.
     */
    @Test public void screenMagnificationOfWolf3() throws Exception {
        MainActivity a = new MainActivity();
        a.config = new org.json.JSONObject().put("formatFamily", "wolf3");
        a.SW = 320; a.SH = 240;
        assertEquals(2, (int) a.system(119));
        a.SW = 1280; a.SH = 720;
        assertEquals(1, (int) a.system(119));
        a.config.put("formatFamily", "wolf2");
        assertEquals(-1, (int) a.system(119));
    }
}
