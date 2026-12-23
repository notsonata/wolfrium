package org.wolfnative.sample;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Reads a save, Wolfrium's own (JSON) or one copied from the PC player, and writes it so that the file always holds a
 * whole game: the previous one until the new one is on the disk.
 */
final class SaveFile {
    private SaveFile() {}

    static JSONObject read(File file, int codePage) throws IOException {
        if (file.length() > PcSave.MAX_BYTES) try (InputStream in = new FileInputStream(file)) {
            if (in.read() != '{') throw PcSave.damaged(); // only Wolfrium's own saves can be this large
        }
        return parse(Files.readAllBytes(file.toPath()), codePage);
    }

    /** Fails with PcSave.Unreadable, whose message is for the player. codePage: the game's text (game.json "textCodePage"). */
    static JSONObject parse(byte[] content, int codePage) throws IOException {
        // The first byte of a PC save is a random number, so it can be "{" too.
        if (content.length > 0 && content[0] == '{') try {
            JSONObject own = new JSONObject(new String(content, StandardCharsets.UTF_8));
            check(own);
            return own;
        } catch (Exception notOurs) { }
        if (content.length > PcSave.MAX_BYTES) throw PcSave.damaged();
        return PcSave.read(content, codePage);
    }

    /** Fails for what Memory.restore cannot take, as it runs when the game being played is already gone. */
    private static void check(JSONObject save) throws Exception {
        JSONObject numbers = save.getJSONObject("numbers"), strings = save.getJSONObject("strings"), xy = save.optJSONObject("xy");
        for (Iterator<String> it = numbers.keys(); it.hasNext(); ) { String k = it.next(); Long.parseLong(k); numbers.getInt(k); }
        for (Iterator<String> it = strings.keys(); it.hasNext(); ) { String k = it.next(); Long.parseLong(k); strings.getString(k); }
        JSONArray cdb = save.optJSONArray("cdb");
        for (int t = 0; cdb != null && t < cdb.length(); t++)
            for (int d = 0; d < cdb.getJSONArray(t).length(); d++) cdb.getJSONArray(t).getJSONArray(d);
        for (String kind : new String[]{"numbered", "named"}) {
            JSONObject arrays = xy == null ? null : xy.optJSONObject(kind);
            if (arrays != null) for (Iterator<String> it = arrays.keys(); it.hasNext(); ) {
                String k = it.next();
                if (kind.equals("numbered")) Integer.parseInt(k);
                Memory.XyArray.fromJson(arrays.getJSONArray(k));
            }
        }
    }

    /** On any failure the old file is untouched and the exception says why. */
    static void replace(File file, byte[] content) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        // Same folder (an atomic move needs the same volume) and a fixed name: one left by a killed app is reused.
        File temp = new File(file.getParentFile(), "." + file.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(content);
                out.flush();
                out.getFD().sync();
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            temp.delete();
        }
    }
}
