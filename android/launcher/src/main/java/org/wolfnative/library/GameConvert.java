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
