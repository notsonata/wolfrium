package org.wolfnative.sample;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WOLF 3.x variable call values. Numbers below 1000000 are literals; known ranges are references.
 * Relative ranges (this event, this common event) resolve through {@link Ctx}.
 * Address layout follows the editor's documented call values; DB and info ranges are partial.
 */
final class Memory {
    private static String T(String es, String en) { return AppLanguage.tr(es, en); }
    static final class Ctx {
        final int mapId, eventId, ceId;
        Ctx(int mapId, int eventId, int ceId) { this.mapId = mapId; this.eventId = eventId; this.ceId = ceId; }
    }
    /** Engine-owned values (event and hero information). */
    interface Live {
        /** Character information (manual: 9100000+10*Y+X). eventId -2 = hero. Items: 0/1 X/Y, 2/3 precise X/Y, 4 height, 5 shadow, 6 direction. */
        int info(int eventId, int item);
        void setInfo(int eventId, int item, int value);
        String infoString(int eventId, int item);
        /** Engine-provided system variable 9000000+n (SysDataBase type 6), or null when it is plain storage. */
        Integer system(int n);
        /** Engine-provided system string 9900000+n (SysDataBase type 5), or null when it is plain storage. */
        String systemString(int n);
        /** Writes an engine-owned system string (e.g. 10 leader sprite); false when it is plain storage. */
        boolean setSystemString(int n, String value);
        void warn(String key);
    }

    static final int CE_SELF_BASE = 15000000;
    final HashMap<Long, Integer> numbers = new HashMap<>();
    final HashMap<Long, String> strings = new HashMap<>();
    final Database[] db = new Database[3]; // 0 user, 1 changeable, 2 system
    /** XY arrays (WOLF 3.5+, commands 255/257): numbered and named arrays are kept apart (manual 04ev_db). */
    final HashMap<Integer, XyArray> xyNumbered = new HashMap<>();
    final HashMap<String, XyArray> xyNamed = new HashMap<>();
    final boolean earlyPlayer;
    final WolfRandom random;
    Memory() { this(false); }
    Memory(boolean earlyPlayer) {
        this.earlyPlayer = earlyPlayer;
        random = new WolfRandom(earlyPlayer);
    }

    /** Shared by Sys110, variable calls 8000000..8999999, command 121 and movement.
     * Players 2.0x (00415fc0), 2.22 (004174a0) and 3.69 use the same sequence.
     * A read of Sys110 never consumes the next number. */
    static final class WolfRandom {
        private final boolean keepZero;
        private int state = tickSeed();
        WolfRandom(boolean keepZero) { this.keepZero = keepZero; }
        private static int tickSeed() {
            return 1 + (int)Math.floorMod(System.nanoTime() / 1000000L, 2000000000L);
        }
        int state() { return state; }
        void seed(int value) { state = value == 0 && !keepZero ? tickSeed() : value; }
        private int next() {
            long n = Integer.toUnsignedLong(state);
            do { n = n * 16807L % 2147483647L; } while (n > 2000000000L);
            seed((int)n);
            return state;
        }
        int nextInt(int bound) { return next() % bound; }
        int between(int a, int b) {
            // The subtraction wraps in 32 bits before abs and the unsigned remainder.
            long width = Math.abs((long)(a - b)) + 1;
            return Math.min(a,b) + (int)(next() % width);
        }
    }
    Live live;
    /** Longest string a write keeps (GameCheck: commands run over and over must not fill the memory). */
    int stringLimit = Integer.MAX_VALUE;

    static boolean compare(int a, int b, int op) {
        switch (op) {
            case 0: return a > b;
            case 1: return a >= b;
            case 2: return a == b;
            case 3: return a <= b;
            case 4: return a < b;
            case 5: return a != b;
            case 6: return (a & b) == b; // manual: the result of "and" must equal the comparison value
            default: return false;
        }
    }

    static long mapKey(int mapId, int eventId, int n) { return (1L << 40) | ((long) mapId << 24) | (eventId * 10L + n); }
    private static boolean cselfIsString(int n) { return n >= 5 && n <= 9; }

    int get(int a, Ctx c) {
        if (a < 1000000) return a;
        if (a < 1100000) return numbers.getOrDefault(mapKey(c.mapId, (a - 1000000) / 10, (a - 1000000) % 10), 0);
        if (a < 1100010) return c.eventId < 0 ? 0 : numbers.getOrDefault(mapKey(c.mapId, c.eventId, a - 1100000), 0);
        if (a >= 1600000 && a < 1600100) return c.ceId < 0 ? 0 : cself(c.ceId, a - 1600000);
        if (a >= 2000000 && a < 3000000) return numbers.getOrDefault((long) a, 0);
        if (a >= 3000000 && a < 3100000) return toNumber(getS(a, c));
        if (a >= 8000000 && a < 9000000) return random.nextInt(a - 8000000 + 1);
        if (a == 9000110) return random.state();
        if (a >= 9000000 && a < 9100000) {
            Integer v = live == null ? null : live.system(a - 9000000);
            // Sys11 starts at one million. Old saves omit it unless explicitly assigned.
            return v != null ? v : numbers.getOrDefault((long) a, a == 9000011 ? 1000000 : 0);
        }
        if (a >= 9100000 && a < 9180000) return live == null ? 0 : live.info((a - 9100000) / 10, (a - 9100000) % 10);
        if (a >= 9180000 && a < 9190000) {
            int member = (a - 9180000) / 10;
            if (member != 0) { warn(T("Información de miembro de grupo ", "Party member information ") + member); return 0; }
            return live == null ? 0 : live.info(-2, (a - 9180000) % 10);
        }
        if (a >= 9190000 && a < 9200000) return live == null || c.eventId < 0 ? 0 : live.info(c.eventId, a - 9190000);
        if (a >= 9900000 && a < 10000000) return toNumber(getS(a, c));
        if (a >= CE_SELF_BASE && a < 16000000) return cself((a - CE_SELF_BASE) / 100, (a - CE_SELF_BASE) % 100);
        if (a >= 1000000000) {
            // A string field read as a number: C atoi of its text ("123abc" 123, "x" 0; GamePro 3.717).
            Object v = dbSlot(a, null, false);
            return v instanceof Number ? ((Number) v).intValue() : v instanceof String ? atoi((String) v) : 0;
        }
        // Any other address >= 1000000 reads 0 (2.22 FUN_0043b320 ends with "return 0"): 250 with data 100000000 uses
        // data 0 (measured in 2.0x/2.20/2.22).
        return 0;
    }

    private int cself(int ce, int n) {
        if (cselfIsString(n)) return toNumber(strings.getOrDefault((long) CE_SELF_BASE + ce * 100L + n, ""));
        return numbers.getOrDefault((long) CE_SELF_BASE + ce * 100L + n, 0);
    }

    /**
     * A string variable read as a number gives its leading integer ("39" -> 39, "2/0/1" -> 2, "<" or "" -> 0), the
     * conversion the Sample Game documents ("assign a string variable containing numbers such as '39' to a numeric
     * variable"); Yukino's portrait codes ("a/b/c/...") rely on it.
     */
    static int toNumber(String s) {
        int i = 0, n = s.length();
        while (i < n && Character.isWhitespace(s.charAt(i))) i++;
        boolean negative = i < n && s.charAt(i) == '-';
        if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
        long v = 0;
        while (i < n && s.charAt(i) >= '0' && s.charAt(i) <= '9' && v < Integer.MAX_VALUE) v = v * 10 + (s.charAt(i++) - '0');
        v = negative ? -v : v;
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, v));
    }

    /** First possible numeric destination at or after an address, for direct ranges.
     * Do not skip 8000000..8999999 here: reading them consumes random numbers. */
    static int nextNumericTarget(int a) {
        if (a < 1000000) return 1000000;
        if (a >= 1100010 && a < 1600000) return 1600000;
        if (a >= 1600100 && a < 2000000) return 2000000;
        if (a >= 3000000 && a < 8000000) return 8000000;
        if (a >= 9200000 && a < CE_SELF_BASE) return CE_SELF_BASE;
        if (a >= 16000000 && a < 1000000000) return 1000000000;
        return a;
    }

    /** Writes a numeric slot; returns false when the address is not writable. */
    boolean set(int a, int v, Ctx c) {
        if (a == 9000110) { random.seed(v); return true; }
        if (a >= 1000000 && a < 1100000) { numbers.put(mapKey(c.mapId, (a - 1000000) / 10, (a - 1000000) % 10), v); return true; }
        if (a >= 1100000 && a < 1100010) { if (c.eventId < 0) return false; numbers.put(mapKey(c.mapId, c.eventId, a - 1100000), v); return true; }
        if (a >= 1600000 && a < 1600100) { if (c.ceId < 0) return false; return setCself(c.ceId, a - 1600000, v); }
        if (a >= 2000000 && a < 3000000 || a >= 9000000 && a < 9100000) { numbers.put((long) a, v); return true; }
        if (a >= CE_SELF_BASE && a < 16000000) return setCself((a - CE_SELF_BASE) / 100, (a - CE_SELF_BASE) % 100, v);
        if (a >= 1000000000) return dbSlot(a, v, true) != null;
        if (live != null && a >= 9100000 && a < 9200000) {
            int[] who = infoTarget(a, c);
            if (who != null) { live.setInfo(who[0], who[1], v); return true; }
        }
        if (live != null) warn(T("Escritura numérica no admitida en ", "Unsupported numeric write to ") + a);
        return false;
    }

    private boolean setCself(int ce, int n, int v) {
        if (cselfIsString(n)) { strings.put((long) CE_SELF_BASE + ce * 100L + n, String.valueOf(v)); return true; }
        numbers.put((long) CE_SELF_BASE + ce * 100L + n, v); return true;
    }

    boolean isString(int a, Ctx c) {
        if (a >= 1600000 && a < 1600100) return cselfIsString(a - 1600000);
        if (a >= CE_SELF_BASE && a < 16000000) return cselfIsString((a - CE_SELF_BASE) % 100);
        if (a >= 3000000 && a < 3100000 || a >= 9900000 && a < 10000000) return true;
        if (a >= 1000000000) return dbSlot(a, null, false) instanceof String;
        return false;
    }

    String getS(int a, Ctx c) {
        if (live != null && a >= 9100000 && a < 9200000 && a % 10 == 9) { int[] who = infoTarget(a, c); if (who != null) return live.infoString(who[0], who[1]); }
        if (live != null && a >= 9900000 && a < 10000000) { String v = live.systemString(a - 9900000); if (v != null) return v; }
        long key = stringKey(a, c);
        if (key >= 0) return strings.getOrDefault(key, "");
        if (a >= 1000000000) { Object v = dbSlot(a, null, false); return v == null ? "" : String.valueOf(v); }
        return String.valueOf(get(a, c));
    }

    boolean setS(int a, String s, Ctx c) {
        if (live != null && a >= 9900000 && a < 10000000 && live.setSystemString(a - 9900000, s)) return true;
        long key = stringKey(a, c);
        if (s.length() > stringLimit) s = s.substring(0, stringLimit);
        if (key >= 0) { strings.put(key, s); return true; }
        if (a >= 1000000000) return dbSlot(a, s, true) != null;
        return set(a, toNumber(s), c);
    }

    /** Storage key of a plain numeric slot (as used in {@link #numbers}), or -1. */
    long numberKey(int a, Ctx c) {
        if (a >= 1000000 && a < 1100000) return mapKey(c.mapId, (a - 1000000) / 10, (a - 1000000) % 10);
        if (a >= 1100000 && a < 1100010) return c.eventId < 0 ? -1 : mapKey(c.mapId, c.eventId, a - 1100000);
        if (a >= 1600000 && a < 1600100) return c.ceId < 0 || cselfIsString(a - 1600000) ? -1 : CE_SELF_BASE + c.ceId * 100L + (a - 1600000);
        if (a >= 2000000 && a < 3000000 || a >= 9000000 && a < 9100000) return a;
        if (a >= CE_SELF_BASE && a < 16000000 && !cselfIsString((a - CE_SELF_BASE) % 100)) return a;
        return -1;
    }

    /** Variables and the changeable database as JSON (save files). */
    JSONObject snapshot() throws Exception {
        JSONObject n = new JSONObject(), s = new JSONObject();
        for (Map.Entry<Long, Integer> e : numbers.entrySet()) n.put(String.valueOf(e.getKey()), e.getValue());
        n.put("9000110",random.state());
        for (Map.Entry<Long, String> e : strings.entrySet()) s.put(String.valueOf(e.getKey()), e.getValue());
        JSONArray cdb = new JSONArray();
        for (Object[][] type : db[1].rows) {
            JSONArray t = new JSONArray();
            for (Object[] row : type) { JSONArray r = new JSONArray(); for (Object v : row) r.put(v); t.put(r); }
            cdb.put(t);
        }
        JSONObject xy = new JSONObject(), xyNumbers = new JSONObject(), xyNames = new JSONObject();
        for (Map.Entry<Integer, XyArray> e : xyNumbered.entrySet()) xyNumbers.put(String.valueOf(e.getKey()), e.getValue().toJson());
        for (Map.Entry<String, XyArray> e : xyNamed.entrySet()) xyNames.put(e.getKey(), e.getValue().toJson());
        xy.put("numbered", xyNumbers).put("named", xyNames);
        return new JSONObject().put("numbers", n).put("strings", s).put("cdb", cdb).put("xy", xy);
    }

    void restore(JSONObject snap) throws Exception {
        numbers.clear(); strings.clear();
        JSONObject n = snap.getJSONObject("numbers"), s = snap.getJSONObject("strings");
        for (Iterator<String> it = n.keys(); it.hasNext(); ) { String k = it.next(); numbers.put(Long.parseLong(k), n.getInt(k)); }
        Integer seed = numbers.remove(9000110L);
        if (seed != null) random.seed(seed);
        for (Iterator<String> it = s.keys(); it.hasNext(); ) { String k = it.next(); strings.put(Long.parseLong(k), s.getString(k)); }
        xyNumbered.clear(); xyNamed.clear();
        JSONObject xy = snap.optJSONObject("xy");
        JSONObject xyNumbers = xy == null ? null : xy.optJSONObject("numbered"), xyNames = xy == null ? null : xy.optJSONObject("named");
        if (xyNumbers != null) for (Iterator<String> it = xyNumbers.keys(); it.hasNext(); ) { String k = it.next(); xyNumbered.put(Integer.parseInt(k), XyArray.fromJson(xyNumbers.getJSONArray(k))); }
        if (xyNames != null) for (Iterator<String> it = xyNames.keys(); it.hasNext(); ) { String k = it.next(); xyNamed.put(k, XyArray.fromJson(xyNames.getJSONArray(k))); }
        JSONArray cdb = snap.optJSONArray("cdb");
        for (int t = 0; cdb != null && t < cdb.length() && t < db[1].rows.size(); t++) {
            JSONArray type = cdb.getJSONArray(t);
            db[1].resize(t, type.length());
            Object[][] rows = db[1].rows.get(t);
            for (int d = 0; d < type.length() && d < rows.length; d++) {
                JSONArray row = type.getJSONArray(d);
                // A save from another version of the game can have a text where this one has a number: keep the start value.
                for (int f = 0; f < row.length() && f < rows[d].length; f++)
                    if (row.get(f) instanceof Number == db[1].numeric(t, f)) rows[d][f] = row.get(f);
            }
        }
    }

    long stringKey(int a, Ctx c) {
        if (a >= 1600005 && a <= 1600009) return c.ceId < 0 ? -1 : CE_SELF_BASE + c.ceId * 100L + (a - 1600000);
        if (a >= CE_SELF_BASE && a < 16000000 && cselfIsString((a - CE_SELF_BASE) % 100)) return a;
        if (a >= 3000000 && a < 3100000 || a >= 9900000 && a < 10000000) return a;
        return -1;
    }

    /** Character addressed by a 9100000-9199999 call value: {event id (-2 hero), item}, or null for other party members. */
    private static int[] infoTarget(int a, Ctx c) {
        if (a < 9180000) return new int[]{(a - 9100000) / 10, (a - 9100000) % 10};
        if (a < 9190000) return (a - 9180000) / 10 == 0 ? new int[]{-2, (a - 9180000) % 10} : null;
        return c.eventId < 0 ? null : new int[]{c.eventId, a - 9190000};
    }

    /** Manual: 10AABBBBCC (user), 11AABBBBCC (variable), 13AABBBBCC (system): type AA, data BBBB, field CC. */
    private Object dbSlot(int a, Object write, boolean store) {
        int kind, off;
        if (a >= 1300000000) { kind = 2; off = a - 1300000000; }
        else if (a >= 1100000000) { kind = 1; off = a - 1100000000; }
        else { kind = 0; off = a - 1000000000; }
        Database d = db[kind];
        if (d == null) { warn(T("Base de datos no cargada ", "Database not loaded: ") + kind); return null; }
        int type = off / 1000000, data = (off % 1000000) / 100, field = off % 100;
        if (!store) return d.get(type, data, field);
        return d.set(type, data, field, write) ? Boolean.TRUE : null;
    }

    /**
     * Insertion codes in the manual's priority order (lowest first): \v < \v?[] < \self < \cself < \sys < udb <
     * \cdb < \sdb < \s < \sysS. Lower-ranked codes are expanded first, so they may appear inside the brackets of
     * higher-ranked ones (\cself[\v[12]], udb[3:\v[4]:\self[1]]).
     */
    /** One DB code argument: text without ':' or brackets, optionally followed by one bracketed group. */
    private static final String DB_ARG = "[^:\\[\\]\\\\]*(?:\\[[^\\]]*\\])?";

    /** C atoi: optional sign and leading digits; anything else is 0. */
    static int atoi(String s) {
        java.util.regex.Matcher m = Pattern.compile("^\\s*([-+]?\\d+)").matcher(s);
        if (!m.find()) return 0;
        try { return Integer.parseInt(m.group(1).replace("+", "")); } catch (NumberFormatException e) { return 0; }
    }

    private static final Pattern[] CODES = {
        Pattern.compile("\\\\v\\[(-?\\d+)\\]"),
        Pattern.compile("\\\\v(\\d+)\\[(-?\\d+)\\]"),
        Pattern.compile("\\\\self\\[(-?\\d+)\\]"),
        Pattern.compile("\\\\cself\\[(-?\\d+)\\]"),
        Pattern.compile("\\\\sys\\[(-?\\d+)\\]"),
        // DB arguments that are not numbers still resolve on the PC player: Yukino CE50 line 949 has
        // "udb[10:cself[15]:40]" with no backslash before cself, and Game.exe shows a number. Read as C atoi (non-numeric = 0).
        Pattern.compile("\\\\udb\\[(" + DB_ARG + ")(?::(" + DB_ARG + "))?(?::(" + DB_ARG + "))?(?::" + DB_ARG + ")*\\]"),
        Pattern.compile("\\\\cdb\\[(" + DB_ARG + ")(?::(" + DB_ARG + "))?(?::(" + DB_ARG + "))?(?::" + DB_ARG + ")*\\]"),
        Pattern.compile("\\\\sdb\\[(" + DB_ARG + ")(?::(" + DB_ARG + "))?(?::(" + DB_ARG + "))?(?::" + DB_ARG + ")*\\]"),
        Pattern.compile("\\\\s\\[(-?\\d+)\\]"),
        Pattern.compile("\\\\sysS\\[(-?\\d+)\\]"),
    };

    /** Expands insertion codes; display codes such as \c[n] remain for the renderer. */
    String expand(String text, Ctx c) {
        for (int pass = 0; pass < 4 && text.indexOf('\\') >= 0; pass++) {
            boolean any = false;
            for (int k = 0; k < CODES.length; k++) {
                Matcher m = CODES[k].matcher(text);
                if (!m.find()) continue;
                StringBuffer out = new StringBuffer();
                do {
                    any = true;
                    int n = atoi(m.group(1));
                    String v;
                    switch (k) {
                        case 0: v = String.valueOf(get(2000000 + n, c)); break;
                        case 1: v = String.valueOf(get(2000000 + n * 100000 + Integer.parseInt(m.group(2)), c)); break;
                        case 2: v = getS(1100000 + n, c); break;
                        case 3: v = getS(1600000 + n, c); break;
                        case 4: v = String.valueOf(get(9000000 + n, c)); break;
                        case 5: case 6: case 7: {
                            Database d = db[k == 5 ? 0 : k == 6 ? 1 : 2];
                            String a2 = m.group(2), a3 = m.group(3);
                            if (a3 == null) {
                                // Measured on 2.0x, 2.20, 2.22 and 3.69: [A:B] is
                                // the name of data B in type A, [A] the name of type A; arguments are atoi (spaces and
                                // empty = 0); out of range is "X NoData" ("×NoData" on 2.0x). Ane Kasegi: \cdb[21:1].
                                v = d == null ? null : a2 == null ? d.typeName(n) : d.dataName(n, atoi(a2));
                                if (v == null) v = earlyPlayer ? "×NoData" : "X NoData";
                                break;
                            }
                            if (!a2.matches("-?\\d+") || !a3.matches("-?\\d+") || !m.group(1).matches("-?\\d+"))
                                warn(T("Código de BD con argumento no numérico (atoi, sin medir): ", "Database code with a non-numeric argument (atoi, not measured): ") + m.group());
                            // Out of range here, the PC players stop with "ERROR: Reading non-existant data number ...
                            // inside Type ..." (measured on 2.20 and 3.69); not reproduced yet.
                            Object o = d == null ? null : d.get(n, atoi(a2), atoi(a3));
                            v = o == null ? "" : String.valueOf(o);
                            break;
                        }
                        case 8: v = getS(3000000 + n, c); break;
                        default: v = getS(9900000 + n, c); break;
                    }
                    m.appendReplacement(out, Matcher.quoteReplacement(v));
                } while (m.find());
                m.appendTail(out);
                text = out.toString();
            }
            if (!any) break;
        }
        return text;
    }

    void warn(String key) { if (live != null) live.warn(key); }

    /** Mutable copy of one converted database. Row values are stored in property order. */
    /**
     * One XY array: X columns of numbers (measured on GamePro 3.717, xy/xyops).
     * Missing cells read 0. The width is the number of columns; the height is the longest column.
     */
    static final class XyArray {
        final ArrayList<int[]> columns = new ArrayList<>();

        int width() { return columns.size(); }
        int height() { int h = 0; for (int[] col : columns) h = Math.max(h, col.length); return h; }
        int get(int x, int y) { if (x < 0 || x >= columns.size()) return 0; int[] col = columns.get(x); return y >= 0 && y < col.length ? col[y] : 0; }
        void set(int x, int y, int v) {
            while (columns.size() <= x) columns.add(new int[0]);
            int[] col = columns.get(x);
            if (col.length <= y) { col = Arrays.copyOf(col, y + 1); columns.set(x, col); }
            col[y] = v;
        }
        /** 255 Y = -2: the column loses its values (the width stays). */
        void clearColumn(int x) { if (x >= 0 && x < columns.size()) columns.set(x, new int[0]); }
        /** 257 mode 0: count empty columns before column at (up to 10000 columns). */
        void insert(int at, int count) {
            count = Math.min(count, 10000 - columns.size());
            if (at < 0 || count <= 0) return;
            while (columns.size() < at) columns.add(new int[0]);
            for (int i = 0; i < count; i++) columns.add(at, new int[0]);
        }
        /** 257 mode 1: removes count columns from at; later columns move left. */
        void remove(int at, int count) {
            if (at < 0 || at >= columns.size()) return;
            count = Math.min(count, columns.size() - at);
            for (int i = 0; i < count; i++) columns.remove(at);
        }
        /** 257 mode 2: column dest becomes a copy of column src. */
        void copy(int dest, int src) {
            int[] from = src >= 0 && src < columns.size() ? columns.get(src).clone() : new int[0];
            while (columns.size() <= dest) columns.add(new int[0]);
            columns.set(dest, from);
        }
        /** 257 mode 3: count columns from start reordered by their value at row key (whole columns move). */
        void sortColumns(int start, int count, int key, boolean descending) {
            if (start < 0 || start >= columns.size() || count <= 1) return;
            int end = (int) Math.min((long) start + count, columns.size());
            List<int[]> part = columns.subList(start, end);
            ArrayList<int[]> sorted = new ArrayList<>(part);
            Comparator<int[]> by = Comparator.comparingInt(col -> key >= 0 && key < col.length ? col[key] : 0);
            sorted.sort(descending ? by.reversed() : by);
            for (int i = 0; i < sorted.size(); i++) part.set(i, sorted.get(i));
        }
        /** 257 mode 3 with 0x1000000: the values of column x from row start, count rows (the column grows to hold them). */
        void sortColumn(int x, int start, int count, boolean descending) {
            if (x < 0 || start < 0 || count <= 1) return;
            int end = (int) Math.min((long) start + count, 10000);
            if (end - 1 >= 0) set(x, end - 1, get(x, end - 1));
            int[] col = columns.get(x);
            Integer[] part = new Integer[end - start];
            for (int i = 0; i < part.length; i++) part[i] = col[start + i];
            Arrays.sort(part, descending ? Collections.reverseOrder() : Comparator.naturalOrder());
            for (int i = 0; i < part.length; i++) col[start + i] = part[i];
        }
        JSONArray toJson() { JSONArray a = new JSONArray(); for (int[] col : columns) { JSONArray c = new JSONArray(); for (int v : col) c.put(v); a.put(c); } return a; }
        static XyArray fromJson(JSONArray a) throws Exception {
            XyArray xy = new XyArray();
            for (int i = 0; i < a.length(); i++) { JSONArray c = a.getJSONArray(i); int[] col = new int[c.length()]; for (int j = 0; j < col.length; j++) col[j] = c.getInt(j); xy.columns.add(col); }
            return xy;
        }
    }

    static final class Database {
        final ArrayList<int[]> properties = new ArrayList<>();
        final ArrayList<Object[][]> rows = new ArrayList<>();
        final ArrayList<String> typeNames = new ArrayList<>();
        final ArrayList<List<String>> fieldNames = new ArrayList<>(), dataNames = new ArrayList<>();

        private static List<String> strings(JSONArray a) {
            ArrayList<String> out = new ArrayList<>();
            if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
            return out;
        }

        final ArrayList<Integer> modes = new ArrayList<>();
        final ArrayList<String> modeTexts = new ArrayList<>();
        final ArrayList<int[]> defaults = new ArrayList<>();
        final ArrayList<Integer> initialCounts = new ArrayList<>();
        final boolean dynamic;
        /** As Memory.stringLimit. */
        int stringLimit = Integer.MAX_VALUE;

        /**
         * Data ID mode 10000+N / 20000+N / 30000+N: the type has as many data entries as type N of the system / user /
         * variable database. Entries not stored in the file start with the field defaults (strings empty).
         */
        static void linkCounts(Database user, Database variable, Database system) {
            linkNames(user, variable, system);
            for (Database d : new Database[]{user, variable, system}) {
                if (d == null) continue;
                for (int t = 0; t < d.rows.size(); t++) {
                    int mode = d.modes.get(t), kind = mode / 10000, ref = mode % 10000, want;
                    if (mode == 2 && t > 0) want = d.rows.get(t - 1).length; // same IDs as the preceding type (chains resolve in order)
                    else {
                        if (kind < 1 || kind > 3) continue;
                        Database src = kind == 1 ? system : kind == 2 ? user : variable;
                        if (src == null || ref >= src.rows.size()) continue;
                        want = src.rows.get(ref).length;
                    }
                    Object[][] old = d.rows.get(t);
                    if (want <= old.length) continue;
                    Object[][] grown = Arrays.copyOf(old, want);
                    int[] props = d.properties.get(t), defs = d.defaults.get(t);
                    for (int i = old.length; i < want; i++) {
                        grown[i] = new Object[props.length];
                        for (int f = 0; f < props.length; f++) grown[i][f] = props[f] / 1000 == 1 ? (Object) (f < defs.length ? defs[f] : 0) : "";
                    }
                    d.rows.set(t, grown);
                    d.initialCounts.set(t, want);
                }
            }
        }

        /**
         * A type whose data IDs follow another type takes that type's data names: mode 10000+N / 20000+N / 30000+N
         * (system / user / variable type N) and mode 120000 with a type name (user database). GamePro 3.717
         * (both modes): 250 "get data name" returns the source names, and a
         * write and a read by data name reach that index. Aika's message speed (コンフィグ設定値 -> コンフィグ) depends
         * on it. Only empty names are filled (the probe types had empty names). Not measured: mode 2 (previous type),
         * mode 1 (first string field), and 120000 naming a type of another database.
         */
        static void linkNames(Database user, Database variable, Database system) {
            for (Database d : new Database[]{user, variable, system}) {
                if (d == null) continue;
                for (int t = 0; t < d.rows.size(); t++) {
                    int mode = d.modes.get(t), kind = mode / 10000;
                    Database src; int ref;
                    if (mode == 120000) { src = user; ref = user == null ? -1 : user.typeIndex(d.modeTexts.get(t)); }
                    else if (kind >= 1 && kind <= 3 && mode % 10000 < 10000) { src = kind == 1 ? system : kind == 2 ? user : variable; ref = mode % 10000; }
                    else continue;
                    if (src == null || ref < 0 || ref >= src.dataNames.size() || (src == d && ref == t)) continue;
                    List<String> from = src.dataNames.get(ref), names = d.dataNames.get(t);
                    for (int i = 0; i < from.size(); i++) {
                        if (i >= names.size()) names.add(from.get(i));
                        else if (names.get(i).isEmpty()) names.set(i, from.get(i));
                    }
                }
            }
        }

        /** "Reset All Fields": the data entry takes the type's default values (strings empty). */
        void resetData(int type, int data) {
            int[] props = properties.get(type), defs = defaults.get(type);
            Object[] row = rows.get(type)[data];
            for (int f = 0; f < props.length && f < row.length; f++) row[f] = props[f] / 1000 == 1 ? (Object) (f < defs.length ? defs[f] : 0) : "";
        }

        /** "Reset All Data": every entry of the type takes the default values. */
        void resetType(int type) {
            resize(type, initialCounts.get(type));
            for (int d = 0; d < rows.get(type).length; d++) resetData(type, d);
        }

        /** WOLF 2.23 probe: VarDB reads/writes grow rows with field defaults; resetting restores initial count. */
        void resize(int type, int count) {
            Object[][] old = rows.get(type);
            if (count == old.length) return;
            Object[][] changed = Arrays.copyOf(old, count);
            rows.set(type, changed);
            for (int i = old.length; i < count; i++) {
                changed[i] = new Object[properties.get(type).length];
                resetData(type, i);
            }
        }

        /**
         * 252 mode 0 (3.69 FUN_00a03550): count new entries with the field defaults before entry at, up to 10000
         * entries. Data names move with their entries; new entries have no name.
         */
        void insertData(int type, int at, int count) {
            Object[][] old = rows.get(type);
            count = Math.min(count, 10000 - old.length);
            if (count <= 0 || at < 0) return;
            at = Math.min(at, old.length);
            Object[][] changed = new Object[old.length + count][];
            System.arraycopy(old, 0, changed, 0, at);
            System.arraycopy(old, at, changed, at + count, old.length - at);
            rows.set(type, changed);
            for (int i = at; i < at + count; i++) { changed[i] = new Object[properties.get(type).length]; resetData(type, i); }
            List<String> names = dataNames.get(type);
            for (int i = 0; i < count && at <= names.size(); i++) names.add(at, "");
        }

        /** 252 mode 1: removes count entries from at (fewer when the type ends first); later entries move up. */
        void removeData(int type, int at, int count) {
            Object[][] old = rows.get(type);
            if (at < 0 || at >= old.length) return;
            count = Math.min(count, old.length - at);
            if (count <= 0) return;
            Object[][] changed = new Object[old.length - count][];
            System.arraycopy(old, 0, changed, 0, at);
            System.arraycopy(old, at + count, changed, at, old.length - at - count);
            rows.set(type, changed);
            List<String> names = dataNames.get(type);
            for (int i = 0; i < count && at < names.size(); i++) names.remove(at);
        }

        /** 252 mode 2: entry dest takes every field of entry src (measured on 3.717: args[1] = dest, args[4] = src). */
        void copyData(int type, int dest, int src) {
            Object[][] rows = this.rows.get(type);
            rows[dest] = rows[src].clone();
        }

        /**
         * 252 mode 3: count entries from start reordered by field key, ascending or descending; whole entries move
         * (measured on 3.717). Strings compare by their UTF-8 bytes (manual 04ev_db; not measured). Data names
         * move with their entries (not measured).
         */
        void sortData(int type, int start, int count, int key, boolean descending) {
            Object[][] rows = this.rows.get(type);
            if (start < 0 || start >= rows.length || count <= 1) return;
            int end = (int) Math.min((long) start + count, rows.length);
            List<String> names = dataNames.get(type);
            Integer[] order = new Integer[end - start];
            for (int i = 0; i < order.length; i++) order[i] = start + i;
            Comparator<Integer> by = (p, q) -> compareCells(key < rows[p].length ? rows[p][key] : null, key < rows[q].length ? rows[q][key] : null);
            Arrays.sort(order, descending ? by.reversed() : by);
            Object[][] moved = new Object[order.length][];
            String[] movedNames = new String[order.length];
            for (int i = 0; i < order.length; i++) { moved[i] = rows[order[i]]; movedNames[i] = order[i] < names.size() ? names.get(order[i]) : null; }
            for (int i = 0; i < order.length; i++) { rows[start + i] = moved[i]; if (start + i < names.size() && movedNames[i] != null) names.set(start + i, movedNames[i]); }
        }

        private static int compareCells(Object a, Object b) {
            if (a instanceof Number && b instanceof Number) return Integer.compare(((Number) a).intValue(), ((Number) b).intValue());
            byte[] x = String.valueOf(a == null ? "" : a).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] y = String.valueOf(b == null ? "" : b).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            for (int i = 0; i < Math.min(x.length, y.length); i++) if (x[i] != y[i]) return Integer.compare(x[i] & 255, y[i] & 255);
            return Integer.compare(x.length, y.length);
        }

        boolean ensureData(int type, int data) {
            if (type < 0 || type >= rows.size() || data < 0) return false;
            if (data >= dataCount(type)) {
                if (!dynamic) return false;
                resize(type, Math.addExact(data, 1));
            }
            return true;
        }

        // Types and fields are fixed. Row names can change on insertion, deletion and sorting.
        private final HashMap<String,Integer> typeIds = new HashMap<>();
        private final ArrayList<HashMap<String,Integer>> fieldIds = new ArrayList<>();
        int typeIndex(String name) { return typeIds.getOrDefault(name, -1); }
        int dataIndex(int type, String name) { return type < 0 || type >= dataNames.size() ? -1 : dataNames.get(type).indexOf(name); }
        int fieldIndex(int type, String name) { return type < 0 || type >= fieldIds.size() ? -1 : fieldIds.get(type).getOrDefault(name, -1); }
        /** Name of type t, or null when it does not exist (insertion code udb[A]). */
        String typeName(int t) { return t < 0 || t >= typeNames.size() ? null : typeNames.get(t); }

        /** Name of data i in type t, or null when it does not exist (insertion code udb[A:B]). */
        String dataName(int t, int i) {
            if (t < 0 || t >= rows.size() || i < 0 || i >= rows.get(t).length) return null;
            List<String> names = t < dataNames.size() ? dataNames.get(t) : null;
            return names == null || i >= names.size() ? "" : names.get(i);
        }

        int dataCount(int type) { return type < 0 || type >= rows.size() ? -1 : rows.get(type).length; }
        int fieldCount(int type) { return type < 0 || type >= properties.size() ? -1 : properties.get(type).length; }
        boolean numeric(int type, int field) { return properties.get(type)[field] / 1000 == 1; }

        Database(JSONObject json) throws Exception { this(json, false); }

        Database(JSONObject json, boolean dynamic) throws Exception {
            this.dynamic = dynamic;
            JSONArray types = json.getJSONArray("types");
            for (int t = 0; t < types.length(); t++) {
                JSONObject type = types.getJSONObject(t);
                typeNames.add(type.optString("name"));
                modes.add(type.optInt("mode"));
                modeTexts.add(type.optString("modeText", null));
                JSONArray defs = type.optJSONArray("fieldDefaults");
                int[] dv = new int[defs == null ? 0 : defs.length()];
                for (int i = 0; i < dv.length; i++) dv[i] = defs.optInt(i);
                defaults.add(dv);
                fieldNames.add(strings(type.optJSONArray("fieldNames")));
                typeIds.putIfAbsent(typeNames.get(t), t);
                HashMap<String,Integer> fields = new HashMap<>();
                List<String> names = fieldNames.get(t);
                for (int i = 0; i < names.size(); i++) fields.putIfAbsent(names.get(i), i);
                fieldIds.add(fields);
                dataNames.add(strings(type.optJSONArray("dataNames")));
                JSONArray props = type.getJSONArray("properties"), data = type.getJSONArray("rows");
                int[] p = new int[props.length()];
                for (int i = 0; i < p.length; i++) p[i] = props.getInt(i);
                Object[][] r = new Object[data.length()][];
                for (int i = 0; i < r.length; i++) {
                    JSONArray row = data.getJSONArray(i);
                    r[i] = new Object[row.length()];
                    for (int j = 0; j < row.length(); j++) r[i][j] = row.get(j);
                }
                properties.add(p); rows.add(r);
                initialCounts.add(r.length);
            }
        }

        Object get(int type, int data, int field) {
            if (type < 0 || type >= rows.size()) return null;
            if (field < 0 || field >= fieldCount(type) || !ensureData(type, data)) return null;
            Object[][] r = rows.get(type);
            if (data < 0 || data >= r.length || field < 0 || field >= r[data].length) return null;
            return r[data][field];
        }

        boolean set(int type, int data, int field, Object value) {
            if (get(type, data, field) == null) return false;
            boolean number = properties.get(type)[field] / 1000 == 1;
            Object[] row = rows.get(type)[data];
            if (number) row[field] = value instanceof Number ? value : parse(String.valueOf(value));
            else {
                String text = String.valueOf(value);
                row[field] = text.length() > stringLimit ? text.substring(0, stringLimit) : text;
            }
            return true;
        }

        private static int parse(String s) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; } }
    }
}
