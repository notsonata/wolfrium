package org.wolfnative.sample;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads a save written by the PC player (Save/SaveDataNN.sav, Save/System.sav) as the JSON Wolfrium's own saves hold.
 * The file is a 20-byte header and an encrypted body: rand() XOR up to file version 0x8E, a Mersenne Twister XOR over
 * an LZ4 block from 0x92. The body has no lengths to skip by, so every field is read in order and the read only counts
 * when it ends exactly on the closing 0x19: a wrong layout or a damaged file never gives a half-right game.
 *
 * Layout after WolfSave (Sinflower, MIT) and fenriir; the meaning of the fields and versions 0x9E/0x9F (WOLF 3.5) after
 * the documentation of wolf-rs. Not taken: what a map event was doing, running picture effects, and the route in progress.
 */
final class PcSave {
    /** The file is not a PC save that can be read; the message is for the player. */
    static final class Unreadable extends IOException {
        Unreadable(String message) { super(message); }
    }

    static final long MAX_BYTES = 16L << 20;
    private static final int HEADER = 20, MARK = 0x19, MAX_BODY = 64 << 20, MAX_VALUES = 2_000_000;

    private PcSave() {}

    /** codePage: the game's text (game.json "textCodePage"), for saves that are not UTF-8. */
    static JSONObject read(byte[] file, int codePage) throws IOException {
        if (file.length <= HEADER) throw damaged();
        byte[] body = newer(file);
        if (body == null) body = older(file);
        if (body.length == 0 || body[0] != MARK) throw notASave();
        boolean utf8 = file[6] == 0x55;
        int version;
        try {
            In in = new In(body, utf8, codePage);
            in.skip(1);
            in.text16();
            version = in.u16();
        } catch (IOException e) { throw notASave(); }
        Exception first = null;
        for (int[] layout : layouts(version)) {
            try { return new PcSave.Parser(new In(body, utf8, codePage), version, layout[0] != 0, layout[1]).run(); }
            catch (IOException | JSONException | RuntimeException e) { if (first == null) first = e; }
        }
        Unreadable failure = known(version) ? damaged() : new Unreadable(AppLanguage.tr("Esta partida es de una versión de WOLF que Wolfrium aún no lee (versión ", "This save is from a WOLF version Wolfrium cannot read yet (save version ") + version + ").");
        failure.initCause(first); // where in the file, for the log
        throw failure;
    }

    private static Unreadable notASave() { return new Unreadable(AppLanguage.tr("El archivo no es una partida de WOLF, o usa un cifrado que Wolfrium no lee.", "The file is not a WOLF save, or it uses an encryption Wolfrium cannot read.")); }
    static Unreadable damaged() { return new Unreadable(AppLanguage.tr("El archivo de la partida está dañado o incompleto.", "The save file is damaged or incomplete.")); }

    private static boolean known(int version) { return version <= 0x8E || version == 0x92 || version == 0x9E || version == 0x9F; }

    /**
     * {3.5 records, what follows the system table: 0 nothing, 1 a list, 2 a number} to try for a file version. 0x92 has
     * been seen only with four zero bytes there. 0x8F..0x91 and 0x93..0x9D have not been seen at all, so both neighbours
     * are tried; the exact end of the file decides. The same for versions after 0x9F, which may have kept its layout.
     */
    private static int[][] layouts(int version) {
        int[] old = {0, 0}, list = {0, 1}, number = {0, 2}, modern = {1, 1};
        if (version <= 0x8E) return new int[][]{old};
        if (version < 0x92) return new int[][]{list, number, old};
        if (version == 0x92) return new int[][]{list, number};
        if (version < 0x9E) return new int[][]{list, number, modern};
        return new int[][]{modern};
    }

    // ---------------------------------------------------------------- encryption

    private static final int[] SEED_AT = {0, 3, 9}, STEP = {1, 2, 5};

    /** WOLF 2 and 3.0..3.2: three passes of the C runtime's rand(), each over its own step. */
    private static byte[] older(byte[] file) {
        byte[] out = Arrays.copyOfRange(file, HEADER, file.length);
        for (int k = 0; k < 3; k++) {
            WolfProCrypt.MsvcRand rand = new WolfProCrypt.MsvcRand(file[SEED_AT[k]] & 0xff);
            for (int i = 0; i < out.length; i += STEP[k]) out[i] ^= (byte) (rand.next() >> 12);
        }
        return out;
    }

    /** WOLF 3.3 on: null when the sizes in the header do not match the file, so it is not one of these. */
    private static byte[] newer(byte[] file) throws IOException {
        if (file.length <= HEADER + 8) return null;
        byte[] key = keystream((file[0] & 0xff) << 16 | (file[1] & 0xff) << 8 | file[5] & 0xff);
        // 3.5 also swaps two runs of 20 bytes, at places the header gives.
        for (int swapped = file[8] == 3 ? 1 : 0; swapped >= 0; swapped--) {
            byte[] d = file.clone();
            if (swapped == 1) {
                int a = 20 + (file[11] & 0xff) % 30, b = 80 + (file[14] & 0xff) % 40;
                if (b + 20 > d.length) continue;
                for (int i = 0; i < 20; i++) { byte t = d[a + i]; d[a + i] = d[b + i]; d[b + i] = t; }
            }
            for (int i = HEADER; i < d.length; i++) d[i] ^= key[i & 127];
            long size = i32(d, HEADER) & 0xffffffffL, packed = i32(d, HEADER + 4) & 0xffffffffL;
            if (packed != d.length - HEADER - 8) continue;
            if (size == 0 || size > MAX_BODY || size > packed * 255) throw damaged();
            try { return WolfConverter.lz4Block(Arrays.copyOfRange(d, HEADER + 8, d.length), (int) size); }
            catch (IOException | JSONException | RuntimeException e) { throw damaged(); }
        }
        return null;
    }

    private static int i32(byte[] d, int at) { return d[at] & 0xff | (d[at + 1] & 0xff) << 8 | (d[at + 2] & 0xff) << 16 | (d[at + 3] & 0xff) << 24; }

    /** The low bytes of the first 128 numbers of MT19937, seeded with the scrambled header bytes. */
    static byte[] keystream(int seed) {
        seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
        int[] s = new int[624];
        s[0] = seed;
        for (int i = 1; i < 624; i++) s[i] = 1812433253 * (s[i - 1] ^ s[i - 1] >>> 30) + i;
        byte[] out = new byte[128];
        for (int i = 0; i < 128; i++) {
            int y = s[i] & 0x80000000 | s[i + 1] & 0x7fffffff;
            y = s[i + 397] ^ y >>> 1 ^ ((y & 1) != 0 ? 0x9908b0df : 0);
            y ^= y >>> 11; y ^= y << 7 & 0x9d2c5680; y ^= y << 15 & 0xefc60000; y ^= y >>> 18;
            out[i] = (byte) y;
        }
        return out;
    }

    // ---------------------------------------------------------------- body

    private static final class In {
        final byte[] d;
        final boolean utf8;
        final int codePage;
        int pos;
        In(byte[] d, boolean utf8, int codePage) { this.d = d; this.utf8 = utf8; this.codePage = codePage; }

        void skip(long n) throws IOException {
            if (n < 0 || n > d.length - pos) throw new IOException("Truncated at " + pos);
            pos += (int) n;
        }
        int u8() throws IOException { skip(1); return d[pos - 1] & 0xff; }
        int u16() throws IOException { skip(2); return d[pos - 2] & 0xff | (d[pos - 1] & 0xff) << 8; }
        int i16() throws IOException { return (short) u16(); }
        int i32() throws IOException { skip(4); return PcSave.i32(d, pos - 4); }
        void ints(long n) throws IOException { skip(n * 4); }
        /** A list's length. Every entry takes at least one byte, so a larger number is not a length. */
        int count() throws IOException {
            int n = i32();
            if (n < 0 || n > d.length - pos) throw new IOException("Count " + n + " at " + pos);
            return n;
        }
        int[] array(int n) throws IOException {
            skip(n * 4L);
            int[] out = new int[n];
            for (int i = 0, p = pos - n * 4; i < n; i++, p += 4) out[i] = PcSave.i32(d, p);
            return out;
        }
        byte[] raw(int n) throws IOException {
            skip(n);
            int end = pos, from = pos - n;
            if (n > 0 && d[end - 1] == 0) end--;
            return Arrays.copyOfRange(d, from, end);
        }
        byte[] raw16() throws IOException {
            int n = i16();
            if (n < 0) throw new IOException("Text length at " + pos);
            return raw(n);
        }
        String text16() throws IOException { return text(raw16()); }
        String text32() throws IOException { return text(raw(count())); }
        String text(byte[] b) { return utf8 ? new String(b, StandardCharsets.UTF_8) : WolfConverter.ansi(b, codePage); }
    }

    /** System variables in the system table that Wolfrium stores under the same number (the rest are its own state). */
    private static final int[] SYS_WINDOWS = {0, 1, 2, 3, 4, 17, 18, 19, 7}, SYS_SCREEN = {8, 66, 67, 68, 61, 62, 63, 64, 65};

    private static final class Parser {
        final In in;
        final int v;
        final boolean modern;
        final int after;
        long values;
        final JSONObject numbers = new JSONObject(), strings = new JSONObject(), state = new JSONObject();

        Parser(In in, int version, boolean modern, int after) { this.in = in; v = version; this.modern = modern; this.after = after; }

        JSONObject run() throws IOException, JSONException {
            in.skip(1); in.text16(); in.u16();
            JSONObject xy = new JSONObject().put("numbered", new JSONObject()).put("named", new JSONObject());
            if (modern) arrays(xy);
            map();
            system();
            variables();
            party();
            pictures();
            JSONArray cdb = database();
            if (in.u8() == 1) for (int n = in.count(); n > 0; n--) in.skip(in.u8() < 250 ? 1 : 4);
            if (in.u8() != MARK || in.pos != in.d.length) throw new IOException("End expected at " + in.pos);
            // Without "defaultsVersion": what the file does not hold gets the start values, as with an early Wolfrium save.
            return new JSONObject().put("numbers", numbers).put("strings", strings).put("cdb", cdb).put("xy", xy).put("state", state).put("pc", v);
        }

        /** Counts what is kept, before it is made: a list of empty lists takes far more memory than its bytes in the file. */
        void keep(long n) throws IOException { if ((values += n) > MAX_VALUES) throw new IOException("Too much data at " + in.pos); }

        void sys(int n, int value) throws JSONException { numbers.put(String.valueOf(9000000 + n), value); }

        void arrays(JSONObject xy) throws IOException, JSONException {
            for (String kind : new String[]{"numbered", "named"}) {
                JSONObject to = xy.getJSONObject(kind);
                for (int n = in.count(); n > 0; n--) {
                    String key = kind.equals("named") ? in.text32() : String.valueOf(in.i32());
                    JSONArray columns = new JSONArray();
                    int width = in.u16();
                    keep(1 + width);
                    for (int c = width; c > 0; c--) { int[] a = in.array(in.u16()); keep(a.length); columns.put(ints(a)); }
                    to.put(key, columns);
                }
            }
        }

        void map() throws IOException, JSONException {
            state.put("map", in.i32());
            in.ints(2); // camera
            if (v >= 0x69) {
                int w = in.i32(), h = in.i32(), layers = modern ? in.i32() : 3;
                state.put("mapWidth", w).put("mapHeight", h);
                int at = in.pos;
                if (in.i32() != -1) {
                    if (w < 0 || h < 0 || layers < 0 || w > 10000 || h > 10000 || layers > 100) throw new IOException("Map size");
                    in.pos = at;
                    in.ints((long) w * h * layers);
                }
            }
            in.text32();
            for (int n = v >= 0x8A ? 31 : v >= 0x73 ? 15 : 7; n > 0; n--) in.text32();
            int tiles = in.count();
            in.skip(v >= 0x64 ? tiles * 4L : tiles);
            for (int n = in.count(); n > 0; n--) {
                character();
                if (modern && in.u8() != 0) in.text16();
            }
            if (v >= 0x72) in.ints(11);
            in.ints(in.count());
        }

        /** {x, y, direction} in half tiles, and the graphic. */
        Object[] character() throws IOException {
            in.i32();
            int x = in.i32(), y = in.i32();
            in.i32(); in.u8();
            if (modern) in.ints(2);
            in.i32();
            String graphic = in.text16();
            in.skip(4);
            int direction = in.u16();
            in.skip(4);
            for (int route = 0; route < 2; route++) {
                in.skip(6);
                for (int n = in.count(); n > 0; n--) { in.u8(); in.ints(in.u8()); in.skip(in.u8()); }
            }
            in.skip(15);
            in.ints(in.count());
            if (v >= 0x70) in.skip(2);
            if (v >= 0x73) in.ints(4);
            if (v >= 0x78) in.ints(1);
            if (v >= 0x85) in.ints(3);
            if (v >= 0x8A) {
                for (int n = in.i16(); n > 0; n--) { if (modern) in.i32(); in.text16(); }
                in.i32(); in.u8(); in.ints(2);
            }
            if (v >= 0x8B) in.i32();
            if (v >= 0x8C) in.i32();
            if (modern) {
                for (int n = in.count(); n > 0; n--) in.ints(in.count() * 2L);
                in.i32();
                if (in.i32() == 1) in.ints(6);
                in.i32();
                if (in.u8() != 0) in.ints(8);
            }
            return new Object[]{x, y, direction, graphic};
        }

        void system() throws IOException, JSONException {
            in.skip(2);
            int seconds = in.i32();
            sys(29, seconds); sys(30, (int) Math.max(0, Math.min(Integer.MAX_VALUE, seconds * 1000L)));
            in.i32();
            int music = in.i32(), ambience = -1, channel = 0;
            if (modern) {
                for (int n = in.count(); n > 0; n--) {
                    int c = in.i32(), row = in.i32();
                    if (ambience == -1 && (row >= 0 || row == -3)) { ambience = row; channel = c; } // Wolfrium plays one
                }
            } else ambience = in.i32();
            in.ints(2);
            for (int n : SYS_WINDOWS) sys(n, in.i32());
            // Colour of the screen: now, wanted, before (red, green, blue: -255..255), its times and the flash.
            in.skip(6);
            JSONArray tone = new JSONArray();
            for (int i = 0; i < 3; i++) tone.put(percent(in.i16()));
            state.put("tone", tone);
            in.skip(20);
            for (int n : SYS_SCREEN) sys(n, in.i32());
            in.u8();
            sys(36, in.i16()); sys(15, in.i32()); sys(16, in.i32());
            sys(5, in.i16()); sys(6, in.i16()); sys(40, in.i16()); sys(41, in.i16());
            sys(9, in.i32()); sys(11, in.i32()); sys(10, in.i32());
            in.u8();
            if (v <= 96) in.i32();
            in.i32();
            if (v >= 98) { in.i32(); sys(73, in.i32()); }
            if (v >= 100) {
                in.skip(9);
                for (int n = in.count(); n > 0; n--) in.text32();
                in.ints(in.count());
                in.ints(3); sys(59, in.i32()); sys(60, in.i32());
            }
            if (v >= 101) in.ints(6); // key repeat, kept as Wolfrium's own
            if (v >= 102) in.u16();
            if (v >= 103) { in.text16(); in.text16(); }
            if (v >= 104) in.i32();
            if (v >= 106) { sys(100, in.i32()); sys(101, in.i32()); sys(102, in.i32()); }
            JSONObject noTrack = track("", -1, 100, 100), song = noTrack, sound = noTrack;
            if (v >= 108) {
                song = track(in.text16(), music, in.i32(), in.i32());
                in.i32();
                if (modern) {
                    in.i32();
                    for (int n = in.count(); n > 0; n--) {
                        int c = in.i32();
                        JSONObject t = track(in.text16(), ambience, in.i32(), in.i32());
                        in.ints(2);
                        if (c == channel) sound = t;
                    }
                } else {
                    sound = track(in.text16(), ambience, in.i32(), in.i32());
                    in.i32();
                }
            }
            state.put("music", song).put("ambience", sound).put("bgm", song.getString("file"));
            if (v >= 109) { in.text16(); in.text16(); in.u8(); }
            if (v >= 110) in.u8();
            if (v >= 119) { in.text16(); in.text16(); in.text16(); }
            if (v >= 121) sys(34, in.i32());
            if (v >= 122) sys(42, in.i32());
            if (v >= 124) in.i32();
            if (v >= 126) in.i32();
            if (v >= 128) in.i32();
            if (v >= 129) in.ints(2);
            if (v >= 130) in.i32();
            if (v >= 131) in.i32();
            if (v >= 132) in.ints(4);
            if (v >= 134) in.u8();
            if (v >= 136) in.u8();
            if (v >= 137) in.ints(28);
            if (v >= 0x8A) {
                in.i32(); sys(26, in.i32()); sys(27, in.i32()); in.i32();
                in.text32();
                for (int n = in.count(); n > 0; n--) in.text32();
            }
            if (v >= 0x8D) in.skip(14 + 256 + 2);
            if (v >= 0x8E) in.i32();
            if (after == 2) in.i32();
            if (after == 1) for (int n = in.count(); n > 0; n--) for (int k = in.count(); k > 0; k--) { in.i32(); in.text32(); }
            if (modern) {
                for (int n = in.count(); n > 0; n--) { in.text32(); in.text32(); }
                in.ints(3);
                if (v >= 159) in.i32();
                if (in.i32() != 0) in.i32();
            }
        }

        void variables() throws IOException, JSONException {
            in.i32(); // random number state: another one than Wolfrium's
            for (int map = 0, maps = in.count(); map < maps; map++)
                for (int event = 0, events = in.count(); event < events; event++) {
                    int[] a = in.array(in.u8());
                    keep(Math.min(10, a.length));
                    for (int k = 0; k < a.length && k < 10; k++) if (a[k] != 0) numbers.put(String.valueOf(Memory.mapKey(map, event, k)), a[k]);
                }
            for (int bank = 0, banks = in.count(); bank < banks; bank++) {
                int[] a = in.array(in.count());
                for (int k = 0; bank < 10 && k < a.length && k < 100000; k++) numbers.put(String.valueOf(2000000 + bank * 100000 + k), a[k]);
            }
            for (int k = 0, n = in.count(); k < n; k++) {
                String s = v < 0x6F ? in.text16() : in.text32();
                if (k < 100000) strings.put(String.valueOf(3000000 + k), s);
            }
            for (int ce = 0, n = in.count(); ce < n; ce++) {
                int[] a = in.array(in.u8());
                for (int k = 0; ce < 10000 && k < a.length && k < 100; k++)
                    if (a[k] != 0 && (k < 5 || k > 9)) numbers.put(String.valueOf(Memory.CE_SELF_BASE + ce * 100L + k), a[k]);
            }
            for (int ce = 0, n = in.count(); ce < n; ce++)
                for (int k = 0, slots = in.u8(); k < slots; k++) {
                    String s = v < 0x6F ? in.text16() : in.text32();
                    if (ce < 10000 && k < 5 && !s.isEmpty()) strings.put(String.valueOf(Memory.CE_SELF_BASE + ce * 100L + 5 + k), s);
                }
            if (v >= 149) in.skip(in.count() * 5L);
        }

        void party() throws IOException, JSONException {
            Object[] hero = character();
            state.put("x", hero[0]).put("y", hero[1]).put("direction", (int) hero[2] < 1 || (int) hero[2] > 9 || (int) hero[2] == 5 ? 2 : hero[2]).put("heroGraphic", hero[3]);
            JSONArray followers = new JSONArray();
            for (int n = in.count(); n > 0; n--) followers.put(character()[3]);
            state.put("followers", followers);
            in.skip(2);
            in.ints(in.count());
            if (v >= 0x8A) in.skip(in.count() * 8L);
        }

        void pictures() throws IOException, JSONException {
            JSONArray out = new JSONArray();
            for (int n = in.i16(); n > 0; n--) out.put(picture());
            if (modern) for (int n = in.count(); n > 0; n--) { in.text32(); in.ints(3); }
            state.put("pictures", out);
        }

        JSONObject picture() throws IOException, JSONException {
            int number = in.i32();
            in.skip(2);
            int anchor = in.i16();
            boolean text = in.u8() == 1, window = in.u8() == 1;
            byte[] source = in.raw16();
            int x, y, w, h, pattern, opacity, blend, zoomX, zoomY, angle;
            // Moves are taken at their end, as in Wolfrium's saves.
            if (modern) {
                x = in.i32(); y = in.i32(); in.ints(2); w = in.i32(); h = in.i32();
                pattern = in.i32(); opacity = in.i32(); in.i32(); blend = in.i32(); in.ints(2);
                zoomX = in.i32(); zoomY = in.i32(); in.ints(2); angle = in.i32(); in.i32();
            } else {
                x = in.i32(); y = in.i32(); w = in.i32(); h = in.i32();
                pattern = in.i32(); opacity = in.i32(); blend = in.i32(); in.ints(2);
                zoomX = in.i32(); zoomY = in.i32(); angle = in.i32();
            }
            JSONArray color = new JSONArray();
            for (int i = 0; i < 3; i++) color.put(percent(in.i32()));
            in.ints(3);
            if (v >= 0x69) in.ints(18);
            if (v >= 0x6B) in.u8();
            if (v >= 0x72) { in.skip(2); in.ints(modern ? 16 : 8); }
            in.ints((v >= 0x73 ? 4 + 6 : 0) + (v >= 0x74 ? 5 : 0) + (v >= 0x75 ? 6 : 0) + (v >= 0x76 ? 3 : 0) + (v >= 0x81 ? 6 + 15 : 0) + (v >= 0x87 ? 5 : 0));
            if (v >= 0x89) {
                for (int n = in.count(); n > 0; n--) in.ints(in.count());
                in.ints(modern ? 9 : 7);
                if (modern && in.u8() != 0) in.ints(13);
            }
            // Order of "to" in Pictures.Pic: X, Y, width %, height %, opacity, angle.
            JSONObject o = new JSONObject().put("n", number).put("type", text ? 2 : window ? 3 : 0).put("anchor", anchor).put("blend", blend)
                .put("pattern", Math.max(1, pattern)).put("color", color).put("source", text ? pictureText(source) : in.text(source))
                .put("to", new JSONArray().put(x).put(y).put(zoomX).put(zoomY).put(opacity).put(angle));
            return window ? o.put("w", w).put("h", h) : text ? o : o.put("divX", Math.max(1, w)).put("divY", Math.max(1, h));
        }

        /** Text with its codes stored as 01, length, code: size, colour and outline are put back as \f, \c and \E. */
        String pictureText(byte[] b) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < b.length; ) {
                if (b[i] != 1) {
                    int from = i;
                    while (i < b.length && b[i] != 1) i++;
                    out.append(in.text(Arrays.copyOfRange(b, from, i)));
                    continue;
                }
                int length = i + 1 < b.length ? b[i + 1] & 0xff : 0;
                if (length < 2 || i + 1 + length > b.length) { i += 2; continue; }
                int code = b[i + 2];
                if (length == 2 && code == 5) out.append("\\E");
                else if (length == 5 && code == 3) code(out, 'f', (b[i + 4] & 0xff) - 14, 1);
                else if (length == 6 && code == 2) code(out, 'c', b[i + 5] == 0x0f ? 0 : (b[i + 5] & 0xff) - 14, 0);
                i += 1 + length;
            }
            return out.toString();
        }

        private static void code(StringBuilder out, char letter, int value, int least) {
            if (value >= least && value <= 200) out.append('\\').append(letter).append('[').append(value).append(']');
        }

        JSONArray database() throws IOException, JSONException {
            in.u8();
            JSONArray out = new JSONArray();
            for (int types = in.count(); types > 0; types--) {
                int first = in.i32();
                if (first <= -2) in.i32();
                int[] fields = in.array(first < 0 ? in.count() : first);
                int numeric = 0;
                for (int f : fields) if (f < 2000) numeric++;
                int rows = in.i32();
                if (rows < 0 || rows > 10000) throw new IOException("Database rows");
                keep(1 + rows * (1L + fields.length));
                JSONArray type = new JSONArray();
                for (; rows > 0; rows--) {
                    int[] n = in.array(numeric);
                    String[] s = new String[fields.length - numeric];
                    for (int i = 0; i < s.length; i++) s[i] = in.text32();
                    JSONArray row = new JSONArray();
                    // The last three digits are the field's place among the numbers or the texts (as in DataBase.dat).
                    for (int f : fields) {
                        int at = f % 1000;
                        if (f < 0 || at >= (f < 2000 ? n.length : s.length)) throw new IOException("Database field " + f);
                        row.put(f < 2000 ? (Object) n[at] : s[at]);
                    }
                    type.put(row);
                }
                out.put(type);
            }
            return out;
        }
    }

    /** Colours are stored as an amount added to each channel, -255..255; the editor and Wolfrium use 0..200 %. */
    private static int percent(int amount) { return Math.max(0, Math.min(200, 100 + Math.round(amount * 100 / 255f))); }

    private static JSONArray ints(int[] a) { JSONArray out = new JSONArray(); for (int n : a) out.put(n); return out; }

    /** Row -1: nothing playing (the name of the last one stays in the file); -3: played by file name. */
    private static JSONObject track(String file, int row, int volume, int pitch) throws JSONException {
        boolean on = row >= 0 || row == -3;
        return new JSONObject().put("file", on ? file.replace('\\', '/') : "").put("number", on ? Math.max(-1, row) : -1).put("volume", volume).put("pitch", pitch <= 0 ? 100 : pitch);
    }
}
