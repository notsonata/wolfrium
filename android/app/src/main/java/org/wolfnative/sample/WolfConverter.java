package org.wolfnative.sample;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

/**
 * Java port: converts an extracted WOLF Data folder (2.x/3.x) into the JSON files the engine
 * reads (maps, tilesets, common-events, DataBase/CDataBase/SysDataBase, game, inventory, map-command-counts) plus
 * the game's fonts. The output must equal the Python converter's (checked).
 * Unknown structure fails explicitly, as in the Python version. No Android types: runs on the PC and in the app.
 */
final class WolfConverter {
    private WolfConverter() { }

    static final int MAX_EXPANDED = 64 * 1024 * 1024;
    static final List<String> warnings = new ArrayList<>();

    // ------------------------------------------------------------------ reader

    static final class Reader {
        final byte[] data;
        int pos;
        Charset encoding;
        Boolean trailing;

        Reader(byte[] data, Charset encoding) { this.data = data; this.encoding = encoding; }

        byte[] read(int n) throws IOException, JSONException {
            if (n < 0 || pos + (long) n > data.length) throw new IOException("Truncated at " + pos + ", size " + n);
            byte[] v = Arrays.copyOfRange(data, pos, pos + n); pos += n; return v;
        }
        int peek() { return pos < data.length ? data[pos] & 0xff : -1; }
        int u8() throws IOException, JSONException { if (pos >= data.length) throw new IOException("Truncated at " + pos + ", size 1"); return data[pos++] & 0xff; }
        long u32() throws IOException, JSONException { if (pos + 4 > data.length) throw new IOException("Truncated at " + pos + ", size 4"); long v = (data[pos] & 0xffL) | (data[pos + 1] & 0xffL) << 8 | (data[pos + 2] & 0xffL) << 16 | (data[pos + 3] & 0xffL) << 24; pos += 4; return v; }
        int i32() throws IOException, JSONException { return (int) u32(); }
        int count() throws IOException, JSONException { long n = u32(); if (n > data.length) throw new IOException("Count " + n + " too large at " + pos); return (int) n; }

        String string() throws IOException, JSONException {
            int n = count();
            byte[] b = read(n);
            if (b.length == 0 || b[b.length - 1] != 0) throw new IOException("String not terminated at " + pos);
            byte[] s = Arrays.copyOf(b, b.length - 1);
            if (encoding == WIN1252) return decode1252(s);
            if (encoding == CP932 && foreignCp932(s)) foreign++;
            String v = strict(s, encoding);
            if (v != null) return v;
            v = strict(s, StandardCharsets.UTF_8);
            if (v != null) return v;
            // Editor-truncated multibyte characters exist in real games; keep the rest and report it.
            warnings.add("Invalid " + encoding.name() + " string at " + pos);
            return new String(s, encoding);
        }

        void expect(byte... b) throws IOException, JSONException {
            int offset = pos;
            byte[] got = read(b.length);
            if (!Arrays.equals(got, b)) throw new IOException("At " + offset + ": expected " + hex(b) + ", got " + hex(got));
        }
    }

    private static String strict(byte[] b, Charset cs) {
        try {
            CharsetDecoder d = cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            CharBuffer c = d.decode(ByteBuffer.wrap(b));
            return c.toString();
        } catch (CharacterCodingException e) { return null; }
    }

    static final Charset CP932 = WolfArchive.CP932;
    /** Marker for WOLF 2 text in code page 1252 (decoded by decode1252); see codePage. */
    static final Charset WIN1252 = Charset.forName("ISO-8859-1");

    /**
     * WOLF 2 text code page of the game being converted (932 or 1252). WOLF 2 stores ANSI bytes and the old Game.exe
     * decodes them with the PC's code page: Japanese games are cp932, translations made on Western Windows cp1252
     * (Misao 3.0 in Spanish). See (detect_code_page) for the rule; both converters must agree.
     */
    static int codePage = 932;
    static int foreign;

    /** Neither cp932 (allowing an editor-truncated last character) nor UTF-8: written in another ANSI code page. */
    static boolean foreignCp932(byte[] b) {
        if (strict(b, CP932) != null || b.length > 0 && strict(Arrays.copyOf(b, b.length - 1), CP932) != null) return false;
        return strict(b, StandardCharsets.UTF_8) == null;
    }

    /** cp1252 bytes 0x80-0x9F; the 5 bytes cp1252 leaves undefined keep their own code point, as Windows maps them. */
    private static final char[] CP1252_HIGH = {0x20AC, 0x0081, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160,
        0x2039, 0x0152, 0x008D, 0x017D, 0x008F, 0x0090, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161,
        0x203A, 0x0153, 0x009D, 0x017E, 0x0178};

    static String decode1252(byte[] b) {
        char[] c = new char[b.length];
        for (int i = 0; i < b.length; i++) { int v = b[i] & 0xff; c[i] = v >= 0x80 && v < 0xA0 ? CP1252_HIGH[v - 0x80] : (char) v; }
        return new String(c);
    }

    /** Text of a file of a converted game (a PC save): its code page, or what else the bytes can be. */
    static String ansi(byte[] b, int codePage) {
        if (codePage == 1252) return decode1252(b);
        String s = strict(b, CP932);
        if (s == null) s = strict(b, StandardCharsets.UTF_8);
        return s == null ? new String(b, CP932) : s;
    }

    /** Inverse of decode1252; null if the text has a character outside code page 1252. */
    static byte[] encode1252(String s) {
        byte[] out = new byte[s.length()];
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            int v = -1;
            if (ch < 0x80 || ch >= 0xA0 && ch <= 0xFF) v = ch;
            else for (int k = 0; k < CP1252_HIGH.length; k++) if (CP1252_HIGH[k] == ch) { v = 0x80 + k; break; }
            if (v < 0) return null;
            out[i] = (byte) v;
        }
        return out;
    }
    static final Charset MAC_ROMAN = Charset.isSupported("x-MacRoman") ? Charset.forName("x-MacRoman") : StandardCharsets.ISO_8859_1;

    static Charset encodingFor(int versionHeader) throws IOException, JSONException {
        if (versionHeader == 0x55) return StandardCharsets.UTF_8;
        if (versionHeader == 0x00) return codePage == 1252 ? WIN1252 : CP932;
        throw new IOException("Unknown version header 0x" + Integer.toHexString(versionHeader));
    }

    private static byte[] b(int... v) { byte[] r = new byte[v.length]; for (int i = 0; i < v.length; i++) r[i] = (byte) v[i]; return r; }

    /** A reader over the payload: LZ4-decompressed when the file stores an LZ4 block (WOLF 3.5+), else the same reader. */
    static Reader maybeLz4(Reader r, int headerSize, boolean[] compressed) throws IOException, JSONException {
        compressed[0] = false;
        if (r.data.length >= r.pos + 8) {
            ByteBuffer h = ByteBuffer.wrap(r.data, r.pos, 8).order(ByteOrder.LITTLE_ENDIAN);
            long size = h.getInt() & 0xffffffffL, packed = h.getInt() & 0xffffffffL;
            if (packed == r.data.length - headerSize && size > 0 && size <= MAX_EXPANDED) {
                r.pos += 8;
                Reader out = new Reader(lz4Block(r.read((int) packed), (int) size), r.encoding);
                compressed[0] = true;
                return out;
            }
        }
        return r;
    }

    /** LZ4 block format decoder (lz4 Block Format specification). */
    static byte[] lz4Block(byte[] src, int size) throws IOException, JSONException {
        byte[] dst = new byte[size];
        int s = 0, d = 0;
        while (s < src.length) {
            int token = src[s++] & 0xff;
            int lit = token >>> 4;
            if (lit == 15) { int x; do { x = src[s++] & 0xff; lit += x; } while (x == 255); }
            if (d + lit > size || s + lit > src.length) throw new IOException("LZ4 literals out of range");
            System.arraycopy(src, s, dst, d, lit); s += lit; d += lit;
            if (s >= src.length) break; // last sequence has no match
            int offset = (src[s] & 0xff) | (src[s + 1] & 0xff) << 8; s += 2;
            int len = token & 15;
            if (len == 15) { int x; do { x = src[s++] & 0xff; len += x; } while (x == 255); }
            len += 4;
            if (offset == 0 || offset > d || d + len > size) throw new IOException("LZ4 match out of range");
            for (int k = 0; k < len; k++, d++) dst[d] = dst[d - offset];
        }
        if (d != size) throw new IOException("LZ4 size mismatch");
        return dst;
    }

    // ------------------------------------------------------------------ commands, pages, events, maps

    static JSONObject routeCommand(Reader r) throws IOException, JSONException {
        JSONObject o = new JSONObject();
        o.put("code", r.u8());
        int n = r.u8();
        JSONArray a = new JSONArray(); for (int i = 0; i < n; i++) a.put(r.i32());
        o.put("args", a);
        r.expect(b(1, 0));
        return o;
    }

    static JSONObject command(Reader r) throws IOException, JSONException {
        int count = r.u8();
        JSONObject o = new JSONObject();
        if (count == 0) return o.put("code", 0).put("args", new JSONArray()).put("depth", 0).put("strings", new JSONArray());
        o.put("code", r.u32());
        JSONArray a = new JSONArray(); for (int i = 0; i < count - 1; i++) a.put(r.i32());
        o.put("args", a);
        o.put("depth", r.u8());
        int ns = r.u8();
        JSONArray s = new JSONArray(); for (int i = 0; i < ns; i++) s.put(r.string());
        o.put("strings", s);
        int flag = r.u8();
        if (flag == 1) {
            JSONArray h = new JSONArray(); for (byte x : r.read(6)) h.put(x & 0xff);
            o.put("routeHeader", h);
            int n = r.count();
            JSONArray route = new JSONArray(); for (int i = 0; i < n; i++) route.put(routeCommand(r));
            o.put("route", route);
        } else if (flag != 0) throw new IOException("Command terminator " + flag + " at " + r.pos);
        if (r.trailing == null) r.trailing = r.peek() == 0;
        if (r.trailing) r.expect(b(0));
        return o;
    }

    static JSONArray bytesList(byte[] v) { JSONArray a = new JSONArray(); for (byte x : v) a.put(x & 0xff); return a; }

    static JSONObject page(Reader r) throws IOException, JSONException {
        r.expect(b(0x79));
        JSONObject p = new JSONObject();
        p.put("chip", r.u32()).put("graphic", r.string()).put("direction", r.u8()).put("frame", r.u8()).put("opacity", r.u8())
         .put("blend", r.u8()).put("trigger", r.u8());
        p.put("conditions", bytesList(r.read(4)));
        JSONArray cv = new JSONArray(); for (int i = 0; i < 4; i++) cv.put(r.i32());
        JSONArray cvl = new JSONArray(); for (int i = 0; i < 4; i++) cvl.put(r.i32());
        p.put("conditionVariables", cv).put("conditionValues", cvl);
        p.put("movement", bytesList(r.read(4))).put("flags", r.u8()).put("routeFlags", r.u8());
        int nr = r.count();
        JSONArray route = new JSONArray(); for (int i = 0; i < nr; i++) route.put(routeCommand(r));
        p.put("route", route);
        int nc = r.count();
        JSONArray cmds = new JSONArray(); for (int i = 0; i < nc; i++) cmds.put(command(r));
        p.put("commands", cmds);
        long marker = r.u32();
        if (marker != 3 && marker != 4) throw new IOException("Page footer " + marker + " at " + (r.pos - 4));
        p.put("shadow", r.u8()).put("collision", bytesList(r.read(2)));
        if (marker == 4) p.put("footerExtra", r.u8()); // WOLF 3.73x: one more byte (meaning not measured)
        r.expect(b(0x7a));
        return p;
    }

    static JSONObject event(Reader r) throws IOException, JSONException {
        r.expect(b(0x6f, 0x39, 0x30, 0, 0));
        JSONObject e = new JSONObject();
        e.put("id", r.u32()).put("name", r.string()).put("x", r.u32()).put("y", r.u32());
        int count = r.count();
        r.expect(b(0, 0, 0, 0));
        JSONArray pages = new JSONArray(); for (int i = 0; i < count; i++) pages.put(page(r));
        e.put("pages", pages);
        r.expect(b(0x70));
        return e;
    }

    static JSONObject readMap(String fileName, byte[] bytes) throws IOException, JSONException {
        Reader r = new Reader(bytes, StandardCharsets.UTF_8);
        byte[] magic = new byte[16]; System.arraycopy("WOLFM".getBytes(StandardCharsets.US_ASCII), 0, magic, 10, 5);
        r.expect(magic);
        int header = r.u8(); r.encoding = encodingFor(header);
        r.expect(b(0, 0, 0));
        long unknown = r.u32(); int version = r.u8();
        if ((unknown != 0x64 && unknown != 0x65 && unknown != 0x67) || (version != 0x65 && version != 0x66 && version != 0x67 && version != 0x69))
            throw new IOException("Unknown map version 0x" + Long.toHexString(unknown) + "/0x" + Integer.toHexString(version));
        boolean[] compressed = new boolean[1];
        r = maybeLz4(r, 33, compressed);
        if (version == 0x69 && !compressed[0]) throw new IOException("Invalid map compressed size");
        JSONObject m = new JSONObject();
        m.put("file", fileName).put("title", r.string()).put("tileset", r.u32());
        long width = r.u32(), height = r.u32(), eventCount = r.u32();
        m.put("width", width).put("height", height).put("eventCount", eventCount);
        long layers, stored;
        if (version == 0x69) { layers = r.u32(); stored = r.u32(); m.put("layerCount", layers).put("layerMetadata", stored); } // in use, stored
        else { layers = stored = 3; m.put("layerCount", 3); }
        long tiles = width * height * layers, skip = width * height * Math.max(0, stored - layers);
        JSONArray t = new JSONArray();
        if (r.pos + 4 <= r.data.length && (r.data[r.pos] & r.data[r.pos + 1] & r.data[r.pos + 2] & r.data[r.pos + 3]) == (byte) 0xff) {
            r.pos += 4; m.put("tiles", t).put("tilesAbsent", true); // no tile block (mps.ksy, see)
        } else {
            for (long i = 0; i < tiles; i++) t.put(r.u32());
            r.pos += (int) (skip * 4); // layers stored beyond the layer count (a WOLF 3.738 map stores 5 with 3 in use)
            m.put("tiles", t);
        }
        JSONArray events = new JSONArray(); for (long i = 0; i < eventCount; i++) events.put(event(r));
        m.put("events", events);
        r.expect(b(0x66));
        if (r.pos != r.data.length) throw new IOException("Trailing map bytes: " + (r.data.length - r.pos));
        m.put("format", new JSONObject().put("header", header).put("version", version).put("compressed", compressed[0]));
        return m;
    }

    // ------------------------------------------------------------------ containers

    /** WOLF data container header: 00 'W' 00 00 'O' 'L' <header> <kind> 00 <version>; returns {reader, header, version}. */
    static Object[] openContainer(byte[] bytes, byte k1, byte k2) throws IOException, JSONException {
        Reader r = new Reader(bytes, StandardCharsets.UTF_8);
        r.expect(b(0, 'W', 0, 0, 'O', 'L'));
        int header = r.u8(); r.encoding = encodingFor(header);
        r.expect(k1, k2, (byte) 0);
        return new Object[]{r, header, r.u8()};
    }

    static JSONArray readTilesets(byte[] bytes) throws IOException, JSONException {
        Object[] c = openContainer(bytes, (byte) 'F', (byte) 'M');
        Reader r = (Reader) c[0]; int version = (Integer) c[2];
        if (version != 0xd1 && version != 0xd2 && version != 0xd3) throw new IOException("Unknown tileset version 0x" + Integer.toHexString(version));
        int autos = version >= 0xd2 ? 31 : 15;
        JSONArray result = new JSONArray();
        int n = r.count();
        for (int i = 0; i < n; i++) {
            JSONObject t = new JSONObject();
            t.put("name", r.string()).put("base", r.string());
            JSONArray auto = new JSONArray(); for (int k = 0; k < autos; k++) auto.put(r.string());
            for (int k = autos; k < 31; k++) auto.put("");
            t.put("auto", auto).put("autoCount", autos);
            r.expect(b(0xff)); t.put("tags", bytesList(r.read(r.count())));
            r.expect(b(0xff));
            int np = r.count();
            JSONArray pass = new JSONArray(); for (int k = 0; k < np; k++) pass.put(r.u32());
            t.put("passability", pass);
            result.put(t);
        }
        r.expect(b(0xcf));
        if (r.pos != r.data.length) throw new IOException("Trailing tileset bytes");
        return result;
    }

    static JSONArray readCommonEvents(byte[] bytes) throws IOException, JSONException {
        Object[] c = openContainer(bytes, (byte) 'F', (byte) 'C');
        Reader r = maybeLz4((Reader) c[0], 19, new boolean[1]);
        JSONArray events = new JSONArray();
        int n = r.count();
        for (int i = 0; i < n; i++) {
            r.expect(b(0x8e));
            JSONObject e = new JSONObject();
            e.put("id", r.u32()).put("condition", r.u8()).put("variable", r.i32()).put("value", r.i32())
             .put("numberArgs", r.u8()).put("stringArgs", r.u8()).put("name", r.string());
            int nc = r.count();
            JSONArray cmds = new JSONArray(); for (int k = 0; k < nc; k++) cmds.put(command(r));
            e.put("commands", cmds);
            r.expect(b(1, 0, 0, 0, 0)); e.put("memo", r.string());
            e.put("returnId", 0xFFFFFFFFL);
            int marker = r.u8();
            if (marker == 0x8f) {
                e.put("argNames", strings(r, r.count()));
                e.put("argTypes", bytesList(r.read(r.count())));
                int no = r.count(); JSONArray opts = new JSONArray(); for (int k = 0; k < no; k++) opts.put(strings(r, r.count()));
                e.put("argOptions", opts);
                int nv = r.count(); JSONArray vals = new JSONArray(); for (int k = 0; k < nv; k++) vals.put(ints(r, r.count()));
                e.put("argValues", vals);
                e.put("argDefaults", ints(r, r.count()));
                marker = r.u8();
            }
            if (marker == 0x90) {
                e.put("color", r.u32());
                e.put("variableNames", strings(r, 100));
                marker = r.u8();
            }
            boolean returns = marker == 0x91;
            if (returns) { r.expect(b(1, 0, 0, 0, 0)); marker = r.u8(); }
            if (marker == 0x92) {
                if (returns) { e.put("returnName", r.string()); e.put("returnId", r.u32()); r.expect(b(0x92)); }
            } else throw new IOException("Common event " + e.get("id") + ": unexpected section marker 0x" + Integer.toHexString(marker) + " at " + r.pos);
            events.put(e);
        }
        int rest = r.data.length - r.pos;
        if (rest > 1 || rest == 1 && "\u0092\u008f\u0090\u0091".indexOf((char) (r.data[r.pos] & 0xff)) < 0)
            throw new IOException("Common footer at " + r.pos);
        return events;
    }

    private static JSONArray strings(Reader r, int n) throws IOException, JSONException { JSONArray a = new JSONArray(); for (int i = 0; i < n; i++) a.put(r.string()); return a; }
    private static JSONArray ints(Reader r, int n) throws IOException, JSONException { JSONArray a = new JSONArray(); for (int i = 0; i < n; i++) a.put(r.i32()); return a; }

    static JSONObject readDatabase(byte[] bytes) throws IOException, JSONException {
        Object[] c = openContainer(bytes, (byte) 'F', (byte) 'M');
        int header = (Integer) c[1], version = (Integer) c[2];
        Reader r = maybeLz4((Reader) c[0], 19, new boolean[1]);
        JSONArray types = new JSONArray();
        int nt = r.count();
        for (int t = 0; t < nt; t++) {
            r.expect(b(0xfe, 0xff, 0xff, 0xff));
            long mode = r.u32();
            int np = r.count();
            // Mode 0x1D4C0 (120000) carries a string before the field list (UberWolf Database.hpp STRING_INDICATOR).
            String modeText = mode == 0x1D4C0 ? r.string() : null;
            long[] props = new long[np]; int numbers = 0;
            for (int i = 0; i < np; i++) { props[i] = r.u32(); if (props[i] / 1000 == 1) numbers++; }
            int strings = np - numbers;
            JSONArray rows = new JSONArray();
            int nr = r.count();
            for (int d = 0; d < nr; d++) {
                int[] ns = new int[numbers]; for (int i = 0; i < numbers; i++) ns[i] = r.i32();
                String[] ss = new String[strings]; for (int i = 0; i < strings; i++) ss[i] = r.string();
                JSONArray row = new JSONArray();
                for (long p : props) {
                    int idx = (int) (p % 1000);
                    if (p / 1000 == 1) { if (idx >= ns.length) throw new IOException("Field index out of range"); row.put(ns[idx]); }
                    else { if (idx >= ss.length) throw new IOException("Field index out of range"); row.put(ss[idx]); }
                }
                rows.put(row);
            }
            JSONArray pa = new JSONArray(); for (long p : props) pa.put(p);
            JSONObject type = new JSONObject().put("mode", mode).put("properties", pa).put("rows", rows);
            if (modeText != null) type.put("modeText", modeText);
            types.put(type);
        }
        int footer = r.u8();
        if (r.pos != r.data.length) throw new IOException("Trailing database bytes");
        return new JSONObject().put("types", types).put("footer", footer).put("format", new JSONObject().put("header", header).put("version", version));
    }

    /** DataBase .project: type, field and data names (used by name-based DB commands). */
    static JSONArray readProject(String name, byte[] bytes, Charset encoding) throws IOException, JSONException {
        Reader r = new Reader(bytes, encoding);
        JSONArray types = new JSONArray();
        int nt = r.count();
        for (int i = 0; i < nt; i++) {
            JSONObject t = new JSONObject();
            t.put("name", r.string());
            t.put("fields", strings(r, r.count()));
            t.put("data", strings(r, r.count()));
            t.put("memo", r.string());
            int n = r.count();
            if (n != 100) throw new IOException(name + ": special function block " + n + " != 100");
            t.put("fieldSpecial", bytesList(r.read(n)));
            t.put("fieldMemos", strings(r, r.count()));
            int no = r.count(); JSONArray opts = new JSONArray(); for (int k = 0; k < no; k++) opts.put(strings(r, r.count()));
            t.put("fieldOptions", opts);
            int nv = r.count(); JSONArray vals = new JSONArray();
            for (int k = 0; k < nv; k++) { int m = r.count(); JSONArray v = new JSONArray(); for (int q = 0; q < m; q++) v.put(r.u32()); vals.put(v); }
            t.put("fieldOptionValues", vals);
            t.put("fieldDefaults", ints(r, r.count()));
            types.put(t);
        }
        if (r.pos != r.data.length) throw new IOException("Trailing project bytes in " + name + ": " + (r.data.length - r.pos));
        return types;
    }

    static JSONObject readGameSettings(byte[] bytes) throws IOException, JSONException {
        Reader r = new Reader(bytes, StandardCharsets.UTF_8);
        r.expect(b(0, 'W', 0, 0, 'O', 'L', 0, 'F', 'M'));
        int header = r.u8(); r.encoding = encodingFor(header);
        byte[] settings = r.read(r.count());
        int ns = r.count();
        String[] strings = new String[ns]; for (int i = 0; i < ns; i++) strings[i] = r.string();
        long size = r.u32();
        int sizeEnd = r.pos;
        r.u32();
        int nshort = r.count();
        int[] shorts = new int[nshort];
        for (int i = 0; i < nshort; i++) { byte[] s = r.read(2); shorts[i] = (s[0] & 0xff) | (s[1] & 0xff) << 8; }
        if (settings.length < 13 || strings.length < 8 || shorts.length < 16) throw new IOException("Incomplete game configuration");
        if (size != bytes.length - 1) {
            // Translated WOLF 3 data can retain the pre-translation length. Check the complete
            // fixed tail (including offsets and random bytes) instead of rewriting the user's file.
            int footer = bytes[bytes.length - 1] & 255;
            boolean valid = header == 0x55 && bytes.length - sizeEnd == 28997
                && (footer == 0xC3 || footer == 0xC4) && nshort >= 19
                && shorts[16] > 0 && shorts[17] > 0;
            int start = r.pos + 8;
            for (int i = 0; valid && i < 2; i++) {
                long offset = r.u32();
                valid = offset >= start && offset < bytes.length - 1;
            }
            for (int i = start; valid && i < bytes.length - 1; i++) valid = bytes[i] >= 0;
            if (!valid) throw new IOException("Game.dat file length mismatch");
            warnings.add("Game.dat: stale file length " + size + ", verified tail at actual length " + (bytes.length - 1));
        }
        int width, height, version;
        if (shorts.length >= 19) { width = shorts[16]; height = shorts[17]; version = shorts[18]; }
        else { int tile = settings[0] & 0xff; width = 20 * tile; height = 15 * tile; version = 0; }
        JSONArray fonts = new JSONArray(); for (int i = 3; i < 7 && i < strings.length; i++) fonts.put(strings[i]);
        int[] st = new int[settings.length]; for (int i = 0; i < st.length; i++) st[i] = settings[i] & 0xff;
        JSONArray speeds = new JSONArray(); for (int i = 1; i < 15; i++) speeds.put(shorts[i]);
        return new JSONObject().put("schemaVersion", 1).put("formatFamily", header == 0x55 ? "wolf3" : "wolf2")
            .put("title", strings[0]).put("heroGraphic", strings[7]).put("fonts", fonts)
            .put("tileSize", st[0]).put("spriteDirections", st[1]).put("animationPatterns", st[7])
            .put("fps", st[4]).put("screenWidth", width).put("screenHeight", height).put("engineVersion", version)
            .put("behaviorVersion", shorts[15]).put("moveWidth", st[8]).put("heroHitbox", st[9]).put("moveDirections", st[2])
            .put("textPadding", st[10]).put("lineSpacing", st[11]).put("choiceSpacing", st[12]).put("moveSpeeds", speeds);
    }

    // ------------------------------------------------------------------ fonts (TrueType/OpenType "name" table)

    /** Family/full names (name IDs 1, 4, 16) of a .ttf/.otf, or of every font in a .ttc. */
    static List<String> fontNames(byte[] f) {
        Set<String> names = new LinkedHashSet<>();
        for (FontFace face : fontFaces(ByteBuffer.wrap(f))) names.addAll(face.names);
        return new ArrayList<>(names);
    }

    static final class FontFace {
        final Set<String> names = new LinkedHashSet<>(), postscript = new LinkedHashSet<>();
        final int index;
        int styleDistance;
        FontFace(int index) { this.index = index; }
    }

    /** Keep collection indices and style metadata at runtime. The converter's JSON still lists family/full names. */
    static List<FontFace> fontFaces(ByteBuffer data) {
        List<FontFace> faces = new ArrayList<>();
        try {
            ByteBuffer b = data.duplicate().order(ByteOrder.BIG_ENDIAN);
            boolean collection = b.getInt(0) == 0x74746366;
            int n = collection ? b.getInt(8) : 1;
            if (n > 256) return faces;
            for (int faceIndex = 0; faceIndex < n; faceIndex++) {
                int off = collection ? b.getInt(12 + 4 * faceIndex) : 0;
                FontFace face = new FontFace(faceIndex);
                int tables = b.getShort(off + 4) & 0xffff;
                if (tables > 1024) break;
                for (int i = 0; i < tables; i++) {
                    int rec = off + 12 + 16 * i;
                    if (b.getInt(rec) == 0x4f532f32 && b.getInt(rec + 12) >= 64) { // OS/2
                        int os = b.getInt(rec + 8);
                        face.styleDistance = Math.abs((b.getShort(os + 4) & 0xffff) - 400)
                            + ((b.getShort(os + 62) & 1) != 0 ? 1000 : 0);
                    }
                    if (b.getInt(rec) != 0x6e616d65) continue; // 'name'
                    int table = b.getInt(rec + 8), count = b.getShort(table + 2) & 0xffff, strings = table + (b.getShort(table + 4) & 0xffff);
                    for (int k = 0; k < count; k++) {
                        int nr = table + 6 + 12 * k;
                        int platform = b.getShort(nr) & 0xffff, encoding = b.getShort(nr + 2) & 0xffff, id = b.getShort(nr + 6) & 0xffff;
                        int len = b.getShort(nr + 8) & 0xffff, at = strings + (b.getShort(nr + 10) & 0xffff);
                        if ((id != 1 && id != 4 && id != 16 && id != 6) || len > 2048) continue;
                        if (face.names.size() + face.postscript.size() >= 512) break;
                        byte[] f = new byte[len];
                        b.position(at);
                        b.get(f);
                        String s = null;
                        if (platform == 3 || platform == 0) s = new String(f, StandardCharsets.UTF_16BE);
                        else if (platform == 1 && encoding == 0) s = new String(f, MAC_ROMAN);
                        else if (platform == 1 && encoding == 1) s = new String(f, CP932);
                        if (s != null && !s.trim().isEmpty()) (id == 6 ? face.postscript : face.names).add(s.trim());
                    }
                    break;
                }
                if (!face.names.isEmpty()) faces.add(face);
            }
        } catch (RuntimeException ignored) { }
        return faces;
    }

    // ------------------------------------------------------------------ whole conversion

    static File find(File folder, String name) throws IOException, JSONException {
        File exact = new File(folder, name);
        if (exact.exists()) return exact;
        File[] list = folder.listFiles();
        if (list != null) for (File p : list) if (p.getName().equalsIgnoreCase(name)) return p;
        throw new java.io.FileNotFoundException(new File(folder, name).getPath());
    }

    /** Reads a BasicData file, removing WOLF Pro 3.5 protection (WolfProCrypt) when present. */
    private static byte[] read(File f) throws IOException, JSONException {
        byte[] d = Files.readAllBytes(f.toPath());
        String name = f.getName();
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".project")) {
            File dat;
            try { dat = find(f.getParentFile(), name.substring(0, name.length() - 8) + ".dat"); }
            catch (java.io.FileNotFoundException missing) { return d; }
            if (dat.isFile()) {
                byte[] head = new byte[143];
                try (java.io.InputStream in = new java.io.FileInputStream(dat)) {
                    int n = 0, r;
                    while (n < head.length && (r = in.read(head, n, head.length - n)) > 0) n += r;
                    if (n == head.length && WolfProCrypt.isProtectedData(head)) return WolfProCrypt.unprotectProject(d);
                }
            }
            return d;
        }
        return WolfProCrypt.unprotectData(name, d);
    }
    private static void write(File out, String name, String text) throws IOException, JSONException { Files.write(new File(out, name).toPath(), text.getBytes(StandardCharsets.UTF_8)); }

    /** Converts `data` (extracted Data folder) into `out`. gameRoot: folder with Game.exe whose fonts are packaged (may be null). */
    static JSONObject convert(File data, File out, File gameRoot) throws Exception {
        warnings.clear();
        out.mkdirs();
        // Inventory (paths relative to Data, sizes, SHA-256), sorted as the Python converter does.
        List<File> files = new ArrayList<>();
        collect(data, files);
        List<String[]> inv = new ArrayList<>();
        for (File f : files) inv.add(new String[]{"Data/" + data.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/'), f.getPath()});
        inv.sort(Comparator.comparing(x -> x[0]));
        JSONArray inventory = new JSONArray();
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[1 << 16];
        for (String[] e : inv) inventory.put(inventoryEntry(e[0], new File(e[1]), sha, buffer));
        write(out, "inventory.json", inventory.toString());
        File basic = find(data, "BasicData"), mapdir = find(data, "MapData");
        codePage = detectCodePage(mapdir, basic);
        File[] mapFiles = mapdir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".mps"));
        Arrays.sort(mapFiles, Comparator.comparing((File f) -> f.getName().toLowerCase(Locale.ROOT)));
        // maps.json is an index; each map goes to maps/<file>.json ("split"), loaded when the player enters it, so large
        // games (Aika Kenran: 395 maps, 77 MB of JSON) are never held whole. Each entry keeps what is read across maps:
        // the key codes of 123 key input (WolfKeys) and the command counts.
        JSONArray maps = new JSONArray();
        File mapOut = new File(out, "maps");
        mapOut.mkdirs();
        TreeMap<Long, Integer> counts = new TreeMap<>();
        for (File m : mapFiles) {
            // Unused broken map files exist in real games and Game.exe only reads a map on entry: keep the error (see).
            try {
                JSONObject map = readMap(m.getName(), read(m));
                TreeSet<Integer> keys = new TreeSet<>();
                JSONArray events = map.getJSONArray("events");
                for (int e = 0; e < events.length(); e++) {
                    JSONArray pages = events.getJSONObject(e).getJSONArray("pages");
                    for (int p = 0; p < pages.length(); p++) {
                        JSONArray cmds = pages.getJSONObject(p).getJSONArray("commands");
                        for (int k = 0; k < cmds.length(); k++) {
                            JSONObject c = cmds.getJSONObject(k);
                            counts.merge(c.getLong("code"), 1, Integer::sum);
                            JSONArray a = c.optJSONArray("args");
                            int flags = a == null ? 0 : a.optInt(1, 0);
                            if (c.optInt("code") == 123 && ((flags >> 8) & 15) == 1 && (flags & 0x1000) != 0 && a.length() > 2) keys.add(a.optInt(2));
                        }
                    }
                }
                write(mapOut, m.getName() + ".json", map.toString());
                maps.put(new JSONObject().put("file", m.getName()).put("split", true).put("keyCodes", new JSONArray(keys)));
            }
            catch (IOException | RuntimeException ex) {
                if (WolfImporter.noSpace(ex)) throw ex; // a full disk is not a broken map
                maps.put(new JSONObject().put("file", m.getName()).put("error", pyName(ex) + ": " + ex.getMessage()).put("events", new JSONArray()));
                warnings.add("Unreadable map " + m.getName() + ": " + ex.getMessage());
            }
        }
        write(out, "maps.json", maps.toString());
        write(out, "tilesets.json", readTilesets(read(find(basic, "TileSetData.dat"))).toString());
        JSONArray common = readCommonEvents(read(find(basic, "CommonEvent.dat")));
        write(out, "common-events.json", common.toString());
        JSONObject system = null;
        for (String name : new String[]{"DataBase", "CDataBase", "SysDataBase"}) {
            JSONObject db = readDatabase(read(find(basic, name + ".dat")));
            JSONArray project = readProject(name, read(find(basic, name + ".project")), encodingFor(db.getJSONObject("format").getInt("header")));
            JSONArray types = db.getJSONArray("types");
            if (project.length() != types.length()) throw new IOException(name + ": project has " + project.length() + " types, data has " + types.length());
            for (int i = 0; i < types.length(); i++) {
                JSONObject t = types.getJSONObject(i), p = project.getJSONObject(i);
                t.put("name", p.get("name")).put("fieldNames", p.get("fields")).put("dataNames", p.get("data")).put("fieldDefaults", p.get("fieldDefaults"));
            }
            write(out, name + ".json", db.toString());
            if (name.equals("SysDataBase")) system = db;
        }
        JSONObject config = readGameSettings(read(find(basic, "Game.dat")));
        JSONArray initial = validateStartMap(system, maps);
        config.put("startMap", initial.get(0)).put("startX", initial.get(1)).put("startY", initial.get(2));
        config.put("textCodePage", "wolf3".equals(config.getString("formatFamily")) ? 65001 : codePage);
        config.put("fontFiles", packageFonts(gameRoot, out));
        write(out, "game.json", config.toString(2));
        JSONObject cc = new JSONObject(); for (Map.Entry<Long, Integer> e : counts.entrySet()) cc.put(String.valueOf(e.getKey()), e.getValue());
        write(out, "map-command-counts.json", cc.toString(2));
        return config;
    }

    /**
     * One inventory.json entry: size and SHA-256 of the file as stored (no Pro unprotection). Read in pieces, so a
     * large movie in Data is never held whole.
     */
    static JSONObject inventoryEntry(String path, File file, MessageDigest sha, byte[] buffer) throws IOException, JSONException {
        long size = 0;
        sha.reset();
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            for (int n; (n = in.read(buffer)) != -1; size += n) sha.update(buffer, 0, n);
        }
        return new JSONObject().put("path", path).put("bytes", size).put("sha256", hex(sha.digest()));
    }

    /** detect_code_page: 1252 when any event/database string is foreign to cp932. */
    static int detectCodePage(File mapdir, File basic) throws Exception {
        codePage = 932;
        foreign = 0;
        List<String> saved = new ArrayList<>(warnings);
        File[] mapFiles = mapdir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".mps"));
        if (mapFiles != null) for (File m : mapFiles) {
            try { readMap(m.getName(), read(m)); } catch (IOException | RuntimeException ignored) { } // reported by the real pass
        }
        readCommonEvents(read(find(basic, "CommonEvent.dat")));
        for (String name : new String[]{"DataBase", "CDataBase", "SysDataBase"}) readDatabase(read(find(basic, name + ".dat")));
        warnings.clear(); warnings.addAll(saved);
        return foreign > 0 ? 1252 : 932;
    }

    static JSONArray validateStartMap(JSONObject system, JSONArray maps) throws IOException, JSONException {
        JSONArray initial = system.getJSONArray("types").getJSONObject(7).getJSONArray("rows").getJSONArray(0);
        JSONArray entries = system.getJSONArray("types").getJSONObject(0).getJSONArray("rows");
        int index = initial.getInt(0);
        if (index < 0 || index >= entries.length()) throw new IOException("Start map index out of range: " + index);
        String path = entries.getJSONArray(index).getString(0).replace('\\', '/');
        String file = path.substring(path.lastIndexOf('/') + 1);
        boolean found = false;
        for (int i = 0; i < maps.length(); i++) if (maps.getJSONObject(i).getString("file").equalsIgnoreCase(file) && !maps.getJSONObject(i).has("error")) found = true;
        if (file.isEmpty() || !found) throw new IOException("Start map not extracted: " + path);
        return initial;
    }

    static JSONObject packageFonts(File gameRoot, File out) throws IOException, JSONException {
        File target = new File(out, "fonts");
        File[] old = target.listFiles();
        if (old != null) for (File f : old) f.delete();
        JSONObject names = new JSONObject();
        File[] list = gameRoot == null ? null : gameRoot.listFiles();
        if (list == null) return names;
        Arrays.sort(list, Comparator.comparing(File::getName));
        for (File f : list) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (!f.isFile() || !(n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) continue;
            target.mkdirs();
            byte[] bytes = read(f);
            Files.write(new File(target, f.getName()).toPath(), bytes);
            for (String name : fontNames(bytes)) if (!names.has(name)) names.put(name, f.getName());
        }
        return names;
    }

    /** Python's exception class name for the same failure, so both converters write the same error text. */
    private static String pyName(Exception ex) { return "ValueError"; }

    private static void collect(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) { if (f.isDirectory()) collect(f, out); else out.add(f); }
    }

    private static String hex(byte[] d) { StringBuilder s = new StringBuilder(); for (byte x : d) s.append(String.format("%02x", x)); return s.toString(); }
}
