package org.wolfnative.library;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Abrir directorio": copies a WOLF game from a folder the user picked (Storage Access Framework tree) into
 * files/games/<name>, then extracts and converts it with the engine's WolfImporter. Runs on one background thread;
 * the library re-attaches its listener when it is recreated. The game is linked to the folder (SaveLink), whose Save is
 * then the only thing written to.
 */
final class GameImport {
    interface Listener {
        void progress(String text);
        /** saves: PC saves of the folder that came with it; unread: "name: reason" of those that could not. */
        void done(File game, String name, int saves, List<String> unread);
        void failed(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Thread running;
    private static Listener listener;
    private static String lastProgress;
    private static Runnable pendingResult;

    static synchronized boolean busy() { return running != null; }

    /** Attaches (or detaches with null) the screen that shows progress; a finished result is delivered once. */
    static synchronized void attach(Listener l) {
        listener = l;
        if (l == null) return;
        if (pendingResult != null) { Runnable r = pendingResult; pendingResult = null; MAIN.post(r); }
        else if (running != null && lastProgress != null) l.progress(lastProgress);
    }

    static File gamesDir(Context c) { return new File(c.getFilesDir(), "games"); }

    /** Removes copies left by an import that was interrupted (process killed). */
    static synchronized void cleanInterrupted(Context c) {
        if (running != null || GameConvert.busy()) return;
        File[] list = gamesDir(c).listFiles((d, n) -> n.startsWith(".importing"));
        if (list != null) for (File f : list) org.wolfnative.sample.WolfImporter.delete(f);
    }

    /** The application context in the app's language (not the phone's), for this thread's messages. */
    private static Context appContext(Context c) { return org.wolfnative.sample.AppLanguage.wrap(c.getApplicationContext()); }

    static synchronized void start(Context context, Uri tree, Listener l) {
        if (running != null) return;
        Context app = appContext(context);
        listener = l;
        running = new Thread(() -> run(app, tree), "wolfrium-import");
        running.start();
    }

    private static void post(String progress) {
        synchronized (GameImport.class) { lastProgress = progress; }
        MAIN.post(() -> { Listener l; synchronized (GameImport.class) { l = listener; } if (l != null) l.progress(progress); });
    }

    /** Delivers the result to the attached screen, or keeps it until one attaches. */
    private static void finish(java.util.function.Consumer<Listener> result) {
        synchronized (GameImport.class) { running = null; lastProgress = null; }
        Runnable deliver = new Runnable() { public void run() {
            Listener l;
            synchronized (GameImport.class) { l = listener; if (l == null) { pendingResult = this; return; } }
            result.accept(l);
        }};
        MAIN.post(deliver);
    }


    /** Starts an import from a plain folder: debug builds only (development checks with a folder pushed over adb). */
    static synchronized void startLocal(Context context, File folder, Listener l) {
        if (running != null) return;
        Context app = appContext(context);
        listener = l;
        running = new Thread(() -> run(app, new FileTree(folder)), "wolfrium-import");
        running.start();
    }

    // ---------------------------------------------------------------- folder sources

    static final class Node {
        final String id, name;
        final boolean dir;
        final long size;
        Node(String id, String name, boolean dir, long size) { this.id = id; this.name = name == null ? "" : name; this.dir = dir; this.size = size; }
    }

    /** A folder the import reads: the SAF tree the user picked, or (debug) a plain folder. */
    interface Tree {
        Node root() throws Exception;
        List<Node> children(Node dir) throws Exception;
        InputStream open(Node file) throws Exception;
    }

    static final class SafTree implements Tree {
        final ContentResolver cr; final Uri tree;
        /** A list the provider has not finished, or has failed to, is an error. */
        boolean whole;
        SafTree(ContentResolver cr, Uri tree) { this.cr = cr; this.tree = tree; }
        public Node root() {
            String id = DocumentsContract.getTreeDocumentId(tree);
            String name = id;
            try (Cursor q = cr.query(DocumentsContract.buildDocumentUriUsingTree(tree, id), new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (q != null && q.moveToFirst()) name = q.getString(0);
            }
            return new Node(id, name, true, 0);
        }
        public List<Node> children(Node dir) throws java.io.IOException {
            List<Node> out = new ArrayList<>();
            Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir.id);
            String[] cols = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE};
            try (Cursor c = cr.query(uri, cols, null, null, null)) {
                if (c == null) throw new java.io.IOException(org.wolfnative.sample.AppLanguage.tr("No se pudo leer la carpeta ", "Could not read the folder ") + dir.name);
                android.os.Bundle extras = c.getExtras();
                if (whole && extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING) || extras.getString(DocumentsContract.EXTRA_ERROR) != null))
                    throw new java.io.IOException(org.wolfnative.sample.AppLanguage.tr("No se pudo leer entera la carpeta ", "Could not read the whole folder ") + dir.name);
                while (c.moveToNext())
                    out.add(new Node(c.getString(0), c.getString(1), Document.MIME_TYPE_DIR.equals(c.getString(2)), c.isNull(3) ? 0 : c.getLong(3)));
            }
            return out;
        }
        public InputStream open(Node file) throws Exception {
            InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, file.id));
            if (in == null) throw new java.io.FileNotFoundException(file.name);
            return in;
        }
    }

    static final class FileTree implements Tree {
        final File root;
        FileTree(File root) { this.root = root; }
        public Node root() { return new Node(root.getPath(), root.getName(), true, 0); }
        public List<Node> children(Node dir) {
            List<Node> out = new ArrayList<>();
            File[] list = new File(dir.id).listFiles();
            if (list != null) for (File f : list) out.add(new Node(f.getPath(), f.getName(), f.isDirectory(), f.length()));
            return out;
        }
        public InputStream open(Node file) throws Exception { return new java.io.FileInputStream(file.id); }
    }

    private static Node named(List<Node> list, String name, boolean dir) {
        for (Node n : list) if (n.name.equalsIgnoreCase(name) && n.dir == dir) return n;
        return null;
    }

    private static boolean archive(String name) { return name.toLowerCase(Locale.ROOT).endsWith(".wolf"); }

    private static final int LISTED_GAMES = 4;

    /**
     * The game folders: the picked folder, or else those up to two levels below it (archives often unzip into an extra
     * folder) that hold Data.wolf, or a Data/ with BasicData or .wolf archives. A picked "Data" folder itself is accepted
     * too. Each is {game folder, its children} ({null, children, Data folder} for a picked Data folder). Several means
     * the player picked a folder of games; the search stops after a few.
     */
    static List<Object[]> locate(Tree t, Node folder) throws Exception {
        List<Object[]> found = new ArrayList<>();
        locate(t, folder, 0, found);
        return found;
    }

    private static void locate(Tree t, Node folder, int depth, List<Object[]> found) throws Exception {
        List<Node> kids = t.children(folder);
        Node data = named(kids, "Data", true);
        if (named(kids, "Data.wolf", false) != null || data != null && holdsData(t.children(data))) {
            found.add(new Object[]{folder, kids});
        } else if (depth == 0 && "data".equalsIgnoreCase(folder.name) && holdsData(kids)) {
            found.add(new Object[]{null, kids, folder});
        } else if (depth < 2) {
            for (Node k : kids) if (k.dir && found.size() < LISTED_GAMES) locate(t, k, depth + 1, found);
        }
    }

    /** Whether these are the contents of a WOLF Data folder. */
    private static boolean holdsData(List<Node> kids) {
        if (named(kids, "BasicData", true) != null) return true;
        for (Node k : kids) if (!k.dir && archive(k.name)) return true;
        return false;
    }

    private static void collect(Tree t, Node dir, String prefix, List<Object[]> out) throws Exception {
        for (Node n : t.children(dir)) {
            if (n.dir) collect(t, n, prefix + n.name + "/", out);
            else out.add(new Object[]{n, prefix + n.name});
        }
    }

    /** Reads the saves of the PC player (the Save folder beside Game.exe) for the imported game. Null: none. */
    static org.wolfnative.sample.SaveImport saves(Tree t, List<Node> kids, File game) throws Exception {
        Node folder = named(kids, "Save", true);
        if (folder == null) return null;
        org.wolfnative.sample.SaveImport saves = null;
        for (Node n : t.children(folder)) {
            if (n.dir || !org.wolfnative.sample.SaveImport.isSave(n.name)) continue;
            if (saves == null) saves = new org.wolfnative.sample.SaveImport(game);
            try (InputStream in = t.open(n)) { saves.add(n.name, in); }
            catch (java.io.IOException e) { saves.unread.add(n.name + ": " + e.getMessage()); }
        }
        if (saves != null) saves.write(true);
        return saves;
    }

    // ---------------------------------------------------------------- import

    private static void run(Context c, Uri tree) {
        run(c, new SafTree(c.getContentResolver(), tree));
        GameLink.releaseUnused(c, tree); // a failed import, or a folder that cannot be linked
    }

    /** The only game of a picked folder (see locate). */
    private static Object[] single(Context c, Tree t, Node picked) throws Exception {
        List<Object[]> candidates = locate(t, picked);
        if (candidates.isEmpty()) throw new UserError(c.getString(R.string.import_no_game));
        if (candidates.size() > 1) {
            StringBuilder names = new StringBuilder();
            for (Object[] g : candidates) names.append(names.length() == 0 ? "" : ", ").append(((Node) g[0]).name);
            throw new UserError(c.getString(R.string.import_several, names));
        }
        return candidates.get(0);
    }

    /** The game's folder in a tree picked to link a game. */
    static Node gameFolder(Context c, Tree t) throws Exception {
        Node folder = (Node) single(c, t, t.root())[0];
        if (folder == null) throw new UserError(c.getString(R.string.import_no_game)); // its Data: the Save beside it is out of reach
        return folder;
    }

    private static void run(Context c, Tree t) {
        File work = null;
        try {
            post(c.getString(R.string.import_scan));
            Node picked = t.root();
            Object[] found = single(c, t, picked);
            Node gameFolder = (Node) found[0];
            String name = gameFolder == null ? picked.name : gameFolder.name;
            work = workDir(c);
            JSONObject info = build(c, t, found, name, work, GameImport::post);
            int written = 0;
            List<String> unread = null;
            if (gameFolder != null) {
                org.wolfnative.sample.SafSaves link = t instanceof SafTree ? GameLink.linkable(c, ((SafTree) t).tree, gameFolder) : null;
                boolean synced = false;
                if (link != null) {
                    info.put(org.wolfnative.sample.SafSaves.LINK, link.json());
                    try {
                        org.wolfnative.sample.SaveLink.Result r = link.link(work).sync(java.util.Collections.emptySet());
                        for (String file : r.pulled) if (org.wolfnative.sample.SaveImport.isSave(file)) written++;
                        List<String> left = new ArrayList<>(r.unreadable);
                        left.addAll(r.failed);
                        if (written > 0 || !left.isEmpty()) unread = left;
                        synced = true;
                    } catch (Exception e) { android.util.Log.w("Wolfrium", "Save folder", e); } // tried again when the game opens
                }
                if (!synced) try {
                    org.wolfnative.sample.SaveImport saves = saves(t, named(found), work);
                    if (saves != null) { written = saves.written(); unread = saves.unread; }
                } catch (Exception e) { android.util.Log.w("Wolfrium", "PC saves", e); } // the game is whole without them
            }
            GameFiles.writeInfo(work, info);
            File target = org.wolfnative.sample.WolfImporter.newGameDir(gamesDir(c), name);
            if (!work.renameTo(target)) throw new java.io.IOException(org.wolfnative.sample.AppLanguage.tr("No se pudo mover el juego importado", "Could not move the imported game"));
            int count = written;
            List<String> left = unread;
            finish(l -> l.done(target, name, count, left));
        } catch (Throwable e) {
            if (work != null) org.wolfnative.sample.WolfImporter.delete(work);
            android.util.Log.e("Wolfrium", "Import", e);
            org.wolfnative.sample.GameLog.failure(c, "Import", e);
            finish(l -> l.failed(message(e)));
        }
    }

    static String message(Throwable e) { return e instanceof UserError ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage(); }

    private static File workDir(Context c) {
        File games = gamesDir(c);
        games.mkdirs();
        return new File(games, ".importing-" + System.currentTimeMillis());
    }

    /**
     * "Import again" for a linked game: a new copy of the folder's data, converted, takes the game's place; everything
     * the player has in the game stays (GameFiles.swap). Fails with SaveLink.Unavailable when the folder cannot be read.
     * Returns what is left of the old copy, to be deleted. Runs in GameConvert.
     */
    static File again(Context context, File game) throws Exception {
        Context c = appContext(context);
        org.wolfnative.sample.SafSaves link = org.wolfnative.sample.SafSaves.of(c, game);
        if (link == null) throw new org.wolfnative.sample.SaveLink.Unavailable(c.getString(R.string.link_none), null);
        SafTree t = new SafTree(c.getContentResolver(), link.tree);
        t.whole = true;
        Object[] found;
        try {
            Node folder = new Node(link.doc, link.name, true, 0);
            List<Object[]> games = locate(t, folder);
            if (games.size() != 1 || games.get(0)[0] != folder) throw new java.io.IOException(c.getString(R.string.import_no_game));
            found = games.get(0);
        } catch (Exception e) { throw new org.wolfnative.sample.SaveLink.Unavailable(e.getMessage(), e); }
        File work = workDir(c);
        try {
            JSONObject fresh = build(c, t, found, link.name, work, step -> {});
            File[] old = {null};
            org.wolfnative.sample.SaveLink.exclusive(game, () -> {
                JSONObject info = GameFiles.readInfo(game);
                if (info == null) throw new java.io.FileNotFoundException(game.getName());
                try { GameFiles.writeInfo(work, GameFiles.mergeInfo(info, fresh)); }
                catch (org.json.JSONException e) { throw new java.io.IOException(e); }
                old[0] = GameFiles.swap(game, work);
            });
            return old[0];
        } catch (Throwable e) {
            org.wolfnative.sample.WolfImporter.delete(work); // gone already once the swap has begun
            throw e;
        }
    }

    @SuppressWarnings("unchecked") private static List<Node> named(Object[] found) { return (List<Node>) found[1]; }

    /** Copies the game's data to `work` and converts it. found: from locate(). Returns its wolfrium.json, not written yet. */
    private static JSONObject build(Context c, Tree t, Object[] found, String name, File work, java.util.function.Consumer<String> progress) throws Exception {
        long needed = 0;
        try {
            Node gameFolder = (Node) found[0];
            List<Node> kids = named(found);
            List<Object[]> files = new ArrayList<>(); // {Node, path inside the game copy}
            if (gameFolder == null) { // the Data folder itself was picked
                collect(t, (Node) found[2], "Data/", files);
            } else {
                Node data = named(kids, "Data", true), single = named(kids, "Data.wolf", false);
                if (data != null) collect(t, data, "Data/", files);
                if (single != null) files.add(new Object[]{single, "Data.wolf"});
                for (Node k : kids) {
                    String n = k.name.toLowerCase(Locale.ROOT);
                    if (!k.dir && (n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) files.add(new Object[]{k, "root/" + k.name});
                }
            }
            long total = 0, packed = 0;
            for (Object[] f : files) { Node n = (Node) f[0]; total += n.size; if (archive(n.name)) packed += n.size; }
            needed = spaceNeeded(total, packed);
            if (work.getParentFile().getUsableSpace() < needed) throw new UserError(c.getString(R.string.import_no_space, (int) (needed >> 20)));
            new File(work, "root").mkdirs();
            long copied = 0; int lastMb = -1, totalMb = (int) (total >> 20);
            byte[] buffer = new byte[1 << 16];
            for (Object[] f : files) {
                Node n = (Node) f[0];
                File out = org.wolfnative.sample.WolfImporter.resolve(work, (String) f[1]);
                out.getParentFile().mkdirs();
                try (InputStream in = t.open(n); OutputStream o = new FileOutputStream(out)) {
                    int r;
                    while ((r = in.read(buffer)) != -1) {
                        o.write(buffer, 0, r);
                        copied += r;
                        int mb = (int) (copied >> 20);
                        if (mb != lastMb) { lastMb = mb; progress.accept(c.getString(R.string.import_copy, mb, totalMb)); }
                    }
                }
                if (n.size > 0 && out.length() != n.size)
                    throw new java.io.IOException(org.wolfnative.sample.AppLanguage.tr("Copia incompleta de ", "Incomplete copy of ") + n.name + " (" + out.length() + "/" + n.size + " bytes)");
            }
            long t0 = android.os.SystemClock.elapsedRealtime();
            JSONObject config = org.wolfnative.sample.WolfImporter.prepare(work, step -> progress.accept(
                step.equals("convert") ? c.getString(R.string.import_convert) : c.getString(R.string.import_extract, step)));
            android.util.Log.i("Wolfrium", "Import " + name + ": " + (total >> 20) + " MB copied, prepared in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");
            JSONObject info = new JSONObject().put("name", name).put("imported", System.currentTimeMillis()).put("title", config.optString("title"))
                .put("converter", org.wolfnative.sample.WolfImporter.CONVERTER_VERSION)
                .put("formatFamily", config.optString("formatFamily")).put("screenWidth", config.optInt("screenWidth")).put("screenHeight", config.optInt("screenHeight"));
            if (gameFolder != null) {
                for (Node node : kids) {
                    if (node.dir || !node.name.toLowerCase(Locale.ROOT).endsWith(".exe") ||
                            node.name.equalsIgnoreCase("Config.exe")) continue;
                    try (InputStream in = t.open(node)) {
                        if (org.wolfnative.sample.PlayerVersion.opensAddresses(in)) info.put("opensAddresses", true);
                    } catch (Exception ignored) { /* Optional metadata. */ }
                    try (InputStream in = t.open(node)) {
                        int version = org.wolfnative.sample.PlayerVersion.read(in);
                        if (version != 0) { info.put("playerVersion", version); break; }
                    } catch (Exception ignored) { /* Optional metadata. A Data-only import is valid too. */ }
                }
            }
            return info;
        } catch (Throwable e) {
            if (!org.wolfnative.sample.WolfImporter.noSpace(e)) throw e;
            UserError full = new UserError(c.getString(R.string.import_no_space, (int) (needed >> 20)));
            full.initCause(e);
            throw full;
        }
    }

    /**
     * Free space an import needs: the copy, the extracted archives (contents can be larger than the archive; each
     * archive is deleted after it is extracted) and the converted data.
     */
    static long spaceNeeded(long total, long packed) {
        return total + packed + packed / 2 + Math.max(128L << 20, total / 10);
    }

    static final class UserError extends Exception { UserError(String m) { super(m); } }
}
