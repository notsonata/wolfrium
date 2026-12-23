package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PluginTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private File game;
    private PluginStore store;
    private final List<String> issues = new ArrayList<>();

    @Before public void setUp() throws Exception { game = temp.newFolder("game"); store = new PluginStore(game); }

    private static byte[] zip(Charset names, String... files) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out, names)) {
            for (int i = 0; i < files.length; i += 2) {
                z.putNextEntry(new ZipEntry(files[i]));
                z.write(files[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }
    private static byte[] zip(String... files) throws Exception { return zip(StandardCharsets.UTF_8, files); }
    private PluginStore.Result install(byte[] zip) throws PluginException { return store.install(new ByteArrayInputStream(zip), mb -> {}); }
    private static String json(String id, int priority) { return "{\"id\":\"" + id + "\",\"version\":\"1\",\"priority\":" + priority + "}"; }
    private static String read(File f) throws Exception { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }

    private PluginOverlay overlay() {
        List<File> folders = new ArrayList<>();
        for (PluginStore.Installed p : store.list()) if (p.enabled) folders.add(p.folder);
        return PluginOverlay.of(folders);
    }

    /** Fails with this kind, leaves the installed version "1" of "good", and nothing else in plugins/ or outside it. */
    private void rejected(PluginException.Kind kind, byte[] zip) throws Exception {
        install(zip("plugin.json", json("good", 0), "Data/a.txt", "one"));
        try { install(zip); fail("accepted"); } catch (PluginException e) { assertEquals(e.toString(), kind, e.kind); }
        assertArrayEquals(new String[]{"good"}, new File(game, "plugins").list());
        assertEquals("one", read(new File(game, "plugins/good/Data/a.txt")));
        assertArrayEquals(new String[]{"plugins"}, game.list());
        assertArrayEquals(new String[]{"game"}, temp.getRoot().list());
    }

    // ---------------------------------------------------------------- C1, C5: installing

    @Test public void installsTogglesUpdatesAndRemoves() throws Exception {
        PluginStore.Result r = install(zip("mod/plugin.json", json("my-plugin", 0), "mod/data\\Picture/A.png", "a", "mod/Data/BasicData/Game.dat", "x",
            "mod/DATA/MapData/m.MPS", "x", "mod/readme.txt", "r", "__MACOSX/mod/._plugin.json", "junk"));
        assertEquals(2, r.convertedFiles);
        assertEquals("a", read(new File(game, "plugins/my-plugin/Data/Picture/A.png")));
        assertFalse(new File(game, "plugins/my-plugin/Data/BasicData").exists());
        assertFalse(new File(game, "plugins/my-plugin/readme.txt").exists());
        assertTrue(store.list().get(0).enabled);

        assertTrue(store.setEnabled("my-plugin", false));
        assertFalse(new PluginStore(game).list().get(0).enabled);
        assertTrue(new PluginStore(temp.newFolder("other")).list().isEmpty());

        install(zip("plugin.json", json("my-plugin", 0), "Data/b.txt", "b")); // an update replaces every file and turns it on
        assertTrue(store.list().get(0).enabled);
        assertFalse(new File(game, "plugins/my-plugin/Data/Picture").exists());

        store.remove("my-plugin");
        assertTrue(store.list().isEmpty());
    }

    @Test public void rejectsPathsOutsideTheFolder() throws Exception {
        for (String bad : new String[]{"../evil.txt", "Data/../../evil.txt", "Data\\..\\..\\evil.txt", "/evil.txt", "\\evil.txt", "C:\\evil.txt", "Data/.."})
            rejected(PluginException.Kind.UNSAFE_PATH, zip("plugin.json", json("good", 0), bad, "evil"));
    }

    @Test public void rejectsBadIds() throws Exception {
        for (String id : new String[]{"..", ".", "", "a/b", "UPPER", "a b", "old~x", new String(new char[65]).replace('\0', 'a')})
            rejected(PluginException.Kind.BAD_ID, zip("plugin.json", json(id, 0)));
        rejected(PluginException.Kind.BAD_ID, zip("plugin.json", "{\"id\":5}"));
    }

    @Test public void rejectsOversizedArchives() throws Exception {
        String big = new String(new char[5000]).replace('\0', 'x');
        store.limits.bytes = 4000;
        rejected(PluginException.Kind.TOO_BIG, zip("plugin.json", json("good", 0), "Data/big.txt", big));
        // The index says 10 bytes: the size is counted while extracting.
        byte[] lying = zip("plugin.json", json("good", 0), "Data/big.txt", big);
        for (int i = 0, seen = 0; i < lying.length - 30; i++)
            if (lying[i] == 'P' && lying[i + 1] == 'K' && lying[i + 2] == 1 && lying[i + 3] == 2 && ++seen == 2) { lying[i + 24] = 10; lying[i + 25] = 0; }
        rejected(PluginException.Kind.TOO_BIG, lying);
        store.limits.bytes = 1 << 20;
        store.limits.entries = 2;
        rejected(PluginException.Kind.TOO_MANY_FILES, zip("plugin.json", json("good", 0), "Data/1", "", "Data/2", ""));
        store.limits.entries = 100;
        store.limits.manifest = 100;
        rejected(PluginException.Kind.TOO_BIG, zip("plugin.json", "{\"id\":\"good\",\"name\":\"" + big + "\"}"));
    }

    @Test public void rejectsMalformedArchives() throws Exception {
        rejected(PluginException.Kind.BAD_ZIP, "not a zip".getBytes());
        byte[] whole = zip("plugin.json", json("good", 0), "Data/a.txt", "two two two two");
        rejected(PluginException.Kind.BAD_ZIP, Arrays.copyOf(whole, whole.length / 2));
        byte[] damaged = whole.clone();
        int name = new String(whole, StandardCharsets.ISO_8859_1).indexOf("Data/a.txt");
        damaged[name + 11] ^= 0x10; // inside the compressed data
        rejected(PluginException.Kind.BAD_ZIP, damaged);
        rejected(PluginException.Kind.NO_MANIFEST, zip("a/plugin.json", json("good", 0), "b/plugin.json", json("other", 0)));
        rejected(PluginException.Kind.BAD_MANIFEST, zip("plugin.json", "{oops"));
        rejected(PluginException.Kind.BAD_MANIFEST, zip("plugin.json", "{\"id\":" + new String(new char[1000000]).replace('\0', '[')));
        rejected(PluginException.Kind.DUPLICATE, zip("plugin.json", json("good", 0), "Data/A.txt", "1", "data/a.TXT", "2"));
    }

    @Test public void recoversFromAnInterruptedUpdate() throws Exception {
        install(zip("plugin.json", json("good", 0), "Data/a.txt", "one"));
        File root = new File(game, "plugins");
        assertTrue(new File(root, "good").renameTo(new File(root, "old~good")));
        assertTrue(new File(root, "installing~").mkdir());
        assertEquals("good", store.list().get(0).manifest.id);
        assertArrayEquals(new String[]{"good"}, root.list());
    }

    @Test public void readsJapaneseNames() throws Exception {
        install(zip(WolfConverter.CP932, "plugin.json", json("a", 0), "Data/ソ表.png", "1"));
        assertNotNull(overlay().file("Data/ソ表.png"));
        install(zip("plugin.json", json("a", 0), "Data/か\u3099.png", "1")); // macOS
        assertNotNull(overlay().file("Data/が.png"));
    }

    @Test public void deletingAGameRemovesItsPlugins() throws Exception {
        install(zip("plugin.json", json("good", 0)));
        WolfImporter.delete(game);
        assertFalse(game.exists());
    }

    // ---------------------------------------------------------------- C2: files

    @Test public void overlayFollowsPriorityStateAndCase() throws Exception {
        install(zip("plugin.json", json("low", 1), "Data/Picture/A.png", "low", "Data/Only/New.ogg", "low"));
        install(zip("plugin.json", json("high", 5), "Data/picture/a.PNG", "high"));
        install(zip("plugin.json", json("b-tie", 1), "Data/Only/New.ogg", "tie"));
        assertEquals("high", read(overlay().file("Data\\PICTURE\\a.png")));
        assertEquals("tie", read(overlay().file("Data/only/new.ogg"))); // "b-tie" before "low"
        assertTrue(overlay().rank("Data/Picture/a.png") < overlay().rank("Data/Only/New.ogg"));
        assertTrue(overlay().rank("Data/Only/New.ogg") < 0);
        assertNull(overlay().file("Data/Picture/b.png"));

        store.setEnabled("high", false);
        assertEquals("low", read(overlay().file("Data/Picture/A.png")));
        Map<String, String> inventory = new HashMap<>();
        inventory.put("data/picture/a.png", "Data/PICTURE/a.png");
        overlay().addTo(inventory);
        assertEquals("Data/PICTURE/a.png", inventory.get("data/picture/a.png"));
        assertEquals("Data/Only/New.ogg", inventory.get("data/only/new.ogg"));

        store.setEnabled("low", false); store.setEnabled("b-tie", false);
        assertNull(overlay());
    }

    // ---------------------------------------------------------------- C3: settings

    private static PluginManifest manifest(JSONObject o) throws Exception { return PluginManifest.parse(o.toString().getBytes(StandardCharsets.UTF_8)); }

    @Test public void onlyAllowedSettingsOfTheRightTypeApply() throws Exception {
        JSONObject config = new JSONObject().put("lineSpacing", 7).put("textPadding", "2").put("screenWidth", 9999).put("tileSize", 1)
            .put("fonts", new JSONArray().put("").put("Mine")).put("playerVersion", 222).put("textCodePage", 1).put("moveSpeeds", new JSONArray().put(1));
        PluginManifest m = manifest(new JSONObject().put("id", "a").put("config", config));
        JSONObject game = new JSONObject().put("formatFamily", "wolf3").put("lineSpacing", 3).put("textPadding", 0).put("screenWidth", 640).put("tileSize", 16)
            .put("fonts", new JSONArray().put("One").put("Two").put("Three"));
        m.apply(game);
        assertEquals(7, game.getInt("lineSpacing"));
        assertEquals(0, game.getInt("textPadding"));
        assertEquals(640, game.getInt("screenWidth"));
        assertEquals(16, game.getInt("tileSize"));
        assertEquals("[\"One\",\"Mine\",\"Three\"]", game.getJSONArray("fonts").toString());
        assertFalse(game.has("playerVersion")); // a WOLF 2 player for a WOLF 3 game
        assertFalse(game.has("textCodePage"));
        assertFalse(game.has("moveSpeeds"));
        assertEquals(5, m.ignoredConfig.size());
    }

    // ---------------------------------------------------------------- C4: text

    private PluginText text(JSONObject... plugins) throws Exception {
        List<PluginManifest> list = new ArrayList<>();
        for (int i = 0; i < plugins.length; i++) list.add(manifest(plugins[i].put("id", "p" + i)));
        return PluginText.of(list, issues::add);
    }
    private static JSONObject rules(String... pairs) throws Exception {
        JSONArray a = new JSONArray();
        for (int i = 0; i < pairs.length; i += 2) a.put(new JSONObject().put("find", pairs[i]).put("replace", pairs[i + 1]));
        return new JSONObject().put("textRegex", a);
    }
    private final UnaryOperator<String> expand = s -> s.replace("\\cself[0]", "Bob");

    @Test public void exactTextBeforeAndAfterExpansionThenRegex() throws Exception {
        PluginText t = text(new JSONObject().put("text", new JSONObject().put("Hi \\cself[0]", "Yo \\cself[0]").put("Bye Bob", "Later").put("Yo Bob", "no chain").put("two\nlines", "one")),
            rules("Yo (\\w+)", "\\ax[10]$1!").put("text", new JSONObject().put("Bye Bob", "lower priority")));
        assertEquals("\\ax[10]Bob!", t.show("Hi \\cself[0]", expand));
        assertEquals("Later", t.show("Bye \\cself[0]", expand));
        assertEquals("one", t.show("two\r\nlines", expand));
        assertEquals("other", t.show("other", expand));
        assertNull(text(new JSONObject()));
    }

    @Test public void choicesKeepTheirPlaces() throws Exception {
        PluginText t = text(new JSONObject().put("text", new JSONObject().put("\\cself[0]", "Robert").put("Yes", "Sure")));
        UnaryOperator<String> e = s -> s.equals("\\cself[1]") ? "" : expand.apply(s);
        assertArrayEquals(new String[]{"Robert", "Sure", "No"}, t.choices(new String[]{"\\cself[0]", "\\cself[1]", "Yes", "No"}, new String[]{"Bob", "Yes", "No"}, e));
    }

    @Test(timeout = 10000) public void aSlowRuleIsTurnedOffAndTheRestStillRun() throws Exception {
        PluginText t = text(rules("(a+)+$", "x", "(unclosed", "x", "b", "c"));
        String s = new String(new char[60]).replace('\0', 'a') + "b";
        assertEquals(s.replace('b', 'c'), t.show(s, expand));
        assertEquals(2, issues.size()); // the invalid one and the slow one
        assertEquals("aac", t.show("aab", expand));
        assertEquals("aa", t.show("aa", expand)); // off for every text from now on
        assertEquals(2, issues.size());
    }

    @Test(timeout = 20000) public void manySlowOrGrowingRulesStayBounded() throws Exception {
        String[] many = new String[600];
        for (int i = 0; i < many.length; i += 2) { many[i] = i % 4 == 0 ? "(a|a)*c" : "a"; many[i + 1] = "aa"; }
        JSONObject o = rules(many);
        assertEquals(100, manifest(new JSONObject(o.toString()).put("id", "x")).ignoredRules); // over 200
        PluginText t = text(o);
        for (int i = 0; i < 300; i++) assertTrue(t.show(new String(new char[40]).replace('\0', 'a') + i, expand).length() <= PluginText.MAX_OUTPUT);
        String longer = new String(new char[PluginText.MAX_INPUT + 1]).replace('\0', 'a');
        assertSame(longer, t.show(longer, UnaryOperator.identity()));
    }

    @Test public void theSameTextIsNotMatchedAgain() throws Exception {
        PluginText t = text(rules("a", "b"));
        String first = t.show("abc", expand);
        assertSame(first, t.show(new String("abc"), expand));
    }

    // ---------------------------------------------------------------- SafeRegex

    private static String replace(String find, String with, String in) throws Exception { return SafeRegex.compile(find, with).replaceAll(in, 1000000, 100000); }

    @Test public void regexAgreesWithJava() throws Exception {
        String[] patterns = {"a*", "a+?", "(a|ab)(c|bcd)(d*)", "(?i)HÉLLO|wor", "^\\s*(\\w+)", "(?m)^(.)", "(?m)$", "$", "\\bcat\\b", "\\Bat", "[^a-c\\d]+", "[]x-]", "x{2,3}", "x{2}", "x{2,}?",
            "(\\w)\\1", "(?<=\\[)\\d+(?=\\])", "(?<!a)b", "foo(?!bar)", "(?:a*)*b", "(?:(a)|b)*", "\\\\c\\[(\\d+)\\]", "(?s)a.b", "a.b", "\\u3042+", "\\p{IsHiragana}+", "\\p{Lu}", "(?<n>\\d+)-(\\d+)", "", "((a?){3}){2}c", "."};
        String[] inputs = {"", "aaa", "abcd", "Héllo world", "  first\nsecond\r\n", "cat concat cats", "a1-b]x", "xxxxxxx", "aa bb ab", "\\c[12]text[3]", "b ab", "foobar foobaz", "aabab", "a\nb", "ああいA", "10-20", "😀a😀", "end\n", "aac"};
        for (String p : patterns) for (String in : inputs) {
            // java.util.regex matches "nothing" in the middle of a surrogate pair; SafeRegex keeps the pair together.
            if (p.isEmpty() || in.startsWith("😀") && java.util.regex.Pattern.matches("(?:" + p + ")", "")) continue;
            String mark = java.util.regex.Pattern.compile(p.equals("[]x-]") ? "x" : p).matcher("").groupCount() > 0 ? "<$1>" : "<$0>";
            assertEquals(p + " on " + in, java.util.regex.Pattern.compile(p.equals("[]x-]") ? "[\\]x-]" : p, java.util.regex.Pattern.UNICODE_CHARACTER_CLASS).matcher(in).replaceAll(mark), replace(p, mark, in));
        }
        assertEquals("-😀-a-", replace("b*", "-", "😀a"));
        assertEquals("20\\ax:10 $", replace("(?<n>\\d+)-(\\d+)", "$2\\ax:${n} $$", "10-20"));
    }

    @Test public void regexRejectsWhatItDoesNotKnow() {
        for (String p : new String[]{"", "(", ")", "a)", "[a", "*a", "a**", "a*+", "\\", "\\q", "\\2(a)", "(?>a)", "(?i", "[b-a]", "[a&&b]", "a{5,2}", "a{9999}", "((((a{1000}){1000}){1000}){1000})", "(?:(?:(?:){1000}){1000}){1000}", "\\p{Nope}"})
            try { SafeRegex.compile(p, ""); fail(p); } catch (SafeRegex.SyntaxException ok) { }
        for (String r : new String[]{"$2", "${x}", "${"})
            try { SafeRegex.compile("(a)", r); fail(r); } catch (SafeRegex.SyntaxException ok) { }
    }
}
