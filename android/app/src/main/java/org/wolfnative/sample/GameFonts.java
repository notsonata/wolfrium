package org.wolfnative.sample;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Typeface;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.*;
import org.json.JSONArray;

/** Per-game font catalogue. Only fonts explicitly imported in Settings are shared between games. */
public final class GameFonts {
    private static final int LIMIT = 64 * 1024 * 1024;
    private final Map<String, List<Entry>> byName = new HashMap<>();
    private final AssetManager assets;
    private final Map<String, Typeface> loaded = new HashMap<>();
    /** Retrom's font, loaded once (17 MB). */
    private Typeface noto;
    private final java.util.function.Consumer<String> log;

    GameFonts(AssetManager assets, java.util.function.Consumer<String> log) {
        this.assets = assets;
        this.log = log;
    }

    static String key(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    static boolean isFont(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc");
    }

    static final class Entry {
        final File file;
        final String path;
        final int index, rank;
        Entry(File f, String path, WolfConverter.FontFace face, int priority) {
            this.file = f; this.path = path; index = face.index;
            rank = priority * 100000 + face.styleDistance;
        }
    }

    private static ByteBuffer map(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            long size = in.getChannel().size();
            if (size < 12 || size > LIMIT) throw new IOException("Invalid font size");
            return in.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, size);
        }
    }

    private ByteBuffer readAsset(String path) throws IOException {
        try (InputStream in = assets.open(path)) {
            int length = in.available(); // AssetInputStream returns the remaining length.
            if (length < 12 || length > LIMIT) throw new IOException("Invalid asset size");
            byte[] bytes = new byte[length];
            new DataInputStream(in).readFully(bytes);
            return ByteBuffer.wrap(bytes);
        }
    }

    void add(File file, String path, boolean shared) { add(file, path, shared, shared ? 1 : 0); }

    /** priority: the lowest is used first; negative for the fonts of plugins (PluginOverlay.rank). */
    void add(File file, String path, boolean shared, int priority) {
        if (!isFont(path)) return;
        try {
            for (WolfConverter.FontFace face : WolfConverter.fontFaces(file == null ? readAsset(path) : map(file))) {
                Entry entry = new Entry(file, path, face, priority);
                Set<String> keys = new HashSet<>();
                for (String name : face.names) keys.add(key(name));
                for (String name : face.postscript) keys.add(key(name));
                for (String k : keys) byName.computeIfAbsent(k, ignored -> new ArrayList<>()).add(entry);
                if (!shared) {
                    String name = new File(path).getName();
                    String stem = key(name.substring(0, name.length()-4));
                    if (!keys.contains(stem)) byName.computeIfAbsent(stem, ignored -> new ArrayList<>()).add(new Entry(file,path,face,priority < 0 ? priority : 2));
                }
            }
        } catch (IOException | RuntimeException e) { log.accept(AppLanguage.tr("Fuente ilegible: ", "Unreadable font: ") + path); }
    }

    List<Entry> matches(String name) {
        List<Entry> entries = byName.get(key(name));
        if (entries == null) return Collections.emptyList();
        entries.sort(Comparator.comparingInt(e -> e.rank));
        return entries;
    }

    private Typeface find(String name) {
        String k = key(name);
        if (loaded.containsKey(k)) return loaded.get(k);
        for (Entry entry : matches(name)) {
            try {
                Typeface.Builder b = entry.file == null ? new Typeface.Builder(assets,entry.path) : new Typeface.Builder(entry.file);
                Typeface face = b.setTtcIndex(entry.index).build();
                if (face != null) { loaded.put(k,face); return face; }
            } catch (RuntimeException e) { log.accept(AppLanguage.tr("Fuente no cargable: ", "Font could not be loaded: ") + entry.path); }
        }
        Typeface system = Typeface.create(name, Typeface.NORMAL);
        if (!Typeface.DEFAULT.equals(system)) return system;
        return null;
    }

    private Typeface substitute(String name) {
        switch (key(name)) {
            case "arial": case "segoeui": case "tahoma": case "verdana": return Typeface.SANS_SERIF;
            case "arialblack": return Typeface.create("sans-serif-black",Typeface.NORMAL);
            case "timesnewroman": case "georgia": return Typeface.SERIF;
            case "msgothic": case "msゴシック": case "consolas": return Typeface.MONOSPACE;
            case "mspgothic": case "mspゴシック": return Typeface.SANS_SERIF;
            default: {
                // A PC without the font (Meiryo on the reference PC) draws Courier New, but the games are made on PCs
                // that have it (Japanese Windows), so the look they were designed for is a proportional Japanese sans.
                // At the user's request missing fonts use Retrom's font (Noto Sans SC, OFL), already in the APK for
                // the web mode: it is what made Chamber and My Cool Maid look like the user's PC. Courier stays as
                // the fallback if that asset is missing.
                // Variable font whose default master is Thin (wght 100): Retrom instantiates wght 400
                // (wolf-media font.rs DEFAULT_VARIABLE_WEIGHT_FLOOR); without it the text came out hairline thin.
                if (noto == null) {
                    try { noto = new Typeface.Builder(assets, "lab/font.ttf").setFontVariationSettings("'wght' 400").build(); } catch (RuntimeException ignored) {}
                }
                if (noto != null) return noto;
                Typeface courier = find("Courier New");
                if (courier != null) return courier;
                Typeface prime = new Typeface.Builder(assets,"wolfrium/CourierPrime-Regular.ttf").build();
                return prime != null ? prime : Typeface.MONOSPACE;
            }
        }
    }

    void resolve(File game, Collection<String> inventory, File shared, JSONArray names, Typeface[] result, PluginOverlay plugins) {
        if (names == null) return;
        try {
            File dir = game == null ? null : new File(game,"json/fonts");
            String[] files = dir == null ? assets.list("fonts") : dir.list();
            if (files != null) {
                Arrays.sort(files);
                for (String name : files) add(dir == null ? null : new File(dir,name), "fonts/"+name,false);
            }
        } catch (IOException e) { log.accept(AppLanguage.tr("No se pudo leer fonts/", "Could not read fonts/")); }
        List<String> paths = new ArrayList<>();
        for (String path : inventory) if (path.startsWith("Data/") && isFont(path)) paths.add(path);
        Collections.sort(paths);
        for (String path : paths) {
            File plugin = plugins == null ? null : plugins.file(path);
            if (plugin != null) add(plugin,path,false,plugins.rank(path));
            else add(game == null ? null : new File(game,path),path,false);
        }
        File[] additional = shared.listFiles();
        if (additional != null) {
            Arrays.sort(additional);
            for (File file : additional) add(file,file.getName(),true);
        }
        for (int i=0; i<result.length; i++) {
            String name = names.optString(i,"").trim();
            if (name.isEmpty()) continue;
            result[i] = find(name);
            if (result[i] == null) {
                result[i] = substitute(name);
                log.accept(AppLanguage.tr("Fuente sustituida: ", "Font replaced: ") + name);
            }
        }
    }

    /** Fonts imported in the library's settings: file name to family name. */
    static Map<String, String> imported(File dir) {
        Map<String, String> fonts = new LinkedHashMap<>();
        File[] files = dir.listFiles();
        if (files == null) return fonts;
        Arrays.sort(files);
        for (File file : files) {
            if (!isFont(file.getName())) continue;
            try {
                for (WolfConverter.FontFace face : WolfConverter.fontFaces(map(file))) {
                    Iterator<String> names = face.names.iterator();
                    fonts.put(file.getName(), names.hasNext() ? names.next() : file.getName().substring(0, 8));
                    break;
                }
            } catch (IOException | RuntimeException ignored) {} // unreadable: not offered
        }
        return fonts;
    }

    /**
     * The player's font setting: "builtin" (the font bundled with the app) or an imported font's file name. Null keeps
     * the game's fonts ("game", or a font that is gone).
     */
    static Typeface choice(AssetManager assets, File dir, String value) {
        if ("game".equals(value)) return null;
        if ("builtin".equals(value)) {
            // The substitute font for missing fonts where the APK carries it, else Wolfrium's own.
            try { return new Typeface.Builder(assets, "lab/font.ttf").setFontVariationSettings("'wght' 400").build(); }
            catch (RuntimeException ignored) {}
            try { return Typeface.createFromAsset(assets, "wolfrium/Inter-Regular.ttf"); }
            catch (RuntimeException e) { return null; }
        }
        File file = new File(dir, value);
        if (!file.isFile()) return null;
        try { return new Typeface.Builder(file).build(); } catch (RuntimeException e) { return null; }
    }

    /** Copy a user-selected font, validate it before publishing, and deduplicate by content. */
    public static boolean importFont(Context context, Uri uri) {
        File tmp = null;
        try {
            File dir = new File(context.getFilesDir(),"fonts");
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            tmp = File.createTempFile("font-", ".part", dir);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tmp)) {
                if (in == null) return false;
                byte[] buffer = new byte[32768];
                int total = 0;
                for (int n; (n = in.read(buffer)) != -1;) {
                    total += n;
                    if (total > LIMIT) return false;
                    digest.update(buffer,0,n);
                    out.write(buffer,0,n);
                }
            }
            ByteBuffer bytes = map(tmp);
            int magic = bytes.getInt(0);
            String ext = magic == 0x74746366 ? ".ttc" : magic == 0x4f54544f ? ".otf" : ".ttf";
            if (WolfConverter.fontFaces(bytes).isEmpty() || new Typeface.Builder(tmp).build() == null) return false;
            StringBuilder id = new StringBuilder();
            for (byte b : digest.digest()) id.append(String.format(Locale.ROOT,"%02x",b));
            File dest = new File(dir,id+ext);
            return dest.isFile() || tmp.renameTo(dest);
        } catch (Exception e) { return false; }
        finally { if (tmp != null && tmp.exists()) tmp.delete(); }
    }
}
