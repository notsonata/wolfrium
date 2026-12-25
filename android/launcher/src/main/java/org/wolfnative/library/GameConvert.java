package org.wolfnative.library;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import org.wolfnative.sample.WolfImporter;

import java.io.File;
import java.util.function.Consumer;

/**
 * Converting an imported game's data again (from the copy in its folder), keeping the rest of wolfrium.json (name,
 * picture, status). One at a time (the converter has shared state), on a background thread that outlives the screen:
 * the library re-attaches when it is shown again, as with {@link GameImport}.
 */
final class GameConvert {
    interface Listener {
        void converting(File game);
        /** `play`: the player was opening the game. */
        void done(File game, boolean play);
        void failed(String message);
        /** "Import again": the folder the game is linked to cannot be read. The game is as it was. */
        void noFolder(File game);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static File running;
    private static Listener listener;
    private static Runnable pendingResult;

    static synchronized boolean busy() { return running != null; }
    static synchronized boolean busy(File game) { return game.equals(running); }

    /** Attaches (or detaches with null) the screen that shows progress; a finished result is delivered once. */
    static synchronized void attach(Listener l) {
        listener = l;
        if (l == null) return;
        if (pendingResult != null) { Runnable r = pendingResult; pendingResult = null; MAIN.post(r); }
        else if (running != null) l.converting(running);
    }

    /** False when a conversion is already running. */
    static synchronized boolean start(android.content.Context c, File game, boolean play, Listener l) {
        if (running != null) return false;
        listener = l;
        running = game;
        android.content.Context app = c.getApplicationContext();
        new Thread(() -> run(app, game, play), "wolfrium-reconvert").start();
        return true;
    }

    /** Reads a linked game's data from its folder again (GameImport.again). False when a conversion is already running. */
    static synchronized boolean startAgain(android.content.Context c, File game, Listener l) {
        if (running != null) return false;
        listener = l;
        running = game;
        android.content.Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                File old = GameImport.again(app, game);
                finish(l2 -> l2.done(game, false));
                WolfImporter.delete(old);
            } catch (org.wolfnative.sample.SaveLink.Unavailable e) {
                android.util.Log.w("Wolfrium", "Import again", e);
                org.wolfnative.sample.GameLog.note(game, "IMPORT AGAIN: folder not available: " + e.getMessage());
                finish(l2 -> l2.noFolder(game));
            } catch (Throwable e) {
                android.util.Log.e("Wolfrium", "Import again", e);
                org.wolfnative.sample.GameLog.failure(app, "Import again: " + game.getName(), e);
                finish(l2 -> l2.failed(GameImport.message(e)));
            }
        }, "wolfrium-import-again").start();
        return true;
    }

    private static void run(android.content.Context c, File game, boolean play) {
        try {
            JSONObject config = WolfImporter.reconvert(game);
            JSONObject info = GameFiles.readInfo(game); // read now, not before the conversion
            if (info == null) info = new JSONObject().put("name", game.getName());
            info.put("converter", WolfImporter.CONVERTER_VERSION).put("title", config.optString("title"))
                .put("formatFamily", config.optString("formatFamily")).put("screenWidth", config.optInt("screenWidth")).put("screenHeight", config.optInt("screenHeight"));
            GameFiles.writeInfo(game, info);
            finish(l -> l.done(game, play));
        } catch (Throwable e) { // an OutOfMemoryError must not close the app
            android.util.Log.e("Wolfrium", "Reconvert", e);
            org.wolfnative.sample.GameLog.failure(c, "Import again: " + game.getName(), e);
            String message = e.getClass().getSimpleName() + ": " + e.getMessage();
            finish(l -> l.failed(message));
        }
    }

    /** Delivers the result to the attached screen, or keeps it until one attaches. */
    private static void finish(Consumer<Listener> result) {
        synchronized (GameConvert.class) { running = null; }
        MAIN.post(new Runnable() { public void run() {
            Listener l;
            synchronized (GameConvert.class) { l = listener; if (l == null) { pendingResult = this; return; } }
            result.accept(l);
        }});
    }
}
