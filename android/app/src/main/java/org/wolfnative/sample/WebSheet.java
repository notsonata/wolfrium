package org.wolfnative.sample;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Wolfrium's own screens (menus, notices, text input, lists, progress) drawn in HTML/CSS over the game or the library.
 * The page is engine-assets/ui/sheet.html (built from the React + Tailwind sources in android/ui-web), packed in the APK: no network. It can also be opened in a PC browser,
 * where it shows sample screens. Java shows a screen with {@link #show} and gets each answer on the UI thread.
 */
public final class WebSheet {
    /** An answer: "id" (item, button or "__dismiss"), optional "value", and "closed" when the screen went away. */
    public interface Answer { void on(JSONObject answer); }

    /** How long a screen waits for the page before giving up on it. */
    private static final int READY_TIMEOUT_MS = 8000;

    private WebView view;
    private final ViewGroup parent;
    private final Activity activity;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean ready, loading, waiting, warned, progressUp;
    private android.app.AlertDialog warning;
    /** The answer the screen up gets if the page cannot show it. */
    private String lostAnswer;
    private final Runnable notReady = this::giveUp;
    private String pending;
    private Answer handler;
    private int token;
    private Runnable onHide, onShow;

    public WebSheet(Activity activity, ViewGroup parent) {
        this.activity = activity;
        this.parent = parent;
        create();
        load();
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void create() {
        // With no screen up (only a toast) touches go through to the game.
        view = new WebView(activity) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) { return handler != null && super.dispatchTouchEvent(e); }
        };
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        view.setBackgroundColor(Color.TRANSPARENT);
        view.setVerticalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setWebViewClient(new WebViewClient() {
            // Only the packed page: links never open another site inside the game.
            @Override public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest r) { return true; }
            // The page's process was killed (low memory, a WebView update): without this the app is killed too.
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail detail) {
                if (v == view) rendererGone();
                return true;
            }
        });
        view.addJavascriptInterface(new Bridge(view), "WolfriumHost");
        view.setVisibility(View.GONE);
        parent.addView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void load() {
        loading = true;
        view.loadUrl("file:///android_asset/ui/sheet.html");
    }

    private void rendererGone() {
        boolean worked = ready;
        parent.removeView(view);
        view.destroy();
        ready = loading = false;
        pending = null;
        create();
        // A page that died while loading is loaded again only when a screen is asked for, not in a loop.
        if (worked) load();
        abandon();
    }

    /** Takes down a screen the page cannot show, answering it so its owner stops waiting (and input is not blocked). */
    private void abandon() {
        Answer h = handler;
        handler = null;
        pending = null;
        view.setVisibility(View.GONE);
        if (h == null) return;
        if (onHide != null) onHide.run();
        try { h.on(new JSONObject().put("token", token).put("id", lostAnswer).put("closed", true)); }
        catch (Exception ignored) {} // as for an answer from the page
    }

    /** The page is still not ready: stop blocking touches and Back, and say what to do. */
    private void giveUp() {
        waiting = false;
        if (ready || handler == null) return;
        askToUpdate(); // before the answer, which may ask for another screen
        abandon();
    }

    private void askToUpdate() {
        if (activity.isFinishing() || activity.isDestroyed() || warning != null && warning.isShowing() || warned && progressUp) return;
        warned = true;
        warning = new android.app.AlertDialog.Builder(activity)
                .setTitle(AppLanguage.tr("Las pantallas de Wolfrium no cargan", "Wolfrium's screens are not loading"))
                .setMessage(AppLanguage.tr("Actualiza «Android System WebView» en Play Store y vuelve a abrir Wolfrium.",
                        "Update “Android System WebView” in the Play Store, then open Wolfrium again."))
                .setPositiveButton(AppLanguage.tr("Aceptar", "OK"), null)
                .setOnDismissListener(d -> { if (onHide != null) onHide.run(); })
                .show();
    }

    public boolean isShowing() { return view.getVisibility() == View.VISIBLE; }
    /** Whether the screen shown with this answer is still the one up. */
    boolean showing(Answer answer) { return handler == answer && isShowing(); }

    /** Called after a screen closes (to restore immersive mode, unblock input...). */
    public void setOnHide(Runnable r) { onHide = r; }

    /** Called before a screen opens (to release every held button: the fingers' UP events go to the screen). */
    public void setOnShow(Runnable r) { onShow = r; }

    /** The theme setting (SharedPreferences "display" "theme"): "system", "light" or "dark". */
    public static String theme(android.content.Context c) {
        return c.getSharedPreferences("display", android.content.Context.MODE_PRIVATE).getString("theme", "system");
    }
    /** Whether the phone is in dark mode. The WebView cannot tell: it follows the app's (light) Android theme. */
    public static boolean systemDark(android.content.Context c) {
        return (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }
    /** Whether Wolfrium's screens are dark: the theme setting, or the phone's mode when it is "system". */
    public static boolean dark(android.content.Context c) {
        String t = theme(c);
        return "dark".equals(t) || (!"light".equals(t) && systemDark(c));
    }

    /** Shows a screen (see android/ui-web/src/screens.jsx for the types); a new screen replaces the one up. */
    public void show(JSONObject spec, Answer answer) {
        if (onShow != null) onShow.run();
        try {
            spec.put("token", ++token);
            spec.put("theme", theme(activity));
            spec.put("systemDark", systemDark(activity));
        } catch (Exception ignored) {}
        handler = answer;
        progressUp = "progress".equals(spec.optString("type"));
        // Never a dismissal that loses progress: a stopped event's notice restarts the game unless told to skip.
        lostAnswer = "__dismiss";
        JSONArray buttons = spec.optJSONArray("buttons");
        for (int i = 0; buttons != null && i < buttons.length(); i++)
            if ("skip".equals(buttons.optJSONObject(i).optString("id"))) lostAnswer = "skip";
        if (!loading) load();
        if (!ready && !waiting) { waiting = true; ui.postDelayed(notReady, READY_TIMEOUT_MS); }
        view.setVisibility(View.VISIBLE);
        view.bringToFront();
        view.requestFocus();
        run("document.documentElement.lang=" + JSONObject.quote(AppLanguage.es() ? "es" : "en") + ";WolfUI.show(" + JSONObject.quote(spec.toString()) + ")");
    }

    public void hide() { if (isShowing()) run("WolfUI.hide()"); }
    public void toast(String text) {
        if (!loading) load();
        view.setVisibility(View.VISIBLE);
        run("WolfUI.theme(" + JSONObject.quote(theme(activity)) + "," + systemDark(activity) + ")");
        run("document.documentElement.lang=" + JSONObject.quote(AppLanguage.es() ? "es" : "en") + ";WolfUI.toast(" + JSONObject.quote(text) + ")"); ui.postDelayed(() -> { if (handler == null) view.setVisibility(View.GONE); }, 2600); }
    public void progress(String text) { run("WolfUI.progress(" + JSONObject.quote(text) + ")"); }
    /** A progress screen with a picture: the work is done, so the picture comes out of its mosaic and the screen closes. */
    /** Ends a progress screen with a picture: `title` (the game's name) above a pill saying `text`. */
    public void reveal(String text, String title) { run("WolfUI.reveal(" + JSONObject.quote(text) + "," + JSONObject.quote(title) + ")"); }

    /** Back key: closes the screen when it allows it. Returns false when no screen is up. */
    public boolean back() {
        if (!isShowing() || handler == null) return false;
        run("WolfUI.back()");
        return true;
    }

    private void run(String js) {
        if (!ready) { pending = pending == null ? js : pending + ";" + js; return; }
        view.evaluateJavascript(js, null);
    }

    private void answer(String json) {
        try {
            JSONObject a = new JSONObject(json);
            if (a.optInt("token") != token) return; // an answer from a screen already replaced
            Answer h = handler;
            if (a.optBoolean("closed")) {
                handler = null;
                view.setVisibility(View.GONE);
                if (onHide != null) onHide.run();
            }
            if (h != null && !"__closed".equals(a.optString("id"))) h.on(a);
        } catch (Exception ignored) {}
    }

    private final class Bridge {
        private final WebView owner; // calls of a page that was replaced are ignored
        Bridge(WebView owner) { this.owner = owner; }
        @JavascriptInterface public void reply(String json) { ui.post(() -> { if (owner == view) answer(json); }); }
        @JavascriptInterface public void ready() {
            ui.post(() -> {
                if (owner != view) return;
                ready = true;
                waiting = false;
                ui.removeCallbacks(notReady);
                if (pending != null) { String js = pending; pending = null; view.evaluateJavascript(js, null); }
            });
        }
    }

    // ---------------------------------------------------------------- builders for the common screens

    public static JSONObject notice(String tone, String title, String message, String trace, String... buttons) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", "notice").put("tone", tone).put("title", title).put("message", message).put("dismissible", false);
            if (trace != null) o.put("trace", trace);
            JSONArray b = new JSONArray();
            // buttons: "id|label|style"
            for (String spec : buttons) { String[] p = spec.split("\\|", 3); b.put(new JSONObject().put("id", p[0]).put("label", p[1]).put("style", p.length > 2 ? p[2] : "ghost")); }
            if (b.length() > 0) o.put("buttons", b);
        } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject item(String id, String icon, String label, String detail) {
        JSONObject o = new JSONObject();
        try { o.put("id", id).put("icon", icon).put("label", label); if (detail != null) o.put("detail", detail); } catch (Exception ignored) {}
        return o;
    }

    /** A line of text among the rows of a section. */
    public static JSONObject note(String id, String text) {
        JSONObject o = item(id, null, text, null);
        try { o.put("kind", "note"); } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject choice(String id, String icon, String label, String detail, String value, String... options) {
        JSONObject o = item(id, icon, label, detail);
        try {
            JSONArray opts = new JSONArray();
            for (String spec : options) { String[] p = spec.split("\\|", 2); opts.put(new JSONObject().put("id", p[0]).put("label", p.length > 1 ? p[1] : p[0])); }
            o.put("kind", "choice").put("value", value).put("options", opts);
        } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject toggle(String id, String icon, String label, String detail, boolean on) {
        JSONObject o = item(id, icon, label, detail);
        try { o.put("kind", "toggle").put("value", on); } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject section(String title, JSONObject... items) {
        JSONObject o = new JSONObject();
        try { if (title != null) o.put("title", title); JSONArray a = new JSONArray(); for (JSONObject i : items) a.put(i); o.put("items", a); } catch (Exception ignored) {}
        return o;
    }

    /** Gives a section an id, so the sheet can be opened on it ({@link #openTab}). */
    public static JSONObject named(String id, JSONObject section) {
        try { section.put("id", id); } catch (Exception ignored) {}
        return section;
    }

    /** The drawer opens on the section with this id (null or unknown: the first). */
    public static void openTab(JSONObject menu, String id) {
        JSONArray sections = menu.optJSONArray("sections");
        for (int i = 0; id != null && sections != null && i < sections.length(); i++)
            if (id.equals(sections.optJSONObject(i).optString("id")))
                try { menu.put("initialTab", i); } catch (Exception ignored) {}
    }

    /** Puts a picture (shown instead of the icon at the top of a page) into a spec, as a PNG data URL. */
    public static JSONObject image(JSONObject spec, android.graphics.drawable.Drawable picture) {
        if (picture == null) { // no picture: the page draws Wolfrium's fox (vector, ui-web/src/wolf.jsx)
            try { spec.put("image", "wolf"); } catch (Exception ignored) {}
            return spec;
        }
        try {
            int px = 144;
            android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bm);
            picture.setBounds(0, 0, px, px);
            picture.draw(c);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            spec.put("image", "data:image/png;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP));
        } catch (Exception ignored) {}
        return spec;
    }

    /**
     * The game's picture: the cover named in an imported game's wolfrium.json, otherwise the app's icon
     * (the game's own icon in a per-game APK, Wolfrium's in the library).
     */
    public static android.graphics.drawable.Drawable gameImage(Activity activity, java.io.File gameDir) {
        if (gameDir != null) try {
            JSONObject info = new JSONObject(new String(java.nio.file.Files.readAllBytes(new java.io.File(gameDir, "wolfrium.json").toPath()), java.nio.charset.StandardCharsets.UTF_8));
            java.io.File cover = info.optString("cover").isEmpty() ? null : new java.io.File(gameDir, info.optString("cover"));
            if (cover != null && cover.isFile()) {
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(cover.getAbsolutePath());
                if (bm != null) return new android.graphics.drawable.BitmapDrawable(activity.getResources(), bm);
            }
        } catch (Exception ignored) {}
        return null; // no cover: image() turns this into Wolfrium's fox
    }

    /** Options drawer: the game's name as the title, the WOLF and Wolfrium versions under it. */
    public static JSONObject gameOptions(String game, int build, String engine, JSONObject... sections) {
        String wolf = build > 0 ? String.format(java.util.Locale.ROOT, "WOLF %d.%02d · ", build / 100, build % 100) : "";
        JSONObject o = menu("wolf", game, wolf + "motor " + engine, false, sections);
        try { o.put("type", "drawer"); } catch (org.json.JSONException ignored) {}
        return o;
    }

    /** A small menu under a button: options "id|label", the current one checked. anchor: {@link #anchor}. */
    public static JSONObject dropdown(JSONObject anchor, String title, String value, String... options) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", "dropdown").put("anchor", anchor).put("value", value);
            if (title != null) o.put("title", title);
            JSONArray opts = new JSONArray();
            for (String spec : options) { String[] p = spec.split("\\|", 2); opts.put(new JSONObject().put("id", p[0]).put("label", p.length > 1 ? p[1] : p[0])); }
            o.put("options", opts);
        } catch (Exception ignored) {}
        return o;
    }

    /** Where a view sits over this sheet, in CSS pixels: top, bottom, left and right (from the sheet's right edge). */
    public JSONObject anchor(View v) {
        int[] at = new int[2], me = new int[2];
        v.getLocationInWindow(at);
        ((View) view.getParent()).getLocationInWindow(me);
        float d = activity.getResources().getDisplayMetrics().density;
        int w = ((View) view.getParent()).getWidth();
        JSONObject o = new JSONObject();
        try {
            o.put("top", (at[1] - me[1]) / d).put("bottom", (at[1] - me[1] + v.getHeight()) / d)
             .put("left", (at[0] - me[0]) / d).put("right", (w - (at[0] - me[0] + v.getWidth())) / d);
        } catch (Exception ignored) {}
        return o;
    }

    public static JSONObject menu(String icon, String title, String subtitle, boolean columns, JSONObject... sections) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", "menu").put("icon", icon).put("title", title).put("columns", columns);
            if (subtitle != null) o.put("subtitle", subtitle);
            JSONArray a = new JSONArray(); for (JSONObject s : sections) a.put(s); o.put("sections", a);
        } catch (Exception ignored) {}
        return o;
    }
}
