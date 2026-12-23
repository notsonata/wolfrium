package org.wolfnative.sample;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The plugins of one game, in gameDir/plugins/&lt;id&gt;/ (plugin.json and Data/). Names with "~", which no id can
 * have, are the store's own: the list of disabled plugins and the folders of an installation in progress.
 */
public final class PluginStore {
    /** Most entries, bytes on disk and bytes of plugin.json of one .zip. */
    static final class Limits {
        int entries = 20000;
        long bytes = 1L << 30;
        int manifest = 4 << 20;
    }

    public static final class Installed {
        public final PluginManifest manifest;
        public final boolean enabled;
        final File folder;
        Installed(PluginManifest manifest, boolean enabled, File folder) { this.manifest = manifest; this.enabled = enabled; this.folder = folder; }
    }

    public static final class Result {
        public final PluginManifest manifest;
        /** Database, map or event files that were left out: they are converted when the game is imported. */
        public final int convertedFiles;
        Result(PluginManifest manifest, int convertedFiles) { this.manifest = manifest; this.convertedFiles = convertedFiles; }
        public int ignoredRules() { return manifest.ignoredRules; }
        public List<String> ignoredConfig() { return manifest.ignoredConfig; }
    }

    private static final String DISABLED = "disabled~.json", WORK = "installing~", OLD = "old~";
    /** Held while a plugin is installed, so nothing else cleans up or changes the folders meanwhile. */
    private static final java.util.concurrent.locks.ReentrantLock LOCK = new java.util.concurrent.locks.ReentrantLock();

    private final File root;
    final Limits limits = new Limits();

    public PluginStore(File gameDir) { root = new File(gameDir, "plugins"); }

    // ---------------------------------------------------------------- installed plugins

    /** Installed plugins, highest priority first (the same priority: by id). */
    public List<Installed> list() {
        if (!root.isDirectory()) return Collections.emptyList();
        if (LOCK.tryLock()) try { recover(); } finally { LOCK.unlock(); }
        List<Installed> out = new ArrayList<>();
        Set<String> disabled = disabled();
        File[] folders = root.listFiles(File::isDirectory);
        if (folders != null) for (File f : folders) {
            String id = f.getName();
            if (!PluginManifest.validId(id)) continue;
            PluginManifest m = null;
            File json = new File(f, "plugin.json");
            try { if (json.length() <= limits.manifest) m = PluginManifest.parse(Files.readAllBytes(json.toPath())); }
            catch (IOException | PluginException ignored) { }
            out.add(new Installed(m != null && m.id.equals(id) ? m : PluginManifest.unreadable(id), !disabled.contains(id), f));
        }
        out.sort(Comparator.comparingInt((Installed p) -> p.manifest.priority).reversed().thenComparing(p -> p.manifest.id));
        return out;
    }

    Set<String> disabled() {
        Set<String> out = new HashSet<>();
        try {
            JSONArray a = new JSONObject(new String(Files.readAllBytes(new File(root, DISABLED).toPath()), StandardCharsets.UTF_8)).optJSONArray("disabled");
            for (int i = 0; a != null && i < a.length(); i++) out.add(a.optString(i));
        } catch (IOException | org.json.JSONException ignored) { /* none disabled yet */ }
        return out;
    }

    /** Whether the plugin is used the next time the game opens. False when it could not be saved. */
    public synchronized boolean setEnabled(String id, boolean on) {
        Set<String> disabled = disabled();
        if (on ? !disabled.remove(id) : !disabled.add(id)) return true;
        File next = new File(root, DISABLED + ".new");
        try {
            Files.write(next.toPath(), new JSONObject().put("disabled", new JSONArray(disabled)).toString().getBytes(StandardCharsets.UTF_8));
            Files.move(next.toPath(), new File(root, DISABLED).toPath(), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | org.json.JSONException e) { return false; }
    }

    public void remove(String id) {
        if (!PluginManifest.validId(id)) return;
        LOCK.lock();
        try {
            WolfImporter.delete(new File(root, id));
            setEnabled(id, true);
        } finally { LOCK.unlock(); }
    }

    /** After a process killed while installing: puts back a version already moved away, and drops half-made files. */
    private void recover() {
        File[] own = root.listFiles((d, n) -> n.startsWith(WORK) || n.startsWith(OLD));
        if (own != null) for (File f : own) {
            if (f.getName().startsWith(OLD)) {
                File place = new File(root, f.getName().substring(OLD.length()));
                if (!place.exists() && f.renameTo(place)) continue;
            }
            WolfImporter.delete(f);
        }
    }

    // ---------------------------------------------------------------- installation

    /** Installs or updates the plugin in a .zip and turns it on. A failure leaves an installed version as it was. */
    public Result install(InputStream zip, IntConsumer megabytes) throws PluginException {
        LOCK.lock();
        File copy = new File(root, WORK + ".zip"), work = new File(root, WORK);
        try {
            if (!root.isDirectory() && !root.mkdirs()) throw new PluginException(PluginException.Kind.STORAGE, null);
            recover();
            try (OutputStream out = new FileOutputStream(copy)) { transfer(zip, out, limits.bytes, null); }
            catch (IOException e) { throw storage(e); }
            try (ZipFile file = open(copy)) { return install(file, work, megabytes); }
            catch (ZipException | java.io.EOFException | IllegalArgumentException e) { throw new PluginException(PluginException.Kind.BAD_ZIP, e.getMessage(), e); }
            catch (IOException e) { throw storage(e); }
        } finally {
            copy.delete();
            WolfImporter.delete(work);
            LOCK.unlock();
        }
    }

    private PluginException storage(IOException e) {
        return new PluginException(root.getUsableSpace() < 1 << 20 ? PluginException.Kind.NO_SPACE : PluginException.Kind.STORAGE, e.getMessage(), e);
    }

    /** Names are UTF-8, or Shift-JIS in archives made by Windows Explorer in Japanese. */
    private static ZipFile open(File f) throws IOException {
        Exception first = null;
        for (Charset names : new Charset[]{StandardCharsets.UTF_8, WolfConverter.CP932}) {
            ZipFile zip = null;
            try {
                zip = new ZipFile(f, names);
                boolean readable = true;
                for (Enumeration<? extends ZipEntry> e = zip.entries(); readable && e.hasMoreElements(); ) readable = e.nextElement().getName().indexOf('\uFFFD') < 0;
                if (readable) return zip;
            } catch (ZipException | IllegalArgumentException e) { if (first == null) first = e; }
            if (zip != null) zip.close();
        }
        throw new ZipException(first == null ? "file names" : first.getMessage());
    }

    private Result install(ZipFile zip, File work, IntConsumer megabytes) throws PluginException, IOException {
        if (zip.size() > limits.entries) throw new PluginException(PluginException.Kind.TOO_MANY_FILES, zip.size() + " > " + limits.entries);
        // Every name is checked before anything is written.
        Map<String, ZipEntry> files = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
            ZipEntry entry = e.nextElement();
            String path = clean(entry.getName());
            if (entry.isDirectory() || path.isEmpty() || path.startsWith("__MACOSX/")) continue;
            if (!seen.add(PluginOverlay.key(path))) throw new PluginException(PluginException.Kind.DUPLICATE, PluginManifest.cut(path, 200));
            files.put(path, entry);
        }
        String base = base(files);
        ZipEntry json = files.get(base + "plugin.json");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = zip.getInputStream(json)) { transfer(in, bytes, limits.manifest, null); }
        PluginManifest manifest = PluginManifest.parse(bytes.toByteArray());

        List<Object[]> chosen = new ArrayList<>(); // {path in the plugin, entry}
        int converted = 0;
        long declared = 0;
        for (Map.Entry<String, ZipEntry> f : files.entrySet()) {
            if (!f.getKey().startsWith(base)) continue;
            String path = f.getKey().substring(base.length());
            if (!path.regionMatches(true, 0, "Data/", 0, 5)) continue; // a readme and the like
            if (PluginOverlay.converted(path)) { converted++; continue; }
            chosen.add(new Object[]{"Data/" + path.substring(5), f.getValue()});
            declared += Math.max(0, f.getValue().getSize());
            if (declared > limits.bytes) throw new PluginException(PluginException.Kind.TOO_BIG, null);
        }
        if (root.getUsableSpace() < declared) throw new PluginException(PluginException.Kind.NO_SPACE, (declared >> 20) + " MB");

        if (!work.mkdirs()) throw new PluginException(PluginException.Kind.STORAGE, null);
        String inside = work.getCanonicalPath() + File.separator;
        Files.write(new File(work, "plugin.json").toPath(), bytes.toByteArray());
        long written = bytes.size();
        for (Object[] c : chosen) {
            File out = new File(work, (String) c[0]), parent = out.getParentFile();
            if (!out.getCanonicalPath().startsWith(inside)) throw new PluginException(PluginException.Kind.UNSAFE_PATH, PluginManifest.cut((String) c[0], 200));
            if (!parent.isDirectory() && !parent.mkdirs()) throw new PluginException(PluginException.Kind.STORAGE, PluginManifest.cut((String) c[0], 200));
            // The size in the archive's index can lie: the bytes are counted as they are written.
            ZipEntry entry = (ZipEntry) c[1];
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            try (InputStream in = new java.util.zip.CheckedInputStream(zip.getInputStream(entry), crc); OutputStream o = new FileOutputStream(out)) {
                long before = written;
                written += transfer(in, o, limits.bytes - written, n -> megabytes.accept((int) (before + n >> 20)));
            }
            if (entry.getCrc() != -1 && entry.getCrc() != crc.getValue()) throw new ZipException("CRC: " + PluginManifest.cut((String) c[0], 200));
        }

        File target = new File(root, manifest.id), old = new File(root, OLD + manifest.id);
        boolean update = target.exists();
        if (update && !target.renameTo(old)) throw new PluginException(PluginException.Kind.STORAGE, null);
        if (!work.renameTo(target)) {
            if (update) old.renameTo(target);
            throw new PluginException(PluginException.Kind.STORAGE, null);
        }
        WolfImporter.delete(old);
        setEnabled(manifest.id, true);
        return new Result(manifest, converted);
    }

    /** An entry's name with "/" separators and no "." or empty parts; refuses anything that could leave the folder. */
    static String clean(String name) throws PluginException {
        String path = name.replace('\\', '/');
        boolean bad = path.startsWith("/") || path.indexOf('\0') >= 0 || path.matches("(?s)[A-Za-z]:.*");
        StringBuilder out = new StringBuilder();
        for (String part : path.split("/")) {
            if (part.equals("..")) bad = true;
            if (part.isEmpty() || part.equals(".")) continue;
            if (out.length() > 0) out.append('/');
            out.append(part);
        }
        if (bad) throw new PluginException(PluginException.Kind.UNSAFE_PATH, PluginManifest.cut(name, 200));
        // macOS archives store "が" as "か" plus a mark; games name their files with the single character. Other names
        // stay as they are, because normalizing also changes some kanji.
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            if (c == 0x3099 || c == 0x309A || c >= 0x300 && c < 0x370) return Normalizer.normalize(out, Normalizer.Form.NFC);
        }
        return out.toString();
    }

    /** "" when plugin.json is at the top, or "folder/" when everything is inside that one folder. */
    private static String base(Map<String, ZipEntry> files) throws PluginException {
        if (files.containsKey("plugin.json")) return "";
        String folder = null;
        for (String path : files.keySet()) {
            String f = path.substring(0, path.indexOf('/') + 1);
            if (path.equals(".DS_Store")) continue;
            if (f.isEmpty() || folder != null && !folder.equals(f)) throw new PluginException(PluginException.Kind.NO_MANIFEST, null);
            folder = f;
        }
        if (folder == null || !files.containsKey(folder + "plugin.json")) throw new PluginException(PluginException.Kind.NO_MANIFEST, null);
        return folder;
    }

    private interface Progress { void bytes(long n); }

    /** Copies at most `limit` bytes; one more is TOO_BIG. */
    private static long transfer(InputStream in, OutputStream out, long limit, Progress progress) throws IOException, PluginException {
        byte[] buffer = new byte[1 << 16];
        long total = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            total += n;
            if (total > limit) throw new PluginException(PluginException.Kind.TOO_BIG, null);
            out.write(buffer, 0, n);
            if (progress != null) progress.bytes(total);
        }
        return total;
    }
}
