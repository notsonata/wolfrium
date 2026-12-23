package org.wolfnative.library;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;

/** The files and settings keys of an imported game (files/games/<folder>). No Android types. */
final class GameFiles {
    private GameFiles() {}

    static final String INFO = "wolfrium.json";
    private static final String DELETING = ".deleting-";

    private static JSONObject json(File file) throws IOException, JSONException {
        return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    /**
     * The game's wolfrium.json. When it is missing or damaged but the game itself is there (json/ and Data/), a
     * replacement with the folder's name, so the game and its saves stay in the library. Null: not a game folder.
     */
    static JSONObject readInfo(File dir) {
        org.wolfnative.sample.WolfImporter.restoreJson(dir);
        try { return json(new File(dir, INFO)); }
        catch (IOException | JSONException damaged) {
            if (!new File(dir, "json").isDirectory() || !new File(dir, "Data").isDirectory()) return null;
        }
        // No "converter": the game is converted again when it opens, which writes a whole wolfrium.json.
        JSONObject info = new JSONObject();
        try {
            info.put("name", dir.getName().replace('_', ' '));
            if (new File(dir, "cover.jpg").isFile()) info.put("cover", "cover.jpg");
            JSONObject config = json(new File(dir, "json/game.json"));
            info.put("title", config.optString("title")).put("formatFamily", config.optString("formatFamily"))
                .put("screenWidth", config.optInt("screenWidth")).put("screenHeight", config.optInt("screenHeight"));
        } catch (IOException | JSONException ignored) { }
        return info;
    }

    /** Replaces wolfrium.json in one step: a failed write leaves the previous file. */
    static void writeInfo(File dir, JSONObject info) throws IOException {
        File next = File.createTempFile(INFO, ".part", dir);
        try {
            try (FileOutputStream out = new FileOutputStream(next)) {
                out.write(info.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Files.move(next.toPath(), new File(dir, INFO).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            next.delete(); // gone already after a successful move
        }
    }

    /**
     * Takes a game out of the library at once by renaming its folder to a hidden one, which the caller deletes in the
     * background. Returns the folder to delete (the game's own if it could not be renamed).
     */
    static File retire(File dir) {
        File hidden = new File(dir.getParentFile(), DELETING + System.nanoTime() + "-" + dir.getName());
        return dir.renameTo(hidden) ? hidden : dir;
    }

    /** Folders whose deletion was interrupted (process killed). */
    static File[] retired(File games) {
        File[] list = games.listFiles((d, n) -> n.startsWith(DELETING));
        return list == null ? new File[0] : list;
    }

    /** Whether a settings key belongs to this game: it has "game.<id>." (GameSettings), as its own part. */
    static boolean isGameKey(String key, String id) {
        return Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote("game." + id + ".")).matcher(key).find();
    }
}
