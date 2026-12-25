package org.wolfnative.library;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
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

    // ---------------------------------------------------------------- importing again: a new copy takes the game's place

    /** Neither is removed at start-up without recover(): while a game changes place its saves are in one of them. */
    private static final String NEXT = ".next-", PREVIOUS = ".previous-";

    /** Renames a folder or file; false when it could not. */
    interface Mover { boolean move(File from, File to); }

    /** What an import makes. Everything else in the game's folder is the player's (saves, plugins, picture, logs) and stays. */
    private static boolean imported(String name) {
        return name.equals("Data") || name.equals("Data.wolf") || name.equals("root") || name.startsWith("json") || name.startsWith(INFO);
    }

    private static List<File> kept(File dir) {
        List<File> out = new ArrayList<>();
        File[] list = dir.listFiles();
        if (list != null) for (File f : list) if (!imported(f.getName())) out.add(f);
        return out;
    }

    private static void carry(File from, File to, Mover mover) throws IOException {
        for (File f : kept(from)) {
            File place = new File(to, f.getName());
            if (!place.exists()) move(f, place, mover); // both have it: nothing of the player's is written over
        }
    }

    private static void move(File from, File to, Mover mover) throws IOException {
        if (!mover.move(from, to)) throw new IOException(from.getName() + ": cannot be moved");
    }

    /** wolfrium.json after importing again: what the import read, and the rest as it was (name, picture, status, link). */
    static JSONObject mergeInfo(JSONObject old, JSONObject fresh) throws JSONException {
        JSONObject info = new JSONObject(old.toString());
        for (String key : new String[]{"playerVersion", "opensAddresses"}) info.remove(key); // read only when the game has them
        for (java.util.Iterator<String> it = fresh.keys(); it.hasNext(); ) {
            String key = it.next();
            if (!key.equals("name") && !key.equals("imported") || !info.has(key)) info.put(key, fresh.get(key));
        }
        return info;
    }

    /**
     * Puts `fresh` (Data, root, json and wolfrium.json, all complete) in the place of the game, with everything the
     * player has in it. Only renames, each of which recover() can go on from. On a failure the game is as it was.
     * Returns the folder with the old data, for the caller to delete.
     */
    static File swap(File game, File fresh) throws IOException { return swap(game, fresh, File::renameTo); }

    static File swap(File game, File fresh, Mover mover) throws IOException {
        File next = new File(game.getParentFile(), NEXT + game.getName()), previous = new File(game.getParentFile(), PREVIOUS + game.getName());
        if (next.exists() || previous.exists()) throw new IOException(game.getName() + ": an earlier import is unfinished");
        move(fresh, next, mover);
        try {
            move(game, previous, mover);
            carry(previous, next, mover);
            move(next, game, mover);
        } catch (IOException e) {
            if (previous.exists() && !game.exists()) { carry(next, previous, mover); move(previous, game, mover); }
            if (game.exists() && kept(next).isEmpty()) org.wolfnative.sample.WolfImporter.delete(retire(next));
            throw e;
        }
        return retire(previous);
    }

    /** Ends what swap() had begun when the app was closed. Returns folders to delete. Not while a game is imported again. */
    static File[] recover(File games) {
        List<File> done = new ArrayList<>();
        File[] left = games.listFiles((d, n) -> n.startsWith(NEXT) || n.startsWith(PREVIOUS));
        java.util.Set<String> names = new java.util.TreeSet<>();
        if (left != null) for (File f : left) names.add(f.getName().substring(f.getName().startsWith(NEXT) ? NEXT.length() : PREVIOUS.length()));
        for (String name : names) try {
            File game = new File(games, name), next = new File(games, NEXT + name), previous = new File(games, PREVIOUS + name);
            if (!game.exists()) {
                if (next.exists()) { carry(previous, next, File::renameTo); move(next, game, File::renameTo); }
                else move(previous, game, File::renameTo);
            }
            for (File rest : new File[]{previous, next}) {
                carry(rest, game, File::renameTo);
                if (rest.exists() && kept(rest).isEmpty()) done.add(retire(rest));
            }
        } catch (IOException e) { android.util.Log.e("Wolfrium", "Recover " + name, e); } // both stay for the next time
        return done.toArray(new File[0]);
    }

    /** Whether a settings key belongs to this game: it has "game.<id>." (GameSettings), as its own part. */
    static boolean isGameKey(String key, String id) {
        return Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote("game." + id + ".")).matcher(key).find();
    }
}
