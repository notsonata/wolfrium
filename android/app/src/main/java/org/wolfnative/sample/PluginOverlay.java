package org.wolfnative.sample;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Data files of the enabled plugins, which take the place of the game's (or add to them). Read only. */
final class PluginOverlay {
    private static final class Entry {
        final File file;
        final int plugin;
        Entry(File file, int plugin) { this.file = file; this.plugin = plugin; }
    }

    private final Map<String, Entry> files = new HashMap<>();
    /** Lower-case path -> path as the plugin writes it. */
    private final Map<String, String> paths = new HashMap<>();
    private final int plugins;

    static String key(String path) { return path.replace('\\', '/').toLowerCase(Locale.ROOT); }

    /** Files converted at import: replacing the original would do nothing. */
    static boolean converted(String path) {
        String p = key(path);
        return p.endsWith(".dat") || p.endsWith(".mps") || p.endsWith(".project") || p.endsWith(".wolf");
    }

    /** folders: the enabled plugins' folders, highest priority first. Null when none has files. */
    static PluginOverlay of(List<File> folders) {
        PluginOverlay o = new PluginOverlay(folders.size());
        for (int i = 0; i < folders.size(); i++) o.scan(new File(folders.get(i), "Data"), "Data", i);
        return o.files.isEmpty() ? null : o;
    }

    private PluginOverlay(int plugins) { this.plugins = plugins; }

    private void scan(File dir, String path, int plugin) {
        File[] list = dir.listFiles();
        if (list != null) for (File f : list) {
            String p = path + "/" + f.getName(), key = key(p);
            if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue;
            if (f.isDirectory()) scan(f, p, plugin);
            else if (!converted(p) && !files.containsKey(key)) { files.put(key, new Entry(f, plugin)); paths.put(key, p); }
        }
    }

    /** The plugin file for "Data/...", or null when the game's own is used. */
    File file(String path) { Entry e = files.get(key(path)); return e == null ? null : e.file; }

    /** Negative, lowest for the plugin that wins: fonts of the same name are chosen in this order, then the game's. */
    int rank(String path) { return files.get(key(path)).plugin - plugins; }

    /** Adds the new files to the game's inventory (lower-case path -> path); the others keep the game's spelling. */
    void addTo(Map<String, String> inventory) { for (Map.Entry<String, String> e : paths.entrySet()) inventory.putIfAbsent(e.getKey(), e.getValue()); }
}
