package org.wolfnative.sample;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

/** One game's numeric editor. The overlay receives opaque slot indexes, never file paths. */
final class SaveEditor {
    private final Memory memory;
    private final File root;
    private final int codePage;
    private final List<File> files = new ArrayList<>();
    private final Set<String> editable = new HashSet<>();
    private int selected;
    private JSONObject snapshot;
    private byte[] original;

    SaveEditor(File directory, Memory memory, int codePage) throws IOException {
        this.memory = memory;
        this.codePage = codePage;
        root = directory.getCanonicalFile();
        scan(root);
        files.sort(Comparator.comparing((File f) -> !isSystem(f))
                .thenComparing(File::getPath, String.CASE_INSENSITIVE_ORDER));
    }

    private void scan(File dir) {
        File[] entries = dir.listFiles();
        if (entries == null) return;
        for (File f : entries) {
            if (Files.isSymbolicLink(f.toPath())) continue;
            if (f.isDirectory()) scan(f);
            else if (f.isFile() && f.getName().toLowerCase(Locale.ROOT).endsWith(".sav")) files.add(f);
        }
    }

    private static boolean isSystem(File f) { return f.getName().equalsIgnoreCase("System.sav"); }
    private File current() { return selected == 0 ? null : files.get(selected - 1); }
    private String relative(File file) { return root.toPath().relativize(file.toPath()).toString(); }
    private File backup() { return backup(root, relative(current())); }
    /** The save a file had before the last edit or import; the editor can put it back. */
    static File backup(File root, String relative) {
        return new File(new File(root.getParentFile(), "." + root.getName() + "-undo"), relative + ".bak");
    }

    private static byte[] read(File f) throws IOException {
        if (f.length() > PcSave.MAX_BYTES) throw new IOException("Archivo demasiado grande");
        return Files.readAllBytes(f.toPath());
    }

    private JSONObject decode(byte[] bytes) throws Exception {
        JSONObject obj = SaveFile.parse(bytes, codePage);
        obj.getJSONObject("numbers");
        obj.getJSONObject("strings");
        if (obj.has("cdb")) obj.getJSONArray("cdb");
        return obj;
    }

    private static boolean integer(Object value) {
        if (!(value instanceof Number)) return false;
        Number number = (Number)value;
        return number.doubleValue() == number.intValue();
    }

    private String variableLabel(long k) {
        if (k >= 2000000 && k < 3000000)
            return memory.db[2].dataName(14 + (int)((k - 2000000) / 100000), (int)(k % 100000));
        if (k >= 9000000 && k < 9100000) return memory.db[2].dataName(6, (int)k - 9000000);
        return "";
    }

    // Only stored integers are exposed. Keys are strings so even compound map IDs survive the JS bridge.
    private void fields(JSONObject spec) throws Exception {
        Memory.Database db = memory.db[1];
        JSONObject numbers = snapshot.getJSONObject("numbers");
        JSONArray vars = new JSONArray(), tables = new JSONArray();
        for (Iterator<String> it = numbers.keys(); it.hasNext();) {
            String key = it.next();
            long k = Long.parseLong(key);
            if (!integer(numbers.opt(key))) continue;
            if (k >= 9000000 && k < 9100000 && selected == 0) continue; // synthesized runtime registers
            String label = variableLabel(k);
            vars.put(new JSONArray().put(key).put(label == null ? "" : label).put(numbers.getInt(key)));
            editable.add("n" + key);
        }
        JSONArray cdb = snapshot.optJSONArray("cdb");
        for (int t = 0; cdb != null && t < cdb.length(); t++) {
            JSONArray data = cdb.optJSONArray(t);
            if (data == null || data.length() == 0) continue;
            JSONArray rows = new JSONArray();
            for (int r = 0; r < data.length(); r++) {
                JSONArray row = data.optJSONArray(r);
                if (row == null) continue;
                JSONArray numeric = new JSONArray();
                boolean any = false;
                for (int f = 0; f < row.length(); f++) {
                    if (!integer(row.opt(f))) continue;
                    numeric.put(f, row.getInt(f));
                    editable.add("d" + t + ":" + r + ":" + f);
                    any = true;
                }
                if (any) rows.put(new JSONArray().put(r).put(db.dataName(t,r)).put(numeric));
            }
            if (rows.length() > 0) tables.put(new JSONObject().put("id", t).put("name", db.typeName(t))
                .put("fields", t < db.fieldNames.size() ? new JSONArray(db.fieldNames.get(t)) : new JSONArray())
                .put("rows", rows));
        }
        spec.put("variables", vars).put("tables", tables);
    }

    JSONObject open(int index) throws Exception {
        if (index < 0 || index > files.size()) throw new IllegalArgumentException("Slot");
        selected = index;
        editable.clear();
        snapshot = null;
        original = null;
        JSONArray sources = new JSONArray().put(new JSONObject().put("name",AppLanguage.tr("Partida actual","Current game")));
        for (File f : files) {
            String path = relative(f);
            String label = path.regionMatches(true,0,"Save/",0,5) ? path.substring(5) : path;
            sources.put(new JSONObject().put("name",label).put("system",isSystem(f)).put("modified",f.lastModified()));
        }
        JSONObject spec = new JSONObject().put("type","cheats").put("sources",sources).put("selected",selected);
        try {
            if (index == 0) snapshot = memory.snapshot();
            else {
                original = read(current());
                snapshot = decode(original);
                spec.put("canRestore", backup().isFile());
            }
            fields(spec);
        } catch (Exception e) {
            editable.clear();
            snapshot = null;
            spec.put("error",AppLanguage.tr("No se pudo leer esta partida.","Could not read this save."));
        }
        return spec;
    }

    void apply(JSONObject changes) throws Exception {
        if (snapshot == null || changes.length() == 0) throw new IllegalArgumentException("Sin cambios");
        // Validate the entire batch, including stale values, before touching live state.
        List<Runnable> writes = new ArrayList<>();
        for (Iterator<String> it = changes.keys(); it.hasNext();) {
            String id = it.next();
            if (!editable.contains(id) || !integer(changes.opt(id))) throw new IllegalArgumentException("Campo no válido");
            int value = changes.getInt(id);
            if (id.startsWith("n")) {
                String key = id.substring(1);
                long k = Long.parseLong(key);
                JSONObject vars = snapshot.getJSONObject("numbers");
                if (selected == 0) {
                    if (!Objects.equals(memory.numbers.get(k), vars.getInt(key))) throw new IOException("Valor cambiado");
                    writes.add(() -> memory.numbers.put(k, value));
                } else vars.put(key,value);
            } else {
                String[] p = id.substring(1).split(":");
                int t = Integer.parseInt(p[0]), r = Integer.parseInt(p[1]), f = Integer.parseInt(p[2]);
                JSONArray row = snapshot.getJSONArray("cdb").getJSONArray(t).getJSONArray(r);
                if (selected == 0) {
                    Object[] live = memory.db[1].rows.get(t)[r];
                    if (!Objects.equals(live[f], row.getInt(f))) throw new IOException("Valor cambiado");
                    writes.add(() -> live[f] = value);
                } else row.put(f,value);
            }
        }
        if (selected == 0) for (Runnable write : writes) write.run();
        else save(snapshot.toString().getBytes(StandardCharsets.UTF_8));
    }

    void restore() throws Exception {
        if (selected == 0 || snapshot == null) throw new IllegalArgumentException("Sin copia");
        byte[] previous = read(backup());
        decode(previous);
        save(previous);
    }

    private void save(byte[] next) throws Exception {
        File file = current();
        if (next.length > PcSave.MAX_BYTES) throw new IOException("Partida demasiado grande"); // it could not be opened again, nor put back
        if (!Arrays.equals(original,read(file))) throw new IOException("Partida modificada");
        replace(backup(),original);
        replace(file,next);
    }

    private static void replace(File file, byte[] content) throws IOException {
        Path parent = file.getParentFile().toPath();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent,".edit-",".tmp");
        try {
            try (FileOutputStream stream = new FileOutputStream(temp.toFile())) {
                stream.write(content);
                stream.getFD().sync();
            }
            Files.move(temp,file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
