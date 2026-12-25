package org.wolfnative.library;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * Wolfrium library: games imported with "Abrir directorio" (copied into the app and run by the built-in engine) and
 * installed per-game WOLF Native APKs. Does not read game saves.
 */
public final class LibraryActivity extends Activity {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(org.wolfnative.sample.AppLanguage.wrap(base));
    }

    // Three colors, as in the web screens (android/ui-web/src/index.css): neutral greys, the brand orange, red.
    // Each has a light and a dark value; WebSheet.dark() picks by the "theme" setting (system, light or dark).
    private int PAGE, SURFACE, RAISED, INK, INK2, MUTED, ORANGE;
    private boolean dark;
    private FrameLayout stage;
    private View root;
    private LinearLayout games;
    private EditText search;
    private Typeface regular, semibold, display; // Inter, Inter SemiBold, Inter Display SemiBold (titles)
    private static final int PICK_FOLDER = 1;
    private static final int PICK_FONTS = 2;
    private static final int PICK_COVER = 3;
    /** The game whose picture is being picked (PICK_COVER). */
    private File coverFor;
    private static final int PICK_PLUGIN = 4;
    /** The game whose plugin is being picked (PICK_PLUGIN); kept if Android recreates the library behind the picker. */
    private File pluginFor;
    private static final int PICK_SAVES = 5;
    /** The game whose PC saves are being picked (PICK_SAVES); kept as pluginFor. */
    private File savesFor;
    private static final int PICK_LINK = 6;
    /** The game whose folder is being picked (PICK_LINK); kept as pluginFor. */
    private File linkFor;
    /** Whether the game is imported again once it is linked. */
    private boolean linkThenImport;
    /** Wolfrium's HTML/CSS screens (engine-assets/ui), shared with the game. */
    private org.wolfnative.sample.WebSheet sheet;
    private boolean progressShown;

    /** A notice with Wolfrium's logo that leaves with a colour wave when its button is pressed (ui-web: spec.wave). */
    private void waveNotice(String title, String message) { waveNotice(title, message, false); }
    /** `logo`: besides the small icon, Wolfrium's fox large in the top right corner, faded (Help). */
    private void waveNotice(String title, String message, boolean logo) { waveNotice(title, message, logo, false); }
    /** `mascot`: the fox girl peeking over the panel's top edge (the welcome). */
    private void waveNotice(String title, String message, boolean logo, boolean mascot) {
        org.json.JSONObject spec = org.wolfnative.sample.WebSheet.notice("info", title, message, null, "ok|" + getString(R.string.ok) + "|primary");
        try { spec.put("wave", true); if (logo) spec.put("logo", true); if (mascot) spec.put("mascot", true); } catch (Exception ignored) {}
        org.wolfnative.sample.WebSheet.image(spec, getApplicationInfo().loadIcon(getPackageManager()));
        sheet.show(spec, done -> {});
    }
    private void notice(String tone, String title, String message) {
        sheet.show(org.wolfnative.sample.WebSheet.notice(tone, title, message, null, "ok|" + getString(R.string.ok) + "|primary"), a -> {});
    }
    private void importFailed(String message) {
        sheet.show(org.wolfnative.sample.WebSheet.notice("error", getString(R.string.import_failed), message, null, "log|" + getString(R.string.log_save) + "|ghost", "ok|" + getString(R.string.ok) + "|primary"), a -> {
            if ("log".equals(a.optString("id"))) saveLog(org.wolfnative.sample.GameLog.ofImports(this), "import");
        });
    }
    private void saveLog(File log, String name) { toast(org.wolfnative.sample.GameLog.share(this, log, name)); }
    private final GameImport.Listener importListener = new GameImport.Listener() {
        @Override public void progress(String text) { showProgress(text); }
        @Override public void done(File game, String name, int saves, List<String> unread) {
            revealProgress(name, () -> {
                showGames();
                boolean linked = org.wolfnative.sample.SafSaves.of(LibraryActivity.this, game) != null;
                if (unread != null) savesResult(saves, unread, linked ? null : getString(R.string.link_not));
                else if (linked) toast(getString(R.string.import_done, name));
                else notice("info", getString(R.string.import_done, name), getString(R.string.link_not));
            });
        }
        @Override public void failed(String message) {
            hideProgress();
            importFailed(message);
        }
    };

    private final GameConvert.Listener convertListener = new GameConvert.Listener() {
        @Override public void converting(File game) {
            showProgress(getString(R.string.import_convert), org.wolfnative.sample.WebSheet.gameImage(LibraryActivity.this, game), true, gameName(game));
        }
        @Override public void done(File game, boolean play) {
            revealProgress(gameName(game), () -> {
                showGames();
                org.json.JSONObject info = GameFiles.readInfo(game);
                if (!play) toast("es".equals(Locale.getDefault().getLanguage()) ? "Juego reimportado" : "Game imported again");
                else if (info != null) openImported(game, info);
            });
        }
        @Override public void failed(String message) {
            hideProgress();
            importFailed(message);
        }
        @Override public void noFolder(File game) {
            hideProgress();
            askFolder(game, getString(R.string.link_away));
        }
    };

    private String gameName(File dir) {
        org.json.JSONObject info = GameFiles.readInfo(dir);
        return info == null ? dir.getName() : info.optString("name", dir.getName());
    }

    /** Library settings, plus the game settings every game uses (SharedPreferences "display", read by MainActivity). */
    private void showSettings() {
        android.content.SharedPreferences display = getSharedPreferences("display", MODE_PRIVATE);
        boolean es = "es".equals(java.util.Locale.getDefault().getLanguage());
        String themeAtOpen = display.getString("theme", "system");
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("settings", getString(R.string.settings), getString(R.string.app_name) + " " + engineVersion(), true,
            org.wolfnative.sample.WebSheet.section(es ? "Apariencia" : "Appearance",
                org.wolfnative.sample.WebSheet.choice("language", "font", es ? "Idioma" : "Language", null,
                    org.wolfnative.sample.AppLanguage.get(this), "en|English", "es|Español"),
                org.wolfnative.sample.WebSheet.choice("theme", "theme", es ? "Tema" : "Theme", null, themeAtOpen,
                    es ? "system|Sistema" : "system|System", es ? "light|Claro" : "light|Light", es ? "dark|Oscuro" : "dark|Dark")),
            org.wolfnative.sample.WebSheet.section(es ? "Biblioteca" : "Library",
                org.wolfnative.sample.WebSheet.item("refresh", "refresh", getString(R.string.refresh), null),
                org.wolfnative.sample.WebSheet.item("fonts", "font", getString(R.string.import_fonts), null),
                org.wolfnative.sample.WebSheet.item("about", "info", getString(R.string.about), null)),
            org.wolfnative.sample.WebSheet.section(es ? "Al jugar" : "While playing",
                org.wolfnative.sample.WebSheet.choice("speed", "fast", es ? "Velocidad" : "Speed", null, String.valueOf(Math.max(1, display.getInt("speed", 1))), "1|1×", "2|2×", "4|4×"),
                org.wolfnative.sample.WebSheet.choice("scale", "screen", es ? "Escala" : "Scale", null, display.getString("scale", "fit"),
                    es ? "fit|Ajustar" : "fit|Fit", es ? "integer|Píxel exacto" : "integer|Pixel-exact", es ? "stretch|Estirar" : "stretch|Stretch"),
                org.wolfnative.sample.WebSheet.choice("filter", "sparkle", es ? "Filtro" : "Filter", null, display.getBoolean("smooth", false) ? "smooth" : "sharp",
                    es ? "sharp|Nítido" : "sharp|Sharp", es ? "smooth|Suavizado" : "smooth|Smooth"),
                org.wolfnative.sample.WebSheet.toggle("vibrate", "vibrate", es ? "Vibración" : "Vibration", es ? "Al pulsar los botones" : "On button press", display.getBoolean("vibrate", false))));
        sheet.show(menu, a -> {
            String id = a.optString("id"), value = a.optString("value");
            switch (id) {
                case "speed": display.edit().putInt("speed", Integer.parseInt(value)).apply(); return;
                case "scale": display.edit().putString("scale", value).apply(); return;
                case "filter": display.edit().putBoolean("smooth", "smooth".equals(value)).apply(); return;
                case "vibrate": display.edit().putBoolean("vibrate", a.optBoolean("value")).apply(); return;
                // The settings page repaints itself; the library under it is rebuilt now, so it is already in the
                // new theme when the page slides away (rebuilding on close showed the old one for a moment).
                case "theme": display.edit().putString("theme", value).apply(); buildLibrary(); showGames(); return;
                case "language":
                    if (value.equals(org.wolfnative.sample.AppLanguage.get(this))) return;
                    org.wolfnative.sample.AppLanguage.set(this, value); recreate(); return;
            }
            if (!a.optBoolean("closed")) return;
            if ("refresh".equals(id)) showGames();
            else if ("fonts".equals(id)) {
                Intent fonts = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(fonts, PICK_FONTS); }
                catch (android.content.ActivityNotFoundException ex) { notice("error", getString(R.string.import_failed), ex.toString()); }
            } else if ("about".equals(id)) {
                waveNotice(getString(R.string.about), getString(R.string.about_text), true);
            }
        });
    }

    @Override public void onBackPressed() {
        if (sheet != null && sheet.back()) return;
        super.onBackPressed();
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable pill(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }
    /** A short message in the web layer (Inter, like the rest), instead of Android's toast in the system font. */
    private void toast(String text) { sheet.toast(text); }
    private void toast(int text) { sheet.toast(getString(text)); }

    private TextView text(String value, float size, int color, Typeface face) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        v.setTypeface(face);
        v.setIncludeFontPadding(false);
        return v;
    }

    private void palette() {
        dark = org.wolfnative.sample.WebSheet.dark(this);
        PAGE = dark ? Color.rgb(14, 14, 16) : Color.rgb(244, 244, 245);
        SURFACE = dark ? Color.rgb(28, 28, 32) : Color.WHITE;
        RAISED = dark ? Color.rgb(42, 42, 48) : Color.rgb(232, 232, 235);
        INK = dark ? Color.rgb(244, 244, 245) : Color.rgb(24, 24, 27);
        INK2 = dark ? Color.rgb(196, 196, 204) : Color.rgb(82, 82, 91);
        MUTED = dark ? Color.rgb(130, 130, 142) : Color.rgb(138, 138, 148);
        ORANGE = dark ? Color.rgb(240, 110, 30) : Color.rgb(228, 95, 7);
    }

    /** Status and navigation bars in the theme: dark icons on light pages, light icons on dark ones. */
    private void systemBars() {
        getWindow().setStatusBarColor(PAGE);
        getWindow().setNavigationBarColor(PAGE);
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private FrameLayout iconButton(int drawable, int label) {
        FrameLayout button = new FrameLayout(this);
        button.setBackground(pill(SURFACE, 12));
        button.setContentDescription(getString(label));
        button.setClickable(true);
        button.setFocusable(true);
        ImageView icon = new ImageView(this);
        icon.setImageResource(drawable);
        icon.setColorFilter(INK);
        button.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        return button;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null && state.getString("pluginFor") != null) pluginFor = new File(state.getString("pluginFor"));
        if (state != null && state.getString("savesFor") != null) savesFor = new File(state.getString("savesFor"));
        if (state != null && state.getString("linkFor") != null) { linkFor = new File(state.getString("linkFor")); linkThenImport = state.getBoolean("linkThenImport"); }
        // Own light/dark themes: the phone's forced dark mode (Honor HwForceDarkManager) must not repaint our views;
        // it blanked Wolfrium's fox in the library while scrolling.
        if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().setForceDarkAllowed(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        // Inter (SIL OFL, engine-assets/wolfrium/Inter-OFL.txt), the font of the web screens (BoardUI); Inter Display for titles.
        regular = Typeface.createFromAsset(getAssets(), "wolfrium/Inter-Regular.ttf");
        semibold = Typeface.createFromAsset(getAssets(), "wolfrium/Inter-SemiBold.ttf");
        display = Typeface.createFromAsset(getAssets(), "wolfrium/InterDisplay-SemiBold.ttf");
        stage = new FrameLayout(this);
        setContentView(stage);
        buildLibrary();
        sheet = new org.wolfnative.sample.WebSheet(this, stage);
        welcomeVoice();
        deleteRetired(GameFiles.retired(GameImport.gamesDir(this))); // left by an interrupted deletion
        GameLink.releaseUnused(this);
    }

    /** First time the app opens: a spoken welcome (res/raw/welcome.mp3) pointing to the guide (Ayuda). */
    private void welcomeVoice() {
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        if (prefs.getBoolean("welcome_voice", false)) return;
        prefs.edit().putBoolean("welcome_voice", true).apply();
        stage.postDelayed(() -> {
            if (isFinishing()) return;
            android.media.MediaPlayer voice = android.media.MediaPlayer.create(this, R.raw.welcome);
            if (voice == null) return;
            voice.setOnCompletionListener(android.media.MediaPlayer::release);
            voice.start();
            waveNotice(getString(R.string.welcome), getString(R.string.welcome_text), true, true);
        }, 600);
    }

    /** Builds the library screen in the current theme (again after the theme setting changes). */
    private void buildLibrary() {
        palette();
        String query = search == null ? "" : search.getText().toString();
        if (root != null) stage.removeView(root);
        systemBars();
        // One scroll for everything: the heading, "Todos los juegos" and the search scroll away with the games.
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(PAGE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(28), dp(16), dp(12));
        scroll.addView(root);
        if (Build.VERSION.SDK_INT >= 30) scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            root.setPadding(dp(16), bars.top + dp(28), dp(16), bars.bottom + dp(12));
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.wolficon);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        header.addView(logo, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView title = text(getString(R.string.app_name), 20, INK, display);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        titleLp.leftMargin = dp(8);
        header.addView(title, titleLp);
        FrameLayout help = iconButton(R.drawable.ic_help, R.string.help);
        help.setOnClickListener(v -> waveNotice(getString(R.string.help), getString(R.string.dev_note), true));
        header.addView(help, new LinearLayout.LayoutParams(dp(48), dp(48)));
        FrameLayout settings = iconButton(R.drawable.ic_settings, R.string.settings);
        LinearLayout.LayoutParams settingsLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        settingsLp.leftMargin = dp(8);
        header.addView(settings, settingsLp);
        settings.setOnClickListener(v -> showSettings());
        // The heading, "Todos los juegos" and the search line up with the game covers (row padding 8dp), not the screen edge.
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.leftMargin = headerLp.rightMargin = dp(8);
        root.addView(header, headerLp);

        LinearLayout section = new LinearLayout(this);
        section.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams sectionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        sectionLp.topMargin = dp(22);
        sectionLp.leftMargin = sectionLp.rightMargin = dp(8);
        root.addView(section, sectionLp);
        TextView sectionTitle = text(getString(R.string.title), 18, INK, display);
        section.addView(sectionTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView add = text(getString(R.string.add_new), 15, INK, semibold);
        add.setGravity(Gravity.CENTER);
        add.setMinHeight(dp(48));
        add.setOnClickListener(v -> pickFolder());
        section.addView(add);

        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams toolsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        toolsLp.topMargin = dp(4);
        toolsLp.leftMargin = toolsLp.rightMargin = dp(8);
        root.addView(tools, toolsLp);
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(12), 0, dp(10), 0);
        searchBox.setBackground(pill(SURFACE, 12));
        ImageView magnifier = new ImageView(this);
        magnifier.setImageResource(R.drawable.ic_search);
        magnifier.setColorFilter(MUTED);
        searchBox.addView(magnifier, new LinearLayout.LayoutParams(dp(19), dp(19)));
        search = new EditText(this);
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setHint(R.string.search_hint);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setTextColor(INK);
        search.setHintTextColor(MUTED);
        search.setTypeface(regular);
        search.setPadding(dp(11), 0, 0, 0);
        searchBox.addView(search, new LinearLayout.LayoutParams(0, dp(48), 1));
        tools.addView(searchBox, new LinearLayout.LayoutParams(0, dp(48), 1));
        // Library order: a dropdown anchored under this button (ui-web «dropdown» screen).
        FrameLayout sort = iconButton(R.drawable.ic_sort, R.string.sort_games);
        sort.setOnClickListener(this::chooseOrder);
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        sortLp.leftMargin = dp(14);
        tools.addView(sort, sortLp);

        games = new LinearLayout(this);
        games.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gamesLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gamesLp.topMargin = dp(27);
        root.addView(games, gamesLp);
        this.root = scroll;
        stage.addView(scroll, 0, new FrameLayout.LayoutParams(-1, -1));
        // A view added after the window's first layout gets no insets until asked: without this the rebuilt
        // library (after a theme change) loses its status-bar padding and sits under the clock.
        scroll.requestApplyInsets();
        search.setText(query);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { showGames(); }
            @Override public void afterTextChanged(Editable e) {}
        });
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        GameImport.cleanInterrupted(this);
        if (!GameConvert.busy()) deleteRetired(GameFiles.recover(GameImport.gamesDir(this)));
        if (games != null) showGames();
        GameImport.attach(importListener);
        GameConvert.attach(convertListener);
        debugHooks();
    }

    /**
     * Development checks over adb, debuggable builds only: "importDir" imports a folder copied (adb run-as) into files/debug-import
     * (the same import as the folder picker, minus the picker); "play" opens an imported game by folder.
     */
    /** Debug builds: "--ez trace true" with "play" opens the game with Interpreter.TRACE (trace.txt). */
    private boolean debugTrace;

    private void debugHooks() {
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        Intent in = getIntent();
        String dir = in.getStringExtra("importDir"), play = in.getStringExtra("play");
        debugTrace = in.getBooleanExtra("trace", false);
        in.removeExtra("importDir"); in.removeExtra("play"); in.removeExtra("trace");
        File allowed = new File(getFilesDir(), "debug-import"); // filled with adb run-as
        if (dir != null && allowed != null) {
            File folder = new File(dir);
            try {
                if (!GameConvert.busy() && !GameLink.busy() && folder.getCanonicalPath().startsWith(allowed.getCanonicalPath() + File.separator)) {
                    GameImport.startLocal(this, folder, importListener);
                    showProgress(getString(R.string.import_convert), null, true, null);
                }
            } catch (java.io.IOException ignored) { }
        }
        if (play != null) {
            File game = new File(GameImport.gamesDir(this), play);
            if (game.isDirectory() && !play.contains("/") && !play.startsWith(".")) {
                org.json.JSONObject info = GameFiles.readInfo(game);
                if (info != null) openImported(game, info);
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (pluginFor != null) out.putString("pluginFor", pluginFor.getPath());
        if (savesFor != null) out.putString("savesFor", savesFor.getPath());
        if (linkFor != null) { out.putString("linkFor", linkFor.getPath()); out.putBoolean("linkThenImport", linkThenImport); }
    }

    private boolean resumed;
    @Override protected void onPause() { super.onPause(); resumed = false; GameImport.attach(null); GameConvert.attach(null); hideProgress(); }

    /** System folder picker (Storage Access Framework): only the chosen folder is within reach, and only its Save is written to. */
    private void pickFolder() {
        if (GameImport.busy()) return;
        if (GameConvert.busy() || GameLink.busy()) { toast(R.string.convert_busy); return; }
        try { startActivityForResult(GameLink.picker(), PICK_FOLDER); }
        catch (Exception ex) { toast(R.string.import_failed); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FONTS && result == RESULT_OK && data != null) {
            HashSet<android.net.Uri> files = pickedFiles(data);
            if (files.isEmpty()) return;
            showProgress(getString(R.string.import_fonts));
            new Thread(() -> {
                int count = 0;
                for (android.net.Uri uri : files)
                    if (org.wolfnative.sample.GameFonts.importFont(getApplicationContext(), uri)) count++;
                String summary = getString(R.string.fonts_result, count, files.size());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    hideProgress();
                    notice("success", getString(R.string.import_fonts), summary);
                });
            }, "ImportFonts").start();
            return;
        }
        if (request == PICK_COVER) {
            File dir = coverFor;
            coverFor = null;
            if (dir != null && result == RESULT_OK && data != null && data.getData() != null) setCover(dir, data.getData());
            return;
        }
        if (request == PICK_PLUGIN) {
            File dir = pluginFor;
            pluginFor = null;
            if (dir != null && result == RESULT_OK && data != null && data.getData() != null) installPlugin(dir, data.getData());
            return;
        }
        if (request == PICK_SAVES) {
            File dir = savesFor;
            savesFor = null;
            if (dir != null && result == RESULT_OK && data != null && !pickedFiles(data).isEmpty()) importSaves(dir, pickedFiles(data));
            return;
        }
        if (request == PICK_LINK) {
            File dir = linkFor;
            linkFor = null;
            if (dir != null && result == RESULT_OK && data != null && data.getData() != null) link(dir, data, linkThenImport);
            return;
        }
        if (request != PICK_FOLDER || result != RESULT_OK || data == null || data.getData() == null) return;
        if (GameImport.busy() || GameConvert.busy() || GameLink.busy()) { toast(R.string.convert_busy); return; }
        GameLink.keepAccess(this, data);
        GameImport.start(this, data.getData(), importListener);
        showProgress(getString(R.string.import_convert), null, true, null);
    }

    private static HashSet<android.net.Uri> pickedFiles(Intent data) {
        HashSet<android.net.Uri> files = new HashSet<>();
        if (data.getData() != null) files.add(data.getData());
        android.content.ClipData clip = data.getClipData();
        if (clip != null) for (int i=0; i<clip.getItemCount(); i++) files.add(clip.getItemAt(i).getUri());
        files.remove(null);
        return files;
    }

    // ---------------------------------------------------------------- saves of the PC player (engine: SaveImport)

    private void pickSaves(File dir) {
        savesFor = dir;
        // Any type: .sav has none of its own.
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(pick, PICK_SAVES); }
        catch (android.content.ActivityNotFoundException ex) { savesFor = null; notice("error", getString(R.string.saves_import), ex.toString()); }
    }

    private void importSaves(File dir, HashSet<android.net.Uri> files) {
        showProgress(getString(R.string.saves_reading), null, false, null, getString(R.string.saves_import));
        new Thread(() -> {
            org.wolfnative.sample.SaveImport saves = new org.wolfnative.sample.SaveImport(dir);
            for (android.net.Uri uri : files) {
                String name = fileName(uri);
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.FileNotFoundException(name);
                    saves.add(name, in);
                } catch (Exception e) { android.util.Log.w("Wolfrium", "Save", e); saves.unread.add(name + ": " + e.getMessage()); }
            }
            List<String> existing = saves.existing();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                hideProgress();
                if (existing.isEmpty()) { writeSaves(dir, saves, false); return; }
                java.util.Collections.sort(existing);
                sheet.show(org.wolfnative.sample.WebSheet.notice("warning", getString(R.string.saves_replace), getString(R.string.saves_replace_text, String.join(", ", existing)), null,
                        "keep|" + getString(R.string.saves_keep) + "|ghost", "replace|" + getString(R.string.saves_replace_yes) + "|danger"), answer -> {
                    if (!answer.optBoolean("closed")) return;
                    writeSaves(dir, saves, "replace".equals(answer.optString("id")));
                });
            });
        }, "WolfriumSaves").start();
    }

    private void writeSaves(File dir, org.wolfnative.sample.SaveImport saves, boolean replace) {
        new Thread(() -> {
            String error = null;
            try { org.wolfnative.sample.SaveLink.exclusive(dir, () -> saves.write(replace)); GameLink.push(getApplicationContext(), dir); }
            catch (Exception e) { android.util.Log.e("Wolfrium", "Save", e); error = e.getClass().getSimpleName() + ": " + e.getMessage(); }
            String failure = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (failure != null) notice("error", getString(R.string.saves_import), failure);
                else savesResult(saves.written(), saves.unread, null);
            });
        }, "WolfriumSaves").start();
    }

    /** more: something else to say, or null. */
    private void savesResult(int written, List<String> unread, String more) {
        String message = getString(R.string.saves_done, written);
        if (written > 0) message += "\n\n" + getString(R.string.saves_how);
        if (!unread.isEmpty()) message += "\n\n" + getString(R.string.saves_unread) + "\n" + String.join("\n", unread);
        if (more != null) message += "\n\n" + more;
        notice(unread.isEmpty() ? "success" : "warning", getString(R.string.saves_import), message);
    }

    // ---------------------------------------------------------------- the folder a game is linked to (GameLink)

    /** How long a folder may take to answer: before playing, and while the player is choosing it. */
    private static final long PLAY_PATIENCE = org.wolfnative.sample.SafSaves.PLAY_PATIENCE, LINK_PATIENCE = 30000;

    private static String button(String id, String label, String style) { return id + "|" + label + "|" + style; }

    /** The game's page, "Save folder": what the link is, and its changes. */
    private void showLink(File dir) {
        org.wolfnative.sample.SafSaves folder = org.wolfnative.sample.SafSaves.of(this, dir);
        org.json.JSONObject ask = folder == null
            ? org.wolfnative.sample.WebSheet.notice("info", getString(R.string.link_title), getString(R.string.link_text), null,
                button("cancel", getString(R.string.cancel), "ghost"), button("folder", getString(R.string.link_choose), "primary"))
            : org.wolfnative.sample.WebSheet.notice("info", getString(R.string.link_title), getString(R.string.link_linked, folder.name), null,
                button("ok", getString(R.string.ok), "primary"), button("folder", getString(R.string.link_change), "ghost"), button("unlink", getString(R.string.link_unlink), "ghost"));
        if (folder != null) stacked(ask);
        sheet.show(ask, a -> {
            if (!a.optBoolean("closed")) return;
            if ("folder".equals(a.optString("id"))) pickLink(dir, false);
            else if ("unlink".equals(a.optString("id"))) unlink(dir);
        });
    }

    private static void stacked(org.json.JSONObject notice) { try { notice.put("stack", true); } catch (org.json.JSONException ignored) { } }

    private void unlink(File dir) {
        if (GameConvert.busy(dir) || GameLink.busy()) { toast(R.string.convert_busy); return; }
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String error = null;
            try { GameLink.store(app, dir, null); }
            catch (Exception e) { error = e.toString(); }
            String failure = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (failure != null) notice("error", getString(R.string.link_failed), failure);
                else toast(R.string.link_unlinked);
            });
            if (failure == null) try { org.wolfnative.sample.SaveLink.forgetFolder(dir); } // may wait for a folder that does not answer
            catch (java.io.IOException e) { android.util.Log.w("Wolfrium", "Unlink", e); }
        }, "WolfriumUnlink").start();
    }

    private void pickLink(File dir, boolean thenImport) {
        if (GameImport.busy() || GameConvert.busy() || GameLink.busy()) { toast(R.string.convert_busy); return; }
        linkFor = dir;
        linkThenImport = thenImport;
        try { startActivityForResult(GameLink.picker(), PICK_LINK); }
        catch (android.content.ActivityNotFoundException ex) { linkFor = null; notice("error", getString(R.string.link_failed), ex.toString()); }
    }

    /** Links a game to the picked folder: finds the game in it, asks about saves that are in doubt, and makes both the same. */
    private void link(File dir, Intent picked, boolean thenImport) {
        if (GameImport.busy() || GameConvert.busy()) { toast(R.string.convert_busy); return; }
        android.net.Uri tree = picked.getData();
        GameLink.keepAccess(this, picked);
        boolean started = GameLink.start(dir, null, LINK_PATIENCE, none -> GameImport.gameFolder(this, new GameImport.SafTree(getContentResolver(), tree)), (node, failure) -> {
            if (isFinishing() || isDestroyed()) return;
            if (failure != null) { linkFailed(tree, failure); return; }
            org.wolfnative.sample.SafSaves folder = GameLink.linkable(this, tree, node);
            if (folder == null) { linkFailed(tree, new GameImport.UserError(getString(R.string.link_read_only))); return; }
            GameLink.start(dir, folder, LINK_PATIENCE, org.wolfnative.sample.SaveLink::inspect, (doubt, why) -> {
                if (isFinishing() || isDestroyed()) return;
                if (why != null) linkFailed(tree, why);
                else askLink(dir, folder, doubt, thenImport);
            });
        });
        if (started) showProgress(getString(R.string.link_syncing), null, false, null, getString(R.string.link_title));
        else toast(R.string.convert_busy);
    }

    private void linkFailed(android.net.Uri tree, Exception why) {
        hideProgress();
        GameLink.releaseUnused(this, tree);
        notice("error", getString(R.string.link_failed), why instanceof org.wolfnative.sample.SaveLink.Unavailable ? getString(R.string.link_away) + "\n\n" + why.getMessage() : GameImport.message(why));
    }

    private void askLink(File dir, org.wolfnative.sample.SafSaves folder, org.wolfnative.sample.SaveLink.Doubt doubt, boolean thenImport) {
        List<String> text = new ArrayList<>();
        String name = gameName(dir);
        if (!folder.name.equalsIgnoreCase(name)) text.add(getString(R.string.link_other_name, folder.name, name));
        if (!doubt.onlyHere.isEmpty()) text.add(getString(R.string.link_only_here, String.join(", ", doubt.onlyHere)));
        if (!doubt.different.isEmpty()) text.add(getString(R.string.link_different, String.join(", ", doubt.different)));
        if (text.isEmpty()) { finishLink(dir, folder, java.util.Collections.emptyList(), thenImport); return; }
        hideProgress();
        org.json.JSONObject ask = doubt.onlyHere.isEmpty()
            ? org.wolfnative.sample.WebSheet.notice("warning", getString(R.string.link_title), String.join("\n\n", text), null,
                button("cancel", getString(R.string.cancel), "ghost"), button("link", getString(R.string.link_yes), "primary"))
            : org.wolfnative.sample.WebSheet.notice("warning", getString(R.string.link_title), String.join("\n\n", text), null,
                button("copy", getString(R.string.link_copy), "primary"), button("remove", getString(R.string.link_remove), "danger"), button("cancel", getString(R.string.cancel), "ghost"));
        if (!doubt.onlyHere.isEmpty()) stacked(ask);
        sheet.show(ask, a -> {
            if (!a.optBoolean("closed")) return;
            String id = a.optString("id");
            if ("remove".equals(id) || "copy".equals(id) || "link".equals(id)) finishLink(dir, folder, "remove".equals(id) ? doubt.onlyHere : java.util.Collections.emptyList(), thenImport);
            else GameLink.releaseUnused(this, folder.tree); // the game stays as it was
        });
    }

    private void finishLink(File dir, org.wolfnative.sample.SafSaves folder, List<String> remove, boolean thenImport) {
        android.content.Context app = getApplicationContext();
        boolean started = !GameConvert.busy() && GameLink.start(dir, folder, LINK_PATIENCE, link -> {
            // The link first: if the folder then stops answering, the next opening goes on with this folder, and what
            // is already here from it never reaches the one the game had.
            link.commit(() -> GameLink.store(app, dir, folder));
            return GameLink.sync(dir, link, remove);
        }, (result, failure) -> {
            if (isFinishing() || isDestroyed()) return;
            if (failure != null) {
                org.wolfnative.sample.SafSaves now = org.wolfnative.sample.SafSaves.of(this, dir);
                if (now == null || !now.tree.equals(folder.tree) || !now.doc.equals(folder.doc)) { linkFailed(folder.tree, failure); return; }
                hideProgress();
                notice("warning", getString(R.string.link_away), getString(R.string.link_away_text, folder.name) + "\n\n" + failure.getMessage());
                return;
            }
            hideProgress();
            Runnable next = () -> { if (thenImport) importAgain(dir); };
            if (!result.failed.isEmpty() || !result.unreadable.isEmpty()) saveTrouble(result, next);
            else { toast(getString(R.string.link_done, folder.name)); next.run(); }
        });
        if (started) showProgress(getString(R.string.link_syncing), null, false, null, getString(R.string.link_title));
        else { toast(R.string.convert_busy); GameLink.releaseUnused(this, folder.tree); }
    }

    private void saveTrouble(org.wolfnative.sample.SaveLink.Result result, Runnable next) {
        List<String> text = new ArrayList<>();
        if (!result.unreadable.isEmpty()) text.add(getString(R.string.link_unreadable) + "\n" + String.join("\n", result.unreadable));
        if (!result.failed.isEmpty()) text.add(getString(R.string.link_later) + "\n" + String.join("\n", result.failed));
        sheet.show(org.wolfnative.sample.WebSheet.notice("warning", getString(R.string.link_title), String.join("\n\n", text), null, button("ok", getString(R.string.ok), "primary")),
            a -> { if (a.optBoolean("closed")) next.run(); });
    }

    /** Makes the saves of a linked game and its folder the same, then plays. A folder out of reach never stops the player. */
    private void syncThenPlay(File dir, org.wolfnative.sample.SafSaves folder, Runnable play) {
        Runnable slow = () -> { if (resumed && GameLink.busy(dir)) showProgress(getString(R.string.link_syncing), null, false, null, gameName(dir)); };
        boolean started = GameLink.start(dir, folder, PLAY_PATIENCE, link -> GameLink.sync(dir, link, java.util.Collections.emptyList()), (result, failure) -> {
            stage.removeCallbacks(slow);
            if (isFinishing() || isDestroyed()) return;
            hideProgress();
            if (!resumed) return; // the player went elsewhere meanwhile
            if (failure == null) {
                if (!result.failed.isEmpty()) toast(R.string.link_later);
                if (result.unreadable.isEmpty()) play.run();
                else { result.failed.clear(); saveTrouble(result, play); }
                return;
            }
            sheet.show(org.wolfnative.sample.WebSheet.notice("warning", getString(R.string.link_away), getString(R.string.link_away_text, folder.name), failure.getMessage(),
                    button("folder", getString(R.string.link_choose), "ghost"), button("play", getString(R.string.link_play), "primary")), a -> {
                if (!a.optBoolean("closed")) return;
                if ("folder".equals(a.optString("id"))) pickLink(dir, false);
                else if ("play".equals(a.optString("id"))) play.run();
            });
        });
        if (started) stage.postDelayed(slow, 700);
        else toast(R.string.convert_busy);
    }

    /** "Import again": from the folder when the game is linked. */
    private void importAgain(File dir) {
        if (org.wolfnative.sample.SafSaves.of(this, dir) == null) { askFolder(dir, getString(R.string.link_none)); return; }
        if (GameImport.busy() || GameLink.busy() || !GameConvert.startAgain(this, dir, convertListener)) { toast(R.string.convert_busy); return; }
        convertListener.converting(dir);
    }

    /** "Import again" has no folder to read. */
    private void askFolder(File dir, String why) {
        org.json.JSONObject ask = org.wolfnative.sample.WebSheet.notice("warning", why, getString(R.string.again_text), null,
            button("folder", getString(R.string.link_choose), "primary"), button("copy", getString(R.string.again_copy), "ghost"), button("cancel", getString(R.string.cancel), "ghost"));
        stacked(ask);
        sheet.show(ask, a -> {
            if (!a.optBoolean("closed")) return;
            if ("folder".equals(a.optString("id"))) pickLink(dir, true);
            else if ("copy".equals(a.optString("id"))) reconvert(dir, false);
        });
    }

    private String fileName(android.net.Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException ignored) { } // a provider without names
        return String.valueOf(uri.getLastPathSegment());
    }

    /** Saves the picked image as the game's picture (cover.jpg, cropped square, 512 px) and names it in wolfrium.json. */
    private void setCover(File dir, android.net.Uri uri) {
        new Thread(() -> {
            boolean ok = false;
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, o); }
                int side = Math.min(o.outWidth, o.outHeight), sample = 1;
                while (side / (sample * 2) >= 512) sample *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = sample;
                android.graphics.Bitmap bm;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bm = android.graphics.BitmapFactory.decodeStream(in, null, o); }
                if (bm != null) {
                    int s = Math.min(bm.getWidth(), bm.getHeight());
                    android.graphics.Bitmap square = android.graphics.Bitmap.createBitmap(bm, (bm.getWidth() - s) / 2, (bm.getHeight() - s) / 2, s, s);
                    if (s > 512) square = android.graphics.Bitmap.createScaledBitmap(square, 512, 512, true);
                    try (java.io.OutputStream out = new java.io.FileOutputStream(new File(dir, "cover.jpg"))) {
                        square.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out);
                    }
                    org.json.JSONObject info = GameFiles.readInfo(dir);
                    if (info != null) {
                        GameFiles.writeInfo(dir, info.put("cover", "cover.jpg"));
                        ok = true;
                    }
                }
            } catch (Exception e) { android.util.Log.e("Wolfrium", "Cover", e); }
            boolean done = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (done) showGames();
                else toast("es".equals(Locale.getDefault().getLanguage()) ? "No se pudo usar esa imagen" : "Couldn't use that image");
            });
        }, "WolfriumCover").start();
    }

    private void showProgress(String text) { showProgress(text, null, false, null); }

    // ---------------------------------------------------------------- plugins of a game (engine: PluginStore)

    /** The game's plugins: a switch and "Remove" for each, and "Install plugin". */
    private void showPlugins(File dir) {
        new Thread(() -> {
            List<org.wolfnative.sample.PluginStore.Installed> list = new org.wolfnative.sample.PluginStore(dir).list();
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) showPlugins(dir, list); });
        }, "WolfriumPlugins").start();
    }

    private void showPlugins(File dir, List<org.wolfnative.sample.PluginStore.Installed> list) {
        org.json.JSONObject[] sections = new org.json.JSONObject[list.size() + 1];
        sections[0] = org.wolfnative.sample.WebSheet.section(null,
            org.wolfnative.sample.WebSheet.item("install", "plus", getString(R.string.plugin_install), null),
            org.wolfnative.sample.WebSheet.note("note", getString(list.isEmpty() ? R.string.plugins_empty : R.string.plugins_note)));
        java.util.Map<String, String> names = new java.util.HashMap<>();
        for (int i = 0; i < list.size(); i++) {
            org.wolfnative.sample.PluginManifest m = list.get(i).manifest;
            names.put(m.id, m.name);
            org.json.JSONObject remove = org.wolfnative.sample.WebSheet.item("remove:" + m.id, "trash", getString(R.string.plugin_remove), null);
            try { remove.put("style", "danger"); } catch (org.json.JSONException ignored) {}
            sections[i + 1] = org.wolfnative.sample.WebSheet.section(null,
                org.wolfnative.sample.WebSheet.toggle("plugin:" + m.id, "plugin", m.name, m.detail(), list.get(i).enabled), remove);
        }
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("plugin", getString(R.string.plugins), null, false, sections);
        org.wolfnative.sample.WebSheet.image(menu, org.wolfnative.sample.WebSheet.gameImage(this, dir));
        sheet.show(menu, a -> {
            String id = a.optString("id");
            if (id.startsWith("plugin:")) {
                if (!new org.wolfnative.sample.PluginStore(dir).setEnabled(id.substring(7), a.optBoolean("value"))) toast(R.string.plugin_not_saved);
                return;
            }
            if (!a.optBoolean("closed")) return;
            if ("install".equals(id)) {
                pluginFor = dir;
                // Any type: many file providers do not report application/zip.
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                try { startActivityForResult(pick, PICK_PLUGIN); }
                catch (android.content.ActivityNotFoundException ex) { pluginFor = null; notice("error", getString(R.string.plugin_failed), ex.toString()); }
            } else if (id.startsWith("remove:")) {
                String plugin = id.substring(7);
                sheet.show(org.wolfnative.sample.WebSheet.notice("warning", getString(R.string.plugin_remove_ask, names.get(plugin)), getString(R.string.plugin_remove_text), null,
                        "cancel|" + getString(R.string.cancel) + "|ghost", "remove|" + getString(R.string.plugin_remove) + "|danger"), answer -> {
                    if (!answer.optBoolean("closed")) return;
                    new Thread(() -> {
                        if ("remove".equals(answer.optString("id"))) new org.wolfnative.sample.PluginStore(dir).remove(plugin);
                        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) showPlugins(dir); });
                    }, "WolfriumPlugins").start();
                });
            }
        });
    }

    private void installPlugin(File dir, android.net.Uri uri) {
        String text = getString(R.string.plugin_installing);
        showProgress(text, null, false, null, getString(R.string.plugins));
        new Thread(() -> {
            String error = null;
            org.wolfnative.sample.PluginStore.Result done = null;
            int[] shown = {0};
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.FileNotFoundException(uri.toString());
                done = new org.wolfnative.sample.PluginStore(dir).install(in, mb -> {
                    if (mb == shown[0]) return;
                    shown[0] = mb;
                    runOnUiThread(() -> { if (progressShown) sheet.progress(text + " " + mb + " MB"); });
                });
            } catch (org.wolfnative.sample.PluginException e) { android.util.Log.w("Wolfrium", "Plugin", e); error = e.getMessage(); }
            catch (Exception e) { android.util.Log.e("Wolfrium", "Plugin", e); error = e.getClass().getSimpleName() + ": " + e.getMessage(); }
            String failure = error;
            org.wolfnative.sample.PluginStore.Result result = done;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                hideProgress();
                if (failure != null) { notice("error", getString(R.string.plugin_failed), failure); return; }
                StringBuilder message = new StringBuilder(getString(R.string.plugin_installed, result.manifest.name));
                int plain = message.length();
                if (result.convertedFiles > 0) message.append("\n\n").append(getString(R.string.plugin_converted, result.convertedFiles));
                if (!result.ignoredConfig().isEmpty()) message.append("\n\n").append(getString(R.string.plugin_config, String.join(", ", result.ignoredConfig().subList(0, Math.min(10, result.ignoredConfig().size())))));
                if (result.ignoredRules() > 0) message.append("\n\n").append(getString(R.string.plugin_rules, result.ignoredRules()));
                sheet.show(org.wolfnative.sample.WebSheet.notice(message.length() > plain ? "warning" : "success", getString(R.string.plugins), message.toString(), null,
                        "ok|" + getString(R.string.ok) + "|primary"), a -> { if (a.optBoolean("closed")) showPlugins(dir); });
            });
        }, "WolfriumPlugins").start();
    }

    /**
     * The progress screen. With a picture (the game's cover, or Wolfrium's fox when `picture` is null) it is a BoardUI modal with
     * the picture, the game's name and a progress bar that fills when the work ends (revealProgress); without one, a spinner.
     */
    private void showProgress(String text, android.graphics.drawable.Drawable picture, boolean pictured, String name) {
        showProgress(text, picture, pictured, name, getString(R.string.importing));
    }
    private void showProgress(String text, android.graphics.drawable.Drawable picture, boolean pictured, String name, String title) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!progressShown) {
            progressShown = true;
            progressPicture = pictured;
            org.json.JSONObject spec = new org.json.JSONObject();
            try {
                spec.put("type", "progress").put("title", title).put("message", text).put("dismissible", false)
                    .put("okLabel", getString(R.string.ok));
                if (name != null) spec.put("name", name); // the game, when it is known before the work ends (reimport)
            } catch (Exception ignored) {}
            if (pictured) org.wolfnative.sample.WebSheet.image(spec, picture); // null: the fox
            sheet.show(spec, a -> {
                if (!a.optBoolean("closed")) return;
                progressShown = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                Runnable after = afterReveal;
                afterReveal = null;
                if (after != null) after.run();
            });
        } else if (!progressPicture) sheet.progress(text); // the import card only ever says «Convirtiendo datos…»
    }

    /** The work behind the progress screen succeeded: shows the finished picture; once the user leaves it, runs `after`. */
    private void revealProgress(String title, Runnable after) {
        if (!progressShown || !progressPicture) { hideProgress(); after.run(); return; }
        afterReveal = after;
        // The screen stays on «Importado» until the user taps it or presses back; then it answers and `after` runs.
        sheet.reveal(getString(R.string.ready), title);
    }

    private void hideProgress() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        afterReveal = null;
        if (progressShown) { progressShown = false; sheet.hide(); }
    }
    private boolean progressPicture;
    private Runnable afterReveal;

    private void chooseOrder(View button) {
        boolean es = "es".equals(Locale.getDefault().getLanguage());
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.dropdown(sheet.anchor(button), es ? "Ordenar por" : "Sort by", prefs.getString("sort", "played"),
                es ? "played|Jugados recientemente" : "played|Recently played",
                es ? "added|Añadidos recientemente" : "added|Recently added",
                es ? "name|Nombre (A–Z)" : "name|Name (A–Z)");
        sheet.show(menu, a -> {
            if (!a.optBoolean("closed")) return;
            String id = a.optString("id");
            if (id.startsWith("__") || id.equals(prefs.getString("sort", "played"))) return;
            prefs.edit().putString("sort", id).apply();
            showGames();
        });
    }

    /** Games copied into files/games/<folder>: wolfrium.json (name, format, screen) beside the engine's json/. */
    private void showImported(String filter) {
        File[] dirs = GameImport.gamesDir(this).listFiles(f -> f.isDirectory() && !f.getName().startsWith("."));
        if (dirs == null) return;
        android.content.SharedPreferences order = getSharedPreferences("library", MODE_PRIVATE);
        java.util.Map<File, org.json.JSONObject> infos = new java.util.HashMap<>();
        java.util.List<File> list = new java.util.ArrayList<>();
        for (File dir : dirs) {
            org.json.JSONObject read = GameFiles.readInfo(dir);
            if (read == null) continue;
            infos.put(dir, read);
            list.add(dir);
            // When the game came in: kept once, so later edits of wolfrium.json (cover, reimport) do not move it.
            if (!order.contains("added:" + dir.getName())) {
                long added = new File(dir, GameFiles.INFO).lastModified(); // 0 when it is missing
                order.edit().putLong("added:" + dir.getName(), added != 0 ? added : dir.lastModified()).apply();
            }
        }
        Comparator<File> byName = Comparator.comparing(d -> infos.get(d).optString("name", d.getName()), String.CASE_INSENSITIVE_ORDER);
        Comparator<File> byAdded = Comparator.comparingLong((File d) -> order.getLong("added:" + d.getName(), 0)).reversed();
        String how = order.getString("sort", "played");
        list.sort("name".equals(how) ? byName
                : "added".equals(how) ? byAdded.thenComparing(byName)
                : Comparator.comparingLong((File d) -> order.getLong("played:" + d.getName(), 0)).reversed().thenComparing(byAdded).thenComparing(byName));
        for (File dir : list) {
            org.json.JSONObject info = infos.get(dir);
            String name = info.optString("name", dir.getName());
            if (!name.toLowerCase(Locale.ROOT).contains(filter)) continue;
            imported++;
            String family = "wolf3".equals(info.optString("formatFamily")) ? "3" : "2";
            String first = getString(R.string.imported, family, info.optInt("screenWidth"), info.optInt("screenHeight"));
            String title = info.optString("title").trim();
            String second = title.isEmpty() || title.equals(name) ? "" : "  |  " + title;
            ImageView cover = new ImageView(this);
            cover.setImageResource(R.drawable.wolficon);
            cover.setTag("fox"); // no cover yet: Wolfrium's fox, whole and without a tile behind it
            // Optional cover: an image in the game folder named by wolfrium.json "cover".
            File coverFile = info.optString("cover").isEmpty() ? null : new File(dir, info.optString("cover"));
            if (coverFile != null && coverFile.isFile()) {
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(coverFile.getAbsolutePath());
                if (bm != null) { cover.setImageBitmap(bm); cover.setTag(null); }
            }
            org.json.JSONObject gameInfo = info;
            // wolfrium.json "status": "complete" once the game was played through on this engine without errors.
            boolean complete = "complete".equals(info.optString("status"));
            String badge = complete ? getString(R.string.status_complete) : getString(R.string.beta_engine, engineVersion());
            addRow(cover, name, first, second, badge, v -> selectEngine(dir, gameInfo), v -> {
                // The game's picture (or the fox) instead of the red cross, so it is clear which game goes.
                org.json.JSONObject ask = org.wolfnative.sample.WebSheet.notice("error", getString(R.string.delete_game, name), getString(R.string.delete_game_text), null,
                        "cancel|" + getString(R.string.cancel) + "|ghost", "delete|" + getString(R.string.delete) + "|danger");
                org.wolfnative.sample.WebSheet.image(ask, org.wolfnative.sample.WebSheet.gameImage(this, dir));
                sheet.show(ask, a -> {
                    if ("delete".equals(a.optString("id"))) deleteGame(dir);
                });
                return true;
            });
        }
    }

    private int imported;

    /** Takes the game and its settings out at once; its files are deleted in the background. */
    private void deleteGame(File dir) {
        if (GameConvert.busy(dir) || GameLink.busy(dir)) { toast(R.string.convert_busy); return; }
        org.wolfnative.sample.SafSaves folder = org.wolfnative.sample.SafSaves.of(this, dir);
        File doomed = GameFiles.retire(dir);
        String id = dir.getName(); // GameSettings.id: per-game keys are "game.<folder>."
        getSharedPreferences("library", MODE_PRIVATE).edit().remove("added:" + id).remove("played:" + id).apply();
        for (String file : new String[]{"display", "controls"}) {
            android.content.SharedPreferences prefs = getSharedPreferences(file, MODE_PRIVATE);
            android.content.SharedPreferences.Editor edit = prefs.edit();
            for (String key : prefs.getAll().keySet()) if (GameFiles.isGameKey(key, id)) edit.remove(key);
            edit.apply();
        }
        showGames();
        deleteRetired(doomed);
        if (folder != null) GameLink.releaseUnused(this, folder.tree);
    }

    private void deleteRetired(File... folders) {
        if (folders.length == 0) return;
        new Thread(() -> { for (File f : folders) org.wolfnative.sample.WolfImporter.delete(f); }, "wolfrium-delete").start();
    }

    private void selectEngine(File dir, org.json.JSONObject info) {
        boolean es = "es".equals(Locale.getDefault().getLanguage());
        String title = info.optString("title", dir.getName());
        org.wolfnative.sample.SafSaves folder = org.wolfnative.sample.SafSaves.of(this, info);
        // The page shows the name the library shows (Game.dat's title can be a credit line, e.g. "Translated by ...").
        org.json.JSONObject menu = org.wolfnative.sample.WebSheet.menu("play", info.optString("name", title), null, false,
            hasRetrom()
                ? org.wolfnative.sample.WebSheet.section(es ? "Elige el motor gráfico" : "Choose a game engine",
                    org.wolfnative.sample.WebSheet.item("native", "play", "Wolfrium", es ? "Nativo · Tus partidas" : "Native · Your saves"),
                    org.wolfnative.sample.WebSheet.item("retrom", "fast", "Retrom", es ? "Web · Más lento, sin partidas" : "Web · Slower, no saves"))
                : org.wolfnative.sample.WebSheet.section(null,
                    org.wolfnative.sample.WebSheet.item("native", "play", es ? "Jugar" : "Play", es ? "Tus partidas" : "Your saves")),
            org.wolfnative.sample.WebSheet.section(null,
                org.wolfnative.sample.WebSheet.item("plugins", "plugin", getString(R.string.plugins), null),
                org.wolfnative.sample.WebSheet.item("saves", "folder", getString(R.string.saves_import), getString(R.string.saves_import_detail)),
                org.wolfnative.sample.WebSheet.item("link", "folder", getString(R.string.link_title), folder == null ? getString(R.string.link_off) : folder.name),
                org.wolfnative.sample.WebSheet.item("reimport", "refresh", es ? "Reimportar" : "Import again", null),
                org.wolfnative.sample.WebSheet.item("cover", "photo", es ? "Cambiar foto" : "Change picture", null)));
        File log = org.wolfnative.sample.GameLog.of(dir);
        if (log.isFile() || org.wolfnative.sample.GameLog.checkOf(dir).isFile()) try {
            org.json.JSONArray sections = menu.getJSONArray("sections");
            sections.getJSONObject(sections.length() - 1).getJSONArray("items").put(org.wolfnative.sample.WebSheet.item("log", "code", getString(R.string.log_save), getString(R.string.log_save_detail)));
        } catch (org.json.JSONException ignored) { } // the page without it
        org.wolfnative.sample.WebSheet.image(menu, org.wolfnative.sample.WebSheet.gameImage(this, dir));
        sheet.show(menu, action -> {
            if (!action.optBoolean("closed")) return;
            String id = action.optString("id");
            if ("native".equals(id)) openImported(dir,info);
            else if ("retrom".equals(id)) openWeb(dir,title,id);
            else if ("reimport".equals(id)) importAgain(dir);
            else if ("link".equals(id)) showLink(dir);
            else if ("plugins".equals(id)) showPlugins(dir);
            else if ("saves".equals(id)) pickSaves(dir);
            else if ("log".equals(id)) {
                org.wolfnative.sample.GameLog.closings(this, log);
                saveLog(log, dir.getName());
            }
            else if ("cover".equals(id)) {
                coverFor = dir;
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
                try { startActivityForResult(pick, PICK_COVER); } catch (android.content.ActivityNotFoundException ex) { coverFor = null; }
            }
        });
    }

    /** The Retrom web engine is offered only when its files were packaged with the app. */
    private boolean hasRetrom() {
        try (java.io.InputStream ignored = getAssets().open("lab/wolf_bg.wasm")) { return true; }
        catch (java.io.IOException missing) { return false; }
    }

    private void openWeb(File dir, String title, String engine) {
        toast("Wolfrium · " + engine + "…");
        new Thread(() -> {
            try {
                String address = BrowserPlayer.start(getAssets(),dir,title,engine);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    try {
                        Intent web = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address));
                        try { startActivity(web.setPackage("com.android.chrome")); }
                        catch (android.content.ActivityNotFoundException missing) { startActivity(web.setPackage(null)); }
                    } catch (Exception ex) { notice("error",getString(R.string.open_failed),ex.toString()); }
                });
            } catch (Exception ex) {
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) notice("error",getString(R.string.open_failed),ex.toString()); });
            }
        },"WolfriumWebIndex").start();
    }

    /** Opens an imported game, converting it again first when it was converted by an older Wolfrium, with its folder's saves. */
    private void openImported(File dir, org.json.JSONObject info) {
        if (GameConvert.busy(dir) || GameLink.busy()) { toast(R.string.convert_busy); return; }
        Runnable play = () -> {
            Intent game = new Intent(this, org.wolfnative.sample.MainActivity.class).putExtra("gameDir", dir.getAbsolutePath());
            game.putExtra("libraryName", info.optString("name", dir.getName()));
            game.putExtra("playerVersion", info.optInt("playerVersion"));
            game.putExtra("opensAddresses", info.optBoolean("opensAddresses"));
            if (debugTrace) { game.putExtra("trace", true); debugTrace = false; }
            getSharedPreferences("library", MODE_PRIVATE).edit().putLong("played:" + dir.getName(), System.currentTimeMillis()).apply();
            try { startActivity(game); }
            catch (Exception ex) { toast(R.string.open_failed); }
        };
        if (info.optInt("converter", 1) >= org.wolfnative.sample.WolfImporter.CONVERTER_VERSION) {
            org.wolfnative.sample.SafSaves folder = org.wolfnative.sample.SafSaves.of(this, dir);
            if (folder == null) play.run(); else syncThenPlay(dir, folder, play);
            return;
        }
        reconvert(dir, true);
    }

    /** Converts an imported game's data again in the background (GameConvert); `play` opens it when done. */
    private void reconvert(File dir, boolean play) {
        if (GameImport.busy() || GameLink.busy() || !GameConvert.start(this, dir, play, convertListener)) { toast(R.string.convert_busy); return; }
        convertListener.converting(dir);
    }

    private String engineVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "?"; }
    }

    private void showGames() {
        games.removeAllViews();
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> matches = pm.queryIntentActivities(query, 0);
        ArrayList<ResolveInfo> wolf = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (ResolveInfo match : matches) {
            if (match.activityInfo == null) continue;
            String pkg = match.activityInfo.packageName;
            if (pkg != null && (pkg.equals("org.wolfnative.sample") || pkg.startsWith("org.wolfnative.sample.")) && seen.add(pkg)) wolf.add(match);
        }
        wolf.sort(Comparator.comparing(r -> r.loadLabel(pm).toString(), String.CASE_INSENSITIVE_ORDER));
        String filter = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        imported = 0;
        showImported(filter);
        int visible = imported;
        for (ResolveInfo match : wolf) {
            String name = match.loadLabel(pm).toString();
            if (!name.toLowerCase(Locale.ROOT).contains(filter)) continue;
            visible++;
            addGame(match, name, pm);
        }
        if (visible == 0) {
            TextView empty = text(getString(filter.isEmpty() ? R.string.empty : R.string.no_results), 14, MUTED, regular);
            empty.setPadding(0, dp(18), 0, 0);
            games.addView(empty);
        }
    }

    private void addGame(ResolveInfo match, String name, PackageManager pm) {
        String pkg = match.activityInfo.packageName;
        String version = "?";
        try { version = pm.getPackageInfo(pkg, 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) {}
        // Every installed game APK shows its own icon and version (no per-game covers bundled in the launcher).
        ImageView cover = new ImageView(this);
        cover.setImageDrawable(match.loadIcon(pm));
        String first = getString(R.string.installed_apk);
        String second = "  |  " + version;
        addRow(cover, name, first, second, getString(R.string.beta_engine, version), v -> {
            Intent game = new Intent(Intent.ACTION_MAIN);
            game.setClassName(pkg, match.activityInfo.name);
            game.addCategory(Intent.CATEGORY_LAUNCHER);
            try { startActivity(game); }
            catch (Exception ex) { toast(R.string.open_failed); }
        }, null);
    }

    private void addRow(ImageView cover, String name, String first, String second, String badgeText, View.OnClickListener open, View.OnLongClickListener longPress) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(6), 0, dp(18));
        row.setMinimumHeight(dp(104));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(getString(R.string.open_game, name));
        row.setOnClickListener(open);
        if (longPress != null) row.setOnLongClickListener(longPress);
        if ("fox".equals(cover.getTag())) cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        else {
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(pill(RAISED, 12));
            cover.setClipToOutline(true);
        }
        row.addView(cover, new LinearLayout.LayoutParams(dp(66), dp(66)));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        bodyLp.leftMargin = dp(20);
        row.addView(body, bodyLp);
        TextView heading = text(name, 19, INK, display);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.addView(heading);
        SpannableString details = new SpannableString(first + second);
        details.setSpan(new ForegroundColorSpan(ORANGE), 0, first.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView meta = text("", 11.5f, MUTED, regular);
        meta.setText(details);
        meta.setSingleLine(true);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(4);
        body.addView(meta, metaLp);
        boolean complete = badgeText.equals(getString(R.string.status_complete));
        TextView badge = text(badgeText, 10, complete ? Color.WHITE : INK2, semibold);
        badge.setPadding(dp(7), dp(3), dp(7), dp(3));
        badge.setBackground(pill(complete ? ORANGE : RAISED, 8));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.topMargin = dp(5);
        body.addView(badge, badgeLp);
        games.addView(row);
    }
}
