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
 * the library re-attaches its listener when it is recreated. The original folder is only read.
 */
final class GameImport {
    interface Listener {
        void progress(String text);
        /** saves: what happened with the PC saves of the folder, null when it had none. */
        void done(File game, String name, org.wolfnative.sample.SaveImport saves);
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
        if (running != null) return;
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

    private static void run(Context c, Uri tree) { run(c, new SafTree(c.getContentResolver(), tree)); }

    private static void run(Context c, Tree t) {
        File work = null;
        long needed = 0;
        try {
            post(c.getString(R.string.import_scan));
            Node picked = t.root();
            List<Object[]> candidates = locate(t, picked);
            if (candidates.isEmpty()) throw new UserError(c.getString(R.string.import_no_game));
            if (candidates.size() > 1) {
                StringBuilder names = new StringBuilder();
                for (Object[] g : candidates) names.append(names.length() == 0 ? "" : ", ").append(((Node) g[0]).name);
                throw new UserError(c.getString(R.string.import_several, names));
            }
            Object[] found = candidates.get(0);
            Node gameFolder = (Node) found[0];
            @SuppressWarnings("unchecked") List<Node> kids = (List<Node>) found[1];
            List<Object[]> files = new ArrayList<>(); // {Node, path inside the game copy}
            String name;
            if (gameFolder == null) { // the Data folder itself was picked
                collect(t, (Node) found[2], "Data/", files);
                name = picked.name;
            } else {
                Node data = named(kids, "Data", true), single = named(kids, "Data.wolf", false);
                if (data != null) collect(t, data, "Data/", files);
                if (single != null) files.add(new Object[]{single, "Data.wolf"});
                for (Node k : kids) {
                    String n = k.name.toLowerCase(Locale.ROOT);
                    if (!k.dir && (n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) files.add(new Object[]{k, "root/" + k.name});
                }
                name = gameFolder.name;
            }
            long total = 0, packed = 0;
            for (Object[] f : files) { Node n = (Node) f[0]; total += n.size; if (archive(n.name)) packed += n.size; }
            File games = gamesDir(c);
            games.mkdirs();
            needed = spaceNeeded(total, packed);
            if (games.getUsableSpace() < needed) throw new UserError(c.getString(R.string.import_no_space, (int) (needed >> 20)));
            work = new File(games, ".importing-" + System.currentTimeMillis());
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
                        if (mb != lastMb) { lastMb = mb; post(c.getString(R.string.import_copy, mb, totalMb)); }
                    }
                }
                if (n.size > 0 && out.length() != n.size)
                    throw new java.io.IOException(org.wolfnative.sample.AppLanguage.tr("Copia incompleta de ", "Incomplete copy of ") + n.name + " (" + out.length() + "/" + n.size + " bytes)");
            }
            long t0 = android.os.SystemClock.elapsedRealtime();
            JSONObject config = org.wolfnative.sample.WolfImporter.prepare(work, step -> post(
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
            org.wolfnative.sample.SaveImport saves = null;
            if (gameFolder != null) try { saves = saves(t, kids, work); }
            catch (Exception e) { android.util.Log.w("Wolfrium", "PC saves", e); } // the game is whole without them
            java.nio.file.Files.write(new File(work, "wolfrium.json").toPath(), info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            File target = org.wolfnative.sample.WolfImporter.newGameDir(games, name);
            if (!work.renameTo(target)) throw new java.io.IOException(org.wolfnative.sample.AppLanguage.tr("No se pudo mover el juego importado", "Could not move the imported game"));
            File game = target;
            org.wolfnative.sample.SaveImport pcSaves = saves;
            finish(l -> l.done(game, name, pcSaves));
        } catch (Throwable e) {
            if (work != null) org.wolfnative.sample.WolfImporter.delete(work);
            String message = e instanceof UserError ? e.getMessage()
                    : org.wolfnative.sample.WolfImporter.noSpace(e) ? c.getString(R.string.import_no_space, (int) (needed >> 20))
                    : e.getClass().getSimpleName() + ": " + e.getMessage();
            android.util.Log.e("Wolfrium", "Import", e);
            org.wolfnative.sample.GameLog.failure(c, "Import", e);
            finish(l -> l.failed(message));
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
