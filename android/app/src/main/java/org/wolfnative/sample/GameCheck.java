package org.wolfnative.sample;

import android.util.Log;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * "Check game": every event command of the whole game, run one by one as a dry run on a background thread, so one
 * report lists everything that would stop a playthrough. It has its own memory and host: nothing it does can be seen
 * from the game, and the only file it writes is check.txt (through check.txt.tmp) in the game's folder.
 *
 * <p>Variables are cleared before each command: what is reported must not depend on the order commands are tried in,
 * nor on values that only exist while playing. Names with a variable or a \ code are never reported as missing.
 */
final class GameCheck implements Interpreter.Host, Memory.Live {
    static final String THREAD = "WolfriumCheck";
    static final int MAX_REPORT = 100_000;
    private static final int PLACES = 5, MAX_PROBLEMS = 1000, STRING_LIMIT = 256, RANGE_LIMIT = 64;
    /** No such folder: a save file asked for is never there, and Interpreter.discardSaves keeps it from being made. */
    private static final File NO_SAVE = new File("/wolfrium-check/none.sav");

    /** What the check reads, taken on the main thread. The JSON shared with the player is never written after loading. */
    static final class Game {
        File dir;
        /** A copy of game.json as the player runs it. */
        JSONObject config;
        int sys115;
        boolean oldEngine;
        String userDb, changeableDb, systemDb;
        JSONArray commonEvents, maps;
        Map<String, String> assets;
        PluginOverlay overlay;
        String version = "?", plugins = "";
    }

    /** The first lines of check.txt. */
    static final class Status {
        String state = "", key = "";
        int tries, cannotRun, mistakes;
        boolean done() { return "done".equals(state); }
        int problems() { return cannotRun + mistakes; }

        /** null when there is no report, or it cannot be read. */
        static Status of(File gameDir) {
            try (BufferedReader in = Files.newBufferedReader(GameLog.checkOf(gameDir).toPath(), StandardCharsets.UTF_8)) {
                Status s = new Status();
                for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
                    if (line.startsWith("state: ")) s.state = line.substring(7);
                    else if (line.startsWith("key: ")) s.key = line.substring(5);
                    else if (line.startsWith("tries: ")) s.tries = Integer.parseInt(line.substring(7));
                    else if (line.startsWith("problems: ")) {
                        String[] n = line.substring(10).split(" ");
                        s.cannotRun = Integer.parseInt(n[0]); s.mistakes = Integer.parseInt(n[1]);
                    }
                }
                return s;
            } catch (IOException | RuntimeException e) { return null; }
        }
    }

    /**
     * Whether opening the game starts a check: there is none for this app, data and plugins, or the last one did not
     * finish. Two unfinished tries (the app killed, out of memory) and only the button starts another.
     */
    static boolean wanted(Status last, String key) {
        return last == null || !key.equals(last.key) || !last.done() && last.tries < 2;
    }

    /** Changes with the app's version, the converted data and the enabled plugins. */
    static String key(long version, File gameDir, List<File> plugins) {
        StringBuilder k = new StringBuilder().append(version);
        for (String name : new String[]{"game", "maps", "tilesets", "common-events", "DataBase", "CDataBase", "SysDataBase", "inventory"}) {
            File f = new File(gameDir, "json/" + name + ".json");
            k.append(' ').append(f.length()).append('@').append(f.lastModified());
        }
        for (File plugin : plugins) k.append(' ').append(plugin.getName()).append('@').append(new File(plugin, "plugin.json").lastModified());
        return k.toString();
    }

    private static final class Problem {
        int count;
        final List<String> places = new ArrayList<>(PLACES);
    }

    private static final class Stopped extends RuntimeException {}

    private final Game game;
    private final String key;
    private final CountDownLatch stop = new CountDownLatch(1);
    private volatile boolean running, failed;
    private volatile int percent;

    // Only the check's own thread uses what follows.
    private Memory memory;
    private final Input input = new Input();
    private final HashMap<Integer, JSONObject> commonById = new HashMap<>();
    private final HashMap<String, Integer> commonByName = new HashMap<>();
    private JSONArray systemTypes;
    private final LinkedHashMap<String, Problem> cannotRun = new LinkedHashMap<>(), mistakes = new LinkedHashMap<>();
    private final LinkedHashMap<String, Integer> approximations = new LinkedHashMap<>();
    private final HashMap<String, Boolean> files = new HashMap<>();
    private int commands, commonLists, pages, mapCount, byValues, notChecked;
    /** The list being checked, as a place in the report names it. */
    private String where;
    /** The command being run. */
    private JSONObject current;

    GameCheck(Game game, String key) { this.game = game; this.key = key; }

    boolean running() { return running; }
    /** It ended without a result, which may not be in check.txt: a full disk is one reason. */
    boolean failed() { return failed; }
    int percent() { return percent; }

    /** finished runs on the check's thread, only when a report was made. */
    void start(long delayMillis, Runnable finished) {
        running = true;
        new Thread(() -> { if (run(delayMillis) && stop.getCount() > 0) finished.run(); }, THREAD).start();
    }

    /** The check ends at its next command and leaves check.txt as it found it. */
    void stop() { stop.countDown(); }

    /** The whole check, on the calling thread; true when the report was written. Never throws. */
    boolean run(long delayMillis) {
        running = true;
        File file = GameLog.checkOf(game.dir);
        byte[] previous = null;
        boolean begun = false;
        int tries = 1;
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            AppLanguage.ENGLISH.set(true); // the report is for developers, the reasons included
            if (stop.await(delayMillis, TimeUnit.MILLISECONDS)) return false;
            Status last = Status.of(game.dir);
            if (file.isFile()) previous = Files.readAllBytes(file.toPath());
            if (last != null && key.equals(last.key) && !last.done()) tries = last.tries + 1;
            write(file, head("unfinished", tries, 0, 0) + "\nThe check of this game is running, or the app closed before it ended.\n");
            begun = true;
            long started = System.nanoTime();
            check();
            write(file, report(tries, (System.nanoTime() - started) / 1e9));
            return true;
        } catch (Stopped e) {
            if (begun) restore(file, previous);
        } catch (Throwable e) {
            failed = true;
            memory = null; cannotRun.clear(); mistakes.clear(); files.clear(); // may be what filled the memory
            try {
                Log.w("WolfNative", "Game check", e);
                write(file, head("failed", tries, 0, 0) + "\nThe check failed (the game itself is not affected):\n" + GameLog.trace(e) + "\n");
            } catch (Throwable ignored) { } // a check never reaches the player as an error of the game
        } finally {
            // The activity keeps this object for its state; the second copy of the data is not needed any more.
            memory = null; systemTypes = null; commonById.clear(); commonByName.clear(); cannotRun.clear(); mistakes.clear(); files.clear();
            AppLanguage.ENGLISH.remove();
            running = false;
        }
        return false;
    }

    private void check() throws Exception {
        memory = new Memory(game.oldEngine);
        memory.live = this;
        memory.db[0] = new Memory.Database(new JSONObject(game.userDb));
        // Not "dynamic": a write past the end of a type must not grow it here.
        memory.db[1] = new Memory.Database(new JSONObject(game.changeableDb));
        JSONObject system = new JSONObject(game.systemDb);
        memory.db[2] = new Memory.Database(system);
        systemTypes = system.getJSONArray("types");
        Memory.Database.linkCounts(memory.db[0], memory.db[1], memory.db[2]);
        memory.stringLimit = STRING_LIMIT;
        for (Memory.Database d : memory.db) d.stringLimit = STRING_LIMIT;
        Interpreter interpreter = new Interpreter(this, "check", true, new JSONArray(), new Memory.Ctx(0, -1, -1));
        interpreter.discardSaves = true;

        JSONArray common = game.commonEvents;
        for (int i = 0; i < common.length(); i++) {
            JSONObject ce = common.getJSONObject(i);
            commonById.put(ce.getInt("id"), ce);
            commonByName.put(ce.optString("name"), ce.getInt("id")); // duplicate names: the last one, as the player
        }
        for (int i = 0; i < common.length(); i++) {
            JSONObject ce = common.getJSONObject(i);
            where = "Common " + ce.getInt("id") + " \"" + cut(ce.optString("name"), 60) + "\"";
            commonLists++;
            // "This event" exists when a map event calls a common event, so it has one here.
            scan(interpreter, ce.getJSONArray("commands"), new Memory.Ctx(0, 0, ce.getInt("id")));
            percent = 50 * (i + 1) / common.length();
        }
        for (int i = 0; i < game.maps.length(); i++) {
            stopIfAsked();
            map(interpreter, i);
            percent = 50 + 50 * (i + 1) / game.maps.length();
        }
    }

    /** One map at a time, let go before the next one is read. */
    private void map(Interpreter interpreter, int index) throws JSONException {
        JSONObject entry = game.maps.getJSONObject(index);
        String file = entry.optString("file");
        JSONObject map = entry;
        try {
            if (entry.optBoolean("split"))
                map = new JSONObject(new String(Files.readAllBytes(new File(game.dir, "json/maps/" + file + ".json").toPath()), StandardCharsets.UTF_8));
            if (map.has("error")) throw new IOException(map.getString("error"));
        } catch (IOException | JSONException e) {
            add(mistakes, "Map could not be read (damaged, or not converted by Wolfrium): " + file + ": " + cut(String.valueOf(e.getMessage()), 160), file);
            return;
        }
        mapCount++;
        JSONArray events = map.getJSONArray("events");
        for (int e = 0; e < events.length(); e++) {
            JSONObject event = events.getJSONObject(e);
            JSONArray list = event.getJSONArray("pages");
            for (int p = 0; p < list.length(); p++) {
                where = file + " · event " + event.getInt("id") + " \"" + cut(event.optString("name"), 60) + "\" · page " + (p + 1);
                pages++;
                scan(interpreter, list.getJSONObject(p).getJSONArray("commands"), new Memory.Ctx(index, event.getInt("id"), -1));
            }
        }
    }

    private void stopIfAsked() { if (stop.getCount() == 0) throw new Stopped(); }

    private void scan(Interpreter interpreter, JSONArray list, Memory.Ctx ctx) throws JSONException {
        HashSet<String> labels = new HashSet<>();
        boolean openLabels = false; // a label with a \ code can be any name
        for (int i = 0; i < list.length(); i++) {
            JSONObject c = list.getJSONObject(i);
            if (c.getInt("code") != 212) continue;
            String label = text(c, 0);
            if (label.indexOf('\\') >= 0) openLabels = true; else labels.add(label);
        }
        HashMap<Integer, ArrayDeque<Integer>> loops = new HashMap<>(); // by depth, the lines that opened them
        for (int i = 0; i < list.length(); i++) {
            stopIfAsked();
            JSONObject c = list.getJSONObject(i);
            int code = c.getInt("code"), depth = c.getInt("depth");
            JSONArray a = c.getJSONArray("args");
            commands++;
            if (!Interpreter.CONTEXT_CODES.contains(code)) {
                if (runs(interpreter, c, ctx, i)) references(c, code, a, i);
                continue;
            }
            if ((code == 179 || code == 401 || code == 402) && a.length() == 0)
                add(cannotRun, "Command " + code + " · The command reads more arguments than it has", c, i);
            if (code == 170 || code == 179) loops.computeIfAbsent(depth, d -> new ArrayDeque<>()).push(i);
            if (code == 498) {
                ArrayDeque<Integer> open = loops.get(depth);
                if (open == null || open.isEmpty()) add(cannotRun, "Command 498 · Loop end without a matching start", c, i);
                else open.pop();
            }
            if (code == 213) {
                String label = text(c, 0);
                if (!openLabels && label.indexOf('\\') < 0 && !labels.contains(label))
                    add(mistakes, "Jump to a label that is not in the event: \"" + cut(label, 80) + "\"", c, i);
            }
        }
        for (ArrayDeque<Integer> open : loops.values())
            for (int line : open) add(cannotRun, "Command 170/179 · Loop without an end", list.getJSONObject(line), line);
    }

    /** Runs one command alone; false when it did not run through. */
    private boolean runs(Interpreter interpreter, JSONObject c, Memory.Ctx ctx, int line) throws JSONException {
        int code = c.getInt("code");
        current = c;
        memory.numbers.clear(); memory.strings.clear(); memory.xyNumbered.clear(); memory.xyNamed.clear();
        try {
            JSONObject run = bounded(c, code);
            if (run != null) interpreter.validate(run, ctx);
            return true;
        } catch (Interpreter.StateError e) {
            byValues++;
        } catch (Interpreter.Unsupported e) {
            add(cannotRun, "Command " + e.code + " · " + cut(String.valueOf(e.getMessage()), 200), c, line);
        } catch (OutOfMemoryError e) {
            notChecked++;
        } catch (Exception | StackOverflowError e) {
            if (usesValues(c)) byValues++; // made-up values: nothing can be said
            else add(cannotRun, "Command " + code + " · error " + cut(e.toString(), 160), c, line);
        } finally {
            if (code == 251 || code == 252) { // inserted and removed rows are put back, or they would add up
                Memory.Database d = memory.db[1];
                for (int t = 0; t < d.rows.size(); t++) d.resize(t, d.initialCounts.get(t));
            }
        }
        return false;
    }

    private static boolean usesValues(JSONObject c) {
        JSONArray a = c.optJSONArray("args"), s = c.optJSONArray("strings");
        for (int i = 0; a != null && i < a.length(); i++) if (a.optInt(i) >= 1000000) return true;
        for (int i = 0; s != null && i < s.length(); i++) if (s.optString(i).indexOf('\\') >= 0) return true;
        return false;
    }

    /**
     * The command with what could take for ever or fill the memory made small; null when it is not run at all. None
     * of this changes whether the command is supported.
     */
    private static JSONObject bounded(JSONObject c, int code) throws JSONException {
        JSONArray a = c.getJSONArray("args");
        int at = -1, value = 0;
        // 121 over a range of variables; 257 inserting far away, which pads every column up to there.
        if (code == 121 && a.length() > 4 && (a.getInt(3) & 0x10000) != 0 && a.getInt(4) > RANGE_LIMIT) { at = 4; value = RANGE_LIMIT; }
        if (code == 257 && a.length() > 1) { at = 1; value = 0; }
        if (code == 251 && a.length() > 4 && a.getInt(4) >= 1000000) { at = 4; value = 1; } // no rows: the player ignores the command
        // Regular expressions cannot be interrupted, and a bad one runs for minutes. All their forms are supported.
        if (code == 122 && a.length() > 1) {
            int form = a.getInt(1) & ~0x10;
            if (form == 0x40400 || form == 0x40500 || form == 0x40600) return null;
        }
        JSONArray changed = null;
        if (code == 112 && a.length() > 0) {
            for (int i = 1; i <= (a.getInt(0) & 15) && i < a.length(); i++) {
                if ((a.getInt(i) >>> 28) != 6) continue;
                if (changed == null) changed = new JSONArray(a.toString());
                changed.put(i, a.getInt(i) & 0x0FFFFFFF); // "matches" becomes "equals"
            }
        }
        if (at >= 0) { changed = new JSONArray(a.toString()); changed.put(at, value); }
        return changed == null ? c : new JSONObject().put("code", code).put("depth", c.getInt("depth")).put("args", changed).put("strings", c.getJSONArray("strings"));
    }

    private static String text(JSONObject c, int i) {
        JSONArray s = c.optJSONArray("strings");
        return s == null ? "" : s.optString(i, "");
    }

    /** What the command names literally must be in the game. */
    private void references(JSONObject c, int code, JSONArray a, int line) throws JSONException {
        if (code == 300 && a.optInt(0, -1) == 0) {
            String name = text(c, 0);
            if (name.indexOf('\\') < 0 && MainActivity.commonId(commonByName, name) < 0)
                add(mistakes, "Call by name to a common event that does not exist: \"" + cut(name, 80) + "\"", c, line);
        } else if (code == 210 || code == 211) {
            int id = a.optInt(0);
            if (id >= 500000 && id < 600000 && !commonById.containsKey(id - 500000))
                add(mistakes, "Call to a common event ID that does not exist: " + (id - 500000), c, line);
        } else if (code == 150 && a.length() > 0) {
            int flags = a.getInt(0), type = (flags >> 4) & 7;
            String name = text(c, 0);
            if ((flags & 15) == 0 && (type == 0 || type == 3) && missing(name))
                add(mistakes, "Picture file not in the game: " + cut(name, 120), c, line);
        } else if (code == 140) sound(c, a, line);
        else if (code == 130 && a.length() > 3 && a.getInt(0) == -1) {
            int id = a.getInt(3);
            if (id < 0 || id >= 1000000) return;
            JSONArray list = systemTypes.getJSONObject(0).getJSONArray("rows");
            if (id >= list.length()) add(mistakes, "Transfer to a map number that is not in the map list: " + id, c, line);
            else {
                String path = list.getJSONArray(id).optString(0).replace('\\', '/');
                // An empty entry may be filled while playing.
                if (!path.isEmpty() && MainActivity.mapIndex(game.maps, path) < 0) add(mistakes, "Transfer to a map file that is not in the game: " + cut(path, 120) + " (map " + id + ")", c, line);
            }
        }
    }

    /** 140 plays a file it names, or an entry of the game's BGM, BGS or SE list. Loading and playing need the file. */
    private void sound(JSONObject c, JSONArray a, int line) throws JSONException {
        int flags = a.getInt(0), kind = CommandOptions.soundKind(flags), source = CommandOptions.soundSource(flags), entry = CommandOptions.soundEntry(flags);
        if (CommandOptions.soundProcess(flags) > 1 || entry == 0xffff || kind > 2) return;
        if (source == 2) {
            String name = text(c, 0).split("\r?\n", 2)[0];
            if (missing(name)) add(mistakes, "Sound file not in the game: " + cut(name, 120), c, line);
        } else if (source == 0) {
            JSONArray list = systemTypes.getJSONObject(kind + 1).getJSONArray("rows");
            if (entry >= list.length()) return;
            String name = list.getJSONArray(entry).optString(0);
            if (missing(name)) add(mistakes, "Sound file not in the game: " + cut(name, 120) + " (" + (kind == 0 ? "BGM" : kind == 1 ? "BGS" : "SE") + " list entry " + entry + ")", c, line);
        }
    }

    /** A literal file name the player would not find. Special pictures ("<...>"), \ codes and save files are not judged. */
    private boolean missing(String name) {
        if (name.isEmpty() || name.startsWith("<") || name.indexOf('\\') >= 0 || name.contains("..")) return false;
        return !files.computeIfAbsent(name, n -> {
            String path = MainActivity.asset(n, game.assets, game.config.optInt("textCodePage") == 1252);
            if (game.assets.containsKey(path.toLowerCase(Locale.ROOT))) return true;
            File plugin = game.overlay == null ? null : game.overlay.file(path);
            return (plugin != null ? plugin : new File(game.dir, path)).isFile();
        });
    }

    private void add(Map<String, Problem> group, String reason, JSONObject c, int line) {
        Problem p = problem(group, reason);
        if (p != null && p.places.size() < PLACES)
            p.places.add(where + " · line " + line + ": " + cut(c.optInt("code") + " " + c.optJSONArray("args") + " " + c.optJSONArray("strings"), 200));
    }

    private void add(Map<String, Problem> group, String reason, String place) {
        Problem p = problem(group, reason);
        if (p != null && p.places.size() < PLACES) p.places.add(place);
    }

    private static Problem problem(Map<String, Problem> group, String reason) {
        Problem p = group.get(reason);
        if (p == null) {
            if (group.size() >= MAX_PROBLEMS) return null;
            group.put(reason, p = new Problem());
        }
        p.count++;
        return p;
    }

    private static String cut(String text, int max) {
        String line = text.replace('\r', ' ').replace('\n', ' ');
        return line.length() > max ? line.substring(0, max) + "…" : line;
    }

    // ---------------------------------------------------------------- report

    private String head(String state, int tries, int cannot, int wrong) {
        return "Wolfrium game check\nstate: " + state + "\nkey: " + key + "\ntries: " + tries + "\nproblems: " + cannot + " " + wrong + "\n";
    }

    private String report(int tries, double seconds) {
        StringBuilder r = new StringBuilder(head("done", tries, cannotRun.size(), mistakes.size()));
        r.append("app: Wolfrium ").append(game.version).append('\n')
            .append("date: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date())).append('\n')
            .append("game: ").append(cut(game.config.optString("title"), 120)).append(" (").append(game.config.optString("formatFamily"))
            .append(", engine ").append(game.config.optInt("engineVersion")).append(", player ").append(game.sys115).append(")\n")
            .append("plugins: ").append(game.plugins.isEmpty() ? "none" : game.plugins).append('\n')
            .append("checked: ").append(commands).append(" commands in ").append(commonLists).append(" common events and ").append(pages)
            .append(" event pages of ").append(mapCount).append(" maps, in ").append(String.format(Locale.ROOT, "%.1f", seconds)).append(" s\n");
        if (notChecked > 0) r.append("not checked for lack of memory: ").append(notChecked).append(" commands\n");
        r.append("Lines count from 0, as in the log; pages from 1, as in the editor.\n");
        // The game's mistakes keep part of the room even when Wolfrium's own list is long.
        int room = MAX_REPORT - 8000, wrong = bytes(section("", mistakes, 40_000));
        String app = section("CANNOT RUN (to be fixed in Wolfrium)", cannotRun, room - wrong);
        r.append(app).append(section("MISTAKES IN THE GAME (for a plugin or its author)", mistakes, room - bytes(app)));
        r.append("\n== Depends on values while playing: ").append(byValues).append(" commands (not a problem) ==\n");
        r.append("\n== Approximations (of commands, not of what is drawn or heard): ").append(approximations.size()).append(" ==\n");
        int listed = 0;
        for (Map.Entry<String, Integer> e : approximations.entrySet()) {
            if (++listed > 20) { r.append("…\n"); break; }
            r.append('×').append(e.getValue()).append("  ").append(e.getKey()).append('\n');
        }
        return r.toString();
    }

    private static int bytes(String s) { return s.getBytes(StandardCharsets.UTF_8).length; }

    private static String section(String title, Map<String, Problem> group, int room) {
        List<Map.Entry<String, Problem>> sorted = new ArrayList<>(group.entrySet());
        sorted.sort((x, y) -> y.getValue().count - x.getValue().count);
        StringBuilder s = new StringBuilder("\n== ").append(title).append(": ").append(group.size()).append(" ==\n");
        int size = bytes(s.toString()), listed = 0;
        for (Map.Entry<String, Problem> e : sorted) {
            StringBuilder block = new StringBuilder("×").append(e.getValue().count).append("  ").append(e.getKey()).append('\n');
            for (String place : e.getValue().places) block.append("    ").append(place).append('\n');
            size += bytes(block.toString());
            if (size > room) { s.append("… ").append(sorted.size() - listed).append(" more not listed\n"); break; }
            s.append(block);
            listed++;
        }
        return s.toString();
    }

    private static synchronized void write(File file, String text) throws IOException {
        File tmp = new File(file.getPath() + ".tmp");
        try {
            Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp.toPath()); }
    }

    /** A stopped check (the game was closed) is not a failed try. */
    private static void restore(File file, byte[] previous) {
        try {
            if (previous == null) Files.deleteIfExists(file.toPath());
            else write(file, new String(previous, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) { Log.w("WolfNative", "Game check", e); }
    }

    // ---------------------------------------------------------------- Interpreter.Host: nothing is shown, played or written

    @Override public Memory memory() { return memory; }
    @Override public JSONObject commonEvent(int id) { return commonById.get(id); }
    @Override public int commonEventCount() { return game.commonEvents.length(); }
    @Override public int commonEventId(String name) {
        Integer exact = commonByName.get(name);
        int id = MainActivity.commonId(commonByName, name);
        if (exact == null && id >= 0 && current.optJSONArray("strings").optString(0).indexOf('\\') < 0)
            approximations.merge("command 300 · Call by name matched by its ending: " + cut(name, 80), 1, Integer::sum);
        return id;
    }
    @Override public JSONArray mapEventPage(int eventId, int page) { return null; }
    @Override public boolean message(Interpreter in, String text) { return true; }
    @Override public boolean choices(Interpreter in, String[] options, boolean cancelable, int defaultIndex) { return true; }
    @Override public void transfer(int target, int x, int y, int map) {}
    @Override public void picture(JSONObject c, Memory.Ctx ctx) {}
    @Override public void screenColor(int packed, int duration) {}
    @Override public void setTransition(int type, int packed) {}
    @Override public boolean prepareTransition() { return true; }
    @Override public int executeTransition() { return 0; }
    @Override public int transferTransition(int option) { return 0; }
    @Override public void sound(JSONObject c, Memory.Ctx ctx) throws Exception { MainActivity.requireSound(c.getJSONArray("args").getInt(0)); }
    @Override public void route(JSONObject c, Memory.Ctx ctx) throws Exception {
        c.getJSONArray("args").getInt(0);
        MainActivity.requireRoute(c.optJSONArray("route"));
    }
    @Override public boolean routesPending() { return false; }
    @Override public void effect(JSONObject c, Memory.Ctx ctx) throws Exception { c.getJSONArray("args").getInt(0); }
    @Override public void mapShake(int flags, int duration) {}
    @Override public int key(int flags, int keyCode) throws Interpreter.Unsupported { MainActivity.requireKey(flags); return 0; }
    @Override public void autoInput(int flags, int keyCode) {}
    @Override public void inputToggle(int flags, int keyCode) throws Interpreter.Unsupported { MainActivity.toggleInput(input, flags, keyCode); }
    @Override public void closeMessage() {}
    @Override public String specialCode(String code) throws Interpreter.Unsupported {
        // Judged on the text as written: one that comes from a variable, or whose name does, is only known in play.
        JSONArray a = current.optJSONArray("args");
        int flags = a.optInt(1);
        if (flags != 0x40200 && flags != 0x40210 && (flags & 15) != 0) return "";
        String raw = text(current, 0);
        if (raw.indexOf('\\') < 0 || raw.matches("(?s)<<[A-Z_]+[^A-Z_\\\\].*")) MainActivity.specialParts(raw);
        else if (raw.matches("(?s)<<[A-Z_]+\\\\.*>>.*")) { // the variable may go on with the name
            String begins = raw.substring(2, raw.indexOf('\\'));
            for (String known : MainActivity.SPECIAL_CODES) if (known.startsWith(begins)) return "";
            throw MainActivity.unknownSpecialCode(begins);
        }
        return "";
    }
    @Override public void chipSettings(int raw, int chip, int options) {}
    @Override public void eraseEvent(int eventId) {}
    @Override public void reserve(int ceId) {}
    @Override public void returnToTitle() {}
    @Override public void endGame() {}
    @Override public void approximate(int code, String reason) {
        // Missing labels and names are listed as the game's mistakes; database and XY ranges depend on made-up values.
        if (code == 213 || code == 300 || code >= 250 && code <= 257 || approximations.size() >= 200) return;
        approximations.merge("command " + code + " · " + cut(reason, 160), 1, Integer::sum);
    }
    @Override public File saveFile(String name) { return NO_SAVE; }
    @Override public void saveGame(File file) {}
    @Override public void loadGame(File file) {}
    @Override public void partyGraphic(int op, int position, String graphic) {}
    @Override public boolean keyboard(Interpreter in, String initial, int maxLength, boolean cancelable) { return true; }
    @Override public String gameFile(String path) { return null; }
    @Override public void exportFile(String path, String content) {}
    @Override public String folderList(String path) { return ""; }
    @Override public int pictureInfo(int number, int item) { return 0; }
    @Override public int positionInfo(int x, int y, int item, boolean precise) { return 0; }
    @Override public void overwriteChips(int layer, int x, int y, int width, int height, int raw, int chip) {}
    @Override public int otherInfo(int item, Memory.Ctx ctx) { return 0; }
    @Override public int scroll(int flags, int dx, int dy) { return 0; }

    // ---------------------------------------------------------------- Memory.Live

    @Override public int info(int eventId, int item) { return 0; }
    @Override public void setInfo(int eventId, int item, int value) {}
    @Override public String infoString(int eventId, int item) { return ""; }
    /** Sys115, the player version: some commands read their arguments by it. */
    @Override public Integer system(int n) { return n == 115 ? game.sys115 : null; }
    @Override public String systemString(int n) { return null; }
    @Override public boolean setSystemString(int n, String value) { return false; }
    @Override public void warn(String key) {}
}
