package org.wolfnative.sample;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** The folder a game is linked to (wolfrium.json "link"), in the tree the player picked (Storage Access Framework). */
public final class SafSaves implements SaveLink.Folder {
    /** The key in wolfrium.json: {tree: the picked folder's address, doc: the game folder's id in it, name}. */
    public static final String LINK = "link";

    private final ContentResolver cr;
    private final CancellationSignal signal = new CancellationSignal();
    public final Uri tree;
    /** The game's folder: its id for the provider, and its name. */
    public final String doc, name;

    public SafSaves(Context c, Uri tree, String doc, String name) { cr = c.getContentResolver(); this.tree = tree; this.doc = doc; this.name = name; }

    /** Null when the game is not linked. */
    public static SafSaves of(Context c, File game) {
        try { return of(c, new JSONObject(new String(Files.readAllBytes(new File(game, "wolfrium.json").toPath()), StandardCharsets.UTF_8))); }
        catch (IOException | JSONException e) { return null; }
    }

    public static SafSaves of(Context c, JSONObject info) {
        JSONObject link = info.optJSONObject(LINK);
        if (link == null || link.optString("tree").isEmpty() || link.optString("doc").isEmpty()) return null;
        return new SafSaves(c, Uri.parse(link.optString("tree")), link.optString("doc"), link.optString("name"));
    }

    public JSONObject json() throws JSONException { return new JSONObject().put("tree", tree.toString()).put("doc", doc).put("name", name); }

    public SaveLink link(File game) { return new SaveLink(game, tree + " " + doc, this); }

    /** Ends a request the provider is not answering, when it can. */
    public void cancel() { try { signal.cancel(); } catch (RuntimeException ignored) { } }

    /** How long the folder may take to answer before a game is played without it. */
    public static final long PLAY_PATIENCE = 12000;

    /** The library makes the saves the same before it opens a game; here for one Android opens again by itself. */
    static void reopened(Context c, File game, java.util.function.Consumer<String> log) {
        SafSaves folder = of(c, game);
        if (folder == null) return;
        String done = folder.link(game).syncWithin(PLAY_PATIENCE, folder::cancel);
        if (!done.isEmpty()) log.accept("SAVE FOLDER " + done);
    }

    private interface Request<T> { T run() throws Exception; }

    /** Providers are other apps: whatever they throw is a failure to reach the folder. */
    private static <T> T ask(Request<T> request) throws IOException {
        try { return request.run(); }
        catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException(e.toString(), e); }
    }

    private Uri uri(String id) { return DocumentsContract.buildDocumentUriUsingTree(tree, id); }

    private List<SaveLink.Entry> query(Uri uri) throws Exception {
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
        try (Cursor c = cr.query(uri, columns, null, null, null, signal)) {
            if (c == null) throw new IOException("The folder cannot be read");
            Bundle extras = c.getExtras();
            if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING) || extras.getString(DocumentsContract.EXTRA_ERROR) != null))
                throw new IOException("The folder is not whole: " + extras.getString(DocumentsContract.EXTRA_ERROR, "loading"));
            List<SaveLink.Entry> out = new ArrayList<>();
            while (c.moveToNext())
                out.add(new SaveLink.Entry(c.getString(0), c.getString(1), Document.MIME_TYPE_DIR.equals(c.getString(2)), c.isNull(3) ? 0 : c.getLong(3), c.isNull(4) ? 0 : c.getLong(4)));
            return out;
        }
    }

    @Override public List<SaveLink.Entry> list(String id) throws IOException {
        return ask(() -> query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id == null ? doc : id)));
    }

    @Override public byte[] read(SaveLink.Entry file, int limit) throws IOException {
        return ask(() -> {
            ParcelFileDescriptor fd = cr.openFileDescriptor(uri(file.id), "r", signal);
            if (fd == null) throw new IOException("Cannot be read");
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) != -1; ) {
                    out.write(buffer, 0, n);
                    if (out.size() > limit) throw new SaveLink.TooLarge();
                }
                fd.checkError(); // a provider that failed half way ends the stream as if it were whole
                return out.toByteArray();
            }
        });
    }

    @Override public SaveLink.Entry create(String parent, String name, boolean dir) throws IOException {
        return ask(() -> {
            // This type has no extension of its own, so the provider adds none.
            Uri made = DocumentsContract.createDocument(cr, uri(parent == null ? doc : parent), dir ? Document.MIME_TYPE_DIR : "application/octet-stream", name);
            if (made == null) throw new IOException("Cannot be created");
            List<SaveLink.Entry> entry = query(made);
            if (entry.isEmpty()) throw new IOException("Cannot be created");
            return entry.get(0);
        });
    }

    @Override public void write(SaveLink.Entry file, byte[] content) throws IOException {
        ask(() -> {
            ParcelFileDescriptor fd = cr.openFileDescriptor(uri(file.id), "wt", signal); // t: nothing of a longer file stays at the end
            if (fd == null) throw new IOException("Cannot be written");
            try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(fd)) {
                out.write(content);
                out.flush();
                try { fd.getFileDescriptor().sync(); } catch (IOException pipe) { } // not every provider gives a real file
            }
            return null;
        });
    }

    @Override public void delete(SaveLink.Entry file) throws IOException {
        ask(() -> {
            if (!DocumentsContract.deleteDocument(cr, uri(file.id))) throw new IOException("Cannot be deleted");
            return null;
        });
    }
}
