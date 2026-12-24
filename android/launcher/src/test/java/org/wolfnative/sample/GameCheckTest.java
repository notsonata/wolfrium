package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** "Check game" on made-up games: what it lists, what it must not list, and that it touches nothing. */
public class GameCheckTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private static JSONObject command(int code, int[] args, String... strings) throws Exception {
        return command(code, 0, args, strings);
    }

    private static JSONObject command(int code, int depth, int[] args, String... strings) throws Exception {
        JSONArray a = new JSONArray();
        for (int arg : args) a.put(arg);
        return new JSONObject().put("code", code).put("depth", depth).put("args", a).put("strings", new JSONArray(Arrays.asList(strings)));
    }

    private static int[] ints(int... values) { return values; }

    private static JSONArray list(JSONObject... commands) { return new JSONArray(Arrays.asList(commands)); }

    private static JSONObject common(int id, String name, JSONObject... commands) throws Exception {
        return new JSONObject().put("id", id).put("name", name).put("commands", list(commands));
    }

    private static JSONObject event(int id, String name, JSONObject... commands) throws Exception {
        return new JSONObject().put("id", id).put("name", name).put("pages", new JSONArray().put(new JSONObject().put("commands", list(commands))));
    }

    /** Database types: none for the user and variable ones; the system one has the map list and the BGM, BGS and SE lists. */
    private static String systemDb() throws Exception {
        JSONArray types = new JSONArray();
        String[][] rows = {{"MapData/a.mps", "MapData/gone.mps"}, {"BGM/theme.ogg", "BGM/lost.ogg"}, {}, {}};
        for (String[] names : rows) {
            JSONArray data = new JSONArray();
            for (String name : names) data.put(new JSONArray().put(name));
            types.put(new JSONObject().put("name", "").put("fields", new JSONArray().put("file")).put("properties", new JSONArray().put(2000)).put("rows", data));
        }
        return new JSONObject().put("types", types).toString();
    }

    private static void put(File file, String text) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    /** A converted game on disk: one map "a" with the given events. */
    private GameCheck.Game game(JSONArray commons, JSONObject... events) throws Exception {
        File dir = temp.newFolder();
        put(new File(dir, "json/maps/a.mps.json"), new JSONObject().put("events", new JSONArray(Arrays.asList(events))).toString());
        GameCheck.Game g = new GameCheck.Game();
        g.dir = dir;
        g.config = new JSONObject().put("title", "Made up").put("formatFamily", "wolf3").put("engineVersion", 350);
        g.sys115 = 350;
        g.userDb = g.changeableDb = "{\"types\":[]}";
        g.systemDb = systemDb();
        g.commonEvents = commons;
        g.maps = new JSONArray().put(new JSONObject().put("file", "a.mps").put("split", true));
        g.maps.put(new JSONObject().put("file", "broken.mps").put("error", "bad header").put("events", new JSONArray()));
        g.assets = new TreeMap<>();
        for (String path : new String[]{"Data/Picture/Hero.png", "Data/BGM/theme.ogg"}) {
            put(new File(dir, path), "x");
            g.assets.put(path.toLowerCase(), path);
        }
        return g;
    }

    private static String check(GameCheck.Game g) throws Exception {
        boolean ran = new GameCheck(g, "key").run(0);
        String report = new String(Files.readAllBytes(GameLog.checkOf(g.dir).toPath()), StandardCharsets.UTF_8);
        assertTrue(report, ran);
        return report;
    }

    private static String part(String report, String title) {
        int from = report.indexOf("== " + title);
        assertTrue(report, from >= 0);
        int to = report.indexOf("\n== ", from);
        return report.substring(from, to < 0 ? report.length() : to);
    }

    /** A1: both places, with event, page and line, and the check goes on after each. */
    @Test public void unsupportedCommandsAreListedWithTheirPlace() throws Exception {
        String report = check(game(list(common(3, "Menu", command(103, ints()), command(121, ints(1100000, 1, 0, 0x7f000000)), command(9999, ints()))),
                event(7, "Door", command(170, ints()), command(122, ints(3000000, 0x999)), command(121, ints(1)))));
        String cannot = part(report, "CANNOT RUN");
        assertTrue(cannot, cannot.contains("Command 121 · Variable operation not implemented: 0x7f000000"));
        assertTrue(cannot, cannot.contains("Common 3 \"Menu\" · line 1: 121 [1100000,1,0,2130706432]"));
        assertTrue(cannot, cannot.contains("Command 9999 · Command not implemented yet"));
        assertTrue(cannot, cannot.contains("Common 3 \"Menu\" · line 2"));
        assertTrue(cannot, cannot.contains("a.mps · event 7 \"Door\" · page 1 · line 1: 122 [3000000,2457]"));
        assertTrue(cannot, cannot.contains("Command 121 · The command reads more arguments than it has"));
        assertTrue(cannot, cannot.contains("a.mps · event 7 \"Door\" · page 1 · line 2"));
        assertTrue(cannot, cannot.contains("Command 170/179 · Loop without an end"));
        assertTrue(report, part(report, "MISTAKES").contains("Map could not be read (damaged, or not converted by Wolfrium): broken.mps: bad header"));
    }

    /** A2: the host's own rules, with the reason the player gives. */
    @Test public void hostVariantsGiveThePlayersReason() throws Exception {
        JSONObject route = command(201, ints(-2)).put("route", new JSONArray().put(new JSONObject().put("code", 250).put("args", new JSONArray())));
        String report = check(game(list(common(0, "c",
                command(140, ints(0x30)),
                route,
                command(123, ints(1100000, 0x40000)),
                command(122, ints(3000000, 0x40200), "<<NOT_A_CODE>> x"),
                command(122, ints(3000000, 0x40200), "<<NOT_KNOWN\\cself[5]/X=\\cself[6]>>"),
                command(122, ints(3000000, 0x40200), "<<CUT_STRING_\\cself[5]>>x"),
                command(251, ints(0, 0, 0, 0x100, 1100000), "Data/list.csv"),
                command(126, ints(0x7f000000, 0))))));
        String cannot = part(report, "CANNOT RUN");
        assertTrue(cannot, cannot.contains("Special code NOT_KNOWN\n")); // a variable follows, but no code begins like this
        assertFalse(cannot, cannot.contains("CUT_STRING"));
        assertTrue("a count from a variable: " + cannot, cannot.contains("Command 251 · Reading a CSV"));
        AppLanguage.ENGLISH.set(true);
        try {
            for (Reason rule : new Reason[]{() -> MainActivity.requireSound(0x30), () -> MainActivity.requireRoute(route.getJSONArray("route")),
                    () -> MainActivity.requireKey(0x40000), () -> MainActivity.specialParts("<<NOT_A_CODE>> x"), () -> MainActivity.toggleInput(new Input(), 0x7f000000, 0)}) {
                try { rule.run(); fail("expected a reason"); }
                catch (Interpreter.Unsupported e) { assertTrue(cannot, cannot.contains("Command " + e.code + " · " + e.getMessage())); }
            }
        } finally { AppLanguage.ENGLISH.remove(); }
    }
    private interface Reason { void run() throws Exception; }

    /** A3: missing things named literally; nothing for names only known in play, or written in another case. */
    @Test public void onlyLiteralMissingThingsAreTheGamesMistakes() throws Exception {
        String report = check(game(list(common(0, "Known"), common(1, "X_Ending",
                command(212, ints(), "here"),
                command(213, ints(), "here"),
                command(213, ints(), "nowhere"),
                command(213, ints(), "\\cself[5]"),
                command(300, ints(0), "Known"),
                command(300, ints(0), "Ending"),
                command(300, ints(0), "Absent"),
                command(300, ints(0), "Absent \\s[3]"),
                command(210, ints(500001)),
                command(210, ints(500099)),
                command(210, ints(1600000)),
                command(150, ints(0), "picture/hero.PNG"),
                command(150, ints(0), "Picture/none.png"),
                command(150, ints(0), "Picture/\\cself[5].png"),
                command(150, ints(0), "<SQUARE>"),
                command(140, ints(0x0000), ""),
                command(140, ints(SOUND_FILE), "SE/none.wav"),
                command(130, ints(-1, 0, 0, 0)),
                command(130, ints(-1, 0, 0, 1)),
                command(130, ints(-1, 0, 0, 9))))));
        String game = part(report, "MISTAKES");
        for (String expected : new String[]{"label that is not in the event: \"nowhere\"", "by name to a common event that does not exist: \"Absent\"",
                "common event ID that does not exist: 99", "Picture file not in the game: Picture/none.png",
                "map file that is not in the game: MapData/gone.mps", "map number that is not in the map list: 9"})
            assertTrue(expected + "\n" + game, game.contains(expected));
        for (String wrong : new String[]{"\\cself[5]", "\\s[3]", "Known", "\"Ending\"", "hero.PNG", "SQUARE", "theme.ogg", "\"here\"", "a.mps"})
            assertFalse(wrong + "\n" + game, game.substring(game.indexOf('\n')).replaceAll("(?m)^    .*$", "").contains(wrong));
        assertTrue(report, part(report, "CANNOT RUN").startsWith("== CANNOT RUN (to be fixed in Wolfrium): 0 =="));
    }

    /** 140 flags: play (BGM) entry n of the list, or the file named in the command (source 2). */
    private static int entry(int n) { return n << 8; }
    private static final int SOUND_FILE = 0x02000000;

    @Test public void soundListEntriesNeedTheirFile() throws Exception {
        String game = part(check(game(list(common(0, "c",
                command(140, ints(entry(0))),
                command(140, ints(entry(1))),
                command(140, ints(SOUND_FILE), "SE/none.wav"),
                command(140, ints(SOUND_FILE), "bgm/THEME.ogg"))))), "MISTAKES");
        assertTrue(game, game.contains("Sound file not in the game: BGM/lost.ogg (BGM list entry 1)"));
        assertTrue(game, game.contains("Sound file not in the game: SE/none.wav"));
        assertFalse(game, game.contains("BGM/theme.ogg"));
        assertFalse(game, game.contains("not in the game: bgm/THEME.ogg"));
    }

    private static Map<String, String> snapshot(File dir) throws IOException {
        Map<String, String> files = new TreeMap<>();
        try (java.util.stream.Stream<java.nio.file.Path> walk = Files.walk(dir.toPath())) {
            for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) walk::iterator)
                if (Files.isRegularFile(p)) files.put(dir.toPath().relativize(p).toString(), Arrays.toString(Files.readAllBytes(p)));
        }
        return files;
    }

    /** A4: the only file written is check.txt; what was read stays as it was. */
    @Test public void nothingOutsideTheReportChanges() throws Exception {
        GameCheck.Game g = game(list(common(0, "c",
                command(121, ints(2000000, 5, 0, 0)),
                command(122, ints(3000000, 0), "text"),
                command(222, ints(0, 0, 0, 0, 0, 0), "name"),
                command(300, ints(0), "nobody"),
                command(150, ints(0), "Picture/none.png"),
                command(172, ints()))), event(1, "e", command(170, ints()), command(498, ints())));
        put(new File(g.dir, "log.txt"), "the player's log");
        put(new File(g.dir, "Save/SaveData01.sav"), "save");
        Map<String, String> before = snapshot(g.dir);
        String commons = g.commonEvents.toString(), maps = g.maps.toString(), config = g.config.toString();
        check(g);
        Map<String, String> after = snapshot(g.dir);
        assertNotNull(after.remove("check.txt"));
        assertEquals(before, after);
        assertEquals(commons, g.commonEvents.toString());
        assertEquals(maps, g.maps.toString());
        assertEquals(config, g.config.toString());
        assertNull("the report's language is the check thread's only", AppLanguage.ENGLISH.get());
    }

    /** A5: a string that grows each time, and huge counts, stay small. */
    @Test(timeout = 60_000) public void growingStringsAndHugeCountsAreBounded() throws Exception {
        JSONObject[] commands = new JSONObject[2004];
        for (int i = 0; i < 2000; i++) commands[i] = command(122, ints(3000000, 0x100), "\\s[0]\\s[0]xxxxxxxxxx");
        commands[2000] = command(121, ints(2000000, 1, 0, 0x10000, 2_000_000_000));
        commands[2001] = command(122, ints(3000000, 0x40400, 3000000), "(a+)+$", "");
        commands[2002] = command(112, ints(1, 0x60000000 | 3000000), "(a+)+$");
        commands[2003] = command(257, ints(0, 900000, 0, 0x300, 2_000_000));
        String report = check(game(list(common(0, "c", commands))));
        assertTrue(report, report.contains("checked: 2004 commands"));
    }

    /** A5: it runs on a low-priority thread of its own and stops at once, leaving the report as it was. */
    @Test(timeout = 30_000) public void stoppingLeavesNoTrace() throws Exception {
        GameCheck.Game g = game(list(common(0, "c", command(103, ints()))));
        GameCheck stopped = new GameCheck(g, "key");
        stopped.stop();
        assertFalse(stopped.run(0));
        assertFalse(GameLog.checkOf(g.dir).exists());
        GameCheck later = new GameCheck(g, "key");
        later.start(60_000, () -> { throw new AssertionError("a stopped check has no result"); });
        assertTrue(later.running());
        later.stop();
        while (later.running()) Thread.sleep(5);
        assertFalse(GameLog.checkOf(g.dir).exists());
    }

    /** A6: when an opening starts a check. */
    @Test public void opensCheckOnlyWhenSomethingChangedAndNotAfterTwoUnfinishedTries() throws Exception {
        GameCheck.Game g = game(list());
        assertTrue(GameCheck.wanted(GameCheck.Status.of(g.dir), "key"));
        check(g);
        GameCheck.Status done = GameCheck.Status.of(g.dir);
        assertTrue(done.done());
        assertEquals(1, done.problems()); // the broken map
        assertFalse(GameCheck.wanted(done, "key"));
        assertTrue(GameCheck.wanted(done, "other"));
        for (int tries = 1; tries <= 2; tries++) {
            put(GameLog.checkOf(g.dir), "Wolfrium game check\nstate: unfinished\nkey: key\ntries: " + tries + "\nproblems: 0 0\n\n");
            assertEquals(tries < 2, GameCheck.wanted(GameCheck.Status.of(g.dir), "key"));
        }
        assertTrue(GameCheck.wanted(GameCheck.Status.of(g.dir), "other"));
        check(g); // the button still works
        assertEquals(3, GameCheck.Status.of(g.dir).tries);

        File plugin = new File(g.dir, "plugins/p");
        put(new File(plugin, "plugin.json"), "{}");
        String key = GameCheck.key(1, g.dir, Collections.emptyList());
        assertEquals(key, GameCheck.key(1, g.dir, Collections.emptyList()));
        assertNotEquals(key, GameCheck.key(2, g.dir, Collections.emptyList()));
        assertNotEquals(key, GameCheck.key(1, g.dir, Collections.singletonList(plugin)));
        put(new File(g.dir, "json/common-events.json"), "[ ]");
        assertNotEquals(key, GameCheck.key(1, g.dir, Collections.emptyList()));
    }

    @Test public void aFailureIsWrittenInTheReport() throws Exception {
        GameCheck.Game g = game(list());
        g.systemDb = "not json";
        assertFalse(new GameCheck(g, "key").run(0));
        GameCheck.Status s = GameCheck.Status.of(g.dir);
        assertEquals("failed", s.state);
        assertTrue(GameCheck.wanted(s, "key"));
    }

    /** A full disk: nothing can be written, so only the check itself can tell the menu that it failed. */
    @Test public void aReportThatCannotBeWrittenIsAFailure() throws Exception {
        GameCheck.Game g = game(list());
        put(new File(g.dir, "check.txt.tmp/in-the-way"), "");
        GameCheck check = new GameCheck(g, "key");
        assertFalse(check.failed());
        assertFalse(check.run(0));
        assertTrue(check.failed());
        assertFalse(check.running());
        assertNull(GameCheck.Status.of(g.dir));
        GameCheck stopped = new GameCheck(g, "key");
        stopped.stop();
        stopped.run(0);
        assertFalse("stopped is not failed", stopped.failed());
    }

    @Test public void theReportStaysSmall() throws Exception {
        JSONObject[] commands = new JSONObject[3000];
        for (int i = 0; i < commands.length; i++) commands[i] = command(150, ints(0), "Picture/missing-with-a-rather-long-name-" + i + ".png");
        String report = check(game(list(common(0, "c", commands))));
        assertTrue(report.getBytes(StandardCharsets.UTF_8).length <= GameCheck.MAX_REPORT);
        assertTrue(report, report.contains("more not listed"));
    }

    /** A10: about 300,000 commands of the usual kinds. */
    @Test public void aLargeGameIsCheckedInReasonableTime() throws Exception {
        JSONObject[] mix = {command(121, ints(1100000, 1, 0, 0)), command(122, ints(3000000, 0), "some text"), command(101, ints(), "Hello \\cself[5]"),
                command(111, ints(1, 1100000, 0, 2)), command(401, ints(1)), command(499, ints()), command(150, ints(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), "Picture/Hero.png"),
                command(210, ints(500000, 0)), command(300, ints(0), "Common 7"), command(103, ints(), "comment")};
        JSONArray commons = new JSONArray();
        for (int c = 0; c < 300; c++) {
            JSONObject[] commands = new JSONObject[500];
            for (int i = 0; i < commands.length; i++) commands[i] = mix[i % mix.length];
            commons.put(common(c, "Common " + c, commands));
        }
        JSONObject[] events = new JSONObject[300];
        for (int e = 0; e < events.length; e++) {
            JSONObject[] commands = new JSONObject[500];
            for (int i = 0; i < commands.length; i++) commands[i] = mix[i % mix.length];
            events[e] = event(e, "e", commands);
        }
        GameCheck.Game g = game(commons, events);
        long start = System.nanoTime();
        String report = check(g);
        System.out.println("GameCheck: 300000 commands in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        assertTrue(report, report.contains("checked: 300000 commands"));
        assertTrue((System.nanoTime() - start) / 1e9 < 60);
    }
}
