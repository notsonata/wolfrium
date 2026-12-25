package org.wolfnative.sample;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Keeps saves/Save of an imported game and the Save folder of the folder it came from the same. {@link #sync} runs
 * before the game opens: there the folder decides. {@link #push} runs while it is played: it only takes to the folder
 * what changed in the game, and never touches the game's saves. No Android types: the folder is a {@link Folder}.
 *
 * .saves-link/base.json (in the game's folder) has, for every file, what both sides held when they last agreed, so a
 * save that is missing on one side is known to be deleted or to be new. It also marks each write to the folder before
 * it starts. .saves-link/deleted/ has an empty file for each save the game itself deleted.
 */
public final class SaveLink {
    /** A folder with the player's files. Any failure is an IOException; a list must be whole. */
    public interface Folder {
        /** id null: the game's folder. */
        List<Entry> list(String id) throws IOException;
        /** Fails with {@link TooLarge} for more than `limit` bytes. */
        byte[] read(Entry file, int limit) throws IOException;
        /** The new entry, with the name it really got. */
        Entry create(String parent, String name, boolean dir) throws IOException;
        void write(Entry file, byte[] content) throws IOException;
        void delete(Entry file) throws IOException;
    }

    public static final class Entry {
        final String id, name;
        final boolean dir;
        /** modified: 0 when it is not known. */
        final long size, modified;
        public Entry(String id, String name, boolean dir, long size, long modified) { this.id = id; this.name = name == null ? "" : name; this.dir = dir; this.size = size; this.modified = modified; }
    }

    static final class TooLarge extends IOException { }

    /** The game's folder cannot be read, or it is not the game's any more: nothing can be told from it. */
    public static final class Unavailable extends IOException {
        public Unavailable(String message, Throwable cause) { super(message, cause); }
    }

    public static final class Result {
        /** Copied from the folder, written to it, taken out of the game, deleted in the folder. */
        public final List<String> pulled = new ArrayList<>(), pushed = new ArrayList<>(), removed = new ArrayList<>(), deleted = new ArrayList<>();
        /** "name: reason" of the folder's files that are not saves Wolfrium can read, each told once. */
        public final List<String> unreadable = new ArrayList<>();
        /** "name: reason" of what will be tried again the next time. */
        public final List<String> failed = new ArrayList<>();
        @Override public String toString() {
            StringBuilder s = new StringBuilder();
            add(s, "from the folder", pulled); add(s, "to the folder", pushed); add(s, "removed from the game", removed);
            add(s, "deleted in the folder", deleted); add(s, "unreadable", unreadable); add(s, "FAILED", failed);
            return s.toString();
        }
        private static void add(StringBuilder s, String what, List<String> names) { if (!names.isEmpty()) s.append(s.length() == 0 ? "" : " · ").append(what).append(": ").append(String.join(", ", names)); }
    }

    /** What the player must decide before a game is linked for the first time. */
    public static final class Doubt {
        /** Saves only the game has. */
        public final List<String> onlyHere = new ArrayList<>();
        /** Saves that are different in the folder, which will replace the game's. */
        public final List<String> different = new ArrayList<>();
    }

    private static final class Base {
        String hash;
        /** Size and time of both files when they had this content; time 0: they must be read. */
        long appSize, appTime, folderSize, folderTime;
    }

    private static final class Content {
        final String hash;
        byte[] bytes; // null: not read (hash known from the base) or too large
        final boolean large;
        Content(String hash, byte[] bytes, boolean large) { this.hash = hash; this.bytes = bytes; this.large = large; }
    }

    static final String DIR = ".saves-link";
    static final int LIMIT = 64 << 20;
    /** A file changed this recently can change again without its time showing it. */
    private static final long SETTLED = 3000;

    /** All work on one game's saves takes turns, whichever object does it. */
    private static final Map<String, ReentrantLock> LOCKS = new ConcurrentHashMap<>();
    /** Games whose folder was read when they opened, with the files that failed then. */
    private static final Map<String, Set<String>> OPENED = new ConcurrentHashMap<>();
    /** Held for a moment by the deletion marks, which the engine's thread writes. */
    private static final Object MARKS = new Object();

    private final File game;
    private final String folderId;
    private final Folder folder;
    private final int codePage;
    private final Object state = new Object();
    private boolean cancelled;
    private volatile long active = System.nanoTime();

    private final Map<String, Base> base = new HashMap<>();
    /** Hash being written to the folder. */
    private final Map<String, String> writing = new HashMap<>();
    /** {hash of the folder's file that cannot be read, hash of the game's file then ("" for none)}. */
    private final Map<String, String[]> unreadable = new HashMap<>();
    private String saved = "";
    private boolean known;

    /** folderId: names the folder, so what is known about another one is not used. */
    public SaveLink(File game, String folderId, Folder folder) {
        this.game = game; this.folderId = folderId; this.folder = folder;
        codePage = SaveImport.codePage(game);
    }

    private static ReentrantLock lock(File game) { return LOCKS.computeIfAbsent(game.getAbsolutePath(), k -> new ReentrantLock(true)); }

    public interface Action { void run() throws IOException; }

    /** Runs while nothing else works on the saves of this game. */
    public static void exclusive(File game, Action action) throws IOException {
        ReentrantLock lock = lock(game);
        lock.lock();
        try { action.run(); } finally { lock.unlock(); }
    }

    // ---------------------------------------------------------------- giving up on a folder that does not answer

    /** From here on this object changes nothing in the game, even if the folder answers later. */
    public void cancel() { synchronized (state) { cancelled = true; } }

    /** Milliseconds since the folder last answered. */
    public long idle() { return (System.nanoTime() - active) / 1_000_000; }

    /** Changes to the game's side, all or nothing against cancel(). */
    public void commit(Action change) throws IOException {
        synchronized (state) {
            check();
            if (!game.isDirectory()) throw new Unavailable("The game is not there", null); // deleted meanwhile
            change.run();
        }
    }

    private void check() throws Unavailable { synchronized (state) { if (cancelled) throw new Unavailable("The folder does not answer", null); } }

    // ---------------------------------------------------------------- what is on each side

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    private static boolean wanted(String name) {
        return !name.isEmpty() && name.length() <= 120 && !name.startsWith(".") && !key(name).endsWith(".tmp") && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf(0) < 0;
    }

    private File root() { return new File(game, "saves"); }
    private File appDir() { return SaveImport.entry(root(), "Save"); }

    private Map<String, File> app() {
        Map<String, File> out = new TreeMap<>();
        File[] list = appDir().listFiles();
        if (list != null) for (File f : list) if (wanted(f.getName()) && f.isFile()) out.putIfAbsent(key(f.getName()), f);
        return out;
    }

    private Entry saveDir;

    /** The files of the folder's Save. No Save: no files, which only counts when the game itself is there. */
    private Map<String, Entry> folder(Map<String, File> app) throws Unavailable {
        try {
            check();
            boolean data = false;
            saveDir = null;
            for (Entry e : folder.list(null)) {
                data |= e.name.equalsIgnoreCase(e.dir ? "Data" : "Data.wolf");
                if (e.dir && e.name.equalsIgnoreCase("Save") && saveDir == null) saveDir = e;
            }
            if (!data) throw new Unavailable("The folder does not hold the game", null);
            Map<String, Entry> out = new TreeMap<>();
            if (saveDir != null) for (Entry e : folder.list(saveDir.id)) {
                if (e.dir || !wanted(e.name)) continue;
                File here = app.get(key(e.name));
                if (here != null && here.getName().equals(e.name)) out.put(key(e.name), e); // among names that differ in case
                else out.putIfAbsent(key(e.name), e);
            }
            return out;
        } catch (Unavailable e) { throw e; }
        catch (IOException | RuntimeException e) { throw new Unavailable(e.getMessage() == null ? e.toString() : e.getMessage(), e); }
        finally { active = System.nanoTime(); }
    }

    static String hash(byte[] bytes) {
        try {
            StringBuilder s = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) s.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static long settled(long time) { return time > 0 && System.currentTimeMillis() - time > SETTLED ? time : 0; }

    private byte[] readApp(File f) throws IOException {
        if (f.length() > LIMIT) throw new TooLarge();
        return Files.readAllBytes(f.toPath());
    }

    /** Null when there is no such file. */
    private Content appContent(String key, File f) throws IOException {
        if (f == null) return null;
        long size = f.length(), time = f.lastModified();
        Base b = base.get(key);
        if (b != null && b.appTime != 0 && b.appTime == time && b.appSize == size) return new Content(b.hash, null, false);
        byte[] bytes = readApp(f);
        Content c = new Content(hash(bytes), bytes, false);
        if (b != null && b.hash.equals(c.hash)) { b.appSize = size; b.appTime = settled(time); }
        return c;
    }

    private Content folderContent(String key, Entry e, boolean read) throws IOException {
        if (e == null) return null;
        Base b = base.get(key);
        if (!read && b != null && b.folderTime != 0 && b.folderTime == e.modified && b.folderSize == e.size) return new Content(b.hash, null, false);
        byte[] bytes;
        try { check(); bytes = folder.read(e, LIMIT); }
        catch (TooLarge large) { return new Content("large " + e.size + " " + e.modified, null, true); }
        finally { active = System.nanoTime(); }
        Content c = new Content(hash(bytes), bytes, false);
        if (b != null && b.hash.equals(c.hash)) { b.folderSize = e.size; b.folderTime = settled(e.modified); }
        return c;
    }

    /** Null when the file can go into the game, or why not. */
    private String fault(String name, Content c) {
        if (c.large) return AppLanguage.tr("demasiado grande", "too large");
        if (!SaveImport.isSave(name)) return null;
        try { SaveFile.parse(c.bytes, codePage); return null; }
        catch (IOException | RuntimeException e) { return e.getMessage() == null ? e.toString() : e.getMessage(); }
    }

    // ---------------------------------------------------------------- base.json

    private File file() { return new File(new File(game, DIR), "base.json"); }

    private void load() {
        base.clear(); writing.clear(); unreadable.clear();
        saved = "";
        known = false;
        try {
            String text = new String(Files.readAllBytes(file().toPath()), StandardCharsets.UTF_8);
            JSONObject o = new JSONObject(text);
            if (!folderId.equals(o.getString("folder"))) return;
            JSONObject files = o.getJSONObject("files"), started = o.getJSONObject("writing"), bad = o.getJSONObject("unreadable");
            for (Iterator<String> it = files.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject f = files.getJSONObject(k);
                Base b = new Base();
                b.hash = f.getString("hash");
                b.appSize = f.optLong("appSize"); b.appTime = f.optLong("appTime"); b.folderSize = f.optLong("folderSize"); b.folderTime = f.optLong("folderTime");
                base.put(k, b);
            }
            for (Iterator<String> it = started.keys(); it.hasNext(); ) { String k = it.next(); writing.put(k, started.getString(k)); }
            for (Iterator<String> it = bad.keys(); it.hasNext(); ) { String k = it.next(); unreadable.put(k, new String[]{bad.getJSONObject(k).getString("folder"), bad.getJSONObject(k).getString("app")}); }
            saved = text;
            known = true;
        } catch (IOException | JSONException none) { // as if never synced: then nothing is deleted on either side
            base.clear(); writing.clear(); unreadable.clear();
        }
    }

    private void save() throws IOException {
        String text;
        try {
            JSONObject files = new JSONObject(), started = new JSONObject(), bad = new JSONObject();
            for (Map.Entry<String, Base> e : base.entrySet()) {
                Base b = e.getValue();
                files.put(e.getKey(), new JSONObject().put("hash", b.hash).put("appSize", b.appSize).put("appTime", b.appTime).put("folderSize", b.folderSize).put("folderTime", b.folderTime));
            }
            for (Map.Entry<String, String> e : writing.entrySet()) started.put(e.getKey(), e.getValue());
            for (Map.Entry<String, String[]> e : unreadable.entrySet()) bad.put(e.getKey(), new JSONObject().put("folder", e.getValue()[0]).put("app", e.getValue()[1]));
            text = new JSONObject().put("folder", folderId).put("files", files).put("writing", started).put("unreadable", bad).toString();
        } catch (JSONException e) { throw new IOException(e); }
        if (text.equals(saved) && file().isFile()) return;
        if (!game.isDirectory()) throw new Unavailable("The game is not there", null); // not to be made again by this
        SaveFile.replace(file(), text.getBytes(StandardCharsets.UTF_8));
        saved = text;
    }

    /** Both sides hold this content now. */
    private void agree(String key, String hash) throws IOException {
        Base b = base.get(key);
        if (b == null || !b.hash.equals(hash)) { b = new Base(); b.hash = hash; base.put(key, b); }
        writing.remove(key);
        unreadable.remove(key);
        save();
    }

    private void forget(String key) throws IOException {
        base.remove(key); writing.remove(key); unreadable.remove(key);
        save();
    }

    /** Forgets what is known about the folder, when a game stops being linked. */
    public static void forgetFolder(File game) throws IOException {
        exclusive(game, () -> WolfImporter.delete(new File(game, DIR)));
    }

    // ---------------------------------------------------------------- saves the game deletes

    private static File mark(File game, String key) { return new File(new File(new File(game, DIR), "deleted"), key); }

    /** Deletes a file for the game (a command of its events), so that the folder's goes too. */
    static boolean delete(File game, File file) {
        synchronized (MARKS) {
            File dir = file.getParentFile();
            if (file.isFile() && wanted(file.getName()) && dir != null && dir.getName().equalsIgnoreCase("Save") && new File(game, "saves").equals(dir.getParentFile())) {
                File mark = mark(game, key(file.getName()));
                mark.getParentFile().mkdirs();
                try { mark.createNewFile(); } catch (IOException noMark) { } // the save will come back from the folder
            }
            return file.delete();
        }
    }

    private Set<String> marks() {
        String[] names = new File(new File(game, DIR), "deleted").list();
        Set<String> out = new HashSet<>();
        if (names != null) Collections.addAll(out, names);
        return out;
    }

    /** The mark says nothing once the file is there again. */
    private void clearMark(String key, boolean always) {
        synchronized (MARKS) { if (always || app().containsKey(key)) mark(game, key).delete(); }
    }

    // ---------------------------------------------------------------- changes

    private void undo(String name, byte[] bytes) throws IOException {
        SaveFile.replace(SaveEditor.backup(root(), appDir().getName() + "/" + name), bytes);
    }

    /** The folder's file goes into the game; the game's, if any, can be put back. */
    private void pull(String key, Entry from, Content content, File here, Result result) throws IOException {
        String fault = fault(from.name, content);
        if (fault != null) {
            String[] before = unreadable.get(key);
            if (before != null && before[0].equals(content.hash)) return; // told already
            Content app = appContent(key, here);
            unreadable.put(key, new String[]{content.hash, app == null ? "" : app.hash});
            save();
            result.unreadable.add(from.name + ": " + fault);
            return;
        }
        commit(() -> {
            if (here != null) undo(here.getName(), readApp(here));
            SaveFile.replace(here != null ? here : new File(appDir(), from.name), content.bytes);
        });
        agree(key, content.hash);
        result.pulled.add(from.name);
    }

    /** The game's file goes to the folder. The base says so first: a write cut short must not pass for the player's change. */
    private void push(String key, File here, Entry to, Result result) throws IOException {
        byte[] bytes = readApp(here);
        String hash = hash(bytes);
        writing.put(key, hash);
        save();
        try {
            check();
            if (to == null) to = create(here.getName());
            check();
            folder.write(to, bytes);
            active = System.nanoTime();
            if (!hash.equals(hash(folder.read(to, LIMIT)))) throw new IOException("The folder did not keep what was written");
        } catch (RuntimeException e) { throw new IOException(e.toString(), e); }
        agree(key, hash);
        result.pushed.add(here.getName());
    }

    private Entry create(String name) throws IOException {
        if (saveDir == null) saveDir = made(folder.create(null, "Save", true), "Save");
        return made(folder.create(saveDir.id, name, false), name);
    }

    /** Some providers change a name, as "a (1).sav" for one they think is taken: that file is of no use. */
    private Entry made(Entry e, String name) throws IOException {
        if (e.name.equalsIgnoreCase(name)) return e;
        folder.delete(e);
        throw new IOException("The folder made \"" + e.name + "\" for \"" + name + "\"");
    }

    /** The save the game deleted goes from the folder too, unless it is another one by now. False: it was kept. */
    private boolean deleteThere(String key, Entry there, Result result) throws IOException {
        Base b = base.get(key);
        String started = writing.get(key);
        if (b == null && started == null) return false;
        Content c = folderContent(key, there, true);
        if (c.bytes == null || !(b != null && c.hash.equals(b.hash)) && !c.hash.equals(started)) return false;
        commit(() -> undo(there.name, c.bytes));
        try { check(); folder.delete(there); }
        catch (RuntimeException e) { throw new IOException(e.toString(), e); }
        finally { active = System.nanoTime(); }
        forget(key);
        clearMark(key, true);
        result.deleted.add(there.name);
        return true;
    }

    private static void failed(Result result, String key, Exception e) {
        result.failed.add(key + ": " + (e instanceof TooLarge ? "too large" : e.getMessage() == null ? e.toString() : e.getMessage()));
    }

    // ---------------------------------------------------------------- before the game opens

    /** What to ask before the first sync(); nothing when this same folder was linked before. */
    public Doubt inspect() throws IOException {
        ReentrantLock lock = lock(game);
        lock.lock();
        try {
            load();
            Doubt doubt = new Doubt();
            Map<String, File> app = app();
            Map<String, Entry> there = folder(app);
            if (known) return doubt;
            for (Map.Entry<String, File> e : app.entrySet()) {
                Entry f = there.get(e.getKey());
                if (f == null) { doubt.onlyHere.add(e.getValue().getName()); continue; }
                Content c = folderContent(e.getKey(), f, true);
                if (!c.hash.equals(appContent(e.getKey(), e.getValue()).hash) && fault(f.name, c) == null) doubt.different.add(e.getValue().getName());
            }
            return doubt;
        } finally { lock.unlock(); }
    }

    /**
     * Makes both sides the same; the folder decides when both changed. remove: saves only the game has that the player
     * chose not to keep (first link); it is written down first, so the choice holds if this is cut short. Fails with Unavailable, without having deleted anything, when the folder cannot
     * be trusted. A file that fails is left as it is for the next time.
     */
    public Result sync(Collection<String> remove) throws IOException {
        ReentrantLock lock = lock(game);
        lock.lock();
        try {
            OPENED.remove(game.getAbsolutePath());
            load();
            Result result = new Result();
            Map<String, File> app = app();
            for (String name : remove) { // as they are now, they count as deleted in the folder
                String key = key(name);
                if (!app.containsKey(key) || base.containsKey(key)) continue;
                Base b = new Base();
                b.hash = appContent(key, app.get(key)).hash;
                base.put(key, b);
            }
            if (!remove.isEmpty()) commit(this::save);
            Map<String, Entry> there = folder(app);
            Set<String> marks = marks(), names = new TreeSet<>(app.keySet()), missed = new HashSet<>();
            names.addAll(there.keySet()); names.addAll(base.keySet()); names.addAll(writing.keySet()); names.addAll(unreadable.keySet()); names.addAll(marks);
            List<String> gone = new ArrayList<>();
            for (String key : names) {
                try { if (settle(key, app.get(key), there.get(key), marks.contains(key), result)) gone.add(key); }
                catch (Unavailable e) { throw e; }
                catch (IOException | RuntimeException e) { missed.add(key); failed(result, key, e); }
            }
            if (!gone.isEmpty()) {
                there = folder(app); // asked again: a program may have been replacing the files
                for (String key : gone) if (!there.containsKey(key)) try { remove(key, app.get(key), result); }
                catch (Unavailable e) { throw e; }
                catch (IOException | RuntimeException e) { missed.add(key); failed(result, key, e); }
            }
            save();
            commit(() -> OPENED.put(game.getAbsolutePath(), missed));
            return result;
        } finally { lock.unlock(); }
    }

    /**
     * sync() for a game Android opens by itself, without the library: on a thread of its own, given up when the folder
     * has not answered for `patience` ms (giveUp ends the request). Returns what to write in the game's log.
     */
    String syncWithin(long patience, Runnable giveUp) {
        String[] done = {null};
        Thread work = new Thread(() -> {
            try { done[0] = sync(Collections.emptyList()).toString(); }
            catch (Throwable e) { done[0] = "FAILED " + e; }
        }, "WolfriumSaveFolder");
        work.setDaemon(true);
        work.start();
        try {
            while (work.isAlive() && idle() < patience) work.join(50);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (!work.isAlive()) return done[0];
        cancel();
        new Thread(giveUp, "WolfriumSaveFolder").start(); // may wait for the provider too
        return "FAILED the folder does not answer";
    }

    /** One file. True: the player deleted it in the folder, so it has to go. */
    private boolean settle(String key, File here, Entry there, boolean marked, Result result) throws IOException {
        Base b = base.get(key);
        String started = writing.get(key);
        if (here == null) {
            if (there == null) forget(key);
            else if (marked && deleteThere(key, there, result)) return false;
            else pull(key, there, folderContent(key, there, true), null, result);
            if (marked) clearMark(key, true);
            return false;
        }
        if (marked) clearMark(key, false); // the game made it again
        Content app = appContent(key, here);
        if (there == null) {
            if (b != null && started == null && app.hash.equals(b.hash)) return true;
            push(key, here, null, result);
            return false;
        }
        Content content = folderContent(key, there, false);
        if (content.hash.equals(app.hash)) agree(key, app.hash);
        else if (b != null && content.hash.equals(b.hash) || content.hash.equals(started)) push(key, here, there, result); // only the game's changed
        else if (started != null) { // a write that was cut short
            keepOther(there, content, here);
            push(key, here, there, result);
        } else pull(key, there, content, here, result);
        return false;
    }

    private void remove(String key, File here, Result result) throws IOException {
        Base b = base.get(key);
        byte[] bytes = readApp(here);
        if (b == null || !b.hash.equals(hash(bytes))) return; // changed since it was looked at
        commit(() -> {
            undo(here.getName(), bytes);
            if (!here.delete()) throw new IOException("Not deleted");
        });
        forget(key);
        result.removed.add(here.getName());
    }

    /**
     * After a write that was cut short: a file in the folder that is not the beginning of the game's can be one the
     * player put there. It is kept under a name of its own, as it can also be a piece of an older save.
     */
    private void keepOther(Entry there, Content content, File here) throws IOException {
        if (content.bytes == null) throw new TooLarge();
        byte[] ours = readApp(here), other = content.bytes;
        if (other.length > ours.length || !Arrays.equals(other, Arrays.copyOf(ours, other.length))) commit(() -> undo(there.name + ".folder", other));
    }

    // ---------------------------------------------------------------- while it is played

    /** The files that failed when the game opened, null if its folder was not read then. For one push owner only. */
    public static Set<String> opened(File game) { return OPENED.remove(game.getAbsolutePath()); }

    /**
     * Takes what changed in the game to the folder. opened: from {@link #opened}. When a file changed in the folder too,
     * the game's wins if both were the same when it opened (the player has just saved over it, and the folder's can be put
     * back); if not, it is left for the next sync().
     */
    public Result push(Set<String> opened) throws IOException {
        ReentrantLock lock = lock(game);
        lock.lock();
        try {
            load();
            Result result = new Result();
            Map<String, File> app = app();
            Map<String, Entry> there = null;
            for (String key : marks()) {
                if (app.containsKey(key)) { clearMark(key, false); continue; }
                if (there == null) there = folder(app);
                Entry f = there.get(key);
                try {
                    if (f == null) { forget(key); clearMark(key, true); }
                    else deleteThere(key, f, result); // kept: sync() brings it back
                } catch (Unavailable e) { throw e; }
                catch (IOException | RuntimeException e) { failed(result, key, e); }
            }
            for (Map.Entry<String, File> e : app.entrySet()) {
                String key = e.getKey();
                try {
                    Content here = appContent(key, e.getValue());
                    Base b = base.get(key);
                    String started = writing.get(key);
                    String[] bad = unreadable.get(key);
                    if (started == null && (b != null && here.hash.equals(b.hash) || bad != null && here.hash.equals(bad[1]))) continue;
                    if (there == null) there = folder(app);
                    Entry f = there.get(key);
                    if (f != null) {
                        Content c = folderContent(key, f, true); // it is about to be written over
                        if (c.hash.equals(here.hash)) { agree(key, c.hash); continue; }
                        if (!(b != null && c.hash.equals(b.hash)) && !c.hash.equals(started)) {
                            if (started == null && (opened == null || opened.contains(key))) continue;
                            if (started != null) keepOther(f, c, e.getValue());
                            else if (c.bytes == null) throw new TooLarge();
                            else commit(() -> undo(f.name, c.bytes));
                        }
                    }
                    push(key, e.getValue(), f, result);
                } catch (Unavailable u) { throw u; }
                catch (IOException | RuntimeException x) { if (e.getValue().exists()) failed(result, key, x); }
            }
            save();
            return result;
        } finally { lock.unlock(); }
    }
}
