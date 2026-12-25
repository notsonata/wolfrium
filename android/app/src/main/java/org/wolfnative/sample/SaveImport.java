package org.wolfnative.sample;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/** Copies saves of the PC player into an imported game. Each is read first: only those that can be loaded go in. */
public final class SaveImport {
    private static final long MAX_TOTAL = 4 * PcSave.MAX_BYTES;

    private final File root;
    private final int codePage;
    private final Map<String, byte[]> read = new LinkedHashMap<>();
    private long total;
    private int written;
    /** "name: reason" of the files left out. */
    public final List<String> unread = new ArrayList<>();

    /** game: its folder in the library, already converted. */
    public SaveImport(File game) {
        root = new File(game, "saves");
        codePage = codePage(game);
    }

    static int codePage(File game) {
        try { return new JSONObject(new String(Files.readAllBytes(new File(game, "json/game.json").toPath()), StandardCharsets.UTF_8)).optInt("textCodePage", 932); }
        catch (IOException | JSONException ignored) { return 932; } // only names inside the save depend on it
    }

    public static boolean isSave(String name) { return name != null && name.toLowerCase(Locale.ROOT).endsWith(".sav"); }

    /** Reads a file; the caller closes the stream. The name is the one the file has on the PC (SaveData01.sav). */
    public void add(String name, InputStream in) {
        String file = name == null ? "" : name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1).trim()
            .replaceAll("(?i) ?\\(\\d+\\)(?=\\.sav$)", ""); // "SaveData01 (1).sav": a second download of the file
        try {
            if (!isSave(file) || file.startsWith(".") || file.length() > 100)
                throw new IOException(AppLanguage.tr("no es un archivo .sav", "not a .sav file"));
            for (String other : read.keySet()) if (other.equalsIgnoreCase(file))
                throw new IOException(AppLanguage.tr("hay otro archivo elegido con ese nombre", "another chosen file has the same name"));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) != -1; ) {
                out.write(buffer, 0, n);
                if (out.size() > PcSave.MAX_BYTES || total + out.size() > MAX_TOTAL) throw new IOException(AppLanguage.tr("demasiado grande", "too large"));
            }
            SaveFile.parse(out.toByteArray(), codePage);
            read.put(file, out.toByteArray());
            total += out.size();
        } catch (IOException | RuntimeException e) {
            unread.add((name == null ? "?" : name) + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    /** The files read that the game already has a save for. */
    public List<String> existing() {
        List<String> out = new ArrayList<>();
        for (String name : read.keySet()) if (target(name).exists()) out.add(name);
        return out;
    }

    /** Files written so far. */
    public int written() { return written; }

    /** Writes the files. A replaced save can be put back from the game's cheat editor. */
    public void write(boolean replace) throws IOException {
        for (Map.Entry<String, byte[]> e : read.entrySet()) {
            File file = target(e.getKey());
            if (file.exists()) {
                if (!replace) continue;
                SaveFile.replace(SaveEditor.backup(root, file.getParentFile().getName() + "/" + file.getName()), Files.readAllBytes(file.toPath()));
            }
            SaveFile.replace(file, e.getValue());
            written++;
        }
    }

    /** Windows ignores case in file names, so an existing one that differs only in case is the same file. */
    private File target(String name) { return entry(entry(root, "Save"), name); }
    static File entry(File dir, String name) {
        String[] names = dir.list();
        if (names != null) for (String n : names) if (n.equalsIgnoreCase(name)) return new File(dir, n);
        return new File(dir, name);
    }
}
