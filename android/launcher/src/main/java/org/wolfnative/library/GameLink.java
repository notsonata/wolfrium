package org.wolfnative.library;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import org.wolfnative.sample.GameLog;
import org.wolfnative.sample.SafSaves;
import org.wolfnative.sample.SaveLink;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * The link of a game to the folder it came from (SaveLink), for the library: the access Android gives to that folder,
 * and the work with it in the background, one at a time, that is given up when the folder does not answer.
 */
final class GameLink {
    private GameLink() {}

    private static final int ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    // ---------------------------------------------------------------- access to the picked folder

    static Intent picker() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(ACCESS | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    }

    /** Keeps the access the picker gave after the app closes. */
    static void keepAccess(Context c, Intent picked) {
        try { c.getContentResolver().takePersistableUriPermission(picked.getData(), picked.getFlags() & ACCESS); }
        catch (RuntimeException e) { android.util.Log.w("Wolfrium", "Folder access", e); } // the folder can still be read now
    }

    /** The link to a game's folder in a picked tree, null when Wolfrium cannot go on reading and writing there. */
    static SafSaves linkable(Context c, Uri tree, GameImport.Node folder) {
        for (UriPermission p : c.getContentResolver().getPersistedUriPermissions())
            if (p.getUri().equals(tree) && p.isReadPermission() && p.isWritePermission()) return new SafSaves(c, tree, folder.id, folder.name);
        return null;
    }

    /** Gives back the access to a folder no game is linked to. */
    static void releaseUnused(Context c, Uri tree) {
        if (!used(c).contains(tree.toString())) release(c.getContentResolver(), tree);
    }

    /** The same for every folder: a link that was being made when the app closed leaves one. */
    static void releaseUnused(Context c) {
        if (busy() || GameImport.busy() || GameConvert.busy()) return;
        ContentResolver cr = c.getContentResolver();
        Set<String> used = null;
        for (UriPermission p : cr.getPersistedUriPermissions()) {
            if (used == null) used = used(c);
            if (!used.contains(p.getUri().toString())) release(cr, p.getUri());
        }
    }

    private static Set<String> used(Context c) {
        Set<String> out = new HashSet<>();
        // Hidden ones too: a game that is changing place (GameFiles.swap).
        File[] games = GameImport.gamesDir(c).listFiles((d, n) -> !n.startsWith(".importing") && !n.startsWith(".deleting"));
        if (games != null) for (File game : games) {
            SafSaves folder = SafSaves.of(c, game);
            if (folder != null) out.add(folder.tree.toString());
        }
        return out;
    }

    private static void release(ContentResolver cr, Uri tree) {
        for (UriPermission p : cr.getPersistedUriPermissions()) if (p.getUri().equals(tree)) try {
            cr.releasePersistableUriPermission(tree, (p.isReadPermission() ? Intent.FLAG_GRANT_READ_URI_PERMISSION : 0) | (p.isWritePermission() ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0));
        } catch (RuntimeException e) { android.util.Log.w("Wolfrium", "Folder access", e); }
    }

    // ---------------------------------------------------------------- work in the background

    interface Work<T> { T run(SaveLink link) throws Exception; }
    /** On the main thread; failure is null when it went well. */
    interface Done<T> { void done(T result, Exception failure); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static File working;

    static synchronized boolean busy() { return working != null; }
    static synchronized boolean busy(File game) { return game.equals(working); }

    /**
     * folder: null for work that comes before there is a link. After `patience` ms without an answer from the folder it
     * fails; if the folder answers later, nothing is changed in the game. False when other work is running.
     */
    static synchronized <T> boolean start(File game, SafSaves folder, long patience, Work<T> work, Done<T> done) {
        if (working != null) return false;
        working = game;
        SaveLink link = folder == null ? null : folder.link(game);
        long began = android.os.SystemClock.uptimeMillis();
        boolean[] over = {false}; // main thread only
        Done<T> once = (result, failure) -> {
            if (over[0]) return;
            over[0] = true;
            synchronized (GameLink.class) { working = null; }
            done.done(result, failure);
        };
        new Thread(() -> {
            T result = null;
            Exception failure = null;
            try { result = work.run(link); }
            catch (Exception e) { failure = e; android.util.Log.w("Wolfrium", "Save folder", e); }
            catch (Throwable e) { failure = new IOException(e.toString(), e); android.util.Log.e("Wolfrium", "Save folder", e); } // out of memory, for one
            T value = result;
            Exception why = failure;
            MAIN.post(() -> once.done(value, why));
        }, "WolfriumSaveFolder").start();
        MAIN.postDelayed(new Runnable() { public void run() {
            if (over[0]) return;
            if ((link == null ? android.os.SystemClock.uptimeMillis() - began : link.idle()) < patience) { MAIN.postDelayed(this, 500); return; }
            if (link != null) { link.cancel(); new Thread(folder::cancel, "WolfriumSaveFolder").start(); }
            once.done(null, new SaveLink.Unavailable("The folder does not answer", null));
        }}, 500);
        return true;
    }

    /** SaveLink.sync, written down in the game's log. */
    static SaveLink.Result sync(File game, SaveLink link, Collection<String> remove) throws IOException {
        try {
            SaveLink.Result r = link.sync(remove);
            if (!r.toString().isEmpty()) GameLog.note(game, "SAVE FOLDER " + r);
            return r;
        } catch (IOException e) { GameLog.note(game, "SAVE FOLDER FAILED " + e); throw e; }
    }

    /** Takes saves put into the game from the library to its folder. What fails is tried again when the game opens. */
    static void push(Context c, File game) {
        SafSaves folder = SafSaves.of(c, game);
        if (folder != null) new Thread(() -> {
            try {
                SaveLink.Result r = folder.link(game).push(null);
                if (!r.toString().isEmpty()) GameLog.note(game, "SAVE FOLDER " + r);
            } catch (Exception e) { GameLog.note(game, "SAVE FOLDER FAILED " + e); }
        }, "WolfriumSaveFolder").start();
    }

    /** Writes the link into the game's wolfrium.json; null takes it out. The folder it had is let go. */
    static void store(Context c, File game, SafSaves folder) throws IOException {
        JSONObject info = GameFiles.readInfo(game);
        if (info == null) throw new java.io.FileNotFoundException(game.getName());
        SafSaves before = SafSaves.of(c, info);
        try {
            if (folder == null) info.remove(SafSaves.LINK); else info.put(SafSaves.LINK, folder.json());
        } catch (JSONException e) { throw new IOException(e); }
        GameFiles.writeInfo(game, info);
        if (before != null) releaseUnused(c, before.tree);
    }
}
