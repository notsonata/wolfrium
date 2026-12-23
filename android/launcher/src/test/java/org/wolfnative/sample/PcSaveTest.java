package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Saves of the PC player, written here field by field in every known layout. */
public class PcSaveTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static final Charset SJIS = Charset.forName("windows-31j");

    /** A save as Game.exe lays it out for one file version. Fields Wolfrium does not use hold a number no test expects. */
    static class Out {
        static final int JUNK = 7777;
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        final int v;
        final boolean utf8, modern;
        int map = 1;
        String name = "勇者";

        Out(int v, boolean utf8) { this.v = v; this.utf8 = utf8; modern = v >= 0x9E; }

        Out u8(int... n) { for (int i : n) b.write(i); return this; }
        Out u16(int... n) { for (int i : n) u8(i, i >> 8); return this; }
        Out i32(int... n) { for (int i : n) u16(i, i >> 16); return this; }
        Out junk(int count) { for (; count > 0; count--) i32(JUNK); return this; }
        Out raw(byte[] d) { b.write(d, 0, d.length); return this; }
        byte[] bytes(String s) { return s.isEmpty() && !modern ? new byte[0] : (s + "\0").getBytes(utf8 ? StandardCharsets.UTF_8 : SJIS); }
        Out s16(String s) { byte[] d = bytes(s); return u16(d.length).raw(d); }
        Out s32(String s) { byte[] d = bytes(s); return i32(d.length).raw(d); }

        Out character(int id, int x, int y, int direction, String graphic) {
            i32(id, x, y, JUNK).u8(1);
            if (modern) junk(2);
            i32(JUNK).s16(graphic).u16(3, 4, direction, 5, 6);
            for (int route = 0; route < 2; route++) u8(1, 2, 3, 4, 5, 6).i32(1).u8(9, 2).i32(8, 8).u8(3, 1, 1, 1); // one command each
            u16(1, 2, 3, 4, 5, 6).u8(1, 2, 3).i32(1, JUNK);
            if (v >= 0x70) u8(1, 1);
            if (v >= 0x73) junk(4);
            if (v >= 0x78) junk(1);
            if (v >= 0x85) junk(3);
            if (v >= 0x8A) { u16(1); if (modern) i32(JUNK); s16("page.png").i32(JUNK).u8(1).junk(2); }
            if (v >= 0x8B) junk(1);
            if (v >= 0x8C) junk(1);
            if (modern) i32(1, 1, JUNK, JUNK).i32(JUNK).i32(1).junk(6).i32(JUNK).u8(1).junk(8);
            return this;
        }

        Out arrays() {
            if (!modern) return this;
            i32(1, 5).u16(2).u16(3).i32(10, 11, 12).u16(1).i32(20);  // array 5: two columns
            return i32(1).s32("grid").u16(1).u16(1).i32(-4);
        }

        Out mapPart() {
            i32(map, JUNK, JUNK);
            if (v >= 0x69) { i32(20, 15); if (modern) i32(1); i32(-1); }
            s32("map");
            for (int i = v >= 0x8A ? 31 : v >= 0x73 ? 15 : 7; i > 0; i--) s32(i == 2 ? "tile.png" : "");
            i32(2);
            if (v >= 0x64) junk(2); else u8(1, 2);
            i32(1).character(0, 4, 4, 2, "event.png");
            if (modern) u8(1).s16("extra");
            if (v >= 0x72) junk(11);
            return i32(1, JUNK);
        }

        Out system() {
            u8(1, 1).i32(125, JUNK, 3); // 125 seconds, music in row 3
            if (modern) i32(2, 4, -1, 6, 2); else i32(2); // ambience in row 2: on channel 6 in the new layout
            junk(2).i32(100, 101, 102, 103, 104, 117, 118, 119, 107);
            u16(0, 0, 0).u16(-255, 0, 255).u16(9, 9, 9).i32(JUNK, JUNK).u16(9, 9, 9);
            i32(108, 166, 167, 168, 161, 162, 163, 164, 165).u8(1);
            u16(136).i32(115, 116).u16(105, 106, 140, 141).i32(109, 111, 110).u8(1);
            if (v <= 96) junk(1);
            junk(1);
            if (v >= 98) i32(JUNK, 173);
            if (v >= 100) { junk(2).u8(1).i32(1).s32("x").i32(1, JUNK).junk(3).i32(159, 160); }
            if (v >= 101) junk(6);
            if (v >= 102) u16(1);
            if (v >= 103) s16("a").s16("b");
            if (v >= 104) junk(1);
            if (v >= 106) i32(200, 201, 202);
            if (v >= 108) {
                s16("BGM\\town.ogg").i32(70, 120, JUNK);
                if (modern) i32(JUNK, 2, 4).s16("BGS/old.ogg").i32(50, 50, 1, 1).i32(6).s16("BGS/rain.ogg").i32(40, 90, 1, 1);
                else s16("BGS/rain.ogg").i32(40, 90, JUNK);
            }
            if (v >= 109) s16("a").s16("b").u8(1);
            if (v >= 110) u8(1);
            if (v >= 119) s16("a").s16("b").s16("c");
            if (v >= 121) i32(134);
            if (v >= 122) i32(142);
            if (v >= 124) junk(1);
            if (v >= 126) junk(1);
            if (v >= 128) junk(1);
            if (v >= 129) junk(2);
            if (v >= 130) junk(1);
            if (v >= 131) junk(1);
            if (v >= 132) junk(4);
            if (v >= 134) u8(1);
            if (v >= 136) u8(1);
            if (v >= 137) junk(28);
            if (v >= 0x8A) i32(JUNK, 126, 127, JUNK).s32("x").i32(1).s32("y");
            if (v >= 0x8D) raw(new byte[14 + 256 + 2]);
            if (v >= 0x8E) junk(1);
            if (v >= 0x92) i32(1, 2, 1).s32("p").i32(2).s32("q");
            if (modern) { i32(1).s32("k").s32("w").junk(3); if (v >= 0x9F) junk(1); i32(1, JUNK); }
            return this;
        }

        Out text(String s) { return v < 0x6F ? s16(s) : s32(s); }

        Out variables() {
            i32(99);
            i32(2, 0, 3).u8(0).u8(2).i32(0, 41).u8(1).i32(42);  // map 1: event 1 self 1, event 2 self 0
            i32(2, 3, 100, -200, 300, 2, 0, 55);                 // ordinary variables and bank 1
            i32(2).text(name).text("");
            i32(2).u8(0).u8(12).i32(1, 0, 0, 0, 0, 9, 9, 9, 9, 9, 71, 72); // common event 1
            i32(2).u8(0).u8(2).text("").text("self");
            if (v >= 149) i32(1, 3).u8(1);
            return this;
        }

        Out party() {
            character(-2, 13, 8, 4, "Chara/hero.png").i32(1).character(-3, 13, 9, 4, "Chara/friend.png");
            u8(1, 1).i32(1, JUNK);
            return v >= 0x8A ? i32(1, 2, 3) : this;
        }

        Out picture(int number, boolean text, boolean window, byte[] source, int w, int h) {
            i32(number).u8(1, 1).u16(1).u8(text ? 1 : 0, window ? 1 : 0).u16(source.length).raw(source).i32(-30, 40);
            if (modern) junk(2).i32(w, h, 2, 200, JUNK, 1).junk(2).i32(150, 80).junk(2).i32(45, JUNK);
            else i32(w, h, 2, 200, 1).junk(2).i32(150, 80, 45);
            i32(0, -255, 255).junk(3);
            if (v >= 0x69) junk(18);
            if (v >= 0x6B) u8(1);
            if (v >= 0x72) u8(1, 1).junk(modern ? 16 : 8);
            if (v >= 0x73) junk(10);
            if (v >= 0x74) junk(5);
            if (v >= 0x75) junk(6);
            if (v >= 0x76) junk(3);
            if (v >= 0x81) junk(21);
            if (v >= 0x87) junk(5);
            if (v >= 0x89) { i32(1, 1, JUNK).junk(modern ? 9 : 7); if (modern) u8(1).junk(13); }
            return this;
        }

        Out pictures() {
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            byte[] size = {1, 5, 3, 0, 14 + 20, 0}, colour = {1, 6, 2, 0, 0, 14 + 3, 0}, edge = {1, 2, 5}, words = (utf8 ? "金" : "金").getBytes(utf8 ? StandardCharsets.UTF_8 : SJIS);
            for (byte[] part : new byte[][]{edge, size, words, colour, words, {0}}) text.write(part, 0, part.length);
            u16(3).picture(7, false, false, bytes("Pic/face.png"), 4, 2).picture(8, true, false, text.toByteArray(), 0, 0).picture(9, false, true, bytes("Sys/box.png"), 200, 60);
            return modern ? i32(1).s32("k").junk(3) : this;
        }

        Out database() {
            u8(1).i32(2);
            i32(3, 2000, 1000, 2001).i32(2).i32(42).s32("剣").s32("b").i32(-1).s32("").s32("c"); // text, number, text
            return i32(-2, JUNK, 1, 1000).i32(0);
        }

        byte[] body() {
            u8(0x19).s16("Game").u16(v);
            return arrays().mapPart().system().variables().party().pictures().database().u8(1).i32(2).u8(5, 1, 250).i32(1).u8(0x19).b.toByteArray();
        }
    }

    private static final int[] HEADER = {0x0b, 0x33, 0, 0xf8, 0x38, 0x9c, 0, 0x3a, 0, 0xba, 0x1f, 200, 0x27, 0x5f, 250, 0x45, 0x76, 0x3b, 0x51, 0x50};

    static byte[] file(Out out) { return encrypt(out.body(), out.v, out.utf8); }

    static byte[] encrypt(byte[] body, int v, boolean utf8) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int h : HEADER) b.write(h);
        if (v < 0x92) {
            byte[] f = concat(b.toByteArray(), body);
            f[6] = (byte) (utf8 ? 0x55 : 0);
            int[] seeds = {f[0] & 255, f[3] & 255, f[9] & 255}, steps = {1, 2, 5};
            for (int k = 0; k < 3; k++) {
                int state = seeds[k];
                for (int i = 20; i < f.length; i += steps[k]) { state = state * 214013 + 2531011; f[i] ^= (byte) ((state >>> 16 & 0x7fff) >> 12); }
            }
            return f;
        }
        // One LZ4 sequence: only literals.
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        packed.write(0xf0);
        int left = body.length - 15;
        for (; left >= 255; left -= 255) packed.write(255);
        packed.write(left);
        packed.write(body, 0, body.length);
        byte[] sizes = new Out(0, true).i32(body.length, packed.size()).b.toByteArray();
        byte[] f = concat(concat(b.toByteArray(), sizes), packed.toByteArray());
        f[6] = (byte) (utf8 ? 0x55 : 0);
        f[8] = (byte) (v >= 0x9E ? 3 : 0);
        byte[] key = PcSave.keystream((f[0] & 255) << 16 | (f[1] & 255) << 8 | f[5] & 255);
        for (int i = 20; i < f.length; i++) f[i] ^= key[i % 128];
        if (f[8] == 3) for (int i = 0, x = 20 + 200 % 30, y = 80 + 250 % 40; i < 20; i++) { byte t = f[x + i]; f[x + i] = f[y + i]; f[y + i] = t; }
        return f;
    }

    private static byte[] concat(byte[] a, byte[] b) { byte[] c = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, c, a.length, b.length); return c; }

    private static final int[] VERSIONS = {0x60, 0x64, 0x6E, 0x72, 0x78, 0x81, 0x87, 0x89, 0x8A, 0x8B, 0x8C, 0x8D, 0x8E, 0x92, 0x9E, 0x9F};

    @Test public void readsEveryKnownLayout() throws Exception {
        for (int v : VERSIONS) for (boolean utf8 : new boolean[]{false, true}) {
            String at = "version " + Integer.toHexString(v) + (utf8 ? " utf-8" : " cp932");
            JSONObject save;
            try { save = PcSave.read(file(new Out(v, utf8)), 932); }
            catch (Exception e) { throw new AssertionError(at, e); }
            JSONObject n = save.getJSONObject("numbers"), s = save.getJSONObject("strings"), st = save.getJSONObject("state");
            assertEquals(at, v, save.getInt("pc"));
            assertEquals(at, -200, n.getInt("2000001"));
            assertEquals(at, 55, n.getInt("2100001"));
            assertEquals(at, 41, n.getInt("" + Memory.mapKey(1, 1, 1)));
            assertEquals(at, 42, n.getInt("" + Memory.mapKey(1, 2, 0)));
            assertEquals(at, 1, n.getInt("15000100"));
            assertEquals(at, 72, n.getInt("15000111"));
            assertFalse(at, n.has("15000105")); // the slots of the text variables
            assertEquals(at, "勇者", s.getString("3000000"));
            assertEquals(at, "self", s.getString("15000106"));
            assertEquals(at, 125, n.getInt("9000029"));
            assertEquals(at, 125000, n.getInt("9000030"));
            int[] sys = {0, 100, 4, 104, 7, 107, 19, 119, 8, 108, 61, 161, 65, 165, 68, 168, 36, 136, 15, 115, 16, 116, 5, 105, 6, 106, 40, 140, 41, 141, 9, 109, 11, 111, 10, 110};
            for (int i = 0; i < sys.length; i += 2) assertEquals(at + " Sys" + sys[i], sys[i + 1], n.getInt("" + (9000000 + sys[i])));
            if (v >= 100) assertEquals(at, 160, n.getInt("9000060"));
            if (v >= 106) assertEquals(at, 202, n.getInt("9000102"));
            if (v >= 122) assertEquals(at, 142, n.getInt("9000042"));
            if (v >= 0x8A) assertEquals(at, 127, n.getInt("9000027"));

            assertEquals(at, 1, st.getInt("map"));
            assertEquals(at, 13, st.getInt("x")); assertEquals(at, 8, st.getInt("y")); assertEquals(at, 4, st.getInt("direction"));
            assertEquals(at, "Chara/hero.png", st.getString("heroGraphic"));
            assertEquals(at, "[\"Chara/friend.png\"]", st.getJSONArray("followers").toString().replace("\\/", "/"));
            assertEquals(at, "[0,100,200]", st.getJSONArray("tone").toString());
            SaveState state = SaveState.read(st);
            assertEquals(at, v >= 108 ? "BGM/town.ogg" : "", state.music.file);
            if (v >= 108) {
                assertEquals(at, 3, state.music.number); assertEquals(at, 70, state.music.volume); assertEquals(at, 1.2f, state.music.pitch, .001f);
                assertEquals(at, "BGS/rain.ogg", state.ambience.file); assertEquals(at, 2, state.ambience.number); assertEquals(at, 40, state.ambience.volume);
            }
            assertEquals(at, "[[[\"剣\",42,\"b\"],[\"\",-1,\"c\"]],[]]", save.getJSONArray("cdb").toString());
            if (v >= 0x9E) {
                assertEquals(at, "[[10,11,12],[20]]", save.getJSONObject("xy").getJSONObject("numbered").getJSONArray("5").toString());
                assertEquals(at, "[[-4]]", save.getJSONObject("xy").getJSONObject("named").getJSONArray("grid").toString());
            }
            JSONArray pics = st.getJSONArray("pictures");
            assertEquals(at, 3, pics.length());
            JSONObject face = pics.getJSONObject(0), text = pics.getJSONObject(1), box = pics.getJSONObject(2);
            assertEquals(at, "Pic/face.png", face.getString("source"));
            assertEquals(at, "7 0 4 2 2 1 1", face.getInt("n") + " " + face.getInt("type") + " " + face.getInt("divX") + " " + face.getInt("divY") + " " + face.getInt("pattern") + " " + face.getInt("anchor") + " " + face.getInt("blend"));
            assertEquals(at, "[-30,40,150,80,200,45]", face.getJSONArray("to").toString());
            assertEquals(at, "[100,0,200]", face.getJSONArray("color").toString());
            assertEquals(at, 2, text.getInt("type"));
            assertEquals(at, "\\E\\f[20]金\\c[3]金", text.getString("source"));
            assertEquals(at, "3 200 60", box.getInt("type") + " " + box.getInt("w") + " " + box.getInt("h"));
        }
    }

    /** What Pictures and Memory make of it: the JSON is the one a save of Wolfrium has. */
    @Test public void restoresIntoTheGame() throws Exception {
        MainActivity a = SaveTest.engine();
        a.memory.db[1] = new Memory.Database(new JSONObject("{\"types\":[{\"properties\":[2000,1000,1001],\"rows\":[[\"start\",5,6],[\"start\",5,6]]}]}"), true);
        JSONObject save = PcSave.read(file(new Out(0x8E, false)), 932);
        a.memory.restore(save);
        assertEquals(300, a.memory.get(2000002, a.eventCtx(-1)));
        assertEquals("勇者", a.memory.getS(3000000, a.eventCtx(-1)));
        assertEquals("[剣, 42, 6]", Arrays.toString(a.memory.db[1].rows.get(0)[0])); // the third is a text in the save and a number in the game
        a.pics.restore(save.getJSONObject("state").getJSONArray("pictures"), 1);
        assertEquals(3, a.pics.snapshot().length());
    }

    @Test public void unseenVersionsAreReadWhenTheirLayoutFits() throws Exception {
        for (int v : new int[]{0x90, 0x95, 0xA0}) { // a later WOLF that kept the layout is read too
            Out out = new Out(v, true);
            byte[] body = out.body();
            byte[] save = encrypt(body, v, true);
            assertEquals(55, PcSave.read(save, 932).getJSONObject("numbers").getInt("2100001"));
        }
        Out later = new Out(0xA5, true);
        byte[] body = later.b.size() == 0 ? later.u8(0x19).s16("Game").u16(0xA5).junk(300).b.toByteArray() : null;
        assertMessage("save version 165", encrypt(body, 0xA5, true));
    }

    private static void assertMessage(String part, byte[] save) throws Exception {
        try { PcSave.read(save, 932); fail("read"); }
        catch (PcSave.Unreadable e) { assertTrue(e.getMessage(), e.getMessage().contains(part)); }
    }

    /** A cut or changed file must never load as half a game, nor end in anything but the message for the player. */
    @Test public void damagedFilesAreRefused() throws Exception {
        for (int v : new int[]{0x60, 0x8E, 0x92, 0x9E}) {
            byte[] body = new Out(v, true).body();
            for (int cut = 100; cut < body.length; cut += 7) refused(encrypt(Arrays.copyOf(body, cut), v, true));
            refused(encrypt(concat(body, new byte[]{0}), v, true));
            byte[] save = encrypt(body, v, true);
            for (int cut = 0; cut < save.length; cut += 11) refused(Arrays.copyOf(save, cut));
            java.util.Random random = new java.util.Random(v);
            for (int i = 0; i < 400; i++) {
                byte[] bad = body.clone();
                int from = random.nextInt(bad.length);
                for (int k = from; k < Math.min(bad.length, from + 4); k++) bad[k] = (byte) random.nextInt(256);
                try { PcSave.read(encrypt(bad, v, true), 932); } catch (PcSave.Unreadable expected) { }
            }
        }
        assertMessage("not a WOLF save", new byte[500]);
        assertMessage("damaged", new byte[0]);
    }

    private static void refused(byte[] save) throws Exception {
        try { PcSave.read(save, 932); } catch (PcSave.Unreadable expected) { return; }
        fail("A damaged save was read");
    }

    /** A few bytes can announce 10000 rows without fields: a small file must not fill the memory. */
    @Test public void aSmallFileCannotAskForEndlessRows() throws Exception {
        for (int types : new int[]{2, 300}) {
            Out out = new Out(0x8E, true) {
                @Override Out database() {
                    u8(1).i32(types);
                    for (int t = 0; t < types; t++) i32(0, 10000);
                    return this;
                }
            };
            if (types == 300) refused(file(out));
            else assertEquals(10000, PcSave.read(file(out), 932).getJSONArray("cdb").getJSONArray(1).length());
        }
    }

    /** What the game could not restore is refused before the running game is touched; a save made only by 222 is fine. */
    @Test public void ownSavesMustBeWhole() throws Exception {
        for (String bad : new String[]{"{\"numbers\":{\"bad\":1},\"strings\":{}}", "{\"numbers\":{\"2000001\":{}},\"strings\":{}}", "{\"numbers\":{},\"strings\":{\"x\":\"\"}}",
            "{\"numbers\":{},\"strings\":{},\"cdb\":[3]}", "{\"numbers\":{},\"strings\":{},\"cdb\":[[3]]}", "{\"numbers\":{},\"strings\":{},\"xy\":{\"numbered\":{\"1\":5}}}"})
            try { SaveFile.parse(bad.getBytes(StandardCharsets.UTF_8), 932); fail(bad); } catch (PcSave.Unreadable expected) { }
        SaveFile.parse("{\"numbers\":{\"2000001\":1},\"strings\":{},\"cdb\":[[],[[],[null,4]]]}".getBytes(StandardCharsets.UTF_8), 932);
    }

    /** The game has always read its own saves whatever their size; an edit must not make one the editor cannot open. */
    @Test public void largeOwnSaves() throws Exception {
        String start = "{\"numbers\":{\"2000001\":1},\"strings\":{\"3000000\":\"", end = "\"}}";
        char[] fill = new char[(int) PcSave.MAX_BYTES - start.length() - end.length() - 2];
        Arrays.fill(fill, 'a');
        byte[] nearly = (start + new String(fill) + end).getBytes(StandardCharsets.UTF_8), over = (start + new String(fill) + "aaaa" + end).getBytes(StandardCharsets.UTF_8);
        File root = folder.newFolder("large"), save = new File(root, "Save/SaveData01.sav");
        SaveFile.replace(save, over);
        assertEquals(1, SaveFile.read(save, 932).getJSONObject("numbers").getInt("2000001"));
        try (java.io.RandomAccessFile huge = new java.io.RandomAccessFile(save, "rw")) { huge.setLength(0); huge.setLength(3L << 30); } // refused unread
        try { SaveFile.read(save, 932); fail("read"); } catch (PcSave.Unreadable expected) { }
        SaveFile.replace(save, nearly);
        SaveEditor editor = new SaveEditor(root, SaveTest.engine().memory, 932);
        assertFalse(editor.open(1).has("error"));
        try { editor.apply(new JSONObject().put("n2000001", 1000000)); fail("saved"); } catch (java.io.IOException expected) { }
        assertArrayEquals(nearly, Files.readAllBytes(save.toPath()));
    }

    /** First numbers of MT19937 with seed 5489 are known: 3499211612, 581869302, 3890346734. */
    @Test public void keystreamIsMersenneTwister() {
        int seed = 5489; // undo the scramble of the header bytes
        seed ^= seed << 5 ^ seed << 10 ^ seed << 15 ^ seed << 20 ^ seed << 25 ^ seed << 30;
        seed ^= seed >>> 17;
        seed ^= seed << 13 ^ seed << 26;
        byte[] key = PcSave.keystream(seed);
        assertArrayEquals(new byte[]{(byte) 3499211612L, (byte) 581869302L, (byte) 3890346734L}, Arrays.copyOf(key, 3));
    }

    // ---------------------------------------------------------------- in the game

    private static MainActivity game() throws Exception {
        MainActivity a = SaveTest.engine();
        a.systemTypes = new JSONArray("[{\"rows\":[[\"MapData/a.mps\"],[\"MapData/b.mps\"],[\"MapData/gone.mps\"]]}]");
        a.maps = new JSONArray("[{\"file\":\"a.mps\",\"width\":20,\"height\":15},{\"file\":\"B.mps\",\"width\":6,\"height\":15}]");
        return a;
    }

    @Test public void theMapOfASaveMustBeInTheGame() throws Exception {
        MainActivity a = game();
        Out out = new Out(0x8E, true);
        JSONObject save = PcSave.read(file(out), 932);
        a.fitToGame(save); // map b is 6 tiles wide here, 20 in the save
        assertEquals(1, save.getJSONObject("state").getInt("x"));
        assertTrue(a.issues.toString(), a.issues.containsKey("PC save from another version of the game: its map had another size"));
        for (int map : new int[]{-1, 2, 9}) {
            out = new Out(0x8E, true);
            out.map = map;
            JSONObject other = PcSave.read(file(out), 932);
            try { a.fitToGame(other); fail("map " + map); } catch (PcSave.Unreadable expected) { }
        }
    }

    /** Load menus read the variables of each slot (command 221) and count a slot as empty when it has no save. */
    @Test public void eventsReadAPcSaveAndSkipADamagedOne() throws Exception {
        MainActivity a = SaveTest.engine();
        a.gameDir = folder.newFolder("events");
        File first = a.saveFile("Save/SaveData01.sav"), second = a.saveFile("Save/SaveData02.sav");
        SaveFile.replace(first, file(new Out(0x8E, true)));
        SaveFile.replace(second, new byte[300]);
        a.memory.set(2000020, 9, a.eventCtx(-1));
        JSONArray commands = new JSONArray();
        for (String args : new String[]{"[2000010,1,2000001,0]", "[2000011,1,9000024,0]", "[2000020,2,9000024,0]"})
            commands.put(new JSONObject().put("code", 221).put("depth", 0).put("args", new JSONArray(args)).put("strings", new JSONArray()));
        commands.put(new JSONObject().put("code", 222).put("depth", 0).put("args", new JSONArray("[2000011,1,2000002,0]")).put("strings", new JSONArray()));
        new Interpreter(a, "load menu", false, commands, a.eventCtx(-1)).run(100);
        assertEquals(-200, a.memory.get(2000010, a.eventCtx(-1)));
        assertEquals(1, a.memory.get(2000011, a.eventCtx(-1)));
        assertEquals(0, a.memory.get(2000020, a.eventCtx(-1)));
        assertTrue(a.issues.toString(), a.issues.toString().contains("SaveData02.sav: The file is not a WOLF save"));
        JSONObject written = SaveFile.read(first, 932); // 222 changes one value and keeps the rest
        assertEquals(1, written.getJSONObject("numbers").getInt("2000002"));
        assertEquals("勇者", written.getJSONObject("strings").getString("3000000"));
        assertTrue(written.has("pc"));
    }

    @Test public void saveEditorChangesAPcSave() throws Exception {
        MainActivity a = SaveTest.engine();
        File root = folder.newFolder("saves"), save = new File(root, "Save/SaveData01.sav");
        SaveFile.replace(save, file(new Out(0x92, false)));
        SaveEditor editor = new SaveEditor(root, a.memory, 932);
        JSONObject spec = editor.open(1);
        assertFalse(spec.toString(), spec.has("error"));
        editor.apply(new JSONObject().put("n2000001", 5));
        assertEquals(5, SaveFile.read(save, 932).getJSONObject("numbers").getInt("2000001"));
        editor.open(1);
        editor.restore();
        assertEquals(-200, SaveFile.read(save, 932).getJSONObject("numbers").getInt("2000001"));
    }

    @Test public void importsOnlyWhatCanBeLoaded() throws Exception {
        File game = folder.newFolder("game"), mine = new File(game, "saves/save/savedata01.SAV");
        SaveFile.replace(mine, "{\"numbers\":{},\"strings\":{}}".getBytes(StandardCharsets.UTF_8));
        SaveImport in = new SaveImport(game);
        byte[] good = file(new Out(0x9E, true));
        in.add("SaveData01.sav", new ByteArrayInputStream(good));
        in.add("SaveData02 (1).sav", new ByteArrayInputStream(good));
        in.add("SaveData02.sav", new ByteArrayInputStream(good));
        in.add("../../SaveData03.sav", new ByteArrayInputStream(good));
        in.add("SaveData04.sav", new ByteArrayInputStream(new byte[90]));
        in.add("notes.txt", new ByteArrayInputStream(good));
        in.add(null, new ByteArrayInputStream(good));
        assertEquals(in.unread.toString(), 4, in.unread.size());
        assertEquals(java.util.Collections.singletonList("SaveData01.sav"), in.existing());

        in.write(false);
        assertEquals(2, in.written());
        assertEquals('{', Files.readAllBytes(mine.toPath())[0]);
        String[] names = mine.getParentFile().list();
        Arrays.sort(names);
        assertArrayEquals(new String[]{"SaveData02.sav", "SaveData03.sav", "savedata01.SAV"}, names);

        SaveImport again = new SaveImport(game);
        again.add("SaveData01.sav", new ByteArrayInputStream(good));
        again.write(true);
        assertArrayEquals(good, Files.readAllBytes(mine.toPath()));
        SaveEditor editor = new SaveEditor(new File(game, "saves"), SaveTest.engine().memory, 932);
        for (int i = 1; i <= 3; i++) if (editor.open(i).getBoolean("canRestore")) editor.restore();
        assertEquals('{', Files.readAllBytes(mine.toPath())[0]);
    }
}
