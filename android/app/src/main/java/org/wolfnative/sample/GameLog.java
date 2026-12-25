package org.wolfnative.sample;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a player can send when a game goes wrong: log.txt in the game's folder. The latest steps are kept in memory and
 * FreezeWatch writes them every few seconds, so play is never slowed down. Nothing is sent by itself.
 */
public final class GameLog {
    static final int MAX_FILE = 512 << 10, KEEP_FILE = 256 << 10, STEPS = 300, MAX_LINE = 2000, MAX_WARNINGS = 100;

    private final File file; // null: only in memory
    private final List<String> about = new ArrayList<>();
    private final ArrayDeque<String> steps = new ArrayDeque<>();
    private String last;
    private boolean introduced;
    private int repeats;

    GameLog(File file) { this.file = file; }

    /** The log of a game in the library. */
    public static File of(File game) { return new File(game, "log.txt"); }
    /** The report of "Check game" (GameCheck), sent along with the log. */
    public static File checkOf(File game) { return new File(game, "check.txt"); }
    /** The log of imports: a game that could not be imported has no folder. */
    public static File ofImports(Context c) { return new File(c.getFilesDir(), "import-log.txt"); }

    /** The phone, the app and the game: written with every part of the log, so no error is without them. */
    synchronized void about(String text) { about.add(text); introduced = false; }

    /** One step. A step repeated in a row (an event that starts on every frame) is counted, not listed again. */
    synchronized void step(String text) {
        if (text.equals(last)) { repeats++; return; }
        endRepeats();
        last = text;
        add(text);
    }

    private void endRepeats() { if (repeats > 0) add("  … ×" + (repeats + 1)); repeats = 0; }

    private void add(String text) {
        if (steps.size() >= STEPS) steps.removeFirst();
        steps.add(time("HH:mm:ss.SSS") + " " + (text.length() > MAX_LINE ? text.substring(0, MAX_LINE) + "…" : text));
    }

    /** Writes the steps so far and the error. */
    synchronized void error(String title, String detail, Throwable e) {
        try { writeError(title, detail, e); }
        catch (Throwable ignored) { } // out of memory, for one: the player must still see the game's own notice
    }

    private void writeError(String title, String detail, Throwable e) {
        endRepeats();
        last = null;
        add("ERROR " + title);
        StringBuilder s = new StringBuilder();
        if (detail != null) s.append(detail).append('\n');
        if (e != null) s.append(trace(e)).append('\n');
        write(s.append("----\n").toString());
    }

    /** The steps so far, without the details: written many times in a game. */
    synchronized void save() {
        if (file == null || steps.isEmpty()) return;
        try {
            StringBuilder s = new StringBuilder();
            if (!introduced) for (String line : about) s.append(line).append('\n');
            for (String line : steps) s.append(line).append('\n');
            if (append(file, s.toString())) { steps.clear(); introduced = true; }
        } catch (OutOfMemoryError full) { } // the game may still recover
    }

    synchronized void flush() { endRepeats(); last = null; write(""); }

    /** Before it is sent: everything so far, and the session's warnings with how often each happened. */
    synchronized void finish(Map<String, Integer> warnings) {
        endRepeats();
        last = null;
        StringBuilder s = new StringBuilder("Warnings: " + warnings.size() + "\n");
        int listed = 0;
        for (Map.Entry<String, Integer> e : warnings.entrySet()) {
            if (++listed > MAX_WARNINGS) { s.append("  …\n"); break; } // the end of the log must keep room for the error
            s.append("  ×").append(e.getValue()).append(' ').append(e.getKey(), 0, Math.min(300, e.getKey().length())).append('\n');
        }
        write(s.append("----\n").toString());
    }

    private void write(String more) {
        StringBuilder s = new StringBuilder();
        for (String line : steps) s.append(line).append('\n');
        if (file == null || s.length() + more.length() == 0) return;
        for (String line : about) s.append(line).append('\n');
        s.append(more);
        if (append(file, s.toString())) steps.clear();
    }

    private static String time(String format) { return new SimpleDateFormat(format, Locale.ROOT).format(new Date()); }

    static String trace(Throwable e) {
        StringWriter out = new StringWriter();
        e.printStackTrace(new PrintWriter(out, true));
        return out.toString().trim();
    }

    /** A line in the log of a game that is not running. */
    public static void note(File game, String text) { append(of(game), time("yyyy-MM-dd HH:mm:ss") + " " + text + "\n"); }

    /** A failure outside a game (importing), with the phone's details. */
    public static void failure(Context c, String title, Throwable e) {
        try { if (c != null && c.getFilesDir() != null) append(ofImports(c), "\n==== " + time("yyyy-MM-dd HH:mm:ss") + " " + title + "\n" + device(c) + "\n" + trace(e) + "\n"); }
        catch (Throwable ignored) { } // out of memory, for one: the player must still be told that the import failed
    }

    void begin(Context c) { about("==== " + time("yyyy-MM-dd") + " " + device(c)); }

    /**
     * Android's own record of why the app closed the last times: a freeze (with what the app was doing), a crash of
     * native code, too little memory. Each is written once. Takes a moment: not for the main thread while playing.
     */
    static void exits(Context c, File log) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            android.content.SharedPreferences seen = c.getSharedPreferences("log", Context.MODE_PRIVATE);
            long after = seen.getLong("exits", 0), newest = after;
            StringBuilder s = new StringBuilder();
            for (android.app.ApplicationExitInfo x : ((android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getHistoricalProcessExitReasons(null, 0, 10)) {
                if (x.getTimestamp() <= after || !c.getPackageName().equals(x.getProcessName())) continue;
                newest = Math.max(newest, x.getTimestamp());
                int why = x.getReason();
                s.append("CLOSED ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date(x.getTimestamp()))).append(" · ").append(reason(why)).append(" · ").append(x.getDescription())
                    .append(" · ").append(x.getPss() >> 10).append(" MB\n");
                if (why == android.app.ApplicationExitInfo.REASON_ANR) try (java.io.InputStream in = x.getTraceInputStream()) { if (in != null) s.append(ourThreads(in)); }
            }
            if (s.length() > 0 && append(log, s.append("----\n").toString())) seen.edit().putLong("exits", newest).apply();
        } catch (IOException | RuntimeException e) { Log.w("WolfNative", "Log", e); }
    }

    /** For the library, before a game's log is sent: the app may have closed since the game was last opened. */
    public static void closings(Context c, File log) { exits(c, log); }

    private static String reason(int why) {
        String[] names = {"unknown", "closed by itself", "signal", "low memory", "crash", "native crash", "FROZEN (ANR)", "failed to start", "permission change", "too many resources", "closed by the player", "stopped by the player", "dependency died", "other"};
        return why >= 0 && why < names.length ? names[why] : "reason " + why;
    }

    /** From Android's report of a freeze, the main thread and Wolfrium's: the whole is hundreds of KB. */
    static String ourThreads(java.io.InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        java.io.BufferedReader lines = new java.io.BufferedReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        boolean ours = false;
        for (String line; (line = lines.readLine()) != null && s.length() < 40000; ) {
            if (line.startsWith("\"")) ours = line.startsWith("\"main\"") || line.regionMatches(true, 0, "\"wolfrium", 0, 9);
            else if (line.isEmpty()) ours = false;
            if (ours || line.startsWith("Subject:")) s.append("  ").append(line, 0, Math.min(400, line.length())).append('\n');
        }
        return s.toString();
    }

    /** A log must never be the reason a game stops, so failures end here. */
    private static boolean append(File file, String text) {
        try {
            if (file.length() > MAX_FILE) {
                byte[] all = Files.readAllBytes(file.toPath());
                int from = all.length - KEEP_FILE;
                while (from < all.length && all[from] != '\n') from++;
                Files.write(file.toPath(), Arrays.copyOfRange(all, Math.min(all.length, from + 1), all.length));
            }
            Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return true;
        } catch (IOException | RuntimeException e) { Log.w("WolfNative", "Log", e); return false; }
    }

    private static String device(Context c) {
        String version = "?";
        try { version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) { }
        return "Wolfrium " + version + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · " + Build.MANUFACTURER + " " + Build.MODEL
            + " · " + Runtime.getRuntime().maxMemory() / (1 << 20) + " MB";
    }

    static final int MAX_TEXT = 60000, MAX_CHECK_TEXT = 20000;

    /**
     * What "Save log" sends: the game check, then the log. As text (Android before 10) its size is limited: the
     * check gives its beginning and the log its end.
     */
    static String outgoing(String check, String log, boolean asText) {
        if (asText && check.length() > MAX_CHECK_TEXT) check = check.substring(0, MAX_CHECK_TEXT);
        String first = check.isEmpty() ? "" : check + "\n==== LOG ====\n";
        if (asText) log = log.substring(Math.max(0, log.length() - (MAX_TEXT - first.length())));
        return first + log;
    }

    /**
     * Saves a copy in Download/Wolfrium and offers to send it. Before Android 10 there is no permission to write there,
     * so its end is sent as text. Returns what to tell the player.
     */
    public static String share(Activity a, File log, String game) {
        try {
            File report = checkOf(log.getParentFile());
            // Only a game's log has one; a game never played may have nothing but the check.
            String check = log.getName().equals("log.txt") && report.isFile() ? new String(Files.readAllBytes(report.toPath()), StandardCharsets.UTF_8) : "";
            String history = check.isEmpty() || log.isFile() ? new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8) : "";
            byte[] content = outgoing(check, history, Build.VERSION.SDK_INT < 29).getBytes(StandardCharsets.UTF_8);
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain");
            String name = "Wolfrium-log-" + game.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_") + "-" + time("yyyyMMdd-HHmmss") + ".txt", told;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Wolfrium");
                Uri uri = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new IOException("No Downloads folder");
                try (OutputStream out = a.getContentResolver().openOutputStream(uri)) { out.write(content); }
                send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setClipData(ClipData.newRawUri(name, uri));
                told = AppLanguage.tr("Registro guardado en Descargas › Wolfrium", "Log saved to Downloads › Wolfrium");
            } else {
                send.putExtra(Intent.EXTRA_TEXT, new String(content, StandardCharsets.UTF_8));
                told = AppLanguage.tr("Elige a dónde enviar el registro", "Choose where to send the log");
            }
            try { a.startActivity(Intent.createChooser(send, name)); } catch (RuntimeException noApp) {
                if (Build.VERSION.SDK_INT < 29) throw noApp;
                Log.w("WolfNative", "Log", noApp); // the file is saved all the same
            }
            return told;
        } catch (IOException | RuntimeException e) {
            Log.e("WolfNative", "Log", e);
            return AppLanguage.tr("No se pudo guardar el registro", "The log could not be saved");
        }
    }

    // ---------------------------------------------------------------- crashes

    private static GameLog running;
    private static boolean installed;

    /** An error nobody caught closes the app: it is written to the log of the game on screen first. null: no game. */
    static synchronized void watch(GameLog log) {
        running = log;
        if (installed) return;
        installed = true;
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            GameLog now = running;
            try { if (now != null) now.error("Crash in " + thread.getName(), null, e); } catch (Throwable ignored) { }
            if (before != null) before.uncaughtException(thread, e);
        });
    }
    static synchronized void unwatch(GameLog log) { if (running == log) running = null; }
}
