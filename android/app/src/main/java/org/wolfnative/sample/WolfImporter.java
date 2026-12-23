package org.wolfnative.sample;

import org.json.JSONObject;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Prepares a game copied into the app (Wolfrium "Abrir directorio") for the engine. Pure Java: the same steps run in
 * on the PC.
 *
 * Layout of a game folder (gameDir):
 *   Data/      the game's Data folder as copied, then with its archives extracted
 *   Data.wolf  copied from beside Game.exe when present (WOLF 2.2+ single archive)
 *   root/      the font files that were beside Game.exe (WOLF loads them at start)
 *   json/      converter output read by the engine (json/fonts: packaged fonts)
 *   saves/     the engine's saves for this game
 *
 * Archives win over loose files of the same name, as in the WOLF player (loose files do not override Data.wolf;
 * translations that want loose files rename the archives, e.g. "BasicData.wolf.orig_backup").
 */
public final class WolfImporter {
    private WolfImporter() { }

    public interface Progress { void step(String what); }

    /**
     * Version of the conversion (wolfrium.json "converter"). Raise it whenever the converter output changes, so games
     * imported earlier are converted again before they open (their Data, fonts and saves are kept).
     * 1: Wolfrium 0.3.0. 2: WOLF 2 text code page 1252 (textCodePage), maps without tiles.
     */
    public static final int CONVERTER_VERSION = 4;

    /** Converts an imported game again from its extracted Data (archives were extracted at import), beside the conversion in use. */
    public static JSONObject reconvert(File gameDir) throws Exception {
        File json = new File(gameDir, "json"), fresh = new File(gameDir, NEW_JSON), old = new File(gameDir, OLD_JSON);
        synchronized (WolfImporter.class) {
            restoreJson(gameDir);
            if (!json.exists() && old.exists()) throw new IOException("json.old: cannot be restored"); // the only conversion left
            converting = gameDir;
        }
        try { return replaceJson(gameDir, json, fresh, old); }
        finally { synchronized (WolfImporter.class) { converting = null; } }
    }

    private static JSONObject replaceJson(File gameDir, File json, File fresh, File old) throws Exception {
        delete(fresh);
        JSONObject config;
        try { config = WolfConverter.convert(new File(gameDir, "Data"), fresh, new File(gameDir, "root")); }
        catch (Throwable e) { delete(fresh); throw e; } // the game goes on with the conversion it had
        synchronized (WolfImporter.class) {
            if (json.exists() && !json.renameTo(old)) { delete(fresh); throw new IOException("json: cannot be replaced"); }
            if (!fresh.renameTo(json)) { old.renameTo(json); delete(fresh); throw new IOException("json.new: cannot be renamed"); }
        }
        delete(old);
        return config;
    }

    private static final String NEW_JSON = "json.new", OLD_JSON = "json.old";
    /** The game reconvert is working on (one at a time, see GameConvert). */
    private static File converting;

    /**
     * After the app was killed during reconvert: puts the previous conversion back when there is none in use, and
     * removes the folders left over. Nothing while that game is being converted.
     */
    public static synchronized void restoreJson(File gameDir) {
        if (gameDir.equals(converting)) return;
        File json = new File(gameDir, "json"), fresh = new File(gameDir, NEW_JSON), old = new File(gameDir, OLD_JSON);
        if (!json.exists() && old.isDirectory()) old.renameTo(json);
        if (!json.exists()) return; // the backup could not be put back: keep it
        if (fresh.exists()) delete(fresh);
        if (old.exists()) delete(old);
    }

    /** Extracts every archive and converts; returns game.json. Archives are deleted once extracted (saves space). */
    public static JSONObject prepare(File gameDir, Progress progress) throws Exception {
        File data = new File(gameDir, "Data");
        data.mkdirs();
        byte[] proKey = proKey(data, gameDir);
        File single = new File(gameDir, "Data.wolf");
        if (single.isFile()) {
            progress.step("Data.wolf");
            extract(single, data, proKey);
            single.delete();
        }
        File[] archives = data.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".wolf"));
        if (archives != null) for (File a : archives) {
            if (isProKeyFile(a)) continue; // kept: it is not an archive
            progress.step(a.getName());
            String base = a.getName().substring(0, a.getName().length() - 5);
            extract(a, child(data, base), proKey);
            a.delete();
        }
        progress.step("convert");
        File json = new File(gameDir, "json");
        JSONObject config = WolfConverter.convert(data, json, new File(gameDir, "root"));
        return config;
    }

    /** Streams the archive's files into `target`, merging with existing folders whose names differ only in case. */
    static int extract(File archive, File target) throws IOException { return extract(archive, target, null); }

    /** WOLF Pro key file (Game.wolf and the other WolfProCrypt names) in Data or the game folder: one that is not a DX archive. */
    static boolean isProKeyFile(File f) {
        if (!f.isFile() || !WolfProCrypt.isKeyFileName(f.getName())) return false;
        byte[] head = new byte[2];
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            return in.read(head) == 2 && !(head[0] == 'D' && head[1] == 'X');
        } catch (IOException e) { return false; }
    }

    static byte[] proKey(File data, File gameDir) throws IOException {
        for (File dir : new File[]{data, gameDir}) {
            File[] list = dir.listFiles();
            if (list != null) for (File f : list) if (isProKeyFile(f)) return java.nio.file.Files.readAllBytes(f.toPath());
        }
        return null;
    }

    static int extract(File archive, File target, byte[] proKey) throws IOException {
        int[] count = {0};
        try (FileChannel ch = FileChannel.open(archive.toPath(), StandardOpenOption.READ)) {
            WolfArchive.read(WolfArchive.of(ch), e -> {
                File out = resolve(target, e.path);
                out.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(out)) { o.write(e.data); }
                count[0]++;
            }, proKey);
        } catch (WolfArchive.UnsupportedArchive u) {
            throw new WolfArchive.UnsupportedArchive(archive.getName() + ": " + u.getMessage());
        }
        return count[0];
    }

    /**
     * target/relative, each part reusing an existing entry that differs only in case (Windows games refer to their
     * files with inconsistent case; Android storage is case-sensitive). Rejects paths that leave target.
     */
    public static File resolve(File target, String relative) throws IOException {
        File f = target;
        for (String part : relative.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) throw new IOException(AppLanguage.tr("Ruta no válida en el archivo: ", "Invalid path in the archive: ") + relative);
            f = child(f, part);
        }
        return f;
    }

    static File child(File dir, String name) {
        File exact = new File(dir, name);
        if (exact.exists()) return exact;
        String[] names = dir.list();
        if (names != null) for (String n : names) if (n.equalsIgnoreCase(name)) return new File(dir, n);
        return exact;
    }

    /** Whether the failure is a full disk (Android: "write failed: ENOSPC (No space left on device)"). */
    public static boolean noSpace(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause()) {
            String m = String.valueOf(c.getMessage());
            if (m.contains("ENOSPC") || m.contains("No space left")) return true;
        }
        return false;
    }

    /** Deletes a folder tree (used for a failed or removed import). */
    public static void delete(File f) {
        File[] list = f.listFiles();
        if (list != null) for (File c : list) delete(c);
        f.delete();
    }

    /** Folder name for a new game: letters/digits of the title plus a number when taken. */
    public static File newGameDir(File games, String title) {
        String base = title.replaceAll("[^\\p{L}\\p{N}]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "juego";
        if (base.length() > 40) base = base.substring(0, 40);
        File dir = new File(games, base);
        for (int n = 2; dir.exists(); n++) dir = new File(games, base + "_" + n);
        return dir;
    }

    static List<File> fontFiles(File folder) {
        List<File> out = new ArrayList<>();
        File[] list = folder.listFiles();
        if (list != null) for (File f : list) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && (n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) out.add(f);
        }
        return out;
    }
}
