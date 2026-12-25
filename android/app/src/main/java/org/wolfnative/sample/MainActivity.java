package org.wolfnative.sample;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.*;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.*;
import android.widget.EditText;
import org.json.*;
import java.io.*;
import java.util.*;

/**
 * Native WOLF RPG player. Game data comes from converted JSON plus the original Data folder;
 * no game-specific logic lives here. Unknown commands stop with a diagnostic.
 */
public class MainActivity extends Activity implements Interpreter.Host, Memory.Live, TouchPad.Listener {
    private static String T(String es, String en) { return AppLanguage.tr(es, en); }
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(org.wolfnative.sample.AppLanguage.wrap(base));
    }

    static final String TAG = "WolfNative";
    /**
     * Commands per frame shared by every running event, as Game.exe counts them: 500000 in WOLF 2 (2.22 dispatcher
     * FUN_00450460 "499999 < counter", reset each frame by FUN_0044b650), 5000000 in WOLF 3 (3.69 FUN_009e6e60).
     * A 50000-iteration loop finishes inside one frame in Misao/Yukino.
     */
    int frameCommands;
    int commandBudget() { return "wolf3".equals(config.optString("formatFamily")) ? 5000000 : 500000; }
    /** Milliseconds per tile for move speeds 0..6 (3 = standard). */
    static final int[] SPEED_MS = {512, 384, 256, 192, 128, 96, 64};
    /** Milliseconds per animation pattern for frequencies 0..5 (3 = medium). */
    static final int HERO_SPEED = 3;
    static final long NO_CHIP = 4294967295L;

    // Static game data
    JSONArray maps, tilesets, systemTypes, commonEvents;
    // Triggers are fixed for the loaded project. Conditions are still sampled every frame.
    final JSONArray autorunEvents = new JSONArray(), parallelEvents = new JSONArray();
    JSONObject config, profile;
    final HashMap<Integer, JSONObject> commonById = new HashMap<>();
    final HashMap<String, Integer> commonByName = new HashMap<>();
    String userDb, changeableDb, systemDb;
    int TS = 16, SW = 320, SH = 240;
    String heroGraphic = "", baseHeroGraphic = "";
    /** Party members 2-6 (member 1 is the hero, heroGraphic); kept in order by 270, not drawn yet. */
    final ArrayList<String> followers = new ArrayList<>();

    // Runtime state
    Memory memory;
    JSONObject map;
    int mapId, mapW, mapH, layers;
    int[] tileData, tileFlags, tileTags;
    MapChips chips;
    WolfCompatibility compatibility;
    int tileBase = 32;
    final Actor hero = new Actor(-2);
    final LinkedHashMap<Integer, Actor> actors = new LinkedHashMap<>();
    Interpreter main;
    int mainCommon = -1, mainAutorun = -1;
    final LinkedHashMap<Integer, Interpreter> parallelMap = new LinkedHashMap<>(), parallelCommon = new LinkedHashMap<>();
    final HashSet<Integer> haltedMap = new HashSet<>(), haltedCommon = new HashSet<>();
    final ArrayDeque<Integer> reserved = new ArrayDeque<>();
    final Pictures pics = new Pictures(new Pictures.Env() {
        public Bitmap bitmap(String name) { return MainActivity.this.bitmap(name); }
        public void approximate(int code, String reason) { MainActivity.this.approximate(code, reason); }
        public WolfText.Env text() { return textEnv; }
        public Paint textPaint() { return ui.paint; }
        public int baseFont() { int f = memory.get(9000008, eventCtx(-1)); return f > 0 ? f : ui.font; }
        public int textPadding() { return config.optInt("textPadding", 0); }
        public int lineSpacing() { return config.optInt("lineSpacing", 3); }
        public String string(String raw, Memory m, Memory.Ctx c) { return pluginText == null ? m.expand(raw, c) : pluginText.show(raw, s -> m.expand(s, c)); }
        public int textSpeed() { return memory.get(9000011, eventCtx(-1)); }
        public int[] mouse() { return input.mouseSeen ? new int[]{input.mouseX, input.mouseY} : null; }
    });
    final LinkedHashMap<String, Integer> issues = new LinkedHashMap<>();
    long frameCount;
    final ScreenTone screenTone = new ScreenTone();
    float zoomFrom = 1, zoomTo = 1, zoomCx, zoomCy;
    long zoomStart, zoomEnd;
    /** 280: vertical (type 0) and horizontal (type 1) shakes run independently. */
    final WolfEffects.Shake shakeX = new WolfEffects.Shake(), shakeY = new WolfEffects.Shake();

    // Messages and choices drawn with the engine skin
    final WolfUi ui = new WolfUi();
    List<String> message;
    Interpreter messageOwner;
    String[] choiceItems;
    int choiceIndex;
    boolean choiceCancel;
    Interpreter choiceOwner;

    // Platform
    GameView game;
    TouchPad pad;
    boolean uiBlocked, paused, destroyed;
    /** fatal() stopped the game: no frame runs until restart(). */
    boolean stopped;
    boolean editingValues;
    /** Wolfrium's own screens (HTML/CSS, engine-assets/ui). */
    WebSheet sheet;
    /** Player settings (SharedPreferences "display"): speed 1/2/4, scale fit/integer/stretch, smooth filter, vibration. */
    android.content.SharedPreferences display;
    /** Per-game player settings and what applies them (see GameSettings). */
    GameSettings settings;
    GameSettingsMenu settingsMenu;
    SoundMix mix;
    final ScreenEffects effects = new ScreenEffects();
    /** The game's own fonts; fontChosen: the player's choice replaces them. */
    Typeface[] gameFonts;
    Typeface gameFace;
    boolean fontChosen;
    int speed = 1;
    int heldX, heldY, confirmLatch, cancelLatch, hardwareHeld, okHeldFrames;
    final Input input = new Input();
    long animationClock, traceAt, traceFrame;
    long logicNs, drawNs, mapNs, draws, commands;
    final FrameClock clock = new FrameClock();
    MediaPlayer music, ambience;
    /** Tracks being replaced or stopped, kept until their fade ends (140 "Fade Time"; see AudioFade). */
    MediaPlayer musicOld, ambienceOld;
    final AudioFade musicFade = new AudioFade(), ambienceFade = new AudioFade();
    final HashSet<Integer> soundStreams = new HashSet<>();
    String musicFile = "", ambienceFile = "";
    float musicPitch = 1, ambiencePitch = 1;
    AudioFocus audioFocus;
    int ambienceNumber = -1;
    int musicNumber = -1;
    SoundPool sounds;
    final HashMap<String, Integer> soundIds = new HashMap<>();
    final HashMap<Integer, float[]> pendingPlay = new HashMap<>();
    final HashSet<Integer> soundsReady = new HashSet<>();
    final AudioScheduler audioScheduler = new AudioScheduler();
    /**
     * Decoded images, bounded to half the heap: large games ship thousands of full-screen pictures, and a composite CG
     * shows many full-screen layers at once (Yukino: up to 26 layers of 1280x960, 4.9 MB each), which must not evict
     * one another every frame.
     */
    final android.util.LruCache<String, Bitmap> images = new android.util.LruCache<String, Bitmap>((int) Math.min(Integer.MAX_VALUE, Runtime.getRuntime().maxMemory() / 2)) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    final HashMap<String, String> assetPaths = new HashMap<>();
    /**
     * Game imported by Wolfrium ("gameDir" extra): Data/ holds the game files and json/ the converter output (with
     * json/fonts). Null: a per-game development APK, which packages both as assets.
     */
    File gameDir;
    /** Plugins of this game (gameDir/plugins), read once when it opens; overlay and pluginText are null when none is in use. */
    List<PluginStore.Installed> plugins = Collections.emptyList();
    PluginOverlay overlay;
    PluginText pluginText;
    final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());

    static final class Actor {
        final int id;
        JSONObject event, page;
        /** Precise position (0.5 tile units). */
        int x, y, direction = 2, routeIndex, forcedIndex, forcedFlags, opacity = 255, speed = -1, stepTime = 192;
        float oldX, oldY;
        boolean full;
        long movedAt, nextRoute;
        /** Position in movement units (MoveUnits); idle: frames standing since the last step. */
        int ux, uy, idle;
        boolean routeStopped, erased;
        final SpriteLayout.Walk walk = new SpriteLayout.Walk();
        final MoveUnits.Jump jump = new MoveUnits.Jump();
        int elevation(int tile) { return height + jump.lift(tile); }
        void resetMotion() { walk.reset(); jump.reset(); }
        /** A new or loaded game: nothing that a route or an effect changed on the hero or the party stays. */
        void resetGame() {
            resetMotion(); resetRouteState();
            forced = null; forcedCtx = null; forcedIndex = forcedFlags = 0; nextRoute = 0;
            opacity = 255; speed = -1; full = false;
            shakeTimes = shakeDuration = flashDuration = blinkKind = 0;
        }
        JSONArray forced;
        /** Context of the command that issued {@link #forced}: its variable arguments are read there (CSelf of a common). */
        Memory.Ctx forcedCtx;
        /** Changes made by route commands (route.ksy 0x1e-0x3a), cleared when the page changes. */
        int flagMask, flagBits, pattern = -1, height, moveFrequency = -1, animFrequency = -1;
        int shakeX, shakeY, shakeDuration, shakeTimes;
        long shakeStart;
        int[] flashRgb = {0, 0, 0}, blinkRgb = {0, 0, 0};
        int flashDuration, blinkKind, blinkInterval;
        long flashStart, blinkStart;
        String graphic;
        /** 173 fade: frames left / total (-1 none) and the opacity it started from. */
        int fadeLeft, fadeTotal = -1, fadeBase;
        Actor(int id) { this.id = id; }
        /** Behavior options (route.ksy behavior_options): 1 idle anim, 2 move anim, 4 fixed dir, 8 slip, 16 above, 32 square. */
        int flags() { int base = page == null ? (id == -2 ? 2 : 0) : page.optInt("flags"); return (base & ~flagMask) | flagBits; }
        void option(int bit, boolean on) { flagMask |= bit; if (on) flagBits |= bit; else flagBits &= ~bit; }
        void resetRouteState() { walk.reset(); flagMask = flagBits = height = 0; pattern = moveFrequency = animFrequency = -1; graphic = null; }
    }


    final android.view.Choreographer.FrameCallback tick = new android.view.Choreographer.FrameCallback() {
        public void doFrame(long frameTimeNanos) {
        if (paused || destroyed || stopped || game == null) return;
        if (editingValues) {
            clock.reset();
            android.view.Choreographer.getInstance().postFrameCallback(this);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now < haltUntil) { clock.reset(); android.view.Choreographer.getInstance().postFrameCallback(this); return; }
        animationClock = now;
        int frames = clock.advance(frameTimeNanos, fastForward ? 4 : speed);
        long beforeLogic = System.nanoTime();
        frameAt = now;
        for (int i = 0; i < frames && !stopped; i++) {
            if (i + 1 < frames) pics.skipTextPass(frameCount + 1);
            logicFrame();
            commands += frameCommands;
        }
        long logic = System.nanoTime() - beforeLogic;
        logicNs += logic;
        if (logic > 700_000_000L) log.step("SLOW " + logic / 1000000 + " ms for " + frames + " frames of events, " + frameCommands + " commands in the last" + (main == null ? "" : " · main: " + main.status()));
        // Debug builds always keep the 1 s state snapshot (cheap) so problems seen in play can be inspected over ADB.
        if (((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 || getIntent().getBooleanExtra("trace", false)) && now - traceAt >= 1000) writeTrace(now);
        // At 90/120 Hz some display callbacks have no new 60 Hz game state.
        // Touch and resize can still invalidate the view independently.
        if (frames > 0) game.invalidate();
        if (!paused && !destroyed && !stopped) android.view.Choreographer.getInstance().postFrameCallback(this);
    }};

    GameLog log = new GameLog(null);
    private FreezeWatch watch;
    /** The event running at this moment, for the log of a freeze. */
    private volatile Interpreter running;
    private volatile long frameAt;
    /** Events already reported for using up the commands of a frame, and drawing errors already reported. */
    private final java.util.HashSet<String> reported = new java.util.HashSet<>();

    /** From the watching thread: what the frozen main thread is doing. */
    private String frozenAt() {
        Interpreter in = running;
        String event;
        try { event = in == null ? "No event running\n" : in.report(false); } catch (RuntimeException e) { event = "Event " + in.name + " ? " + e + "\n"; } // it moved meanwhile
        return FreezeWatch.stack(android.os.Looper.getMainLooper().getThread()) + event + memoryUse();
    }

    private static String memoryUse() {
        Runtime r = Runtime.getRuntime();
        return "Memory: " + ((r.totalMemory() - r.freeMemory()) >> 20) + " of " + (r.maxMemory() >> 20) + " MB, native " + (android.os.Debug.getNativeHeapAllocatedSize() >> 20) + " MB";
    }

    /** How the game stands: a scene that waits for ever looks like a freeze to the player. */
    private void logState() {
        try {
            StringBuilder s = new StringBuilder("STATE frame ").append(frameCount).append(", last one ").append(frameAt == 0 ? -1 : SystemClock.uptimeMillis() - frameAt).append(" ms ago, map ").append(mapId)
                .append(stopped ? ", stopped" : "").append(uiBlocked ? ", waiting for a notice" : "").append(sheet != null && sheet.isShowing() ? ", sheet open" : "").append(message != null ? ", message open" : "").append(choiceItems != null ? ", choices open" : "")
                .append(transition.holds(frameCount) ? ", transition" : "").append(" · ").append(memoryUse());
            if (main != null) s.append("\n  main: ").append(main.status());
            for (Map<Integer, Interpreter> list : java.util.Arrays.asList(parallelCommon, parallelMap)) {
                int n = 0;
                for (Interpreter in : list.values()) if (!in.finished() && ++n <= 15) s.append("\n  parallel: ").append(in.status());
            }
            log.step(s.toString());
        } catch (RuntimeException e) { log.step("STATE ? " + e); }
    }

    private void drawingError(String what, Exception e) {
        Log.e(TAG, what, e);
        if (reported.size() < 50 && reported.add(what + e)) log.error(what, null, e);
    }

    final ArrayList<String> traceLines = new ArrayList<>();

    /** Opt-in state capture for reproducible device diagnostics, without changing game state. */
    void writeTrace(long now) {
        try {
            JSONArray list = new JSONArray();
            for (Actor a : actors.values()) list.put(new JSONObject().put("id", a.id).put("x", a.x).put("y", a.y)
                .put("opacity", a.opacity).put("graphic", graphicOf(a)).put("page", a.page != null).put("erased", a.erased)
                .put("routeIndex", a.forcedIndex).put("hasRoute", a.forced != null));
            JSONObject state = new JSONObject().put("map", mapId).put("frame", frameCount)
                .put("draws", draws).put("tracing", Interpreter.TRACE != null)
                .put("logicUs", logicNs/1000/Math.max(1,frameCount-traceFrame))
                .put("commands", commands/Math.max(1,frameCount-traceFrame))
                .put("drawUs", drawNs/1000/Math.max(1,draws)).put("mapUs", mapNs/1000/Math.max(1,draws))
                .put("logicFps", traceAt == 0 ? 0 : (frameCount - traceFrame) * 1000f / (now - traceAt))
                .put("cameraX", cameraX()).put("cameraY", cameraY()).put("scrollEnd", scrollEnd)
                .put("event", main == null ? "" : main.location()).put("actors", list)
                .put("hero", new JSONObject().put("x", hero.x / 2f).put("y", hero.y / 2f).put("direction", hero.direction).put("canMove", canPlayerMove())
                    .put("drawX", heroX()).put("drawY", heroY()).put("pattern", pose(hero)).put("walking", hero.walk.walking()))
                .put("parallel", parallelCommon.size() + parallelMap.size()).put("dialog", dialogOpen())
                .put("sys8", memory.get(9000008, eventCtx(-1))).put("sys15", memory.get(9000015, eventCtx(-1))).put("sys16", memory.get(9000016, eventCtx(-1)));
            java.nio.file.Files.write(new File(getExternalFilesDir(null), "debug-state.json").toPath(), state.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            synchronized (traceLines) {
                if (!traceLines.isEmpty()) {
                    java.nio.file.Files.write(new File(getExternalFilesDir(null), "trace.txt").toPath(), String.join(System.lineSeparator(), traceLines).concat(System.lineSeparator()).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                    traceLines.clear();
                }
            }
            traceAt = now; traceFrame = frameCount;
            draws = commands = logicNs = drawNs = mapNs = 0;
        } catch (Exception ex) { Log.w(TAG, "Trace", ex); }
    }

    // ---------------------------------------------------------------- setup

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Own light/dark themes: the phone's forced dark mode (Honor HwForceDarkManager) must not repaint our views;
        // it blanked Wolfrium's fox in the library while scrolling.
        if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().setForceDarkAllowed(false);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        audioFocus = new AudioFocus(this, this::pauseTracks, this::resumeTracks);
        String importedDir = getIntent().getStringExtra("gameDir");
        if (importedDir != null) gameDir = new File(importedDir);
        log = new GameLog(logFile());
        log.begin(this);
        log.about("FOLDER " + (gameDir == null ? getPackageName() : gameDir.getName())); // known even when the game cannot be read
        GameLog.watch(log);
        // Detailed command traces are expensive. Opt in for just this launch.
        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debuggable && getIntent().getBooleanExtra("trace", false))
            Interpreter.TRACE = line -> {
                if (GameCheck.THREAD.equals(Thread.currentThread().getName())) return; // its commands are not the game's
                synchronized (traceLines) { traceLines.add(frameCount + " " + line); }
            };
        else Interpreter.TRACE = null;
        // The converted JSON can be tens of MB (Aika Kenran: 34 MB of common events): it is read and parsed off the
        // main thread, or Android reports Wolfrium as not responding before the game starts.
        android.widget.TextView loading = new android.widget.TextView(this);
        loading.setText(T("Cargando…", "Loading…")); loading.setTextColor(Color.GRAY); loading.setGravity(android.view.Gravity.CENTER);
        loading.setBackgroundColor(Color.BLACK);
        setContentView(loading);
        new Thread(() -> {
            try {
                GameLog.exits(this, logFile());
                if (gameDir != null && state != null) SafSaves.reopened(getApplicationContext(), gameDir, log::step);
                if (gameDir != null) savePush = SavePush.of(getApplicationContext(), gameDir, log::step);
                loadData();
                runOnUiThread(() -> { try { if (!isFinishing() && !isDestroyed()) startGame(); } finally { loaded.countDown(); } });
            } catch (Throwable ex) {
                runOnUiThread(() -> { try { fatal(ex instanceof Exception ? (Exception) ex : new RuntimeException(T("Memoria insuficiente al cargar el juego", "Not enough memory to load the game"), ex)); } finally { loaded.countDown(); } });
            }
        }, "WolfriumLoad").start();
    }

    boolean manualFrames; // Instrumentation advances logicFrame() itself, including after async load.
    final java.util.concurrent.CountDownLatch loaded = new java.util.concurrent.CountDownLatch(1);
    /** Tests: wait (off the main thread) until the background load has started the game or failed. */
    static MainActivity awaitLoaded(MainActivity a) {
        try { a.loaded.await(120, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return a;
    }

    /** Converted data (JSON), player version and fonts: everything that does not need the main thread. */
    void loadData() throws Exception {
        settings = GameSettingsMenu.settings(this, gameDir);
            maps = new JSONArray(read("maps.json"));
        tilesets = new JSONArray(read("tilesets.json"));
        commonEvents = new JSONArray(read("common-events.json"));
        userDb = read("DataBase.json"); changeableDb = read("CDataBase.json"); systemDb = read("SysDataBase.json");
        systemTypes = new JSONObject(systemDb).getJSONArray("types");
        config = new JSONObject(read("game.json"));
        JSONArray inventory = new JSONArray(read("inventory.json"));
        {
            int build = getIntent().getIntExtra("playerVersion", 0);
            if (build == 0 && config.optInt("engineVersion") == 0) {
                try (InputStream in = getAssets().open("wolfrium/players.json");
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    copy(in,out);
                    build = PlayerVersion.measured(inventory,new JSONObject(out.toString("UTF-8")));
                }
            }
            boolean modern = "wolf3".equals(config.optString("formatFamily"));
            if (modern ? build >= 300 && build < 400 : build == 220 || build == 222)
                config.put("playerVersion", build);
        }
        loadPlugins();
        // The player's profile for this game, when it suits the format family: it wins over the measured one and any plugin's.
        int profileChoice = settings.number(GameSettings.PLAYER_VERSION);
        if (GameSettings.playerVersionFits(profileChoice, "wolf3".equals(config.optString("formatFamily")))) config.put("playerVersion", profileChoice);
        log.about("GAME " + config.optString("title") + " · " + config.optString("formatFamily") + " · engine " + config.optInt("engineVersion") + " · player " + config.optInt("playerVersion")
            + " · " + config.optInt("screenWidth") + "x" + config.optInt("screenHeight") + " · code page " + config.optInt("textCodePage"));
        compatibility = new WolfCompatibility(config);
        pics.compat = compatibility;
        profile = optionalJson("profile.json");
        TS = config.optInt("tileSize", 16); SW = config.optInt("screenWidth", 320); SH = config.optInt("screenHeight", 240);
        JSONArray speeds = config.optJSONArray("moveSpeeds");
        int[] pairs = speeds == null ? null : new int[speeds.length()];
        for (int i = 0; pairs != null && i < pairs.length; i++) pairs[i] = speeds.optInt(i);
        moveUnits = MoveUnits.table(pairs, TS);
        ui.setScreen(SH);
        halfStep = config.optInt("moveWidth", 0) == 0;
        heroSquare = config.optInt("heroHitbox", 1) == 1;
        ui.icons = n -> bitmap(String.format(Locale.ROOT, "BasicData/icon%03d.png", n));
        for (int i = 0; i < inventory.length(); i++) { String p = inventory.getJSONObject(i).getString("path"); assetPaths.put(p.toLowerCase(Locale.ROOT), p); }
        if (overlay != null) overlay.addTo(assetPaths);
        loadGameFonts();
        heroGraphic = config.optString("heroGraphic", "");
        if (heroGraphic.isEmpty()) heroGraphic = config.optString("previewHeroGraphic", "");
        if (heroGraphic.isEmpty()) heroGraphic = profile.optString("previewHeroGraphic", "");
        baseHeroGraphic = heroGraphic;
        for (int i = 0; i < commonEvents.length(); i++) {
            JSONObject ce = commonEvents.getJSONObject(i);
            commonById.put(ce.getInt("id"), ce);
            int trigger = ce.optInt("condition") & 15;
            if (trigger == 1) autorunEvents.put(ce);
            if (trigger == 2 || trigger == 3) parallelEvents.put(ce);
            // Duplicate names: the PC player calls the last one (President Yukino has two "Pmessage"; Game.exe uses the later).
            commonByName.put(ce.optString("name"), ce.getInt("id"));
        }
    }

    /** Enabled plugins: their settings go over game.json's, the one with the highest priority last. */
    void loadPlugins() {
        if (gameDir == null) return;
        plugins = new PluginStore(gameDir).list();
        ArrayList<PluginManifest> used = new ArrayList<>();
        ArrayList<File> folders = new ArrayList<>();
        for (PluginStore.Installed p : plugins) if (p.enabled) { used.add(p.manifest); folders.add(p.folder); }
        if (used.isEmpty()) return;
        for (int i = used.size() - 1; i >= 0; i--) used.get(i).apply(config);
        overlay = PluginOverlay.of(folders);
        for (PluginStore.Installed p : plugins) if (p.enabled) log.about("PLUGIN " + p.folder.getName());
        pluginText = PluginText.of(used, this::record);
    }

    /** Views, sound and the first frame, on the main thread once loadData is done. */
    void startGame() {
        try {
            loadSkin();
            display = getSharedPreferences("display", MODE_PRIVATE);
            speed = settings.number(GameSettings.SPEED);
            settingsMenu = new GameSettingsMenu(this, settings);
            mix = new SoundMix(settings);
            effects.configure(settings);
            game = new GameView();
            applyText();
            android.content.SharedPreferences controls = getSharedPreferences("controls", MODE_PRIVATE);
            pad = new TouchPad(this, getResources().getDisplayMetrics().density, new TouchPad.Store() {
                public String get(String key, String fallback) { return controls.getString(key, fallback); }
                public void put(String key, String value) { controls.edit().putString(key, value).apply(); }
            });
            pad.setKeys(WolfKeys.used(commonEvents, maps)); // buttons for the letter/number keys this game reads
            pad.setGame(PadButtons.gameId(gameDir == null ? null : gameDir.getName(), getPackageName()));
            try { pad.setTypeface(Typeface.createFromAsset(getAssets(), "wolfrium/Inter-SemiBold.ttf")); } catch (RuntimeException ignored) {} // Wolfrium's font (the game's own text keeps its fonts)
            android.widget.FrameLayout stage = new android.widget.FrameLayout(this);
            stage.addView(game, new android.widget.FrameLayout.LayoutParams(-1, -1));
            setContentView(stage);
            sheet = new WebSheet(this, stage);
            sheet.setOnHide(this::immersive);
            sheet.setOnShow(this::releaseInputs);
            immersive();
            sounds = new SoundPool.Builder().setMaxStreams(8).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build()).build();
            sounds.setOnLoadCompleteListener((pool, id, result) -> {
                if (result != 0) return;
                soundsReady.add(id);
                float[] p = pendingPlay.remove(id);
                if (p != null) soundStreams.add(mix.play(pool, id, p[0], p[1]));
            });
            restart();
            // onResume ran while loading (game was null): start the frame loop now.
            if (!paused && !manualFrames) { android.view.Choreographer.getInstance().removeFrameCallback(tick); android.view.Choreographer.getInstance().postFrameCallback(tick); }
            if (getIntent().getBooleanExtra("validate", false)) handler.post(this::runValidation);
            else if (!stopped) startCheck(true);
        } catch (Exception ex) { fatal(ex); }
    }

    @SuppressWarnings("deprecation")
    void immersive() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /** SysDataBase type 10: 0 pause icon (+frame count), 1 window skin, 2 cursor skin; type 12: text colours. */
    void loadSkin() throws Exception {
        JSONArray skin = rows(10);
        if (skin.length() > 0) { ui.pause = bitmap(skin.getJSONArray(0).optString(0)); ui.pauseFrames = Math.max(1, skin.getJSONArray(0).optInt(1, 1)); }
        if (skin.length() > 1) ui.window = bitmap(skin.getJSONArray(1).optString(0));
        if (skin.length() > 2) ui.cursor = bitmap(skin.getJSONArray(2).optString(0));
        JSONArray colors = rows(12);
        ui.colors = new int[colors.length()];
        for (int i = 0; i < colors.length(); i++) { JSONArray c = colors.getJSONArray(i); ui.colors[i] = Color.rgb(c.optInt(0), c.optInt(1), c.optInt(2)); }
        if (ui.colors.length == 0) ui.colors = new int[]{Color.WHITE};
    }

    JSONObject optionalJson(String name) { try { return new JSONObject(read(name)); } catch (Exception e) { return new JSONObject(); } }
    void copy(InputStream in, OutputStream out) throws IOException { byte[] buffer = new byte[16384]; int n; while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n); }
    /** Map i of maps.json; a "split" entry (WolfConverter) is read from maps/<file>.json. */
    JSONObject mapAt(int i) throws Exception {
        JSONObject entry = maps.getJSONObject(i);
        return entry.optBoolean("split") ? new JSONObject(read("maps/" + entry.getString("file") + ".json")) : entry;
    }
    String read(String name) throws Exception { try (InputStream in = open(name); ByteArrayOutputStream out = new ByteArrayOutputStream()) { copy(in, out); return out.toString("UTF-8"); } }
    /** A packaged file: "Data/..." is a game file, anything else converter output (JSON, fonts/). */
    InputStream open(String path) throws IOException {
        if (gameDir == null) return getAssets().open(path);
        return new java.io.BufferedInputStream(new java.io.FileInputStream(local(path)), 65536);
    }
    File local(String path) {
        File plugin = overlay == null ? null : overlay.file(path);
        if (plugin != null) return plugin;
        return path.startsWith("Data/") ? new File(gameDir, path) : new File(new File(gameDir, "json"), path);
    }
    /** Packaged path for a game-relative file; Windows games reference files with inconsistent case. */
    String asset(String file) { return asset(file, assetPaths, ansi1252()); }

    static String asset(String file, Map<String, String> assetPaths, boolean ansi1252) {
        String path = "Data/" + file.replace('\\', '/');
        String found = assetPaths.get(path.toLowerCase(Locale.ROOT));
        if (found != null) return found;
        // Code page 1252 games (game.json textCodePage): Game.exe matches archive names by their bytes, and the archive
        // names were decoded as cp932 (extraction). The same bytes read as cp932 give the extracted name.
        // Bytes first, separators after: a 0x5C trail byte of a cp932 character reads as '\' in code page 1252.
        String archiveName = ansi1252 ? cp932Bytes("Data/" + file) : null;
        if (archiveName != null) { found = assetPaths.get(archiveName.replace('\\', '/').toLowerCase(Locale.ROOT)); if (found != null) return found; }
        return path;
    }

    boolean ansi1252() { return config != null && config.optInt("textCodePage") == 1252; }

    /** A 1252-decoded game string as the cp932 text with the same bytes (null when not a 1252 game or nothing changes). */
    String cp932Name(String text) { return ansi1252() ? cp932Bytes(text) : null; }

    private static String cp932Bytes(String text) {
        byte[] bytes = WolfConverter.encode1252(text);
        if (bytes == null) return null;
        String name = new String(bytes, WolfConverter.CP932);
        return name.equals(text) ? null : name;
    }

    /** The game's own text files: Shift-JIS for WOLF 2 (code page 1252 for 1252 games), UTF-8 for WOLF 3. */
    String decodeGameText(byte[] bytes) { return ansi1252() ? WolfConverter.decode1252(bytes) : new String(bytes, gameCharset()); }
    byte[] encodeGameText(String text) {
        byte[] b = ansi1252() ? WolfConverter.encode1252(text) : null;
        return b != null ? b : text.getBytes(gameCharset());
    }
    final HashSet<String> missingImages = new HashSet<>();

    /** Image from the game's Data; files the game references but does not ship are remembered and reported once. */
    Bitmap bitmap(String name) {
        if (name == null || name.isEmpty() || name.startsWith("<") || missingImages.contains(name)) return null;
        Bitmap cached = images.get(name);
        if (cached != null) return cached;
        // Only a file that is absent or not an image is remembered as missing. Running out of memory is temporary:
        // the cache is emptied and the decode retried once; if it still fails the image is retried on a later frame
        // instead of disappearing for the rest of the session.
        for (int attempt = 0; attempt < 2; attempt++) {
            String plain = name.replace('\\', '/');
            boolean saved = plain.regionMatches(true, 0, "../Save/", 0, 8); // Pro screenshots: "../Save/x.png" (manual)
            try (InputStream in = saved ? new java.io.FileInputStream(saveFile(plain.substring(3))) : open(asset(name))) {
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inScaled = false;
                Bitmap b = BitmapFactory.decodeStream(in, null, o);
                if (b == null) { missingImages.add(name); record(T("Imagen no decodificable: ", "Image could not be decoded: ") + name); return null; }
                images.put(name, b);
                return b;
            } catch (OutOfMemoryError oom) {
                images.evictAll();
                record(T("Memoria insuficiente al cargar imagen: ", "Not enough memory to load image: ") + name);
            } catch (Exception e) {
                missingImages.add(name);
                record(T("Imagen no disponible: ", "Image not available: ") + name);
                return null;
            }
        }
        return null;
    }
    boolean msGothicMessages;
    void loadGameFonts() {
        JSONArray names = config.optJSONArray("fonts");
        String baseName = names == null ? "" : GameFonts.key(names.optString(0, ""));
        msGothicMessages = ("msgothic".equals(baseName) || "msゴシック".equals(baseName))
                && !(SW == 320 && SH == 240);
        new GameFonts(getAssets(), this::record).resolve(gameDir, assetPaths.values(),
            new File(getFilesDir(), "fonts"), names, ui.fonts, overlay);
        if (ui.fonts[0] != null) ui.paint.setTypeface(ui.fonts[0]);
        gameFonts = ui.fonts.clone();
        gameFace = ui.paint.getTypeface();
    }

    /** The player's font over the game's, and new layouts for the text on screen (size, spacing, shadow). */
    void applyText() {
        Typeface font = GameFonts.choice(getAssets(), new File(getFilesDir(), "fonts"), settings.text(GameSettings.FONT));
        fontChosen = font != null;
        for (int i = 0; i < ui.fonts.length; i++) ui.fonts[i] = fontChosen ? font : gameFonts[i];
        ui.paint.setTypeface(fontChosen ? font : gameFace);
        pics.invalidateText();
        if (msgLayout != null) msgLayout = layoutMessage();
        if (game != null) game.invalidate();
    }

    /** A setting changed in the options sheet: everything that can follow at once does. */
    void applySettings() {
        speed = settings.number(GameSettings.SPEED);
        effects.configure(settings);
        applyText();
        game.applyFilter();
        game.relayout();
        mix.apply(music, musicOld, ambience, ambienceOld, sounds, soundStreams);
    }

    File cached(String file) throws IOException {
        if (gameDir != null) { File direct = local(asset(file)); if (!direct.isFile()) throw new java.io.FileNotFoundException(file); return direct; } // already a file
        File dir = new File(getCacheDir(), "audio"); dir.mkdirs();
        File target = new File(dir, file.replace('\\', '/').replace('/', '_'));
        if (!target.exists()) try (InputStream in = getAssets().open(asset(file)); OutputStream out = new FileOutputStream(target)) { copy(in, out); }
        return target;
    }
    void fatal(Exception e) {
        Log.e(TAG, "Runtime", e);
        if (stopped) return; // the first error is the one to report
        log.error("Read error", main == null || main.finished() ? null : "Foreground event at the time:\n" + main.report(), e);
        stopped = true;
        handler.removeCallbacksAndMessages(null); // a restart or load already asked for would run the game under the notice
        if (sheet == null) { new AlertDialog.Builder(this).setTitle(T("Error de lectura", "Read error")).setMessage(e.toString()).setPositiveButton(T("Cerrar", "Close"), (d, w) -> finish()).setNeutralButton(logLabel(), (d, w) -> { saveLog(); finish(); }).show(); return; }
        fatalNotice(e);
    }

    private void fatalNotice(Exception e) {
        sheet.show(WebSheet.notice("error", T("Error de lectura", "Read error"), T("Wolfrium no pudo leer un archivo de este juego. Volver a importarlo suele resolverlo.", "Wolfrium could not read a file of this game. Importing it again usually fixes it."),
            e.toString(), "log|" + logLabel() + "|ghost", T("close|Cerrar el juego|primary", "close|Close the game|primary")), a -> {
            if ("log".equals(a.optString("id"))) { fatalNotice(e); saveLog(); } else finish();
        });
    }

    private static String logLabel() { return T("Guardar registro", "Save log"); }
    private File logFile() { return gameDir == null ? new File(getFilesDir(), "log.txt") : GameLog.of(gameDir); }
    /** The compatibility warnings go along: they may explain what the player saw. */
    private void saveLog() {
        logState();
        log.finish(issues);
        android.widget.Toast.makeText(this, GameLog.share(this, logFile(), gameDir == null ? getPackageName() : gameDir.getName()), android.widget.Toast.LENGTH_LONG).show();
    }
    JSONArray rows(int type) throws Exception { return systemTypes.getJSONObject(type).getJSONArray("rows"); }

    /** New game state: variables, databases and the start position from Game.dat/SysDataBase. */
    void restart() {
        try {
            handler.removeCallbacksAndMessages(null);
            if (stopped) { stopped = false; startLoop(); }
            scheduler.reset(true);
            releaseInputs(); // a toggled button would act on the title screen
            input.reset();
            memory = new Memory(oldEngine());
            memory.live = this;
            memory.db[0] = new Memory.Database(new JSONObject(userDb));
            memory.db[1] = new Memory.Database(new JSONObject(changeableDb), true);
            memory.db[2] = new Memory.Database(new JSONObject(systemDb));
            Memory.Database.linkCounts(memory.db[0], memory.db[1], memory.db[2]);
            // Engine start values of system variables the game may leave untouched, read from the WOLF player's
            // debug window (Yukino never sets 15/16; its key config shows the defaults): direction-key repeat
            // 16 frames then every 5; key config Confirm/Cancel/Sub = keyboard 144/145/146 (Z/X/C), pad 301/302/303.
            for (int[] d : SYSTEM_DEFAULTS) memory.set(9000000 + d[0], d[1], eventCtx(-1));
            initializeWolf2Dialog();
            setChoiceMargins();
            main = null; mainCommon = mainAutorun = -1;
            parallelCommon.clear(); parallelMap.clear(); haltedCommon.clear(); haltedMap.clear(); reserved.clear();
            pics.clear(); message = null; msgLayout = null; messageOwner = null; choiceItems = null; choiceOwner = null; uiBlocked = false;
            pics.openingFrame = frameCount + 1;
            zoomFrom = zoomTo = 1;
            shakeX.reset(); shakeY.reset(); moveDuringEvents = false;
            screenTone.reset();
            transition.init("wolf3".equals(config.optString("formatFamily")));
            frozenScreen = transitionMask = transitionGraphicSet = null; stillScene = null; haltUntil = 0;
            stopAllSound();
            scrollFromX = scrollFromY = scrollToX = scrollToY = 0; scrollLocked = false;
            heroGraphic = baseHeroGraphic; followers.clear(); savedParty.clear();
            playStart = SystemClock.uptimeMillis();
            ui.setScreen(SH);
            hero.resetGame(); for (Actor m : party) m.resetGame();
            hero.x = config.optInt("startX", 0) * 2; hero.y = config.optInt("startY", 0) * 2; hero.direction = 2;
            gatherParty(); partyFlag3 = false; partyFlag9 = true; followerOpacity = 255;
            hero.full = !halfStep;
            loadMap(config.optInt("startMap", 0));
        } catch (Exception e) { fatal(e); }
    }

    /** Entry of maps.json for a map list path such as "MapData/Town.mps"; -1 when there is none. */
    static int mapIndex(JSONArray maps, String path) throws JSONException {
        String file = path.substring(path.lastIndexOf('/') + 1);
        for (int i = 0; i < maps.length(); i++) if (maps.getJSONObject(i).getString("file").equalsIgnoreCase(file)) return i;
        return -1;
    }

    void loadMap(int id) throws Exception {
        JSONArray setting = rows(0).getJSONArray(id);
        String path = setting.getString(0).replace('\\', '/'), file = path.substring(path.lastIndexOf('/') + 1);
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("MAP " + id + " " + file);
        log.step("MAP " + id + " " + file + " · hero " + hero.x + "," + hero.y);
        JSONObject found = null;
        int index = mapIndex(maps, path);
        if (index < 0) throw new IllegalStateException(T("Mapa no convertido: ", "Map not converted: ") + file);
        found = maps.getJSONObject(index).has("error") ? maps.getJSONObject(index) : mapAt(index);
        if (found.has("error")) throw new IllegalStateException(T("El archivo de mapa " + file + " del juego está dañado: ", "The game's map file " + file + " is damaged: ") + found.getString("error"));
        map = found; mapId = id;
        mapW = map.getInt("width"); mapH = map.getInt("height"); layers = map.getInt("layerCount");
        JSONArray raw = map.getJSONArray("tiles");
        if (map.optBoolean("tilesAbsent")) { tileData = new int[mapW * mapH * layers]; java.util.Arrays.fill(tileData, 100000); } // map without chips: all cells empty
        else { tileData = new int[raw.length()]; for (int i = 0; i < raw.length(); i++) tileData[i] = raw.getInt(i); }
        useTileset(map.getInt("tileset"));
        hero.oldX = hero.x; hero.oldY = hero.y; hero.movedAt = 0; hero.resetMotion();
        actors.clear(); parallelMap.clear(); haltedMap.clear();
        JSONArray events = map.getJSONArray("events");
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.getJSONObject(i);
            Actor a = new Actor(e.getInt("id"));
            a.event = e; a.x = e.getInt("x") * 2; a.y = e.getInt("y") * 2; a.oldX = a.x; a.oldY = a.y; a.full = !halfStep;
            actors.put(a.id, a);
        }
        refreshPages();
        mapAudio(setting);
        loadPanorama(id);
        game.invalidate();
    }

    // Map panorama ("遠景"): System DB type 0 field 4 selects type 13 entry N (image, X/Y speed, linked to the map).
    Bitmap panorama;
    boolean panoramaLinked;
    final Paint panoramaPaint = new Paint();

    /** Read when the map loads (whether the player re-reads a changed System DB later is not measured). */
    void loadPanorama(int id) {
        panorama = null; panoramaPaint.setShader(null);
        Memory.Database sys = memory.db[2];
        Object n = sys == null ? null : sys.get(0, id, 4);
        if (!(n instanceof Number) || ((Number) n).intValue() < 0) return; // -3 (file name in field 7) is not measured
        int entry = ((Number) n).intValue();
        Object file = sys.get(13, entry, 0), link = sys.get(13, entry, 3), sx = sys.get(13, entry, 1), sy = sys.get(13, entry, 2);
        if (!(file instanceof String) || ((String) file).isEmpty()) return;
        panorama = bitmap(((String) file).replace('\\', '/'));
        if (panorama == null) return;
        panoramaLinked = link instanceof Number && ((Number) link).intValue() != 0;
        if ((sx instanceof Number && ((Number) sx).intValue() != 0) || (sy instanceof Number && ((Number) sy).intValue() != 0))
            approximate(150, T("Velocidad de fondo de mapa sin medir: se dibuja quieto", "Map background speed not measured: drawn still"));
        panoramaPaint.setShader(new BitmapShader(panorama, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
    }

    // ---------------------------------------------------------------- pages and scheduling

    Memory.Ctx eventCtx(int eventId) { return new Memory.Ctx(mapId, eventId, -1); }

    /** Highest page whose enabled conditions hold. Condition byte: high nibble operator, low nibble enabled. */
    JSONObject activePage(JSONObject event) throws Exception {
        JSONArray pages = event.getJSONArray("pages");
        Memory.Ctx ctx = eventCtx(event.getInt("id"));
        for (int j = pages.length() - 1; j >= 0; j--) {
            JSONObject p = pages.getJSONObject(j);
            JSONArray conds = p.getJSONArray("conditions"), vars = p.getJSONArray("conditionVariables"), values = p.getJSONArray("conditionValues");
            boolean active = true;
            for (int k = 0; k < 4 && active; k++) {
                int cond = conds.getInt(k);
                if ((cond & 15) == 0) continue;
                // In a page condition 1000000+n is THIS event's self variable n (measured in Misao's Game.exe,
                // setting event 0's variable left the page on, setting the event's own turned it
                // off). In commands the same number is event 0's variable. Misao's council-room door (event 1, "1000000
                // == 0") never opened while it read the president's variable.
                int variable = vars.getInt(k);
                if (variable >= 1000000 && variable < 1000010) variable = 1100000 + (variable - 1000000);
                active = Memory.compare(memory.get(variable, ctx), memory.get(values.getInt(k), ctx), cond >> 4);
            }
            if (active) return p;
        }
        return null;
    }

    void refreshPages() throws Exception {
        for (Actor a : actors.values()) {
            JSONObject p = activePage(a.event);
            if (p != a.page) {
                a.page = p; a.routeIndex = 0; a.routeStopped = false; a.resetRouteState();
                if (p != null) { a.direction = p.getInt("direction"); a.opacity = p.optInt("opacity", 255); }
            }
        }
    }

    final EventScheduler scheduler = new EventScheduler();

    boolean dialogOpen() { return message != null || choiceItems != null || uiBlocked; }

    void logicFrame() {
        if (pad != null) pad.frame();
        frameCount++;
        if (transition.running) {
            transition.advance(frameCount);
            if (!transition.running) frozenScreen = transitionMask = null;
        }
        frameCommands = 0;
        // Characters first advance toward their target, then a character that stands may start its next step (2.22
        // FUN_004474a0: FUN_00443270, then the route), so a step started now moves from the next frame on.
        advanceActors();
        if (canPlayerMove() && (heldX != 0 || heldY != 0)) move(heldX, heldY);
        updateActors(frameCount);
        shakeX.step(); shakeY.step();
        fadeErasing();
        pics.update(frameCount);
        if (!dryRun) fadeAudio();
        if (!dryRun) for (AudioScheduler.Cue cue : audioScheduler.ready(frameCount)) {
            if (cue.file == null) stopSound(2);
            else playSound(cue.file, cue.volume, cue.pitch);
        }
        if (confirmLatch > 0) confirmLatch--;
        if (cancelLatch > 0) cancelLatch--;
        input.held = hardwareHeld | (pad != null && pad.confirmHeld() ? Input.OK : 0) | (pad != null && pad.cancelHeld() ? Input.CANCEL : 0) | (pad != null && pad.subHeld() ? Input.SUB : 0)
            | (heldY > 0 ? Input.DOWN : 0) | (heldX < 0 ? Input.LEFT : 0) | (heldX > 0 ? Input.RIGHT : 0) | (heldY < 0 ? Input.UP : 0);
        // Holding Confirm fast-forwards: after ~0.4 s it also holds the Sub-Key, which base systems use as message
        // skip (manual, System Strings 26/27; Yukino's Pmessage reads Sub = 12), and advances Show Message itself.
        okHeldFrames = (input.held & Input.OK) != 0 ? okHeldFrames + 1 : 0;
        // Sub pulses (2 frames on, 2 off) instead of being held: base systems ignore a key already down before the text
        // appeared (Yukino CE183 "文章表示前から入力してたら受け付けない"), so each message needs a fresh press.
        // Confirm reads as released meanwhile: message routines wait for its release before the next text (Yukino
        // Pmessage lines 86-108), and choices made with Confirm are not picked by accident.
        if (okHeldFrames >= 24) { input.held &= ~Input.OK; if ((okHeldFrames / 2) % 2 == 0) input.held |= Input.SUB; }
        input.frame(frameCount);
        if ((input.now & ~input.before & Input.OK) != 0) pics.confirmText(frameCount);
        if (message != null && okHeldFrames >= 24 && okHeldFrames % 3 == 0) advanceMessage();
        typeMessage(false);
        try { refreshPages(); } catch (Exception e) { fatal(e); return; }
        scheduler.step(parallelMap, this::runParallelMap, this::runMainPhase, parallelCommon, this::runParallelCommon);
    }

    void runMainPhase() {
        if (main != null) main.frame();
        if (main != null) { runInterpreter(main); if (main != null && main.finished()) { main = null; mainCommon = mainAutorun = -1; } }
        if (main == null && !dialogOpen()) startAutorun();
    }

    void startAutorun() {
        try {
            // Pages are chosen from the variables as they are NOW: the event that just ended may have changed them in
            // this same frame (Misao's classroom intro, event 33, ends with V8 = 1, which hands over to event 0; with the
            // pages from the start of the frame it was started again, so the intro repeated forever).
            refreshPages();
            Integer reservedId = reserved.poll();
            if (reservedId != null && commonById.containsKey(reservedId)) { startCommon(reservedId, false); return; }
            // Map autorun events come before autorun common events (with both eligible
            // the common one starts only after the map event erased itself).
            for (Actor a : actors.values()) {
                if (a.erased || a.page == null || a.page.getInt("trigger") != 1 || haltedMap.contains(a.id)) continue;
                startEvent(a, true);
                return;
            }
            for (int i = 0; i < autorunEvents.length(); i++) {
                JSONObject ce = autorunEvents.getJSONObject(i);
                int id = ce.getInt("id");
                if ((ce.optInt("condition") & 15) == 1 && !haltedCommon.contains(id) && EventScheduler.active(ce, memory, mapId)) { startCommon(id, true); return; }
            }
        } catch (Exception e) { fatal(e); }
    }

    void startCommon(int id, boolean autorun) {
        JSONObject ce = commonById.get(id);
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("START común " + id + " " + ce.optString("name") + (autorun ? " (autoejecución)" : " (reservado)"));
        log.step("START common " + id + " " + ce.optString("name") + (autorun ? " (autorun)" : ""));
        try {
            main = new Interpreter(this, T("Común ", "Common ") + id + " " + ce.optString("name"), false, ce.getJSONArray("commands"), new Memory.Ctx(mapId, -1, id));
            mainCommon = autorun ? id : -1; mainAutorun = -1;
            runInterpreter(main);
        } catch (Exception e) { fatal(e); }
    }

    void startEvent(Actor a, boolean autorun) throws Exception {
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("START evento " + a.id + " " + a.event.optString("name") + (autorun ? " (autoejecución)" : ""));
        log.step("START event " + a.id + " " + a.event.optString("name") + (autorun ? " (autorun)" : ""));
        main = new Interpreter(this, map.getString("file") + " / " + a.event.optString("name") + " (" + a.id + ")", false, a.page.getJSONArray("commands"), eventCtx(a.id));
        mainCommon = -1; mainAutorun = autorun ? a.id : -1;
        runInterpreter(main);
        if (main != null && main.finished()) { main = null; mainAutorun = -1; }
    }

    void runParallelCommon() {
        try {
            EventScheduler.parallelCommons(this, memory, mapId, parallelEvents, parallelCommon, haltedCommon, this::runInterpreter);
        } catch (Exception e) { fatal(e); }
    }

    void runParallelMap() {
        try {
            for (Actor a : new ArrayList<>(actors.values())) {
                if (a.erased || a.page == null || a.page.getInt("trigger") != 2 || haltedMap.contains(a.id)) { parallelMap.remove(a.id); continue; }
                Interpreter in = parallelMap.get(a.id);
                if (in == null) {
                    in = new Interpreter(this, map.getString("file") + T(" / paralelo ", " / parallel ") + a.event.optString("name") + " (" + a.id + ")", true, a.page.getJSONArray("commands"), eventCtx(a.id));
                    parallelMap.put(a.id, in);
                }
                runInterpreter(in);
                if (actors.get(a.id) != a) return; // it changed the map: the other events of this list are gone
                if (in.finished()) parallelMap.remove(a.id);
            }
        } catch (Exception e) { fatal(e); }
    }

    void runInterpreter(Interpreter in) {
        int left = commandBudget() - frameCommands;
        if (left <= 0) return;
        // While a transition set with "Wait" runs, no event runs (2.22 FUN_0044ef40: running && wait flag -> return).
        if (transition.holds(frameCount)) return;
        running = in;
        try {
            int ran = in.run(left);
            frameCommands += ran;
            // The event that runs the shared counter past the limit waits 5 frames and the counter restarts at 0
            // (2.22 FUN_0044ef40: "if (500000 < counter) { counter = 0; ...; wait = 5; }"). Measured: 100000 loop
            // iterations take 5 frames, 200000 take 10.
            if (ran >= left && !in.finished()) {
                if (reported.size() < 50 && reported.add(in.name)) {
                    log.error("Long loop: " + ran + " commands in one frame", in.report() + "Input: basic " + input.now + ", keys " + input.keys() + ", mouse " + input.readMouse(0x70) + "\n" + in.listing(), null);
                    in.followPath();
                }
                in.waitFrames = 5; frameCommands = 0;
            }
            String path = in.takePath();
            if (path != null) log.error("Commands run after the long loop", path, null);
        }
        catch (Interpreter.Unsupported u) { failed(in, u.code, u.getMessage(), u); }
        catch (Exception e) { Log.e(TAG, "Interpreter", e); failed(in, -1, e.toString(), e); }
        finally { running = null; }
    }

    void failed(Interpreter in, int code, String reason, Exception e) {
        String detail = in.location() + T(" · comando ", " · command ") + code + "\n" + reason;
        record(T("Detenido: comando ", "Stopped: command ") + code + " · " + reason);
        Log.w(TAG, detail);
        log.error((in.background ? "Parallel event" : "Event") + " stopped: command " + code + " · " + reason, in.report(), e);
        if (in.background) {
            for (Map.Entry<Integer, Interpreter> p : parallelCommon.entrySet()) if (p.getValue() == in) haltedCommon.add(p.getKey());
            for (Map.Entry<Integer, Interpreter> p : parallelMap.entrySet()) if (p.getValue() == in) haltedMap.add(p.getKey());
            in.abort();
            return;
        }
        in.blocked = true; uiBlocked = true;
        stoppedNotice(in, detail);
    }

    private void stoppedNotice(Interpreter in, String detail) {
        sheet.show(WebSheet.notice("error", T("Evento detenido", "Event stopped"),
                T("Wolfrium no pudo ejecutar esta instrucción. Si omites el evento, podrías perder parte de la escena o impedir que avance la partida.",
                  "Wolfrium could not run this instruction. Skipping the event may lose part of the scene or stop the game from progressing."),
                detail, "log|" + logLabel() + "|ghost", T("title|Volver al título|ghost", "title|Back to title|ghost"), T("skip|Continuar sin este evento|primary", "skip|Continue without this event|primary")), a -> {
            if ("log".equals(a.optString("id"))) { uiBlocked = true; stoppedNotice(in, detail); saveLog(); return; }
            uiBlocked = false;
            if ("skip".equals(a.optString("id"))) {
                if (mainCommon >= 0) haltedCommon.add(mainCommon);
                if (mainAutorun >= 0) haltedMap.add(mainAutorun);
                if (main == in) { main = null; mainCommon = mainAutorun = -1; }
            } else restart();
            immersive();
        });
    }

    void record(String issue) { if (issues.merge(issue, 1, Integer::sum) == 1) { Log.i(TAG, issue); if (!dryRun) log.step("WARNING " + issue); } }

    // ---------------------------------------------------------------- Interpreter.Host

    @Override public Memory memory() { return memory; }
    @Override public JSONObject commonEvent(int id) { return commonById.get(id); }
    @Override public int commonEventCount() { return commonEvents == null ? 0 : commonEvents.length(); }
    /**
     * Call by name: exact name first; otherwise a unique event whose name ends with it (games call
     * "ﾃﾞﾊﾞｺﾓ★X" events as "X", which the PC player accepts).
     */
    android.speech.tts.TextToSpeech speech;

    /** WOLF 3.6 Set String special codes. MS_VOICE_PLAY (Windows SAPI voice) is spoken with Android text-to-speech. */
    @Override public String specialCode(String code) throws Interpreter.Unsupported {
        // Manual "文字列操作の隠しコード" (04ev_string_specialcode): a missing "<<" or ">>" is returned as an error string.
        if (!code.startsWith("<<")) return "<<Error>> Missing \"<<\"";
        if (code.indexOf(">>") < 0) return "<<Error>> Missing \">>\"";
        java.util.regex.Matcher m = specialParts(code);
        String name = m.group(1), params = m.group(2), text = m.group(3);
        switch (name) {
            case "GET_FILE_EXIST": return gameFileExists(text, false) ? "1" : "0";
            case "GET_DIRECTORY_EXIST": return gameFileExists(text, true) ? "1" : "0";
            case "GET_FILENAME_FROM_PICTURE": {
                Pictures.Pic p = pics.map.get(leadingInt(text));
                return p == null ? "<<NotFound>>" : p.source;
            }
            case "GET_IMAGE_SIZE": {
                Bitmap b = bitmap(text);
                return b == null ? "<<NotFound>>" : b.getWidth() + "\r\n" + b.getHeight();
            }
            case "GET_IMAGE_ARGB_X": {
                // <<GET_IMAGE_ARGB_X=x/Y=y>>file: "opacity(newline)R(newline)G(newline)B".
                java.util.regex.Matcher xy = java.util.regex.Pattern.compile("=(-?\\d+)/Y=(-?\\d+)").matcher(params);
                if (!xy.find()) return "<<Error>> Missing Y";
                Bitmap b = bitmap(text);
                if (b == null) return "<<NotFound>>";
                int x = Integer.parseInt(xy.group(1)), y = Integer.parseInt(xy.group(2));
                if (x < 0 || y < 0 || x >= b.getWidth() || y >= b.getHeight())
                    return "<<X_Y_Over>> maxX=" + (b.getWidth() - 1) + " maxY=" + (b.getHeight() - 1);
                int c = b.getPixel(x, y);
                return Color.alpha(c) + "\r\n" + Color.red(c) + "\r\n" + Color.green(c) + "\r\n" + Color.blue(c);
            }
            case "GET_MAPEVENT_ID_FROM_NAME": {
                int found = -1; // several with the name: the largest ID (manual)
                for (Actor a : actors.values()) if (a != hero && a.event != null && text.equals(a.event.optString("name"))) found = Math.max(found, a.id);
                return String.valueOf(found);
            }
            case "GET_MAPEVENT_NAME_FROM_ID": {
                Actor a = actors.get(leadingInt(text));
                return a == null || a.event == null ? "<<NotFound>>" : a.event.optString("name");
            }
            case "GET_MAPEV_FILENAME": {
                Actor a = actors.get(leadingInt(text));
                return a == null ? "<<NotFound>>" : graphicOf(a);
            }
            case "GET_COMMONEVENT_NAME_FROM_ID": {
                JSONObject ce = commonById.get(leadingInt(text));
                return ce == null ? "<<NotFound>>" : ce.optString("name");
            }
            case "GET_STRING_WIDTH_COUNT": return String.valueOf(textWidth(text));
            case "CUT_STRING_WIDTH_COUNT": {
                int limit = leadingInt(params.replaceFirst("^=", "")), w = 0, i = 0;
                StringBuilder out = new StringBuilder();
                while (i < text.length()) {
                    int cp = text.codePointAt(i), n = Character.charCount(cp);
                    int cw = cp == '\r' || cp == '\n' ? 0 : charWidth(cp);
                    if (w + cw > limit) break;
                    w += cw; out.appendCodePoint(cp); i += n;
                }
                return out.toString();
            }
            case "GET_STRING_BYTE_COUNT": return String.valueOf(encodeGameText(text).length);
            case "CUT_STRING_": {
                // <<CUT_STRING_a_b>>: bytes a to b; a cut inside a character extends to its end (manual).
                String[] ab = params.split("_");
                if (ab.length < 2) return "<<Error>> Missing number";
                int from = leadingInt(ab[0]), to = leadingInt(ab[1]);
                StringBuilder out = new StringBuilder();
                for (int i = 0, at = 0; i < text.length() && at < to; ) {
                    int cp = text.codePointAt(i), n = Character.charCount(cp);
                    if (at >= from) out.appendCodePoint(cp);
                    at += encodeGameText(text.substring(i, i + n)).length; i += n;
                }
                return out.toString();
            }
            case "CUT_LINE_STRING_": {
                String[] ab = params.split("_");
                if (ab.length < 2) return "<<Error>> Missing number";
                String[] lines = text.split("\r?\n", -1);
                int from = Math.max(0, leadingInt(ab[0])), to = Math.min(lines.length - 1, leadingInt(ab[1]));
                if (from > to) return "";
                return String.join("\r\n", java.util.Arrays.asList(lines).subList(from, to + 1));
            }
            case "GET_COMMONEVENT_ID_FROM_NAME": return String.valueOf(commonEventId(text));
            case "MS_VOICE_PLAY": {
                if (dryRun) return null;
                float speed = 1, volume = 1; Locale locale = Locale.getDefault();
                for (String p : params.split("/")) {
                    String[] kv = p.split("=", 2);
                    if (kv.length < 2) continue;
                    try {
                        if (kv[0].equals("SPEED")) speed = Float.parseFloat(kv[1]);
                        else if (kv[0].equals("VOL")) volume = Integer.parseInt(kv[1]) / 100f;
                    } catch (NumberFormatException ignored) {}
                    if (kv[0].equals("VOICE")) locale = kv[1].contains("Japanese") ? Locale.JAPANESE : kv[1].contains("English") ? Locale.US : locale;
                }
                final float rate = speed, vol = volume; final Locale lang = locale;
                Runnable say = () -> {
                    speech.setLanguage(lang); speech.setSpeechRate(rate);
                    Bundle b = new Bundle(); b.putFloat(android.speech.tts.TextToSpeech.Engine.KEY_PARAM_VOLUME, vol);
                    speech.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, b, "wolf");
                };
                if (speech == null) speech = new android.speech.tts.TextToSpeech(this, status -> { if (status == android.speech.tts.TextToSpeech.SUCCESS) say.run(); });
                else say.run();
                return null;
            }
            default: throw unknownSpecialCode(name); // in SPECIAL_CODES without a case here
        }
    }

    static final Set<String> SPECIAL_CODES = new HashSet<>(Arrays.asList("GET_FILE_EXIST", "GET_DIRECTORY_EXIST",
            "GET_FILENAME_FROM_PICTURE", "GET_IMAGE_SIZE", "GET_IMAGE_ARGB_X", "GET_MAPEVENT_ID_FROM_NAME", "GET_MAPEVENT_NAME_FROM_ID",
            "GET_MAPEV_FILENAME", "GET_COMMONEVENT_NAME_FROM_ID", "GET_STRING_WIDTH_COUNT", "CUT_STRING_WIDTH_COUNT", "GET_STRING_BYTE_COUNT",
            "CUT_STRING_", "CUT_LINE_STRING_", "GET_COMMONEVENT_ID_FROM_NAME", "MS_VOICE_PLAY"));

    static Interpreter.Unsupported unknownSpecialCode(String name) {
        return new Interpreter.Unsupported(122, T("Código especial ", "Special code ") + name);
    }

    /**
     * Name, parameters and text of a special code; null when "<<" or ">>" is missing (the game gets an error text).
     * Throws for one Wolfrium does not run (also used by GameCheck).
     */
    static java.util.regex.Matcher specialParts(String code) throws Interpreter.Unsupported {
        if (!code.startsWith("<<") || code.indexOf(">>") < 0) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?s)<<([A-Z_]+)([^>]*)>>(.*)").matcher(code);
        if (!m.matches()) throw new Interpreter.Unsupported(122, T("Código especial no reconocido", "Special code not recognised"));
        if (!SPECIAL_CODES.contains(m.group(1))) throw unknownSpecialCode(m.group(1));
        return m;
    }

    static String wildcard(String glob) {
        StringBuilder b = new StringBuilder();
        for (char c : glob.toCharArray()) b.append(c == '*' ? "[^/]*" : c == '?' ? "[^/]" : java.util.regex.Pattern.quote(String.valueOf(c)));
        return b.toString();
    }
    static int leadingInt(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(-?\\d+)").matcher(s);
        try { return m.find() ? Integer.parseInt(m.group(1)) : 0; } catch (NumberFormatException e) { return 0; }
    }
    /** Width of the manual's special codes: half-width 1, full-width 2. */
    static int charWidth(int cp) { return cp < 0x80 || (cp >= 0xFF61 && cp <= 0xFF9F) ? 1 : 2; }
    /** GET_STRING_WIDTH_COUNT: newlines and special characters do not count; "\\\\" counts 1. */
    static int textWidth(String text) {
        String plain = text.replace("\\\\", "\u0001").replaceAll("\\\\[A-Za-z_]+(\\[[^\\]]*\\])?", "").replaceAll("[\r\n]", "");
        int w = 0;
        for (int i = 0; i < plain.length(); ) { int cp = plain.codePointAt(i); w += cp == 1 ? 1 : charWidth(cp); i += Character.charCount(cp); }
        return w;
    }

    /**
     * GET_FILE_EXIST / GET_DIRECTORY_EXIST: the path is relative to the game folder ("Data/...", "Save/..."), case
     * ignored as on Windows; "?" and "*" are wildcards; a trailing "/" or "\\" gives 0. A folder counts as a file
     * for GET_FILE_EXIST; GET_DIRECTORY_EXIST accepts folders only.
     */
    boolean gameFileExists(String raw, boolean directoryOnly) {
        String path = raw.replace('\\', '/');
        if (path.isEmpty() || path.endsWith("/") || path.contains("..")) return false;
        boolean wild = path.contains("*") || path.contains("?");
        if (path.regionMatches(true, 0, "Data/", 0, 5)) {
            String key = path.toLowerCase(Locale.ROOT), rx = wild ? wildcard(key) : null;
            for (String p : assetPaths.keySet()) {
                // Folders: every parent of a packaged file.
                for (int cut = p.indexOf('/'); cut > 0; cut = p.indexOf('/', cut + 1)) {
                    String dir = p.substring(0, cut);
                    if (wild ? dir.matches(rx) : dir.equals(key)) return true;
                }
                if (!directoryOnly && (wild ? p.matches(rx) : p.equals(key))) return true;
            }
            return false;
        }
        File base = path.regionMatches(true, 0, "Save/", 0, 5) ? saveFile(path) : gameDir == null ? null : new File(new File(gameDir, "root"), path);
        if (base == null) return false;
        if (!wild) return directoryOnly ? base.isDirectory() : base.exists();
        File parent = base.getParentFile();
        String[] names = parent == null ? null : parent.list();
        String leaf = wildcard(path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT));
        if (names != null) for (String n : names) if (n.toLowerCase(Locale.ROOT).matches(leaf) && (!directoryOnly || new File(parent, n).isDirectory())) return true;
        return false;
    }

    @Override public int commonEventId(String name) {
        Integer exact = commonByName.get(name);
        if (exact != null) return exact;
        int found = commonId(commonByName, name);
        if (found >= 0) { approximate(300, T("Llamada por nombre por sufijo: ", "Call by name matched by its ending: ") + name); commonByName.put(name, found); }
        return found;
    }
    /** The exact name, otherwise the only event whose name ends with it; -1 when none (also used by GameCheck). */
    static int commonId(Map<String, Integer> byName, String name) {
        Integer exact = byName.get(name);
        if (exact != null) return exact;
        int found = -1;
        for (Map.Entry<String, Integer> e : byName.entrySet())
            if (!name.isEmpty() && e.getKey().endsWith(name)) { if (found >= 0) return -1; found = e.getValue(); }
        return found;
    }
    @Override public JSONArray mapEventPage(int eventId, int page) {
        if (dryRun) return new JSONArray();
        Actor a = actors.get(eventId);
        if (a == null) return null;
        // A negative page runs the page active now (Game.exe 2.22 FUN_0045d6b0).
        if (page < 0) return a.page == null ? null : a.page.optJSONArray("commands");
        JSONArray pages = a.event.optJSONArray("pages");
        return pages == null || page < 0 || page >= pages.length() ? null : pages.optJSONObject(page).optJSONArray("commands");
    }

    /**
     * Show Message as the WOLF player does it (manual: Show Message, System Variables 0-12, System Strings 25-27):
     * the engine only types the text; windows and faces belong to the game's base system. "@N" on the first line
     * sets system variable 0 (face number). Text goes at system variables 1/2 (top-left; -1 = default), typed at
     * system variable 9 characters per second after system variable 10 frames.
     */
    @Override public boolean message(Interpreter in, String text) {
        if (dryRun) return true;
        if (dialogOpen()) return false;
        if (pluginText != null) {
            Interpreter.Frame f = in.stack.peek();
            text = pluginText.show(f.cmds.optJSONObject(f.pc - 1).optJSONArray("strings").optString(0, ""), s -> memory.expand(s, f.ctx));
        }
        Memory.Ctx ctx = eventCtx(-1);
        java.util.regex.Matcher m = WolfText.FACE.matcher(text);
        if (m.find()) { memory.set(9000000, Integer.parseInt(m.group(1)), ctx); text = text.substring(m.end()); }
        text = memory.getS(9900026, ctx) + text + memory.getS(9900027, ctx);
        lastMessage = text;
        messageOwner = in;
        // Official Sys1/2: coordinates are captured when Show Message starts; only -1 is default.
        msgX = memory.get(9000001, ctx); msgY = memory.get(9000002, ctx);
        msgFont = memory.get(9000008, ctx) > 0 ? memory.get(9000008, ctx) : ui.font;
        msgText = text;
        msgLayout = layoutMessage();
        msgStep = msgShown = 0; msgBudget = 0; msgInstant = msgPaused = msgClose = false;
        msgSpeed = memory.get(9000009, ctx);
        msgWait = Math.max(0, memory.get(9000010, ctx));
        message = Collections.singletonList(text);
        game.announceForAccessibility(WolfUi.plain(text));
        return true;
    }

    /**
     * Show Message line spacing in game pixels. Measured in Misao's Game.exe (Game.dat
     * spacing 0/6/14 -> 20/26/34 window px with a 10 px font): a 320x240 game is shown in a 640x480 window where the
     * font is doubled but the Game.dat spacing is added in window pixels, i.e. half of it in game pixels.
     */
    float messageLineSpacing() {
        int spacing = config.optInt("lineSpacing", 3);
        return SW == 320 && SH == 240 ? spacing / 2f : spacing;
    }

    /** The message's layout; the same steps whatever the text settings, so typing continues where it was. */
    WolfText.Layout layoutMessage() {
        WolfText.Layout layout = WolfText.layout(msgText, ui.paint, textEnv, msgFont,
            config.optInt("textPadding", 0), messageLineSpacing(), 0);
        layout.msGothicMessage = msGothicMessages && !fontChosen;
        return layout;
    }

    String msgText;
    int msgFont;
    WolfText.Layout msgLayout;
    int msgStep, msgShown, msgSpeed, msgWait, msgX, msgY;
    float msgBudget;
    boolean msgInstant, msgPaused, msgClose;
    String lastMessage = "";

    final WolfText.Env textEnv = new WolfText.Env() {
        public int color(int i) { return ui.colors[Math.max(0, Math.min(ui.colors.length - 1, i))]; }
        public Bitmap icon(int n) { return ui.icons == null ? null : ui.icons.apply(n); }
        public Bitmap image(String path) { return bitmap(path); }
        public Typeface font(int n) { return n >= 1 && n <= 3 ? ui.fonts[n] : null; }
        public float textScale() { return settings.number(GameSettings.TEXT_SIZE) / 100f; }
        public int letterSpacing() { return settings.number(GameSettings.LETTER_SPACING); }
        public int lineAdjust() { return settings.number(GameSettings.LINE_SPACING); }
        public int textShadow() { String s = settings.text(GameSettings.TEXT_SHADOW); return "on".equals(s) ? 1 : "off".equals(s) ? -1 : 0; }
    };

    boolean msgDone() { return msgLayout == null || msgStep >= msgLayout.steps.size(); }

    /** Types the message by one logic frame. reveal: show everything up to the next \! (Confirm while typing). */
    void typeMessage(boolean reveal) {
        if (message == null || msgLayout == null || msgPaused) return;
        if (!reveal && msgWait > 0) { msgWait--; return; }
        if (!reveal) msgBudget += msgSpeed <= 0 ? Float.MAX_VALUE : msgSpeed / 60f;
        List<WolfText.Step> steps = msgLayout.steps;
        while (msgStep < steps.size()) {
            WolfText.Step s = steps.get(msgStep);
            switch (s.kind) {
                case WolfText.GLYPH:
                    if (!reveal && !msgInstant) { if (msgBudget < 1) return; msgBudget -= 1; }
                    msgShown++; msgStep++; break;
                case WolfText.PAUSE: msgStep++; msgPaused = true; return;
                case WolfText.WAIT: msgStep++; if (!reveal) { msgWait = s.value; return; } break;
                case WolfText.CLOSE: msgStep++; msgClose = true; break;
                case WolfText.INSTANT_ON: msgStep++; msgInstant = true; break;
                case WolfText.INSTANT_OFF: msgStep++; msgInstant = false; break;
                default: msgStep++; msgSpeed = s.value; break;
            }
        }
        if (msgClose) advanceMessage();
    }

    @Override public void closeMessage() {
        if (dryRun || message == null) return;
        message = null; msgLayout = null;
        Interpreter owner = messageOwner; messageOwner = null;
        if (owner != null) owner.resume();
        game.invalidate();
    }

    /** Current tileset of the map: the map's own one, or the one chosen by 241. */
    int tilesetId;

    /** Properties, tags and chip tables of a tileset over the current cells (map load, 241). */
    void useTileset(int id) throws Exception {
        JSONObject ts = tilesets.getJSONObject(id);
        tilesetId = id;
        JSONArray flags = ts.getJSONArray("passability");
        tileFlags = new int[flags.length()]; for (int i = 0; i < flags.length(); i++) tileFlags[i] = flags.getInt(i);
        tileBase = ts.optInt("autoCount", 31) + 1;
        JSONArray tags = ts.optJSONArray("tags");
        tileTags = new int[tags == null ? 0 : tags.length()]; for (int i = 0; i < tileTags.length; i++) tileTags[i] = tags.getInt(i);
        chips = new MapChips(tileData, tileFlags, tileTags, tileBase, mapW, mapH, layers, compatibility);
    }

    /**
     * 241 Switch Tileset (2.22 FUN_004603c0): a number from 0 to the last tileset replaces the map's tileset and its
     * property tables (240 changes are dropped); the map cells stay. Other numbers do nothing.
     */
    @Override public void switchTileset(int id) throws Exception {
        if (dryRun || map == null || id < 0 || id >= tilesets.length()) return;
        useTileset(id);
        game.invalidate();
    }

    /** Property bits: 1/2/4/8 no down/left/right/up, 0x10 above hero, 0x40 half translucent, 0x80 counter, 0x200 lower layer. */
    @Override public void chipSettings(int raw, int chip, int options) {
        if (!dryRun) chips.configure(raw, chip, options);
    }

    /** Confirm on a message: resume a \! pause, finish typing, or close it. */
    void advanceMessage() {
        if (message == null) return;
        if (msgPaused) { msgPaused = false; game.invalidate(); return; }
        if (!msgDone() && !msgClose) { typeMessage(true); game.invalidate(); if (message == null || !msgDone()) return; if (!msgClose) return; }
        message = null; msgLayout = null;
        Interpreter owner = messageOwner; messageOwner = null; if (owner != null) { owner.resume(); runInterpreter(owner); }
        game.invalidate();
    }

    @Override public boolean choices(Interpreter in, String[] options, boolean cancelable, int defaultIndex) {
        if (dryRun) return true;
        if (dialogOpen()) return false;
        if (pluginText != null) {
            Interpreter.Frame f = in.stack.peek();
            JSONObject command = f.cmds.optJSONObject(f.pc - 1);
            JSONArray strings = command.optJSONArray("strings");
            String[] raw = new String[Math.min(command.optJSONArray("args").optInt(0) & 15, strings.length())];
            for (int i = 0; i < raw.length; i++) raw[i] = strings.optString(i, "");
            options = pluginText.choices(raw, options, s -> memory.expand(s, f.ctx));
        }
        int gap = config.optInt("choiceSpacing", 5);
        ui.setFont(memory.get(9000008, eventCtx(-1)), choiceLayout3() ? choiceSpacing3()
                : compatibility.classicChoices ? gap : gap - 2);
        choiceItems = options; choiceOwner = in; choiceCancel = cancelable;
        choiceIndex = defaultIndex >= 0 && defaultIndex < options.length ? defaultIndex : 0;
        game.announceForAccessibility(WolfUi.plain(options[choiceIndex]));
        return true;
    }

    /**
     * 104 "Force-close choices" (2.22 FUN_00452a10 sets a flag that the choice window, FUN_004c35c0, reads on its next
     * frame): with the forced-close branch (flags 0x400) the choice ends in 402 [102]; without it, it ends on the row
     * under the cursor. Showing a new choice clears the flag (FUN_00450200), so a 104 with no choice up does nothing.
     */
    @Override public void forceCloseChoice() {
        if (dryRun || choiceItems == null || choiceOwner == null) return;
        // No sound: the forced path closes without FUN_004c3c50 (the decide/cancel sounds of the other paths).
        if ((choiceOwner.choiceKeys & 0x400) != 0) { chooseSpecial(Interpreter.CHOICE_FORCED); return; }
        Interpreter owner = choiceOwner;
        choiceItems = null; choiceOwner = null;
        owner.choose(choiceIndex); runInterpreter(owner);
    }

    /** Left/right key or forced-close branch of the choice being shown (402 [100/101/102]). */
    void chooseSpecial(int value) {
        Interpreter owner = choiceOwner;
        choiceItems = null; choiceOwner = null;
        if (owner != null) { owner.chooseSpecial(value); runInterpreter(owner); }
    }

    void choose(int index) {
        Interpreter owner = choiceOwner;
        choiceItems = null; choiceOwner = null;
        systemSound(index < 0 ? 2 : 0);
        if (owner != null) { owner.choose(index); runInterpreter(owner); }
    }

    static final int CHOICE_LEFT = 16, CHOICE_RIGHT = 22, CHOICE_TOP = 8, CHOICE_BOTTOM = 9;

    /**
     * WOLF 3 choice window (behaviour version 2.30 and up; 3.69 FUN_00968240/FUN_009684a0/FUN_00968d60, measured with
     * in the original players 3.06, 3.248, 3.271, 3.396, 3.651, 3.69 and 3.717): the text box is
     * the widest option by (n-1) x line + font, its left edge Sys3 - width/2 and its top Sys4 + Sys27; the frame adds
     * Sys26 left and right and Sys27 above and below. Below 2.30 the player keeps the WOLF 2 layout (Sys26/27 read -999,
     * Succubus Life on 3.175).
     */
    boolean choiceLayout3() {
        return "wolf3".equals(config.optString("formatFamily")) && config.optInt("behaviorVersion", 10000) >= 230;
    }

    /** Game.dat saved by the 3.5x+ editor (version word 3xx >= 350; Chamber's 3.271 and Vampire's 3.248 store 0). */
    boolean editor35() { return config.optInt("engineVersion") >= 350; }

    /** 2 when a 320x240 game is drawn at 640x480 by the WOLF 3 player, else 1. */
    int choiceScale() { return SW == 320 && SH == 240 ? 2 : 1; }

    /**
     * Start value of Sys26/27 (choice window X/Y margin), also used when the game stores -1. Read in the players:
     * up to 3.396, 14 window pixels (7 at 320x240, 14 at 640x480 and 1920x1080); from 3.5 (changelog 3.50: "values
     * suited to the screen size"), height / 30 (8 at 320x240 ... 36 at 1920x1080 on 3.717), except that 3.651 and 3.69
     * give 32 for screens wider than 1280 (1600x900 and 1920x1080).
     */
    int choiceMarginDefault() {
        if (!editor35()) return 14 / choiceScale();
        return config.optInt("engineVersion") >= 371 || SW <= 1280 ? SH / 30 : 32;
    }

    int choiceMargin(int sys) {
        int v = memory.get(9000000 + sys, eventCtx(-1));
        return v < 0 ? choiceMarginDefault() : v;
    }

    /**
     * Space between options added to the font size. Measured on Chamber's data: 3.06-3.396 add Game.dat's choice
     * spacing x min(tile, 32) / 32 (spacing 1/9/20 at tile 16 -> 0/4/10; 9 at tile 32 -> 9); 3.651 and later add it whole.
     */
    int choiceSpacing3() {
        int spacing = config.optInt("choiceSpacing", 5);
        return editor35() ? spacing : spacing * Math.min(config.optInt("tileSize", 16), 32) / 32;
    }

    /** Distance from the window top to the first option's text. */
    float choiceTextTop() { return choiceLayout3() ? choiceMargin(27) : compatibility.classicChoices ? 14 : CHOICE_TOP; }

    RectF choiceRect() {
        ui.paint.setTextSize(ui.font);
        float w = 0;
        for (String s : choiceItems) w = Math.max(w, ui.width(s));
        if (compatibility.classicChoices) {
            // WOLF 2 / 102. PC measurements for one through four rows at 640, 960 and 1280.
            int sx = memory.get(9000003, eventCtx(-1)), sy = memory.get(9000004, eventCtx(-1));
            int width = Math.round(w), height = (choiceItems.length - 1) * ui.line + ui.font + 28;
            int x = (sx < 0 ? SW / 2 : sx) - width / 2 - 13;
            int y = sy < 0 ? (SH - height) / 2 : sy;
            return new RectF(x, y, x + width + 29, y + height);
        }
        if (choiceLayout3()) {
            int mx = choiceMargin(26), my = choiceMargin(27);
            int sx = memory.get(9000003, eventCtx(-1)), sy = memory.get(9000004, eventCtx(-1));
            float h = (choiceItems.length - 1) * ui.line + ui.font;
            // Not clamped to the screen: Chamber's "Get Card Now" at Sys3 40 runs off the left edge on the PC too.
            float x = (sx >= 0 ? sx : SW / 2f) - (int) w / 2;
            float y = sy >= 0 ? sy : (SH - h - 2 * my) / 2;
            return new RectF(x - mx, y, x + w + mx, y + h + 2 * my);
        }
        // Fixed pixels, not scaled with the resolution (Yukino 1280x960 on the PC: text 16 px from the left edge,
        // 22 px right, 8 px above the first line, 9 px below the last; the old k-scaled values matched only 320x240).
        w += CHOICE_LEFT + CHOICE_RIGHT;
        float h = choiceItems.length * ui.line + CHOICE_TOP + CHOICE_BOTTOM;
        // System variables 3/4: upper-center of the choice window (the PC player sits about 4 px left of center).
        int sx = memory.get(9000003, eventCtx(-1)), sy = memory.get(9000004, eventCtx(-1));
        float y = sy >= 0 ? sy : (SH - h) / 2;
        float x = sx >= 0 ? sx - w / 2 - 4 : (SW - w) / 2;
        return new RectF(x, y, x + w, y + h);
    }

    @Override public void transfer(int target, int x, int y, int mapTarget) throws Exception {
        if (dryRun) return;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANSFER " + target + " -> mapa " + mapTarget + " (" + x + "," + y + ")");
        if (target != -1) {
            // Events and followers are repositioned on the current map (the map field does not apply to them). A missing
            // event or follower is ignored (GamePro 3.717).
            Actor a = target <= -3 ? (-target - 3 < followers.size() && -target - 3 < party.length ? party[-target - 3] : null) : actors.get(target);
            if (a == null) { record(T("Transferencia de un personaje inexistente ignorada: ", "Ignored transfer of a character that does not exist: ") + target); return; }
            a.x = x * 2; a.y = y * 2; a.oldX = a.x; a.oldY = a.y; a.movedAt = 0; a.resetMotion();
            return;
        }
        hero.x = x * 2; hero.y = y * 2; hero.oldX = hero.x; hero.oldY = hero.y; hero.movedAt = 0; hero.resetMotion(); gatherParty();
        if (mapTarget < 0 || mapTarget == mapId) return;
        loadMap(mapTarget);
    }

    @Override public void screenColor(int packed, int duration) { if (!dryRun) screenTone.command(packed, duration, frameCount); }

    // ---------------------------------------------------------------- transitions (ScreenTransition)

    final ScreenTransition transition = new ScreenTransition();
    /** Screen frozen by Prepare Transition (view pixels) and the grayscale graphic of the running transition. */
    Bitmap frozenScreen, transitionMask;
    /** Load (220) has no event-side transition in Yukino, yet the PC player fades into the loaded game. Unmeasured. */
    static final int LOAD_TRANSITION_FRAMES = 30;

    @Override public void setTransition(int type, int packed) {
        if (dryRun) return;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANS set " + type + " " + packed);
        transition.set(type, packed);
        // 2.22 FUN_00476220: type >= 0 loads SysDB type 11 row `type` (row 0 included); -1 = plain fade (no graphic);
        // -2 keeps the graphic already set.
        if (type >= 0) transitionGraphicSet = transitionGraphic(type);
        else if (type != -2) transitionGraphicSet = null;
    }

    /** 230 on / 231 off: characters keep their own movement while an event runs. */
    boolean moveDuringEvents;
    @Override public void moveDuringEvents(boolean allowed) { moveDuringEvents = allowed; }
    /** 260 -1. Only web addresses leave the game; local files and programs of a Windows game have no meaning here. */
    @Override public void openAddress(String target) {
        if (!getIntent().getBooleanExtra("opensAddresses", false)) return;
        String t = target.trim();
        if (!t.regionMatches(true, 0, "http://", 0, 7) && !t.regionMatches(true, 0, "https://", 0, 8)) return;
        runOnUiThread(() -> {
            try { startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(t))); }
            catch (Exception ignored) { /* no browser */ }
        });
    }

    /** Graphic chosen by the last 160 (null: plain fade). */
    Bitmap transitionGraphicSet;

    @Override public boolean prepareTransition() {
        if (dryRun) return true;
        if (transition.running) return false;
        if (transition.frozen) return true;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANS prepare");
        frozenScreen = game == null ? null : game.captureScene();
        transition.prepare();
        return true;
    }

    @Override public int executeTransition() {
        if (dryRun) return 0;
        if (!prepareTransition()) return -1;
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("TRANS execute type " + transition.type + " frames " + transition.frames + " frozen " + transition.frozen);
        transitionMask = transitionGraphicSet;
        return transition.execute(frameCount);
    }

    /** Hero transfers retry while the previous transition owns the screen (2.22 FUN_0045a780). */
    @Override public int transferTransition(int option) {
        if (dryRun) return 0;
        if (transition.running) return -1;
        int mode = (option >> 4) & 15;
        if (mode == 1 || mode == 2) {
            prepareTransition();
            transitionMask = transitionGraphicSet;
        }
        return transition.transfer(frameCount, mode);
    }

    /** SysDB type 11 row: grayscale transition graphic; an empty name is a regular fade (manual p.105). */
    Bitmap transitionGraphic(int row) {
        Object name = memory.db[2] == null ? null : memory.db[2].get(11, row, 0);
        return name == null || name.toString().isEmpty() ? null : bitmap(name.toString());
    }

    @Override public void picture(JSONObject c, Memory.Ctx ctx) throws Exception {
        pics.command(c.getJSONArray("args"), c.getJSONArray("strings"), memory, ctx, frameCount);
    }

    /**
     * Map BGM/BGS on entering a map. SysDB type 0 fields 1/2 ("BGM番号(ﾘｽﾄ読込)", "BGS番号") select the track: -2 keeps
     * what is playing, -1 stops it, -3 plays the file in field 5/6, 0 or more plays that row of the BGM/BGS list
     * (SysDB 1/2) like Sound command 140 by database (Game.exe 3.69 map load near 0x9dd5f0: FUN_009337d0 reads the
     * field, "-3" goes to the file branch, "< -1" skips, everything else calls FUN_00957c50 with the row; GamePro
     * 0x9FE550 per Retrom). Before, only field 5 was read: Chamber's title (row 8) stayed silent and -1/-2 maps
     * stopped the music.
     */
    void mapAudio(JSONArray setting) {
        for (int kind = 0; kind < 2; kind++) {
            int selector;
            try { selector = Integer.parseInt(setting.optString(1 + kind, "-2").trim()); }
            catch (NumberFormatException e) { selector = -2; }
            if (selector == -2 || selector < -3) continue;
            try {
                if (selector == -1) { stopSoundWithTime(kind, 0); continue; }
                if (selector == -3) {
                    String file = setting.optString(5 + kind).split("\r?\n")[0];
                    if (kind == 0) { if (!file.equals(musicFile)) playMusic(file); continue; }
                    if (file.isEmpty()) { stopSoundWithTime(kind, 0); continue; }
                    sound(new JSONObject().put("args", new JSONArray().put((2 << 24) | (kind << 4)).put(0).put(0).put(0).put(0).put(0).put(0))
                        .put("strings", new JSONArray().put(setting.optString(5 + kind))), eventCtx(-1));
                    continue;
                }
                sound(new JSONObject().put("args", new JSONArray().put((selector << 8) | (kind << 4)).put(0))
                    .put("strings", new JSONArray()), eventCtx(-1));
            } catch (Exception ex) {
                Log.e(TAG, "Audio del mapa", ex); record(T("Audio del mapa no disponible: ", "Map audio not available: ") + (kind == 0 ? "BGM " : "BGS ") + selector);
            }
        }
    }

    /** 140: database index is bits 8..23, never args[1] (fade/delay). */
    /** 140: a volume or frequency of 0 (or below 1) plays at 100 (2.22 FUN_0045abb0 / FUN_0047a5d0). */
    static int percentOr100(int value) { return value < 1 ? 100 : value; }

    /** The 140 options Wolfrium runs (also used by GameCheck). */
    static void requireSound(int flags) throws Interpreter.Unsupported {
        int process = CommandOptions.soundProcess(flags);
        if (CommandOptions.soundKind(flags) > 2 || (CommandOptions.soundEntry(flags) != 0xffff && CommandOptions.soundSource(flags) > 2) || process > 3)
            throw new Interpreter.Unsupported(140, T("Opciones de sonido 0x", "Sound options 0x") + Integer.toHexString(flags));
    }

    @Override public void sound(JSONObject c, Memory.Ctx ctx) throws Exception {
        JSONArray a = c.getJSONArray("args"), strings = c.getJSONArray("strings");
        int flags = a.getInt(0), kind = CommandOptions.soundKind(flags);
        int source = CommandOptions.soundSource(flags), entry = CommandOptions.soundEntry(flags);
        int process = CommandOptions.soundProcess(flags);
        requireSound(flags);
        if (process == 3) { approximate(140, T("Liberacion de todos los sonidos no usados pendiente", "Releasing all unused sounds is not implemented yet")); return; }
        if (entry == 0xffff) { stopSoundWithTime(kind, Math.max(0, memory.get(a.optInt(1), ctx))); return; }
        String file;
        float volume, pitch;
        int number = -1;
        if (source == 2) {
            file = memory.expand(strings.optString(0), ctx);
            // Volume or frequency 0 means 100 (2.22 FUN_0045abb0: "if (local_1c == 0) local_1c = 100", same for the
            // frequency).
            volume = percentOr100(a.length() > 4 ? memory.get(a.getInt(4), ctx) : 0) / 100f;
            pitch = percentOr100(a.length() > 5 ? memory.get(a.getInt(5), ctx) : 0) / 100f;
            String[] parts = file.split("\\r?\\n");
            file = parts[0];
            if (parts.length > 1) {
                try { volume = Integer.parseInt(parts[1].trim()) / 100f;
                    if (parts.length > 2) pitch = Integer.parseInt(parts[2].trim()) / 100f;
                } catch (NumberFormatException ignored) {}
            }
        } else {
            number = source == 1 ? memory.get(a.getInt(2), ctx) : entry;
            if (number == -1) { stopSoundWithTime(kind, Math.max(0, memory.get(a.optInt(1), ctx))); return; }
            JSONArray list = rows(kind + 1);
            if (number < 0 || number >= list.length()) throw new Interpreter.StateError(140, T("Sonido de BD fuera de rango: ", "Database sound out of range: ") + number);
            JSONArray row = list.getJSONArray(number);
            // Database volume or frequency 0 means 100 for BGM, BGS and SE (2.22 FUN_0047a5d0 reads fields 1 and 2 and
            // replaces 0 with 100).
            file = row.optString(0); volume = percentOr100(row.optInt(1, 0)) / 100f; pitch = percentOr100(row.optInt(2, 0)) / 100f;
        }
        int fadeOrDelay = Math.max(0, memory.get(a.optInt(1), ctx));
        // Start position in milliseconds, BGM and BGS only (2.22 FUN_0045abb0 reads it as argument 4 and passes it to
        // FUN_0047a5d0, which seeks with FUN_0055d2a0: samples = ms * rate / 1000; the SE branch ignores it).
        int startMs = kind < 2 && a.length() > 3 ? Math.max(0, memory.get(a.getInt(3), ctx)) : 0;
        if (kind < 2 && source == 2 && a.optInt(6) != 0) approximate(140, T("Punto de bucle de audio pendiente", "Audio loop point not implemented yet"));
        if (dryRun || file.isEmpty()) return;
        if (process == 2) {
            audioScheduler.cancel(file);
            Integer id = soundIds.remove(file);
            if (id != null) { sounds.unload(id); soundsReady.remove(id); pendingPlay.remove(id); }
            return;
        }
        if (process == 1) {
            // Cache the resource without triggering playback. SoundPool additionally decodes SE.
            File cachedFile = cached(file);
            if (kind == 2 && !soundIds.containsKey(file)) soundIds.put(file, sounds.load(cachedFile.getAbsolutePath(), 1));
            return;
        }
        volume = Math.max(0, Math.min(1, volume));
        pitch = Math.max(.5f, Math.min(2, pitch));
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("AUDIO " + (kind == 0 ? "BGM" : kind == 1 ? "BGS" : "SE") + " " + file + " vol " + Math.round(volume * 100) + " fade/delay " + fadeOrDelay + " entry " + number);
        if (kind == 2) {
            if (fadeOrDelay > 0) {
                // Begin decoding before the due frame; playback still starts on the WOLF logic clock.
                try { if (!soundIds.containsKey(file)) soundIds.put(file, sounds.load(cached(file).getAbsolutePath(), 1)); }
                catch (Exception ex) { record(T("Efecto de sonido no disponible: ", "Sound effect not available: ") + file); return; }
                audioScheduler.schedule(frameCount, fadeOrDelay, file, volume, pitch);
            } else playSound(file, volume, pitch);
        }
        else {
            int percent = Math.round(volume * 100);
            // The BGM entry already playing keeps playing: only its volume is updated (2.22 FUN_0047a5d0, "param_3 ==
            // current" branch, which seeks only when a start position is given).
            if (kind == 0 && number >= 0 && number == musicNumber && music != null) {
                musicFade.set(percent); mix.set(music, volume, GameSettings.MUSIC_VOLUME);
                if (startMs > 0) try { music.seekTo(startMs); } catch (IllegalStateException ignored) {}
                return;
            }
            // The track playing becomes the one fading out; one that was still fading out ends now (2.22
            // FUN_0047a5d0: "+0x5c != 0 -> stop it", then +0x5c = +0x60).
            MediaPlayer next = new MediaPlayer();
            try { next.setDataSource(cached(file).getAbsolutePath()); next.setLooping(true); next.prepare(); }
            catch (Exception ex) {
                next.release();
                if (kind == 1) throw ex;
                Log.e(TAG, "Audio " + file, ex); record(T("Audio no disponible: ", "Audio not available: ") + file); next = null;
            }
            if (kind == 0) {
                if (musicOld != null) musicOld.release();
                musicOld = music; music = next; musicNumber = number; musicFile = file; musicPitch = pitch;
                musicFade.play(percent, fadeOrDelay);
            } else {
                if (ambienceOld != null) ambienceOld.release();
                ambienceOld = ambience; ambience = next; ambienceNumber = number; ambienceFile = file; ambiencePitch = pitch;
                ambienceFade.play(percent, fadeOrDelay);
            }
            if (next != null) {
                // the first frame of the fade is silent (AudioFade: counter == total)
                mix.set(next, 0, kind == 0 ? GameSettings.MUSIC_VOLUME : GameSettings.AMBIENCE_VOLUME);
                next.setPlaybackParams(new android.media.PlaybackParams().setSpeed(pitch).setPitch(pitch));
                if (startMs > 0) next.seekTo(startMs);
                if (audible()) next.start(); else next.pause();
            }
        }
    }

    /** One frame of the BGM and BGS fades (2.22 FUN_004bb030). */
    void fadeAudio() {
        musicFade.frame(musicOld != null, music != null);
        if (musicFade.oldOut >= 0 && musicOld != null) setVolume(musicOld, musicFade.oldOut, GameSettings.MUSIC_VOLUME);
        if (musicFade.currentOut >= 0 && music != null) setVolume(music, musicFade.currentOut, GameSettings.MUSIC_VOLUME);
        if (musicFade.releaseOld && musicOld != null) { musicOld.release(); musicOld = null; }
        ambienceFade.frame(ambienceOld != null, ambience != null);
        if (ambienceFade.oldOut >= 0 && ambienceOld != null) setVolume(ambienceOld, ambienceFade.oldOut, GameSettings.AMBIENCE_VOLUME);
        if (ambienceFade.currentOut >= 0 && ambience != null) setVolume(ambience, ambienceFade.currentOut, GameSettings.AMBIENCE_VOLUME);
        if (ambienceFade.releaseOld && ambienceOld != null) { ambienceOld.release(); ambienceOld = null; }
    }

    void setVolume(MediaPlayer player, int percent, String key) { mix.set(player, percent / 100f, key); }

    void hardStopAmbience() {
        if (ambience != null) ambience.release();
        if (ambienceOld != null) ambienceOld.release();
        ambience = ambienceOld = null; ambienceFile = ""; ambienceFade.set(0);
    }

    void stopSoundWithTime(int kind, int frames) {
        if (Interpreter.TRACE != null) Interpreter.TRACE.accept("AUDIO stop " + (kind == 0 ? "BGM" : kind == 1 ? "BGS" : "SE") + " fade " + frames);
        if (kind == 2 && frames > 0) { if (!dryRun) audioScheduler.scheduleStop(frameCount, frames); return; }
        if (kind != 2 && !dryRun) {
            // The track fades out over frames + 1 frames and is released then (AudioFade.stop).
            if (kind == 0) {
                if (musicOld != null) musicOld.release();
                musicOld = music; music = null; musicNumber = -1; musicFile = ""; musicFade.stop(frames);
            } else {
                if (ambienceOld != null) ambienceOld.release();
                ambienceOld = ambience; ambience = null; ambienceNumber = -1; ambienceFile = ""; ambienceFade.stop(frames);
            }
            return;
        }
        stopSound(kind);
    }

    void stopSound(int kind) {
        if (dryRun) return;
        if (kind == 0) { playMusic(""); musicNumber = -1; }
        else if (kind == 1) { hardStopAmbience(); ambienceNumber = -1; }
        else { for (int stream : soundStreams) sounds.stop(stream); soundStreams.clear(); pendingPlay.clear(); audioScheduler.clear(); }
    }

    /** Back to the title or another game loaded: silence, spoken text included. */
    void stopAllSound() {
        stopSound(0); stopSound(1);
        if (sounds != null) stopSound(2);
        if (speech != null) speech.stop();
    }

    /** Whether music may sound now: the game is in front and no other app holds the sound. */
    boolean audible() { return !paused && (audioFocus == null || !audioFocus.lost()); }
    void pauseTracks() { for (MediaPlayer p : new MediaPlayer[]{music, ambience, musicOld, ambienceOld}) if (p != null && p.isPlaying()) p.pause(); }
    void resumeTracks() { if (audible()) for (MediaPlayer p : new MediaPlayer[]{music, ambience, musicOld, ambienceOld}) if (p != null) p.start(); }

    /** A loaded game's music (0) or ambience (1), without a fade; the player's own volume goes on top (SoundMix). */
    void restoreTrack(int kind, SaveState.Track track) {
        stopSound(kind);
        if (dryRun || track.file.isEmpty()) return;
        MediaPlayer p = new MediaPlayer();
        try { p.setDataSource(cached(track.file).getAbsolutePath()); p.setLooping(true); p.prepare(); }
        catch (Exception ex) { p.release(); p = null; Log.e(TAG, "Audio " + track.file, ex); record(T("Audio no disponible: ", "Audio not available: ") + track.file); }
        if (kind == 0) { music = p; musicFile = track.file; musicNumber = track.number; musicPitch = track.pitch; musicFade.set(track.volume); }
        else { ambience = p; ambienceFile = track.file; ambienceNumber = track.number; ambiencePitch = track.pitch; ambienceFade.set(track.volume); }
        if (p == null) return;
        setVolume(p, track.volume, kind == 0 ? GameSettings.MUSIC_VOLUME : GameSettings.AMBIENCE_VOLUME);
        p.setPlaybackParams(new android.media.PlaybackParams().setSpeed(track.pitch).setPitch(track.pitch)); // starts it
        if (audible()) p.start(); else p.pause();
    }

    void playMusic(String file) {
        if (dryRun) return;
        if (music != null) { music.release(); music = null; }
        if (musicOld != null) { musicOld.release(); musicOld = null; }
        musicFade.set(100);
        musicFile = file; musicNumber = -1; musicPitch = 1;
        if (file.isEmpty()) return;
        try {
            music = new MediaPlayer(); music.setDataSource(cached(file).getAbsolutePath()); music.setLooping(true); music.prepare();
            mix.apply(music, GameSettings.MUSIC_VOLUME);
            if (audible()) music.start();
        } catch (Exception ex) { if (music != null) music.release(); music = null; Log.e(TAG, "Audio " + file, ex); record(T("Audio no disponible: ", "Audio not available: ") + file); }
    }

    void playSound(String file, float volume, float pitch) {
        if (dryRun) return;
        try {
            volume = Math.max(0, Math.min(1, volume)); pitch = Math.max(0.5f, Math.min(2, pitch));
            Integer id = soundIds.get(file);
            if (id == null) { id = sounds.load(cached(file).getAbsolutePath(), 1); soundIds.put(file, id); pendingPlay.put(id, new float[]{volume, pitch}); }
            else if (soundsReady.contains(id)) soundStreams.add(mix.play(sounds, id, volume, pitch));
            else pendingPlay.put(id, new float[]{volume, pitch});
        } catch (Exception ex) {
            Log.e(TAG, "SE " + file, ex); record(T("Efecto de sonido no disponible: ", "Sound effect not available: ") + file);
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("SOUND no disponible " + file);
        }
    }

    /** System sound from SysDataBase type 3 (0 decide, 1 cursor, 2 cancel). */
    void systemSound(int index) {
        try {
            JSONArray list = rows(3);
            if (index >= list.length()) return;
            JSONArray row = list.getJSONArray(index);
            if (!row.optString(0).isEmpty()) playSound(row.optString(0), percentOr100(row.optInt(1, 0)) / 100f, percentOr100(row.optInt(2, 0)) / 100f);
        } catch (Exception ignored) {}
    }

    /** A 201 route Wolfrium can walk (also used by GameCheck). */
    static void requireRoute(JSONArray route) throws Interpreter.Unsupported, JSONException {
        if (route == null) throw new Interpreter.Unsupported(201, T("Ruta sin datos", "Route without data"));
        for (int i = 0; i < route.length(); i++) {
            int op = route.getJSONObject(i).getInt("code");
            if (!ROUTE_CODES.contains(op)) throw new Interpreter.Unsupported(201, T("Movimiento de ruta ", "Route movement ") + op);
        }
    }

    @Override public void route(JSONObject c, Memory.Ctx ctx) throws Exception {
        if (dryRun) {
            JSONArray r = c.optJSONArray("route");
            for (int i = 0; r != null && i < r.length(); i++) if (!ROUTE_CODES.contains(r.getJSONObject(i).getInt("code"))) throw new Interpreter.Unsupported(201, T("Movimiento de ruta ", "Route movement ") + r.getJSONObject(i).getInt("code"));
            return;
        }
        // 2.22 FUN_0045d5e0 uses FUN_00452590: resolve variables before interpreting
        // negative character IDs. A missing map event leaves this command with no target.
        int target = memory.get(c.getJSONArray("args").getInt(0), ctx);
        if (target == -1) target = ctx.eventId;
        Actor a = target == -2 ? hero
                : target <= -3 && target >= -7 ? party[-3 - target] : actors.get(target);
        if (a == null) return;
        JSONArray route = c.optJSONArray("route");
        requireRoute(route);
        JSONArray header = c.optJSONArray("routeHeader");
        a.forced = route; a.forcedCtx = ctx; a.forcedIndex = 0; a.forcedFlags = header != null && header.length() > 5 ? header.getInt(5) : 0; a.nextRoute = 0;
        forcedStep(a, frameCount);
    }

    @Override public boolean routesPending() {
        if (hero.forced != null && (hero.forcedFlags & 1) == 0) return true;
        for (Actor a : party) if (a.forced != null && (a.forcedFlags & 1) == 0) return true;
        for (Actor a : actors.values()) if (a.forced != null && (a.forcedFlags & 1) == 0) return true;
        return false;
    }

    @Override public void effect(JSONObject c, Memory.Ctx ctx) throws Exception {
        JSONArray a = c.getJSONArray("args");
        int flags = a.getInt(0);
        if ((flags & 15) == 1) {
            int kind = flags >> 4 & 15;
            if ((flags & ~0xf1) != 0 || kind > 3) { approximate(290, T("Efecto de personaje " + kind + " pendiente", "Character effect " + kind + " not implemented yet")); return; }
            // 2.22 FUN_00467070 resolves only argument 2 via FUN_00452590.
            // The second endpoint belongs to picture effects, not character effects.
            int target = memory.get(a.getInt(2), ctx);
            if (target == -1) target = ctx.eventId;
            Actor actor = target == -2 ? hero
                    : target <= -3 && target >= -7 ? party[-3 - target] : actors.get(target);
            if (dryRun) return;
            if (actor != null) effectActor(actor, kind, a, ctx);
            return;
        }
        if (a.getInt(0) == 2 && a.length() >= 7) {
            float t = zoomT();
            zoomFrom = zoomFrom + (zoomTo - zoomFrom) * t;
            zoomTo = memory.get(a.getInt(6), ctx) / 100f;
            zoomCx = memory.get(a.getInt(4), ctx); zoomCy = memory.get(a.getInt(5), ctx);
            zoomStart = frameCount; zoomEnd = frameCount + Math.max(0, memory.get(a.getInt(1), ctx));
            return;
        }
        if ((a.getInt(0) & 15) == 0) { pics.effect(a, memory, ctx, frameCount); return; }
        approximate(290, T("Efecto " + a.getInt(0) + " no aplicado", "Effect " + a.getInt(0) + " not applied"));
    }
    void effectActor(Actor actor, int kind, JSONArray a, Memory.Ctx ctx) {
        int p1 = memory.get(a.optInt(4), ctx), p2 = memory.get(a.optInt(5), ctx), p3 = memory.get(a.optInt(6), ctx);
        // Flash and blink colours are clamped to -100..100 (2.22 FUN_00467070); shake values are not.
        if (kind != 1) { p1 = Math.max(-100, Math.min(100, p1)); p2 = Math.max(-100, Math.min(100, p2)); p3 = Math.max(-100, Math.min(100, p3)); }
        int time = Math.max(0, memory.get(a.optInt(1), ctx));
        if (kind == 1) {
            actor.shakeX = p1; actor.shakeY = p2; actor.shakeTimes = p3;
            actor.shakeDuration = time; actor.shakeStart = frameCount;
        } else if (kind == 0) {
            actor.flashRgb = new int[]{p1, p2, p3}; actor.flashDuration = time; actor.flashStart = frameCount;
        } else {
            actor.blinkKind = time <= 0 || p1 == 0 && p2 == 0 && p3 == 0 ? 0 : kind;
            actor.blinkRgb = new int[]{p1, p2, p3}; actor.blinkInterval = time; actor.blinkStart = frameCount;
        }
    }
    @Override public void mapShake(int flags, int duration) {
        int type = (flags >> 8) & 15;
        if (type == 2) { shakeX.stop(); shakeY.stop(); return; }
        if (type > 2 || (flags & ~0xfff) != 0) { approximate(280, T("Opciones de sacudida 0x", "Shake options 0x") + Integer.toHexString(flags)); return; }
        if (dryRun) return;
        (type == 1 ? shakeX : shakeY).start(flags & 15, (flags >> 4) & 15, duration);
    }
    float zoomT() { return zoomEnd <= zoomStart ? 1 : Math.min(1, Math.max(0, (frameCount - zoomStart) / (float) (zoomEnd - zoomStart))); }

    /** 123. Returns 2/4/6/8 for held directions, 10 confirm, 11 cancel. Mapping of the flag bits is provisional. */
    /**
     * 123 Take Input (input_key.hexpat): flags byte 0 options (bit 7 wait for input), byte 1 type (0 basic, 1 keyboard,
     * 2 pad, 3 mouse; bit 4 specific key). Basic options: bits 0-3 direction set, 0x10 Confirm, 0x20 Cancel, 0x40 Sub-Key.
     * Results (manual): directions 1-9 as the numpad, Confirm 10, Cancel 11, Sub-Key 12, keyboard 100~, pad 300~.
     */
    private static boolean mouseButtons(int flags) {
        return ((flags >> 8) & 15) == 3 && (flags & 15) == 0 && (flags & 0xf000) == 0 && (flags >>> 16) <= 4;
    }

    /** The 123 variants Wolfrium reads (also used by GameCheck). */
    static void requireKey(int flags) throws Interpreter.Unsupported {
        if (mouseButtons(flags)) return;
        if ((flags & ~0x1FFF) != 0) throw new Interpreter.Unsupported(123, T("Variante de Input Key 0x", "Input Key variant 0x") + Integer.toHexString(flags));
        if (((flags >> 8) & 15) > 2 && (flags & 15) > 3) throw new Interpreter.Unsupported(123, T("Variante de ratón ", "Mouse variant ") + (flags & 15));
    }

    @Override public long frame() { return frameCount; }
    @Override public int key(int flags, int keyCode) throws Interpreter.Unsupported {
        int opt = flags & 0xFF, type = (flags >> 8) & 15;
        boolean wait = (opt & 0x80) != 0, specific = (flags & 0x1000) != 0;
        Memory.Ctx ctx = eventCtx(-1);
        int first = memory.get(9000015, ctx), next = memory.get(9000016, ctx);
        requireKey(flags);
        if (mouseButtons(flags)) return input.readMouse(flags);
        switch (type) {
            case 0: {
                if ((opt & 0x10) != 0 && fired(Input.OK, wait, memory.get(9000059, ctx) == 1, first, next)) return 10;
                if ((opt & 0x20) != 0 && fired(Input.CANCEL, wait, memory.get(9000060, ctx) == 1, first, next)) return 11;
                if ((opt & 0x40) != 0 && fired(Input.SUB, wait, false, first, next)) return 12;
                int mode = opt & 15, d = input.now & Input.DIRS;
                if (mode == 0 || mode > 8 || d == 0) return 0;
                if (wait) {
                    boolean any = false;
                    for (int bit = Input.DOWN; bit <= Input.UP; bit <<= 1) any |= (d & bit) != 0 && input.waitTrigger(bit, true, first, next);
                    if (!any) return 0;
                }
                int v = numpad(d);
                if (mode == 1 && v % 2 == 1) v = (d & Input.LEFT) != 0 ? 4 : 6; // 4 directions: diagonal input reported horizontally
                switch (mode) {
                    case 3: return v == 8 ? 8 : 0;
                    case 4: return v == 2 ? 2 : 0;
                    case 5: return v == 4 ? 4 : 0;
                    case 6: return v == 6 ? 6 : 0;
                    case 7: return v == 8 || v == 2 ? v : 0;
                    case 8: return v == 4 || v == 6 ? v : 0;
                    default: return v;
                }
            }
            case 1: case 2: {
                java.util.Set<Integer> keys;
                if (type == 1) keys = wait ? input.newKeys() : input.keys();
                else {
                    int buttons = wait ? input.now & ~input.before : input.now;
                    keys = new java.util.HashSet<>();
                    if (!input.padOff) {
                        if ((buttons & Input.OK) != 0) keys.add(memory.get(9000055, ctx));
                        if ((buttons & Input.CANCEL) != 0) keys.add(memory.get(9000056, ctx));
                        if ((buttons & Input.SUB) != 0) keys.add(memory.get(9000057, ctx));
                    }
                }
                if (specific) return keys.contains(keyCode) ? keyCode : 0;
                int best = 0;
                for (int k : keys) if (k > 0 && (best == 0 || k < best)) best = k;
                return best;
            }
            default: {
                // Mouse: the touch screen acts as the mouse (taps are left clicks).
                switch (opt & 15) {
                    // Click state: Left-Click 20, Right-Click 21 (editor text "Mouse: Left-Click (20) Right-Click (21)"), middle 22.
                    case 0: return input.readMouse(opt);
                    case 1: return input.mouseX;
                    case 2: return input.mouseY;
                    default: return 0; // 3; requireKey stops the others
                }
            }
        }
    }

    boolean fired(int bit, boolean wait, boolean repeat, int first, int next) {
        return wait ? input.waitTrigger(bit, repeat, first, next) : (input.now & bit) != 0;
    }

    static int numpad(int d) {
        int x = (d & Input.LEFT) != 0 ? -1 : (d & Input.RIGHT) != 0 ? 1 : 0, y = (d & Input.UP) != 0 ? -1 : (d & Input.DOWN) != 0 ? 1 : 0;
        return (y < 0 ? 8 : y > 0 ? 2 : 5) + x;
    }

    @Override public void autoInput(int flags, int keyCode) {
        if (!input.automatic(flags, keyCode)) approximate(125, T("Entrada automática de ratón", "Automatic mouse input"));
    }

    @Override public void inputToggle(int flags, int keyCode) throws Interpreter.Unsupported { toggleInput(input, flags, keyCode); }

    /** 126 (also used by GameCheck, on its own input state). */
    static void toggleInput(Input input, int flags, int keyCode) throws Interpreter.Unsupported {
        if (!input.toggle(flags, keyCode)) throw new Interpreter.Unsupported(126, T("Variante de activar/desactivar entrada 0x", "Input enable/disable variant 0x") + Integer.toHexString(flags));
    }

    long dirPressFrame, dirNextReport, dirReportFrame = -1;

    /**
     * Engine key repeat for direction input: reported on the press frame, then after "first wait" frames and every
     * "next wait" frames (system variables 15 and 16, set by the base system's Set Key Repeat).
     */
    boolean directionReported() {
        if (dirReportFrame == frameCount) return true;
        if (frameCount < dirNextReport) return false;
        int first = memory.get(9000015, eventCtx(-1)), next = memory.get(9000016, eventCtx(-1));
        dirNextReport = frameCount + (frameCount == dirPressFrame || dirReportFrame < dirPressFrame ? Math.max(1, first > 0 ? first : 20) : Math.max(1, next > 0 ? next : 4));
        dirReportFrame = frameCount;
        return true;
    }

    @Override public void eraseEvent(int eventId) { Actor a = actors.get(eventId); if (a != null) a.erased = true; parallelMap.remove(eventId); }
    @Override public void eraseEvent(int eventId, int frames) {
        Actor a = actors.get(eventId);
        if (a == null || a.erased) return;
        a.fadeLeft = frames; a.fadeTotal = frames; a.fadeBase = a.opacity;
    }
    /** One frame of the 173 fades (2.22 FUN_004474a0): erase when nothing is left, else opacity = base * left / total. */
    void fadeErasing() {
        for (Actor a : actors.values()) {
            if (a.fadeTotal < 0 || a.erased) continue;
            if (a.fadeLeft < 1) { a.fadeTotal = -1; eraseEvent(a.id); continue; }
            a.fadeLeft--;
            a.opacity = a.fadeBase * a.fadeLeft / Math.max(1, a.fadeTotal);
        }
    }
    @Override public void reserve(int ceId) { if (!dryRun) reserved.add(ceId); }
    @Override public void returnToTitle() { if (!dryRun) handler.post(this::restart); }
    @Override public void endGame() { if (!dryRun) handler.post(this::finish); }
    @Override public void approximate(int code, String reason) { record(T("Aproximado: comando ", "Approximated: command ") + code + " · " + reason); }

    /** Takes the saves to the Save folder this game is linked to (SaveLink); null when it is not linked. */
    volatile SavePush savePush;
    @Override public void savesChanged() { if (!dryRun && savePush != null) savePush.changed(); }

    File saveRoot() {
        return dryRun ? new File(getCacheDir(), "validation-saves") : gameDir != null ? new File(gameDir, "saves") : new File(getFilesDir(), "saves/" + getPackageName());
    }

    @Override public File saveFile(String name) {
        String safe = name.replace('\\', '/').replace("..", "_").replaceAll("^/+", "");
        // Imported games keep their saves inside their own folder (deleting the game deletes them); APKs per package.
        File root = saveRoot();
        if (safe.isEmpty()) return new File(root, "unnamed.sav");
        // WOLF runs on Windows, where file names ignore case ("Save/system.sav" and "Save/System.sav" are one file):
        // each path part reuses an existing entry that differs only in case.
        File file = root;
        for (String part : safe.split("/")) {
            if (part.isEmpty()) continue;
            File exact = new File(file, part);
            if (!exact.exists()) {
                String[] names = file.list();
                if (names != null) for (String n : names) if (n.equalsIgnoreCase(part)) { exact = new File(file, n); break; }
            }
            file = exact;
        }
        return file;
    }

    // ---------------------------------------------------------------- compatibility validation

    /** Dry run: commands are decoded and executed without UI, audio, map changes or real save files. */
    boolean dryRun;

    /**
     * Runs every command of every common event and map page through the interpreter in isolation and writes
     * a report (files/validation.txt): supported, unsupported (with reason) and approximated variants.
     * Started with: adb shell am start -n <package>/org.wolfnative.sample.MainActivity --ez validate true
     */
    void runValidation() {
        dryRun = true;
        issues.clear();
        TreeMap<Integer, int[]> perCode = new TreeMap<>();
        HashMap<String, Integer> failures = new HashMap<>(), stateDependent = new HashMap<>();
        int structural = 0;
        Interpreter v = new Interpreter(this, "validación", true, new JSONArray(), eventCtx(-1));
        ArrayList<Object[]> lists = new ArrayList<>();
        try {
            for (int i = 0; i < commonEvents.length(); i++) {
                JSONObject ce = commonEvents.getJSONObject(i);
                lists.add(new Object[]{ce.getJSONArray("commands"), new Memory.Ctx(0, -1, ce.getInt("id"))});
            }
            for (int i = 0; i < maps.length(); i++) {
                JSONArray events = mapAt(i).getJSONArray("events");
                for (int e = 0; e < events.length(); e++) {
                    JSONArray pages = events.getJSONObject(e).getJSONArray("pages");
                    for (int p = 0; p < pages.length(); p++) lists.add(new Object[]{pages.getJSONObject(p).getJSONArray("commands"), new Memory.Ctx(i, events.getJSONObject(e).getInt("id"), -1)});
                }
            }
            for (Object[] list : lists) {
                JSONArray cmds = (JSONArray) list[0];
                for (int k = 0; k < cmds.length(); k++) {
                    JSONObject c = cmds.getJSONObject(k);
                    int code = c.getInt("code");
                    int[] count = perCode.computeIfAbsent(code, x -> new int[5]);
                    count[0]++;
                    if (Interpreter.CONTEXT_CODES.contains(code)) { structural++; count[2]++; continue; }
                    int approximationsBefore = issues.values().stream().mapToInt(Integer::intValue).sum();
                    try {
                        v.validate(c, (Memory.Ctx) list[1]);
                        int approximationsAfter = issues.values().stream().mapToInt(Integer::intValue).sum();
                        count[approximationsAfter > approximationsBefore ? 3 : 1]++;
                    }
                    catch (Interpreter.StateError u) { count[4]++; stateDependent.merge("comando " + code + " · " + u.getMessage(), 1, Integer::sum); }
                    catch (Interpreter.Unsupported u) { failures.merge("comando " + code + " · " + u.getMessage(), 1, Integer::sum); }
                    catch (Exception ex) { failures.merge("comando " + code + " · error " + ex, 1, Integer::sum); }
                }
            }
        } catch (Exception e) { Log.e(TAG, "Validation", e); }
        int total = 0, executed = 0, approximated = 0, dependent = 0;
        for (int[] c : perCode.values()) { total += c[0]; executed += c[1]; approximated += c[3]; dependent += c[4]; }
        StringBuilder r = new StringBuilder();
        r.append("Juego: ").append(config.optString("title")).append(" (").append(config.optString("formatFamily")).append(")\n");
        r.append(String.format(Locale.ROOT, "Comandos: %d · ejecutados sin aviso: %d · estructurales omitidos: %d · aproximados: %d · dependen del estado: %d · fallos: %d%n", total, executed, structural, approximated, dependent, total - executed - structural - approximated - dependent));
        r.append("Prueba aislada de comandos. NO mide jugabilidad, fidelidad visual ni cobertura de partidas completas.\n");
        r.append("\nPor codigo (total / sin aviso / estructurales / aproximados / dependen del estado):\n");
        for (Map.Entry<Integer, int[]> e : perCode.entrySet()) {
            int[] n = e.getValue();
            r.append(String.format(Locale.ROOT, "  %4d  %6d / %6d / %6d / %6d / %6d%n", e.getKey(), n[0], n[1], n[2], n[3], n[4]));
        }
        r.append("\nNo soportado (motivo · veces):\n");
        failures.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).forEach(e -> r.append("  ").append(e.getKey()).append(" · ").append(e.getValue()).append('\n'));
        r.append("\nDepende del estado (no verificado con valores validos de una partida):\n");
        stateDependent.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).forEach(e -> r.append("  ").append(e.getKey()).append(" · ").append(e.getValue()).append('\n'));
        r.append("\nAproximado (motivo · veces):\n");
        issues.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).forEach(e -> r.append("  ").append(e.getKey()).append(" · ").append(e.getValue()).append('\n'));
        try { java.nio.file.Files.write(new File(getExternalFilesDir(null), "validation.txt").toPath(), r.toString().getBytes("UTF-8")); } catch (Exception e) { Log.e(TAG, "Validation report", e); }
        Log.i(TAG, "VALIDATION " + r.toString().split("\n")[1]);
        issues.clear();
        dryRun = false;
        restart();
    }

    /** Engine start values of system variables (read from the WOLF player's debug window at the title screen). */
    static final int[][] SYSTEM_DEFAULTS = {{15, 16}, {16, 5}, {52, 144}, {53, 145}, {54, 146}, {55, 301}, {56, 302}, {57, 303}};
    /** Saves made before SYSTEM_DEFAULTS existed stored 0 for these variables; marks newer saves. */
    static final int SAVE_DEFAULTS_VERSION = 2;

    /** PC startup values before any parallel common runs. Missing fields in old saves
     * get defaults. An explicit zero remains a valid coordinate. */
    void initializeWolf2Dialog() {
        if (!"wolf2".equals(config.optString("formatFamily"))) return;
        int[] values = {0, TS / 2, TS * 19 / 2, TS * 10, choiceScale() == 2 ? 85 : 170,
                TS * 10, TS * 43 / 10, 0, choiceScale() == 2 ? 12 : SW == 640 ? 22 : 28, 120, 1};
        for (int i = 1; i < values.length; i++) memory.numbers.putIfAbsent(9000000L + i, values[i]);
        if (!oldEngine()) memory.numbers.putIfAbsent(9000023L, 10);
        memory.numbers.putIfAbsent(9000026L, -1);
        memory.numbers.putIfAbsent(9000027L, -1);
    }

    /** Sys26/27 (WOLF 3 choice window X/Y margin): start values read in the players; -999 under the 2.29 behaviour. */
    void setChoiceMargins() {
        if (!"wolf3".equals(config.optString("formatFamily"))) return;
        int v = choiceLayout3() ? choiceMarginDefault() : -999;
        memory.set(9000026, v, eventCtx(-1)); memory.set(9000027, v, eventCtx(-1));
    }

    @Override public void saveGame(File file) throws Exception {
        if (dryRun) return;
        log.step("SAVE " + file.getName());
        JSONObject snap = memory.snapshot();
        snap.put("defaultsVersion", SAVE_DEFAULTS_VERSION);
        snap.getJSONObject("numbers").put("9000029", system(29)).put("9000030", system(30));
        snap.put("state", new JSONObject().put("map", mapId).put("x", hero.x).put("y", hero.y).put("direction", hero.direction)
            .put("bgm", musicFile).put("heroGraphic", heroGraphic).put("pictures", pics.snapshot()));
        saveState().writeTo(snap.getJSONObject("state"));
        try { SaveFile.replace(file, snap.toString().getBytes("UTF-8")); savesChanged(); }
        catch (IOException e) { saveFailed(file, e); }
    }

    SaveState saveState() {
        SaveState s = new SaveState();
        s.music = new SaveState.Track(musicFile, musicNumber, musicFade.volume, musicPitch);
        s.ambience = new SaveState.Track(ambienceFile, ambienceNumber, ambienceFade.volume, ambiencePitch);
        s.tone = new int[3];
        for (int i = 0; i < 3; i++) s.tone[i] = Math.round(screenTone.tone(i, Long.MAX_VALUE)); // the end of a change under way, as pictures
        s.followers.addAll(followers); s.remembered.addAll(savedParty);
        s.together = partyFlag3; s.following = partyFlag9;
        return s;
    }

    /** The file keeps the previous save. The event goes on, but the player must know before leaving the game. */
    void saveFailed(File file, IOException e) {
        Log.e(TAG, "Save", e);
        record(T("Partida no guardada: ", "Game not saved: ") + file.getName());
        if (uiBlocked || sheet == null) return;
        uiBlocked = true;
        sheet.show(WebSheet.notice("error", T("No se pudo guardar la partida", "The game could not be saved"),
            T("La partida anterior de ese archivo sigue intacta. Comprueba el espacio libre del dispositivo y vuelve a guardar.", "The previous save in that file is intact. Check the free space on the device and save again."),
            file.getName() + "\n" + e, T("ok|Cerrar|primary", "ok|Close|primary")), a -> { uiBlocked = false; immersive(); });
    }

    @Override public JSONObject readSave(File file) throws IOException { return SaveFile.read(file, config.optInt("textCodePage", 932)); }

    /** A PC save can be from another version of the game, or from another game: its map must exist and hold the hero. */
    void fitToGame(JSONObject snap) throws Exception {
        JSONObject state = snap.getJSONObject("state");
        JSONArray setting = rows(0).optJSONArray(state.optInt("map", -1));
        String path = setting == null ? "" : setting.optString(0).replace('\\', '/'), file = path.substring(path.lastIndexOf('/') + 1);
        JSONObject found = null;
        for (int i = 0; i < maps.length() && found == null; i++) if (maps.getJSONObject(i).getString("file").equalsIgnoreCase(file)) found = maps.getJSONObject(i).has("error") ? null : mapAt(i);
        if (found == null) throw new PcSave.Unreadable(T("Esta partida está en un mapa que este juego no tiene. Puede ser de otro juego o de otra versión.", "This save is on a map this game does not have. It may be from another game or another version of it."));
        int w = found.getInt("width"), h = found.getInt("height");
        if (state.optInt("mapWidth", w) != w || state.optInt("mapHeight", h) != h)
            record(T("Partida de PC de otra versión del juego: el mapa tenía otro tamaño", "PC save from another version of the game: its map had another size"));
        state.put("x", Math.floorMod(state.optInt("x"), w * 2)).put("y", Math.floorMod(state.optInt("y"), h * 2));
    }

    /** The event that asked for the load has ended, so the game goes back to its title. */
    void loadFailed(File file, PcSave.Unreadable e) {
        record(T("Partida no cargada: ", "Game not loaded: ") + file.getName() + " · " + e.getMessage());
        if (uiBlocked || sheet == null) { restart(); return; }
        uiBlocked = true;
        sheet.show(WebSheet.notice("error", T("No se pudo cargar la partida", "The game could not be loaded"), e.getMessage(), file.getName(),
            T("ok|Volver al título|primary", "ok|Back to the title|primary")), a -> { immersive(); restart(); });
    }

    /** Applied after the current frame: replaces variables, the changeable DB and the position. */
    @Override public void loadGame(File file) throws Exception {
        if (dryRun) return;
        log.step("LOAD " + file.getName());
        JSONObject snap;
        try { snap = readSave(file); if (snap.has("pc")) fitToGame(snap); }
        catch (PcSave.Unreadable e) { handler.post(() -> loadFailed(file, e)); return; }
        handler.post(() -> {
            try {
                Bitmap before = game == null ? null : game.captureScene();
                restart();
                if (before != null) {
                    // Fade from the screen the load was chosen on into the loaded game (PC shows a fade; duration unmeasured).
                    frozenScreen = before; transition.prepare();
                    transition.start(frameCount, LOAD_TRANSITION_FRAMES, false, false);
                    approximate(220, T("Transición al cargar sin medir en el PC", "Transition on load not measured on the PC"));
                }
                scheduler.reset(false);
                memory.restore(snap);
                initializeWolf2Dialog();
                // Saves from earlier builds carried 0 where the engine has start values (key repeat 0 = repeat every frame).
                if (snap.optInt("defaultsVersion") < 1)
                    for (int[] d : SYSTEM_DEFAULTS) if (memory.get(9000000 + d[0], eventCtx(-1)) == 0) memory.set(9000000 + d[0], d[1], eventCtx(-1));
                // Saves before version 2 never had Sys26/27 set (both 0): give them the player's start values.
                if (snap.optInt("defaultsVersion") < 2 && memory.get(9000026, eventCtx(-1)) == 0 && memory.get(9000027, eventCtx(-1)) == 0)
                    setChoiceMargins();
                playStart = SystemClock.uptimeMillis() - snap.getJSONObject("numbers").optLong("9000030", 0);
                JSONObject st = snap.optJSONObject("state");
                if (st != null) {
                    hero.x = st.optInt("x"); hero.y = st.optInt("y"); hero.direction = st.optInt("direction", 2);
                    heroGraphic = st.optString("heroGraphic", heroGraphic);
                    SaveState saved = SaveState.read(st);
                    followers.addAll(saved.followers); savedParty.addAll(saved.remembered);
                    partyFlag3 = saved.together; partyFlag9 = saved.following;
                    gatherParty();
                    loadMap(st.optInt("map"));
                    if (saved.music != null) restoreTrack(0, saved.music);
                    else if (!st.optString("bgm").equals(musicFile)) playMusic(st.optString("bgm"));
                    if (saved.ambience != null) restoreTrack(1, saved.ambience);
                    if (saved.tone != null) screenTone.command(saved.tone[0] | saved.tone[1] << 8 | saved.tone[2] << 16, 0, frameCount - 1);
                    pics.restore(st.optJSONArray("pictures"), frameCount);
                }
            } catch (Exception e) { fatal(e); }
        });
    }

    /**
     * 270 Party Graphics on the member list (manual): 0 Remove member [#], 1 Insert before member [#], 2 Replace member
     * [#], 3 Remove every member with the graphic. Member 1 is the hero (measured); a party has
     * up to 6 members. Followers are kept in order but not drawn yet.
     */
    @Override public void partyGraphic(int op, int position, String graphic) {
        ArrayList<String> members = new ArrayList<>();
        members.add(heroGraphic);
        members.addAll(followers);
        int i = Math.max(0, position - 1);
        switch (op) {
            case 0: if (i < members.size()) members.remove(i); break;
            case 1: members.add(Math.min(i, members.size()), graphic); break;
            case 2: while (members.size() <= i) members.add(""); members.set(i, graphic); break;
            case 3: members.removeIf(graphic::equals); break;
        }
        while (members.size() > 6) members.remove(members.size() - 1);
        heroGraphic = members.isEmpty() ? "" : members.get(0);
        followers.clear();
        for (int k = 1; k < members.size(); k++) followers.add(members.get(k));
    }

    /**
     * Party members 2..6 (124 targets -3..-7): always present, even without a graphic, and moved along the hero's
     * path. Measured in Misao (2.0x) and Claire (2.20): member k (1-based) repeats the hero's
     * step taken 2k steps earlier; all start on the hero. Read in 2.22 FUN_00446730 (step history, speed copied from
     * the hero; 270 special 0x30 makes them step with the hero instead).
     */
    final Actor[] party = {new Actor(-3), new Actor(-4), new Actor(-5), new Actor(-6), new Actor(-7)};
    final ArrayList<int[]> heroSteps = new ArrayList<>();
    static final int PARTY_SPACING = 2;

    void gatherParty() {
        for (Actor m : party) { m.x = hero.x; m.y = hero.y; m.oldX = hero.x; m.oldY = hero.y; m.movedAt = 0; m.resetMotion(); m.direction = hero.direction; }
        heroSteps.clear();
    }

    void followHero(int dx, int dy, long now) {
        if (!partyFlag9) return;
        heroSteps.add(0, new int[]{dx, dy});
        while (heroSteps.size() > 100) heroSteps.remove(heroSteps.size() - 1);
        for (int k = 0; k < party.length; k++) {
            int index = PARTY_SPACING * (k + 1);
            int[] d = partyFlag3 ? new int[]{dx, dy} : index < heroSteps.size() ? heroSteps.get(index) : null;
            if (d == null || d[0] == 0 && d[1] == 0) continue;
            Actor m = party[k];
            m.full = hero.full; m.speed = hero.speed;
            faceStep(m,d[0],d[1]);
            step(m, d[0], d[1], now);
        }
    }

    /** Graphics kept by 270 special 0x70 (restored by 0x80). */
    final ArrayList<String> savedParty = new ArrayList<>();
    /** 270 special 0x30/0x40 and 0x90/0xa0 flags (2.22 DAT_00a14581, DAT_00a18c71); their use is not specified yet. */
    boolean partyFlag3, partyFlag9 = true;
    int followerOpacity = 255;

    /**
     * 270 operation 4, 2.22 FUN_00465d90, over members 0 (hero) .. 5: 0 close gaps (graphics in order, empty ones last);
     * 1 empty every member, hero included; 2 gather the followers on the hero; 3/4 flag on/off; 5/6 every member's
     * opacity 0/255; 7 remember the graphics; 8 restore them (missing ones empty); 9/10 flag on/off.
     */
    @Override public void partySpecial(int sub) {
        ArrayList<String> members = new ArrayList<>();
        members.add(heroGraphic); members.addAll(followers);
        while (members.size() < 6) members.add("");
        switch (sub) {
            case 0: {
                ArrayList<String> packed = new ArrayList<>();
                for (String g : members) if (!g.isEmpty()) packed.add(g);
                while (packed.size() < 6) packed.add("");
                members = packed; break;
            }
            case 1: for (int k = 0; k < members.size(); k++) members.set(k, ""); break;
            case 2: gatherParty(); return;
            case 3: partyFlag3 = true; return;
            case 4: partyFlag3 = false; return;
            case 5: hero.opacity = 0; followerOpacity = 0; return;
            case 6: hero.opacity = 255; followerOpacity = 255; return;
            case 7: savedParty.clear(); savedParty.addAll(members); return;
            case 8: for (int k = 0; k < members.size(); k++) members.set(k, k < savedParty.size() ? savedParty.get(k) : ""); break;
            case 9: partyFlag9 = true; return;
            case 10: partyFlag9 = false; return;
            default: approximate(270, T("Operación especial de grupo ", "Special party operation ") + sub); return;
        }
        heroGraphic = members.get(0);
        followers.clear();
        int last = members.size() - 1;
        while (last > 0 && members.get(last).isEmpty()) last--;
        for (int k = 1; k <= last; k++) followers.add(members.get(k));
    }

    @Override public int pictureInfo(int number, int item) { return pics.info(number, item, frameCount, ui); }
    @Override public int pictureInfo(int number, int item, boolean corrected) { return pics.info(number, item, frameCount, ui, corrected); }

    /**
     * Set Variable+ "Position" (manual): tile coordinates. Chip numbers follow the manual (0 transparent,
     * 1.. autotiles, then basic chips), i.e. the tileset flag index; tags use the same index.
     */
    /**
     * 242 Overwrite Map Chips. Layer is 1-based (Netorare Imouto Misaki writes layer 3 on its 3-layer maps, onto cells
     * whose third layer is empty). Chip numbers follow the manual (0 transparent, 1.. autotiles, then base chips, as in
     * Set Variable+ "Position"). Autotiles need the joins with neighbouring cells, not yet measured: reported.
     */
    @Override public void overwriteChips(int layer, int x, int y, int width, int height, int raw, int chip) throws Exception {
        if (dryRun || map == null) return;
        if (!chips.overwrite(layer, x, y, width, height, raw, chip))
            throw new Interpreter.Unsupported(242, "Autotile " + chip + T(" (uniones con vecinos sin medir)", " (joins with neighbours not measured)"));
    }

    @Override public int positionInfo(int x, int y, int item, boolean precise) {
        if (item == 1 && precise) {
            // Precise: the event whose top-left precise position matches (manual).
            for (Actor a : actors.values()) if (!a.erased && a.page != null && a.x == x && a.y == y) return a.id;
            return -1;
        }
        if (item == 2 || item == 3) {
            if (chips.blocked(x, y, precise, heroSquare)) return 1;
            if (item == 3) {
                int tx = precise ? x >> 1 : x, ty = precise ? y >> 1 : y;
                for (Actor a : actors.values()) if (solid(a) && a.x >> 1 == tx && a.y >> 1 == ty) return 1;
            }
            return 0;
        }
        if (precise) { x >>= 1; y >>= 1; }
        switch (item) {
            case 1:
                for (Actor a : actors.values()) if (!a.erased && a.page != null && a.x >> 1 == x && a.y >> 1 == y) return a.id;
                return -1;
            default: // 0 and 4-11: chips and tags, measured in the original Game.exe
                return chips.position(x, y, item);
        }
    }

    /**
     * 124 position, "screen coordinates" (WOLF 3.50+), items measured on GamePro 3.717 (
     * pixel): 0-21 give 0; 22/23 event under the pixel (-1 none); 24/25 tile X/Y; 26/27 precise X/Y; 28/29 topmost
     * picture with/without Z order (-2000000000 none); 30-32 pixel RGB (not read back here: 0, recorded).
     */
    @Override public int screenPositionInfo(int x, int y, int item) {
        float mx = x + cameraX(), my = y + cameraY();
        int tx = (int) Math.floor(mx / TS), ty = (int) Math.floor(my / TS);
        switch (item) {
            case 22: case 23:
                for (Actor a : actors.values()) if (!a.erased && a.page != null && a.x >> 1 == tx && a.y >> 1 == ty) return a.id;
                return -1;
            case 24: return tx;
            case 25: return ty;
            case 26: return (int) Math.floor(mx * 2 / TS);
            case 27: return (int) Math.floor(my * 2 / TS);
            case 28: case 29: return pics.topAt(x, y, frameCount, ui, item == 28);
            default:
                if (item >= 30) approximate(124, T("Color de píxel en pantalla ", "Screen pixel colour ") + item);
                return 0;
        }
    }

    /** 177 "stop all but pictures": the screen at this moment stays under the pictures until 178 (manual 04ev_control). */
    Bitmap stillScene;
    @Override public void stillScene(boolean on) {
        if (dryRun) return;
        stillScene = on && game != null ? game.captureGameScreen() : null;
    }

    /** 1002 (Pro): the running main event ends, with its choice, text input or message (manual 04ev_pro_command). */
    @Override public void stopMainEvent() {
        if (dryRun || main == null) return;
        Interpreter stopped = main;
        if (choiceOwner == stopped) { choiceItems = null; choiceOwner = null; }
        if (messageOwner == stopped) { message = null; msgLayout = null; messageOwner = null; }
        if (uiBlocked && sheet != null) sheet.hide();
        stopped.abort();
        main = null; mainCommon = mainAutorun = -1;
        if (game != null) game.invalidate();
    }

    /** A Pro file path ("Save/..."): the game's save folder; other folders are not written (null). */
    File proFile(String path) {
        String p = path.replace('\\', '/');
        return p.regionMatches(true, 0, "Save/", 0, 5) ? saveFile(p) : null;
    }

    @Override public void screenshot(String path, boolean png) {
        if (dryRun || game == null) return;
        File file = proFile(path);
        Bitmap shot = game.captureGameScreen();
        if (file == null || shot == null) { approximate(1000, T("Captura fuera de Save: ", "Screenshot outside Save: ") + path); return; }
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
            shot.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, png ? 100 : 85, out);
        } catch (Exception e) { record(T("Captura no guardada: ", "Screenshot not saved: ") + path + " · " + e); }
        savesChanged();
        // Pictures showing this file switch to the new shot (manual): the cached copy goes.
        String name = file.getName().toLowerCase(Locale.ROOT);
        for (String key : images.snapshot().keySet()) if (key.replace('\\', '/').toLowerCase(Locale.ROOT).endsWith("/" + name)) images.remove(key);
        missingImages.removeIf(key -> key.replace('\\', '/').toLowerCase(Locale.ROOT).endsWith("/" + name));
    }

    @Override public void fileCommand(int sub, String path, String other) {
        if (dryRun) return;
        File file = proFile(path);
        if (file == null) { approximate(1000, T("Operación de archivo fuera de Save: ", "File operation outside Save: ") + path); return; }
        try {
            if (sub == 1) file.mkdirs();
            else if (sub == 3) { if (savePush != null) SaveLink.delete(gameDir, file); else file.delete(); }
            else {
                File to = proFile(other);
                if (to == null) { approximate(1000, T("Copia fuera de Save: ", "Copy outside Save: ") + other); return; }
                java.nio.file.Files.copy(file.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            savesChanged();
        } catch (Exception e) { record(T("Operación de archivo " + sub + " fallida: ", "File operation " + sub + " failed: ") + path + " · " + e); }
    }

    /** 1000 sub-command 5: nothing updates (drawing included) until this time (uptime ms). */
    long haltUntil;
    @Override public void haltMillis(int ms) { if (!dryRun && ms > 0) haltUntil = Math.max(haltUntil, SystemClock.uptimeMillis() + Math.min(ms, 10000)); }

    @Override public void vibrate(int strength, int ms) {
        if (dryRun || ms <= 0 || strength <= 0) return;
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            int amplitude = Math.max(1, Math.min(255, strength * 255 / 1000));
            if (v != null) v.vibrate(android.os.VibrationEffect.createOneShot(Math.min(ms, 10000), amplitude));
        } catch (Exception ignored) {}
    }

    /** Set String keyboard input: Android text field limited to maxLength; cancel only when the command allows it. */
    @Override public boolean keyboard(Interpreter in, String initial, int maxLength, boolean cancelable) {
        if (dryRun) return true;
        if (dialogOpen()) return false;
        uiBlocked = true; heldX = heldY = 0;
        JSONObject spec = new JSONObject();
        try { spec.put("type", "input").put("title", T("Escribe el texto", "Enter the text")).put("value", initial).put("maxLength", maxLength).put("cancelable", cancelable); } catch (Exception ignored) {}
        sheet.show(spec, a -> {
            uiBlocked = false;
            in.provideText("ok".equals(a.optString("id")) ? a.optString("value") : null);
            runInterpreter(in);
            immersive();
        });
        return true;
    }

    /** Text encoding of the game's own files: Shift-JIS for WOLF 2, UTF-8 for WOLF 3 (as its data files). */
    java.nio.charset.Charset gameCharset() { return "wolf2".equals(config.optString("formatFamily")) ? java.nio.charset.Charset.forName("windows-31j") : java.nio.charset.StandardCharsets.UTF_8; }

    static String dataRelative(String path) {
        String p = path.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        return p.regionMatches(true, 0, "Data/", 0, 5) ? p.substring(5) : p;
    }

    @Override public void debugText(String text) { Log.d(TAG, "Debug: " + text); }
    @Override public String gameFile(String path) {
        String p = path.replace('\\', '/');
        try {
            byte[] bytes;
            if (p.regionMatches(true, 0, "Save/", 0, 5)) bytes = java.nio.file.Files.readAllBytes(saveFile(p).toPath());
            else try (InputStream in = open(asset(dataRelative(p))); ByteArrayOutputStream out = new ByteArrayOutputStream()) { copy(in, out); bytes = out.toByteArray(); }
            String text = decodeGameText(bytes);
            if (Interpreter.TRACE != null) Interpreter.TRACE.accept("FILE " + p + " " + bytes.length + " bytes");
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (Exception e) { record(T("Archivo de texto no disponible: ", "Text file not available: ") + path); return null; }
    }

    /** Game.dat without a version number is WOLF 2.0x (Misao); 2.20 and later store it. */
    boolean oldEngine() { return "wolf2".equals(config.optString("formatFamily")) && compatibility.sys115 == 0; }
    @Override public boolean csvExportIgnoresCount() { return oldEngine(); }
    // 3.739 writes the CSV in UTF-8 with a BOM; 122 "write file" has none (both measured). WOLF 2 (Shift-JIS): no BOM.
    @Override public boolean csvByteOrderMark() { return gameCharset() == java.nio.charset.StandardCharsets.UTF_8 && !ansi1252(); }

    @Override public void exportFile(String path, String content) {
        if (dryRun) return;
        try {
            File target = saveFile(path.replace('\\', '/'));
            target.getParentFile().mkdirs();
            java.nio.file.Files.write(target.toPath(), encodeGameText(content));
            savesChanged();
        } catch (Exception e) { record(T("No se pudo exportar: ", "Could not export: ") + path); }
    }

    /** Files directly inside a Data folder, one per line, from the game's file inventory. */
    @Override public String folderList(String path) {
        String archive = cp932Name(path); // before dataRelative: it turns '\' (maybe a cp932 trail byte) into '/'
        String folder = ("Data/" + dataRelative(archive != null ? archive : path)).toLowerCase(Locale.ROOT);
        if (!folder.endsWith("/")) folder += "/";
        TreeSet<String> names = new TreeSet<>();
        for (String real : assetPaths.values()) {
            String lower = real.toLowerCase(Locale.ROOT);
            if (!lower.startsWith(folder) || lower.indexOf('/', folder.length()) >= 0) continue;
            String name = real.substring(folder.length());
            // 1252 games see names as their bytes read in code page 1252 (as Game.exe on a Western PC).
            names.add(ansi1252() ? WolfConverter.decode1252(name.getBytes(WolfConverter.CP932)) : name);
        }
        return String.join("\n", names);
    }

    /** Set Variable+ "Other" items in manual order. */
    @Override public int otherInfo(int item, Memory.Ctx ctx) {
        switch (item) {
            case 0: return mapId;
            // 2.22 FUN_00458580 "other" 1-6: BGM/BGS entry (-1 none), then position and length (DxLib sound times).
            case 1: return musicNumber;
            case 2: return ambienceNumber;
            case 3: return music == null ? 0 : music.getCurrentPosition();
            case 4: return ambience == null ? 0 : ambience.getCurrentPosition();
            case 5: return music == null ? 0 : music.getDuration();
            case 6: return ambience == null ? 0 : ambience.getDuration();
            // Mouse buttons (2.22 FUN_00458580): left (7), right (8) and middle (9): 2 just pressed, 1 held, 0 up.
            // 10-12 (DAT_00a14640..48) are not specified yet.
            case 7: case 8: case 9: return input.mouseButton(item - 7);
            case 10: case 11: case 12: return 0;
            case 13: return -1;
            case 14: return ctx.eventId;
            case 15: return mapW;
            case 16: return mapH;
            case 17: return ctx.ceId;
            case 18: return main == null ? -1 : mainCommon >= 0 ? 500000 + mainCommon : mainAutorun;
            // GamePro 3.717 and 3.738 with no gamepad: -1. Aika reads it after
            // "Initialize the gamepad" (0 -> Xbox buttons, 1 -> other pad); a physical pad on the phone is not measured.
            case 27: return -1;
            default: warn(T("Información «Otros» ", "\"Other\" information ") + item); return 0;
        }
    }

    // ---------------------------------------------------------------- Memory.Live

    /** 9100000+10*Y+X (manual): 0/1 X/Y, 2/3 precise X/Y, 4 height, 5 shadow, 6 direction. */
    @Override public int info(int eventId, int item) {
        Actor a = eventId == -2 ? hero : eventId <= -3 && eventId >= -7 ? party[-3 - eventId] : actors.get(eventId);
        if (a == null) return 0;
        switch (item) {
            case 0: return a.x >> 1;
            case 1: return a.y >> 1;
            case 2: return a.x;
            case 3: return a.y;
            case 4: return 0;
            case 5: return a.page == null ? 0 : a.page.optInt("shadow");
            case 6: return a.direction;
            default: warn(T("Información de evento ", "Event information ") + item); return 0;
        }
    }

    @Override public void setInfo(int eventId, int item, int value) {
        Actor a = eventId == -2 ? hero : actors.get(eventId);
        if (a == null) return;
        switch (item) {
            case 0: a.x = value * 2; a.oldX = a.x; break;
            case 1: a.y = value * 2; a.oldY = a.y; break;
            case 2: a.x = value; a.oldX = a.x; break;
            case 3: a.y = value; a.oldY = a.y; break;
            case 6: a.direction = value; break;
            default: warn(T("Escritura de información de evento ", "Write of event information ") + item);
        }
    }

    @Override public String infoString(int eventId, int item) {
        Actor a = eventId == -2 ? hero : actors.get(eventId);
        if (a == null || item != 9) return "";
        return graphicOf(a);
    }

    String graphicOf(Actor a) { return a == hero ? heroGraphic : a.graphic != null ? a.graphic : a.page == null ? "" : a.page.optString("graphic"); }

    /** 124 "Character" items in the order of the manual (Set Variable+). */
    @Override public int characterInfo(int eventId, int item) {
        Actor a = eventId == -2 ? hero : eventId <= -3 && eventId >= -7 ? party[-3 - eventId] : actors.get(eventId);
        if (a == null) return Interpreter.Host.super.characterInfo(eventId, item);
        switch (item) {
            // 2.22 FUN_00458580: coordinates wrap on the map size (loop maps); 4 = height; 11 = on screen.
            case 0: return Math.floorMod(a.x / 2 + mapW, Math.max(1, mapW));
            case 1: return Math.floorMod(a.y / 2 + mapH, Math.max(1, mapH));
            case 2: return Math.floorMod(a.x + 2 * mapW, Math.max(1, 2 * mapW));
            case 3: return Math.floorMod(a.y + 2 * mapH, Math.max(1, 2 * mapH));
            case 4: return a.height;
            case 5: return a.direction;
            case 6: return Math.round(tileX(a) * TS - cameraX() + TS / 2f);
            case 7: return Math.round(tileY(a) * TS - cameraY() + TS) - a.elevation(TS);
            case 11: {
                int sx = characterInfo(eventId, 6), sy = characterInfo(eventId, 7);
                return -TS < sx && sx < SW + TS && -TS < sy && sy < SH + 2 * TS ? 1 : 0;
            }
            case 8: return a.page == null ? 0 : a.page.optInt("shadow");
            case 10: return a.id;
            case 12: { if (a.page == null) return 0; JSONArray pages = a.event.optJSONArray("pages"); for (int i = 0; pages != null && i < pages.length(); i++) if (pages.optJSONObject(i) == a.page) return i + 1; return 0; }
            case 13: return a.page == null ? 0 : a.page.optInt("trigger");
            case 14: return a.page == null ? 0 : a.page.optJSONArray("collision").optInt(0);
            case 15: return a.page == null ? 0 : a.page.optJSONArray("collision").optInt(1);
            case 16: case 17: {
                // A vertical jump blocks route progress but reports 0 for query 124/17.
                boolean walking = a.walk.queryWalking(travelling(a), a == hero, item);
                if (item == 17) return walking ? 1 : 0;
                int member = -3 - eventId;
                String file = member >= 0 && member < followers.size() && a.graphic == null
                        ? followers.get(member) : graphicOf(a);
                return new SpriteLayout(file, config.optInt("animationPatterns", 3),
                        config.optInt("spriteDirections", 8)).patternIndex(pose(a), walking);
            }
            default: warn(T("Información de personaje ", "Character information ") + item); return 0;
        }
    }
    @Override public void warn(String key) { record(T("Aproximado: ", "Approximated: ") + key); }

    long playStart = SystemClock.uptimeMillis();

    /** Read-only and engine-tracked system variables (names from SysDataBase type 6). Others are plain storage. */
    @Override public Integer system(int n) {
        Calendar now = Calendar.getInstance();
        // The read-only copies of Game.dat settings (155-160) came with 3.5: players 3.06, 3.271 and 3.396 read -1.
        if (n >= 155 && n <= 160 && "wolf3".equals(config.optString("formatFamily")) && !editor35()) return -1;
        switch (n) {
            case 12: return message != null ? 1 : 0;
            case 13: return main != null ? 1 : 0;
            case 14: return choiceItems != null ? 1 : 0;
            case 20: return choiceItems != null ? choiceIndex : -1;
            case 28: return (int) (frameCount % 10000000);
            case 29: return (int) ((SystemClock.uptimeMillis() - playStart) / 1000);
            case 30: return (int) (SystemClock.uptimeMillis() - playStart);
            case 31: case 32: return 60;
            case 35: return moving(hero, frameCount) ? 1 : 0;
            case 77: return now.get(Calendar.YEAR);
            case 78: return now.get(Calendar.MONTH) + 1;
            case 79: return now.get(Calendar.DAY_OF_MONTH);
            case 80: return now.get(Calendar.HOUR_OF_DAY);
            case 81: return now.get(Calendar.MINUTE);
            case 82: return now.get(Calendar.SECOND);
            // Screen size code (2.22 FUN_0043f460 case 0x54): 0 = 320x240, 1 = 640x480, 2 = 800x600, otherwise -1.
            // Base systems scale their windows with it (Misao: 1 + Sys84; -1 gave size 0 and a broken save menu).
            case 84: return SW == 320 && SH == 240 ? 0 : SW == 640 && SH == 480 ? 1 : SW == 800 && SH == 600 ? 2 : -1;
            case 85: return 0;
            case 111: return oldEngine() ? 0 : 1;
            case 112: return 0;
            case 114: return compatibility.sys114;
            case 115: return compatibility.sys115;
            case 116: return oldEngine() ? -1 : SW;
            case 117: return oldEngine() ? -1 : SH;
            case 118: return oldEngine() ? -1 : TS;
            // Basic screen magnification (official 3.396 changelog): 2 for 320x240, shown doubled, otherwise 1. The base system
            // multiplies its \\ax columns by it.
            case 119: return "wolf2".equals(config.optString("formatFamily")) ? -1 : choiceScale();
            case 143: return 0;
            case 155: return config.optInt("moveDirections", 8);
            case 156: return halfStep ? 0 : 1;
            case 157: return config.optInt("textPadding", 0);
            case 158: return config.optInt("lineSpacing", 3);
            case 159: return config.optInt("choiceSpacing", 5);
            case 160: return layers;
            default: return null;
        }
    }

    /** Engine system strings (names from SysDataBase type 5). */
    @Override public String systemString(int n) {
        switch (n) {
            case 10: return heroGraphic;
            case 25: return lastMessage;
            case 33: return musicFile;
            case 52: return "Data/";
            case 73: return "Data/BasicData/";
            case 79: return config.optString("title");
            default:
                if (n >= 40 && n <= 49) return choiceItems != null && n - 40 < choiceItems.length ? choiceItems[n - 40] : "";
                return null;
        }
    }

    @Override public boolean setSystemString(int n, String value) {
        if (n == 10) { heroGraphic = value; return true; }
        return false;
    }

    // ---------------------------------------------------------------- input (TouchPad.Listener and keys)

    @Override public void direction(int dx, int dy) {
        heldX = dx; heldY = dy;
        dirPressFrame = dirNextReport = frameCount + 1; // next logic frame reports the press
        // A press shorter than a logic frame still counts once, as for the other buttons.
        if (choiceItems == null) input.latched |= (dy > 0 ? Input.DOWN : 0) | (dx < 0 ? Input.LEFT : 0) | (dx > 0 ? Input.RIGHT : 0) | (dy < 0 ? Input.UP : 0);
        if (choiceItems != null && dy == 0 && dx != 0 && choiceOwner != null
                && (choiceOwner.choiceKeys & (dx < 0 ? 0x100 : 0x200)) != 0) {
            // 2.22 FUN_004c35c0: row 98/99 (+2 = 100/101) with the same sound as Cancel (DAT_00a18a60).
            systemSound(2);
            chooseSpecial(dx < 0 ? Interpreter.CHOICE_LEFT_KEY : Interpreter.CHOICE_RIGHT_KEY);
        } else if (choiceItems != null && dy != 0) {
            choiceIndex = (choiceIndex + dy + choiceItems.length) % choiceItems.length;
            systemSound(1);
            game.announceForAccessibility(WolfUi.plain(choiceItems[choiceIndex]));
        } else if (canPlayerMove() && (dx != 0 || dy != 0)) move(dx, dy);
    }

    @Override public void confirm() {
        confirmLatch = 6;
        // A press taken by the engine's own choice/message window is not also delivered to the game: otherwise the
        // next "Input Key (wait)" saw it as a fresh Confirm (Yukino CE151, entered from Show Choices "Load" with no
        // wait before its key loop, loaded the cursor's save at once and seemed to close the menu).
        if (choiceItems != null) { input.consume(Input.OK); choose(choiceIndex); return; }
        if (message != null) { input.consume(Input.OK); advanceMessage(); return; }
        input.latched |= Input.OK;
        if (!canPlayerMove()) return;
        // The event below starts inside this touch, before the next logic frame copies the press into input.now.
        // Events read Confirm as already held (as on the PC, where the key is down when the event starts): Yukino's
        // Pmessage (CE182 lines 69-78) waits for its release, otherwise the same press closed the bed's message at once.
        // Only when the press does start a map event: otherwise it stays a fresh press for whatever reads the keys
        // (My Cool Maid's save list is run by a parallel common event and waits for Confirm: marking it as already
        // held hid every press there).
        int nowBefore = input.now, beforeBefore = input.before;
        input.now |= Input.OK; input.before |= Input.OK;
        try {
            int dx = dirX(hero.direction), dy = dirY(hero.direction);
            if (trigger(hero.x + dx, hero.y + dy, false) || trigger(hero.x + 2 * dx, hero.y + 2 * dy, false)) return;
            int fx = (dx > 0 ? hero.x + 2 : dx < 0 ? hero.x - 1 : hero.x) >> 1, fy = (dy > 0 ? hero.y + 2 : dy < 0 ? top(hero, hero.y) - 1 : hero.y + 1) >> 1;
            if (counter(fx, fy) && trigger(hero.x + 4 * dx, hero.y + 4 * dy, false)) return;
            if (trigger(hero.x, hero.y, false)) return;
            input.now = nowBefore; input.before = beforeBefore;
        } catch (Exception e) { fatal(e); }
    }

    @Override public void keyDown(int code) { input.keysHeld.add(code); input.keysTapped.add(code); }
    @Override public void keyUp(int code) { input.keysHeld.remove(code); }

    @Override public void cancel() {
        cancelLatch = 6;
        if (choiceItems != null && choiceCancel) { input.consume(Input.CANCEL); choose(-1); return; }
        input.latched |= Input.CANCEL;
    }

    @Override public void tools() { options(); }
    @Override public void cheats() { heldX = heldY = 0; openCheats(); }
    @Override public void pressed() {
        if (display != null && display.getBoolean("vibrate", false))
            game.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY, android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }
    /** On-screen Menu button: WOLF base systems open their menu with the Cancel key (X/Esc on PC). */
    @Override public void menu() { cancel(); }

    @Override public void sub() { input.latched |= Input.SUB; }
    boolean fastForward;
    @Override public void fastForward(boolean on) { fastForward = on; }

    /** Releases every held input: pause, focus loss, a screen opening. */
    void releaseInputs() {
        if (pad != null) pad.reset();
        axes.reset();
        hardware.clear();
        heldX = heldY = hardwareHeld = 0;
        input.keysHeld.clear();
        fastForward = false;
    }

    @Override public void drag(float x, float y) { mouseAt(x, y); }
    @Override public void release() { input.mouseRelease(0); }

    @Override public boolean mouseAt(float x, float y) {
        float[] p = game.toGame(x, y);
        if (p == null) return false;
        input.mouseX = Math.round(p[0]); input.mouseY = Math.round(p[1]); input.mouseSeen = true;
        return true;
    }

    /** Exact cursor of the trackpad (input keeps whole pixels), from the middle of the screen. */
    float cursorX, cursorY;
    @Override public void mouseMove(float dx, float dy) {
        if (!input.mouseSeen) { input.mouseX = SW / 2; input.mouseY = SH / 2; input.mouseSeen = true; }
        if (Math.round(cursorX) != input.mouseX) cursorX = input.mouseX;
        if (Math.round(cursorY) != input.mouseY) cursorY = input.mouseY;
        cursorX = Math.max(0, Math.min(SW - 1, cursorX + dx * 1.25f / game.scale));
        cursorY = Math.max(0, Math.min(SH - 1, cursorY + dy * 1.25f / game.scaleY));
        input.mouseX = Math.round(cursorX); input.mouseY = Math.round(cursorY);
    }

    long rightClickAt = -1000;
    @Override public void mouseButton(int button, boolean down) {
        if (!down) { input.mouseRelease(button); return; }
        if (button == 1) rightClickAt = SystemClock.uptimeMillis();
        mouseMove(0, 0); // a first click without a position is in the middle
        if (button == 0) leftDown(input.mouseX, input.mouseY); else input.mousePress(button);
    }

    /** Editor: the panel for a new button, or on its hidden controls; the editor goes on afterwards. */
    @Override public void pickControl(boolean hidden) {
        if (uiBlocked || sheet == null) return;
        if (!hidden && !pad.canAdd()) { sheet.toast(T("Ya hay " + PadButtons.LIMIT + " botones, el máximo", "There are already " + PadButtons.LIMIT + " buttons, the maximum")); return; }
        uiBlocked = true;
        sheet.show(pad.picker(hidden), a -> {
            if (!a.optBoolean("closed")) return;
            uiBlocked = false;
            String id = a.optString("id");
            if (id.startsWith(PadSheets.SHOW)) pad.showControl(id.substring(PadSheets.SHOW.length()));
            else if (pad.canAdd()) pad.addButton(id); // "__dismiss" is no action
            immersive();
        });
    }

    @Override public void tap(float x, float y) {
        float[] p = game.toGame(x, y);
        if (p == null) return;
        input.mouseX = Math.round(p[0]); input.mouseY = Math.round(p[1]); input.mouseSeen = true;
        leftDown(p[0], p[1]);
    }

    /** Left button down at a game pixel: the engine's own choices and messages take it too. */
    void leftDown(float x, float y) {
        input.mousePress(0);
        if (choiceItems != null) {
            RectF r = choiceRect();
            int i = (int) Math.floor((y - r.top - choiceTextTop()) / ui.line);
            if (r.contains(x, y) && i >= 0 && i < choiceItems.length) choose(i);
            return;
        }
        if (message != null) advanceMessage();
    }

    final GamepadAxes axes = new GamepadAxes();
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (game == null || !e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.getActionMasked() != MotionEvent.ACTION_MOVE) return super.onGenericMotionEvent(e);
        if (sheet != null && sheet.isShowing()) { axes.reset(); return super.onGenericMotionEvent(e); }
        if (axes.update(e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y), e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y)))
            direction(axes.dx, axes.dy);
        return true;
    }

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        // A mouse's right button may also arrive as Back: it neither leaves the game nor closes a screen.
        if (key == KeyEvent.KEYCODE_BACK && (e.isFromSource(InputDevice.SOURCE_MOUSE) || SystemClock.uptimeMillis() - rightClickAt < 400)) return true;
        if (game == null) return super.onKeyDown(key, e); // still loading
        if (sheet != null && sheet.isShowing()) {
            if (key == KeyEvent.KEYCODE_BACK) { if (!sheet.back()) onBackPressed(); return true; } // false: only a toast is up
            return super.onKeyDown(key, e);
        }
        int d = HardwareKeys.direction(key), basic = HardwareKeys.basic(key), wolf = WolfKeys.fromAndroid(key);
        hardware.down(key);
        hardwareHeld = hardware.basicHeld();
        // Also as a key code of its own (letters, digits, F1-F12, Ctrl, numpad...).
        if (wolf != 0) { input.keysHeld.add(wolf); if (e.getRepeatCount() == 0) input.keysTapped.add(wolf); }
        if (d != 0) { if (e.getRepeatCount() == 0) hardwareDirection(); return true; }
        switch (basic) {
            case Input.OK: confirm(); return true;
            case Input.CANCEL: cancel(); return true;
            case Input.SUB: input.latched |= Input.SUB; return true;
        }
        if (key == KeyEvent.KEYCODE_BUTTON_Y || key == KeyEvent.KEYCODE_BUTTON_START) { if (e.getRepeatCount() == 0) menu(); return true; }
        return wolf != 0 || super.onKeyDown(key, e);
    }

    final HardwareKeys hardware = new HardwareKeys();
    private void hardwareDirection() {
        int d = hardware.directionHeld();
        direction(d == Input.LEFT ? -1 : d == Input.RIGHT ? 1 : 0, d == Input.UP ? -1 : d == Input.DOWN ? 1 : 0);
    }

    @Override public boolean onKeyUp(int key, KeyEvent e) {
        int wolf = WolfKeys.fromAndroid(key), before = hardware.directionHeld();
        hardware.up(key);
        hardwareHeld = hardware.basicHeld();
        if (wolf != 0) input.keysHeld.remove(wolf);
        if (HardwareKeys.direction(key) != 0) { if (hardware.directionHeld() != before) hardwareDirection(); return true; }
        if (HardwareKeys.basic(key) != 0 || wolf != 0 || key == KeyEvent.KEYCODE_BUTTON_Y || key == KeyEvent.KEYCODE_BUTTON_START) return true;
        return super.onKeyUp(key, e);
    }

    /**
     * Back button or gesture with no screen up: the options, never the end of the game (progress would be lost). The
     * manifest does not opt in to OnBackInvokedCallback, so the gesture arrives here on every Android version.
     */
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (game == null || sheet == null) super.onBackPressed(); // still loading
        else if (pad.editing()) { pad.finishEditing(); game.invalidate(); }
        else options();
    }

    void confirmExit() {
        uiBlocked = true;
        sheet.show(WebSheet.notice("warning", T("¿Salir del juego?", "Exit the game?"), T("Se perderá el progreso desde la última vez que guardaste.", "Progress since your last save will be lost."),
            null, T("cancel|Seguir jugando|ghost", "cancel|Keep playing|ghost"), T("exit|Salir|danger", "exit|Exit|danger")), a -> {
            uiBlocked = false;
            if ("exit".equals(a.optString("id"))) finish(); else immersive();
        });
    }

    // ---------------------------------------------------------------- movement and triggers
    // Positions are precise units (0.5 tile, as the editor's "Precise" coordinates). A character's hitbox is one tile
    // wide; one tile high with "Square Hitbox", otherwise only its lower half (manual: Event Window, Basic Settings).

    boolean halfStep = true, heroSquare = true;

    boolean canPlayerMove() { return !transition.holds(frameCount) && main == null && !dialogOpen() && hero.forced == null; }

    static int dirX(int d) { return d == 4 || d == 1 || d == 7 ? -1 : d == 6 || d == 3 || d == 9 ? 1 : 0; }
    static int dirY(int d) { return d == 8 || d == 7 || d == 9 ? -1 : d == 2 || d == 1 || d == 3 ? 1 : 0; }
    static int facing(int dx, int dy) {
        if (dx < 0) return dy < 0 ? 7 : dy > 0 ? 1 : 4;
        if (dx > 0) return dy < 0 ? 9 : dy > 0 ? 3 : 6;
        return dy < 0 ? 8 : 2;
    }

    void faceStep(Actor a, int dx, int dy) {
        if ((a.flags() & 4) == 0)
            a.direction = RouteDirections.facing(a.direction, facing(dx,dy), config.optInt("spriteDirections",8));
    }

    int unit(Actor a) { return a.full ? 2 : 1; }
    boolean square(Actor a) { return a == hero ? heroSquare : (a.flags() & 0x20) != 0; }
    int top(Actor a, int y) { return square(a) ? y : y + 1; }
    static boolean overlap(int ax0, int ax1, int ay0, int ay1, int bx0, int bx1, int by0, int by1) { return ax0 <= bx1 && bx0 <= ax1 && ay0 <= by1 && by0 <= ay1; }

    /**
     * True when 'who' placed at (x,y) touches the trigger area of e: its tile plus the range extension, counted in
     * precise (half-tile) units on each side. Evidence: Yukino's world map (Map006) district guides (Player Touch,
     * ranges [6,8] [8,6] [6,4]) tile the map without gaps or overlaps only with this unit, and CE108 rebuilds the very
     * same rectangle (event precise X/Y ± range) to detect its edge. With whole tiles per side neighbouring districts
     * overlapped and the wrong district name opened. Not measured on Game.exe.
     */
    boolean inArea(Actor e, int x, int y, Actor who) {
        JSONArray r = e.page.optJSONArray("collision");
        int rx = r == null ? 0 : r.optInt(0), ry = r == null ? 0 : r.optInt(1);
        return overlap(x, x + 1, top(who, y), y + 1, e.x - rx, e.x + 1 + rx, top(e, e.y) - ry, e.y + 1 + ry);
    }

    /** Confirm (touch=false) or touch trigger for the hero placed at (x,y); returns true when an event started. */
    boolean trigger(int x, int y, boolean touch) throws Exception {
        for (Actor a : actors.values()) {
            if (a.erased || a.page == null) continue;
            int mode = a.page.getInt("trigger");
            if ((touch ? mode == 3 || mode == 4 : mode == 0) && inArea(a, x, y, hero)) { startEvent(a, false); return true; }
        }
        return false;
    }

    /** Player touch after a step: fires for events whose (extended) area contains the hero. */
    void arrive(int fromX, int fromY) throws Exception {
        int onMap = mapId;
        for (Actor a : new ArrayList<>(actors.values())) {
            if (mapId != onMap) return; // a touched event transferred the hero
            if (a.erased || a.page == null) continue;
            int mode = a.page.getInt("trigger");
            // Every step that ends inside the (extended) area fires, not only the entering one: Yukino's district guides
            // (CE108) ignore the first step, which lands on the area's edge, and open their sign on the next one inside.
            // Overlapping areas (a district guide around a door) all fire; one that is still running blocks the rest.
            if ((mode == 3 || mode == 4) && inArea(a, hero.x, hero.y, hero)) { startEvent(a, false); if (main != null) return; }
        }
    }

    /** Events block when they have a graphic (sprite or tile) and are not slip-through. */
    boolean solid(Actor a) {
        if (a.erased || a.page == null || (a.flags() & 8) != 0) return false;
        return !graphicOf(a).isEmpty() || a.page.optLong("chip", NO_CHIP) != NO_CHIP;
    }

    /** Solid character whose hitbox overlaps 'who' placed at (x,y), or null. The hero blocks events. */
    Actor blocker(Actor who, int x, int y) {
        int t = top(who, y);
        if (who != hero && overlap(x, x + 1, t, y + 1, hero.x, hero.x + 1, top(hero, hero.y), hero.y + 1)) return hero;
        for (Actor a : actors.values()) if (a != who && solid(a) && overlap(x, x + 1, t, y + 1, a.x, a.x + 1, top(a, a.y), a.y + 1)) return a;
        return null;
    }

    boolean pass(int x, int y, int mask) { return TileRules.pass(tileData, tileFlags, tileBase, mapW, mapH, layers, x, y, mask); }
    boolean counter(int x, int y) {
        if (x < 0 || y < 0 || x >= mapW || y >= mapH) return false;
        for (int l = layers - 1; l >= 0; l--) { int t = tileData[l * mapW * mapH + x * mapH + y]; if (!TileRules.empty(t) && (TileRules.flag(t, tileFlags, tileBase) & TileRules.COUNTER) != 0) return true; }
        return false;
    }

    /** Whether a hitbox cell (precise units) may be entered from the neighbouring cell (fx,fy). */
    boolean cellPass(int cx, int cy, int fx, int fy) {
        int tx = cx >> 1, ty = cy >> 1, sx = fx >> 1, sy = fy >> 1;
        int q = TileRules.quarter(tileData, tileFlags, tileBase, mapW, mapH, layers, tx, ty, (cy & 1) * 2 + (cx & 1));
        if (q >= 0) return q == 1;
        if (tx == sx && ty == sy) return true;
        int dx = tx - sx, dy = ty - sy;
        int out = dx < 0 ? 2 : dx > 0 ? 4 : dy < 0 ? 8 : 1, in = dx < 0 ? 4 : dx > 0 ? 2 : dy < 0 ? 1 : 8;
        return pass(sx, sy, out) && pass(tx, ty, in);
    }

    /** One orthogonal precise-unit move of the actor's hitbox from (x,y); tiles only. */
    boolean cellsPass(Actor a, int x, int y, int dx, int dy) {
        int t = top(a, y), nx = x + dx, ny = y + dy;
        if (nx < 0 || top(a, ny) < 0 || nx + 1 >= mapW * 2 || ny + 1 >= mapH * 2) return false;
        if (dx != 0) { int col = dx > 0 ? x + 2 : x - 1; for (int cy = t; cy <= y + 1; cy++) if (!cellPass(col, cy, col - dx, cy)) return false; }
        if (dy != 0) { int row = dy > 0 ? y + 2 : t - 1; for (int cx = x; cx <= x + 1; cx++) if (!cellPass(cx, row, cx, row - dy)) return false; }
        return true;
    }

    /** Whether the actor can make one step (its move width) from (x,y) in direction (dx,dy). */
    boolean canStepFrom(Actor a, int x, int y, int dx, int dy) {
        boolean slip = (a.flags() & 8) != 0;
        for (int i = 0; i < unit(a); i++) {
            if (slip) { if (x + dx < 0 || y + dy < 0 || x + dx + 1 >= mapW * 2 || y + dy + 1 >= mapH * 2) return false; }
            else {
                if (dx != 0 && !cellsPass(a, x, y, dx, 0)) return false;
                if (dy != 0 && !cellsPass(a, x + dx, y, 0, dy)) return false;
                if (blocker(a, x + dx, y + dy) != null) return false;
            }
            x += dx; y += dy;
        }
        return true;
    }
    boolean canStep(Actor a, int dx, int dy) { return canStepFrom(a, a.x, a.y, dx, dy); }

    /**
     * Move frequency of the page's own movement (2.22 FUN_004474a0: the route runs when f * f * 20 < frames standing).
     * Measured in WOLF 2.0x, frequencies 1, 2, 4 and 5: 20, 80, 320, 500 frames.
     */
    boolean frequencyReady(Actor a) {
        int f = a.moveFrequency >= 0 ? a.moveFrequency : a.page.optJSONArray("movement").optInt(2, 3);
        return f * f * 20 < a.idle;
    }

    int speedIndex(Actor a) {
        int speed = a.speed >= 0 ? a.speed : a == hero || a.page == null ? HERO_SPEED : a.page.optJSONArray("movement").optInt(1, 3);
        return Math.max(0, Math.min(6, speed));
    }
    int speedUnits(Actor a) { return moveUnits[speedIndex(a)]; }
    int[] moveUnits = MoveUnits.table(null, 16);
    int targetX(Actor a) { return a.x * MoveUnits.perHalfTile(TS); }
    int targetY(Actor a) { return a.y * MoveUnits.perHalfTile(TS); }
    /** A character placed somewhere (old position = position: maps, transfers, loads) is there at once. */
    void sync(Actor a) { if (a.oldX == a.x && a.oldY == a.y) { a.ux = targetX(a); a.uy = targetY(a); } }
    void step(Actor a, int dx, int dy, long now) {
        sync(a);
        a.oldX = a.x; a.oldY = a.y; a.idle = 0;
        a.x += dx * unit(a); a.y += dy * unit(a);
        if (a == hero) followHero(dx, dy, now);
    }
    boolean travelling(Actor a) { sync(a); return a.ux != targetX(a) || a.uy != targetY(a); }
    boolean moving(Actor a, long now) { return a.jump.active() || travelling(a); }

    /** One frame of every character: each axis nears its target by the speed's units (2.22 FUN_00443770). */
    void advanceActors() {
        if (map == null) return;
        advance(hero);
        for (Actor m : party) advance(m);
        for (Actor a : actors.values()) advance(a);
    }
    int stillPattern(Actor a, int count) {
        if (a.pattern >= 0) return a.pattern % count;
        return a.page == null ? count / 2 : Math.max(0, a.page.optInt("frame", count / 2)) % count;
    }
    int pose(Actor a) {
        int count = config.optInt("animationPatterns", 3);
        return a.walk.pattern(count, stillPattern(a, count));
    }
    void advance(Actor a) {
        sync(a);
        int tx = targetX(a), ty = targetY(a);
        if (a.jump.active()) {
            a.jump.tick();
            a.ux = a.jump.position(a.ux, tx);
            a.uy = a.jump.position(a.uy, ty);
            return;
        }
        boolean moving = a.ux != tx || a.uy != ty;
        int flags = a.id <= -3 ? hero.flags() : a.flags();
        int frequency = a.animFrequency;
        if (frequency < 0) {
            JSONArray movement = a.page == null ? null : a.page.optJSONArray("movement");
            frequency = movement == null ? 2 : movement.optInt(0, 3);
        }
        int count = config.optInt("animationPatterns", 3);
        a.walk.tick(count, frequency, moving, (flags & 1) != 0, (flags & 2) != 0, stillPattern(a, count));
        if (!moving) { a.idle++; return; }
        int d = speedUnits(a);
        a.ux = MoveUnits.advance(a.ux, tx, d); a.uy = MoveUnits.advance(a.uy, ty, d);
    }

    void move(int dx, int dy) {
        long now = frameCount;
        if (!canPlayerMove() || moving(hero, now)) return;
        // Input Enable/Disable "Movement NO" on a direction (126).
        if (dx < 0 && !input.movementAllowed(Input.LEFT) || dx > 0 && !input.movementAllowed(Input.RIGHT) || dy < 0 && !input.movementAllowed(Input.UP) || dy > 0 && !input.movementAllowed(Input.DOWN)) return;
        faceStep(hero,dx,dy);
        try {
            int s = unit(hero);
            Actor bump = blocker(hero, hero.x + dx * s, hero.y + dy * s);
            if (bump != null) {
                int mode = bump.page.getInt("trigger");
                if (mode == 3 || mode == 4) startEvent(bump, false);
                return;
            }
            if (!canStep(hero, dx, dy)) {
                // Walking into a blocked cell still touches events placed there (doors and gates on wall tiles,
                // e.g. Yukino's college entrance: a graphic-less Player Touch event with range X 2).
                trigger(hero.x + dx * s, hero.y + dy * s, true);
                return;
            }
            int fromX = hero.x, fromY = hero.y;
            step(hero, dx, dy, now);
            arrive(fromX, fromY);
        } catch (Exception e) { fatal(e); }
    }

    static final Set<Integer> ROUTE_CODES = new HashSet<>(Arrays.asList(
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28,
        29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58));

    void updateActors(long now) {
        // A 162 with Wait locks the event interpreters, not movement: forced routes and the events' own movement
        // (custom route, approach) keep going during the fade. Measured on 2.22, 2.2961, 3.271 and 3.691 with
        //. Own movement still needs
        // 230 or no running event.
        try {
            if (hero.forced != null) forcedStep(hero, now);
            for (Actor a : party) if (a.forced != null) forcedStep(a, now);
            for (Actor a : actors.values()) {
                if (a.erased) continue;
                if (a.forced != null) { forcedStep(a, now); continue; }
                if (a.page == null || main != null && !moveDuringEvents || a.routeStopped || now < a.nextRoute || moving(a, now)) continue;
                if (!frequencyReady(a)) continue;
                JSONArray movement = a.page.getJSONArray("movement"), route = a.page.getJSONArray("route");
                int mode = movement.getInt(3);
                if (mode == 1) {
                    if (route.length() == 0) continue;
                    if (a.routeIndex >= route.length()) { if ((a.page.getInt("routeFlags") & 1) != 0) a.routeIndex = 0; else a.routeStopped = true; continue; }
                    JSONObject r = route.getJSONObject(a.routeIndex);
                    if (!ROUTE_CODES.contains(r.getInt("code"))) { a.routeStopped = true; record(T("Detenido: ruta de NPC ", "Stopped: NPC route ") + r.getInt("code")); continue; }
                    if (routeOp(a, r, now, true)) a.routeIndex++;
                } else if (mode == 2) {
                    int action = RouteDirections.autonomous(memory.random);
                    if (action < 0) a.idle = 0;
                    else routeOp(a, codeOnly(action), now, true);
                }
                else if (mode == 3) routeOp(a, codeOnly(17), now, true);
            }
        } catch (Exception ex) { drawingError("Actor update", ex); }
    }

    static JSONObject codeOnly(int code) { try { return new JSONObject().put("code", code).put("args", new JSONArray()); } catch (JSONException e) { throw new IllegalStateException(e); } }

    void forcedStep(Actor a, long now) throws Exception {
        // Instant route commands (opacity, facing, graphic) take effect together, before the next script command.
        // Bound repeated routes so an all-instant loop cannot monopolize the UI thread.
        for (int budget = 0; budget < 64 && a.forced != null; budget++) {
            if (now < a.nextRoute || moving(a, now)) return;
            if (a.forcedIndex >= a.forced.length()) {
                if ((a.forcedFlags & 1) != 0 && a.forced.length() > 0) { a.forcedIndex = 0; return; }
                a.forced = null; return;
            }
            if (!routeOp(a, a.forced.getJSONObject(a.forcedIndex), now, (a.forcedFlags & 2) != 0)) return;
            a.forcedIndex++;
        }
    }

    /** Applies one route command (codes from route.ksy); returns true when it is complete. Tile arguments become precise units. */
    boolean routeOp(Actor a, JSONObject r, long now, boolean skipBlocked) throws Exception {
        int code = r.getInt("code");
        // Variable arguments of a 201 route are read in the issuing command's context: a common event's route
        // "jump CSelf11" moved the hero by CSelf11 in GamePro 3.717 (2026-12-14). Aika's common 14 sets the hero's
        // graphic with "44 [CSelf11]"; read in the hero's context it was 0 and the hero vanished.
        Memory.Ctx argCtx = a.forced != null && a.forcedCtx != null ? a.forcedCtx : eventCtx(a.id);
        JSONArray args = r.getJSONArray("args");
        int dx = 0, dy = 0;
        switch (code) {
            case 0: dy = 1; break;
            case 1: dx = -1; break;
            case 2: dx = 1; break;
            case 3: dy = -1; break;
            case 4: dx = -1; dy = 1; break;
            case 5: dx = 1; dy = 1; break;
            case 6: dx = -1; dy = -1; break;
            case 7: dx = 1; dy = -1; break;
            case 8: case 9: case 10: case 11: case 12: case 13: case 14: case 15:
            case 22: case 23: case 24: case 25: {
                int dir = RouteDirections.turn(code,a.direction,config.optInt("spriteDirections",8),
                    config.optInt("moveDirections",8),memory.random);
                if ((a.flags() & 4) == 0) { a.direction = dir; a.idle = 0; }
                return true;
            }
            case 16: {
                int dir = RouteDirections.randomStep(memory.random,config.optInt("moveDirections",8));
                dx = dirX(dir); dy = dirY(dir); break;
            }
            case 17: { int[] s = pathStep(a, hero.x, hero.y); dx = s[0]; dy = s[1]; break; }
            case 18: dx = Integer.signum(a.x - hero.x); dy = dx != 0 ? 0 : Integer.signum(a.y - hero.y); break;
            case 19: dx = dirX(a.direction); dy = dirY(a.direction); break;
            case 20: dx = -dirX(a.direction); dy = -dirY(a.direction); break;
            case 21: {
                Memory.Ctx ctx = argCtx;
                dx = memory.get(args.optInt(0), ctx) * unit(a);
                dy = memory.get(args.optInt(1), ctx) * unit(a);
                int nx = a.x + dx, ny = a.y + dy;
                if (dx != 0 || dy != 0) {
                    if (Math.abs(dx) > Math.abs(dy)) faceStep(a, dx, 0);
                    else faceStep(a, 0, dy);
                    if (nx < 0 || ny < 0 || nx >= mapW * 2 - 1 || ny >= mapH * 2 - 1) return skipBlocked;
                }
                sync(a); a.oldX = a.x; a.oldY = a.y; a.idle = 0; a.x = nx; a.y = ny;
                a.jump.start(dx, dy, speedIndex(a));
                return true;
            }
            case 26: a.direction = Math.abs(hero.x - a.x) > Math.abs(hero.y - a.y) ? (hero.x < a.x ? 4 : 6) : (hero.y < a.y ? 8 : 2); return true;
            case 27: a.direction = Math.abs(hero.x - a.x) > Math.abs(hero.y - a.y) ? (hero.x < a.x ? 6 : 4) : (hero.y < a.y ? 2 : 8); return true;
            case 28: memory.set(args.optInt(0), args.optInt(1), eventCtx(a.id)); return true;
            case 29: a.speed = Math.max(0, Math.min(6, args.optInt(0, 3))); return true;
            case 30: a.moveFrequency = Math.max(0, Math.min(5, args.optInt(0, 3))); return true;
            case 31: a.animFrequency = Math.max(0, Math.min(6, args.optInt(0, 3))); return true;
            case 32: case 33: a.option(1, code == 32); return true;
            case 34: case 35: a.option(2, code == 34); return true;
            case 36: case 37: a.option(4, code == 36); return true;
            case 38: case 39: a.option(8, code == 38); return true;
            case 40: case 41: a.option(16, code == 40); return true;
            case 44: {
                // Set Graphic: number of System DB type 8 (manual: Move Route 6); variables allowed.
                int n = memory.get(args.optInt(0), argCtx);
                JSONArray list = rows(8);
                String file = n >= 0 && n < list.length() ? list.getJSONArray(n).optString(0) : "";
                if (a == hero) heroGraphic = file; else a.graphic = file;
                return true;
            }
            case 45: a.opacity = Math.max(0, Math.min(255, memory.get(args.optInt(0, 255), argCtx))); return true;
            case 46: {
                // Play Sound: number of System DB type 3 (manual: Move Route 6).
                int n = memory.get(args.optInt(0), argCtx);
                JSONArray list = rows(3);
                if (n >= 0 && n < list.length()) { JSONArray row = list.getJSONArray(n); playSound(row.optString(0), percentOr100(row.optInt(1, 0)) / 100f, percentOr100(row.optInt(2, 0)) / 100f); }
                return true;
            }
            case 47: a.nextRoute = MoveUnits.afterWait(now, memory.get(args.optInt(0), eventCtx(a.id))); return true;
            case 48: a.full = false; return true;
            case 49: a.full = true; return true;
            case 50: case 51: case 52: a.pattern = code - 50; return true;
            case 56: case 57: a.pattern = code - 53; approximate(201, T("Patrón de animación " + (code - 52) + " (hojas de 5 patrones)", "Animation pattern " + (code - 52) + " (sheets of 5 patterns)")); return true;
            case 58: a.height = memory.get(args.optInt(0), argCtx); return true;
            case 55: { Memory.Ctx ctx = eventCtx(a.id); int v = args.optInt(0); memory.set(v, memory.get(v, ctx) + args.optInt(1), ctx); return true; }
            case 53: case 54: {
                // Approach Event EvID / Approach Position X Y: one step towards the target; variables allowed (manual: Move Route 4).
                Memory.Ctx ctx = argCtx;
                int tx, ty;
                if (code == 53) {
                    int id = memory.get(args.optInt(0), ctx);
                    Actor t = id == -2 ? hero : id == -1 ? a : actors.get(id);
                    if (t == null || t == a) return true;
                    tx = t.x; ty = t.y;
                } else { tx = memory.get(args.optInt(0), ctx) * 2; ty = memory.get(args.optInt(1), ctx) * 2; }
                if (Math.abs(a.x - tx) < unit(a) && Math.abs(a.y - ty) < unit(a)) return true;
                int[] st = pathStep(a, tx, ty);
                if (st[0] == 0 && st[1] == 0) return skipBlocked;
                faceStep(a,st[0],st[1]);
                step(a, st[0], st[1], now);
                return true;
            }
            default: throw new Interpreter.Unsupported(201, T("Movimiento de ruta ", "Route movement ") + code);
        }
        if (dx == 0 && dy == 0) return true;
        faceStep(a,dx,dy);
        if (canStep(a, dx, dy)) { step(a, dx, dy, now); return true; }
        if (a != hero && a.page != null && a.page.optInt("trigger") == 4 && main == null && !dialogOpen()
                && blocker(a, a.x + dx * unit(a), a.y + dy * unit(a)) == hero) startEvent(a, false);
        return skipBlocked;
    }


    /** First step of a shortest path (precise grid, the actor's move width) towards (tx,ty); {0,0} when none. */
    int[] pathStep(Actor a, int tx, int ty) {
        int w = mapW * 2, h = mapH * 2, s = unit(a);
        if (tx < 0 || ty < 0 || tx >= w || ty >= h) return new int[]{0, 0};
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        boolean[] seen = new boolean[w * h];
        queue.add(new int[]{a.x, a.y, 0, 0}); seen[a.y * w + a.x] = true;
        int[][] dirs = {{0, 1}, {-1, 0}, {1, 0}, {0, -1}};
        int budget = 20000;
        while (!queue.isEmpty() && budget-- > 0) {
            int[] n = queue.removeFirst();
            for (int[] d : dirs) {
                int x = n[0] + d[0] * s, y = n[1] + d[1] * s;
                if (x < 0 || y < 0 || x >= w || y >= h || seen[y * w + x]) continue;
                boolean goal = Math.abs(x - tx) < s && Math.abs(y - ty) < s || Math.abs(x - tx) <= 1 && Math.abs(y - ty) <= 1 && blocker(a, x, y) == hero;
                if (!goal && !canStepFrom(a, n[0], n[1], d[0], d[1])) continue;
                seen[y * w + x] = true;
                int fx = n[2], fy = n[3];
                if (fx == 0 && fy == 0) { fx = d[0]; fy = d[1]; }
                if (goal) return canStep(a, fx, fy) ? new int[]{fx, fy} : new int[]{0, 0};
                queue.add(new int[]{x, y, fx, fy});
            }
        }
        return new int[]{0, 0};
    }

    // ---------------------------------------------------------------- tools

    String gameName() {
        String name = getIntent().getStringExtra("libraryName");
        if (name != null && !name.trim().isEmpty()) return name.trim();
        if (gameDir != null) return gameDir.getName().replace('_', ' ');
        String title = config.optString("title", "").trim();
        return title.isEmpty() || title.matches("(?i)^translated\\s+by\\b.*") ? getTitle().toString() : title;
    }

    void openCheats() {
        uiBlocked = editingValues = true;
        try { showCheats(new SaveEditor(saveRoot(), memory, config.optInt("textCodePage", 932)), 0, null); }
        catch (Exception ex) { editorFailed(ex); }
    }

    private void editorFailed(Exception ex) {
        Log.e(TAG, "Save editor", ex);
        uiBlocked = editingValues = false;
        sheet.toast(T("No se pudo abrir el editor de trucos", "Could not open the cheat editor"));
    }

    private void showCheats(SaveEditor editor, int slot, String status) throws Exception {
        JSONObject spec = editor.open(slot).put("game",gameName()).put("status",status);
        WebSheet.image(spec, WebSheet.gameImage(this, gameDir));
        sheet.show(spec, answer -> {
            String action = answer.optString("id");
            if (answer.optBoolean("closed")) {
                uiBlocked = editingValues = false;
                clock.reset();
                immersive();
                return;
            }
            try {
                if ("source".equals(action)) {
                    showCheats(editor, answer.getInt("index"), null);
                    return;
                }
                String message;
                if ("apply".equals(action)) {
                    editor.apply(answer.getJSONObject("changes"));
                    savesChanged();
                    message = slot == 0 ? T("Aplicado. Guarda en el juego para conservarlo.", "Applied. Save in the game to keep it.")
                        : T("Partida editada. Cárgala antes de volver a guardar.", "Save edited. Load it before saving again.");
                } else if ("restore".equals(action)) {
                    editor.restore();
                    savesChanged();
                    message = T("Copia restaurada", "Backup restored");
                } else return;
                showCheats(editor,slot,message);
            } catch (Exception ex) {
                Log.w(TAG, "Save editor change rejected", ex);
                try { showCheats(editor,slot,T("No se aplicaron los cambios. Revisa los valores e inténtalo de nuevo.", "The changes were not applied. Check the values and try again.")); }
                catch (Exception e) { editorFailed(e); }
            }
        });
    }

    private String engineVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    void options() { options(false); }
    void options(boolean toolsTab) { options(toolsTab ? "tools" : null); }
    /** tab: the id of the section shown first (null: the first one). */
    void options(String tab) {
        if (uiBlocked || sheet == null) return;
        uiBlocked = true;
        releaseInputs();
        settings.refresh(); // the library's settings change the values for all games
        JSONObject menu = WebSheet.gameOptions(gameName(), compatibility.sys115, engineVersion(),
            WebSheet.section(T("Partida", "Game"),
                settingsMenu.speed(),
                settingsMenu.playerVersion("wolf3".equals(config.optString("formatFamily"))),
                WebSheet.item("screenshot", "camera", T("Captura de pantalla", "Screenshot"), T("Se guarda en ", "Saved to ") + screenshotPlace()),
                danger(WebSheet.item("title", "home", T("Volver al título", "Back to title"), null)),
                danger(WebSheet.item("exit", "exit", T("Salir del juego", "Exit game"), null))),
            WebSheet.named("display", settingsMenu.display()),
            settingsMenu.text(),
            settingsMenu.sound(),
            WebSheet.section(T("Controles", "Controls"),
                WebSheet.choice("style", "palette", T("Estilo", "Style"), null, "mando".equals(pad.style()) ? "mando" : "lemuroid", "mando|Xbox 360", T("lemuroid|Contorno", "lemuroid|Outline")),
                WebSheet.choice("opacity", "opacity", T("Opacidad", "Opacity"), null, String.valueOf(pad.opacity()), "25|25 %", "50|50 %", "75|75 %", "100|100 %"),
                WebSheet.toggle("vibrate", "vibrate", T("Vibración", "Vibration"), T("Al pulsar los botones", "On button press"), display.getBoolean("vibrate", false)),
                WebSheet.item("edit", "gamepad", T("Editar controles", "Edit controls"), T("Añadir, mover, cambiar de tamaño y ocultar botones", "Add, move, resize and hide buttons")),
                WebSheet.item("shareButtons", "gamepad", T("Usar estos botones en todos los juegos", "Use these buttons in every game"), T("Los juegos con botones propios los conservan", "Games with buttons of their own keep them")),
                WebSheet.choice("touch", "screen", T("Pantalla táctil", "Touch screen"), T("Qué hacen los dedos sobre el juego", "What fingers on the game do"), pad.touchMode(), T("direct|Directa", "direct|Direct"), "trackpad|Trackpad", T("gestures|Gestos", "gestures|Gestures"), T("off|No", "off|Off")),
                WebSheet.toggle("cursor", "sparkle", T("Mostrar cursor", "Show cursor"), T("En el modo trackpad se ve siempre", "Always shown in trackpad mode"), pad.cursorOn())),
            WebSheet.section("Plugins", pluginItems()),
            WebSheet.named("tools", WebSheet.section(T("Herramientas", "Tools"),
                WebSheet.item("map", "map", T("Explorar mapa", "Explore map"), null),
                counted(WebSheet.item("issues", "shield", T("Estado de compatibilidad", "Compatibility status"), null), issues.size()),
                WebSheet.item("check", "search", T("Comprobar juego", "Check game"), checkState()),
                WebSheet.item("log", "code", logLabel(), T("Para informar de un problema de este juego", "To report a problem with this game")))));
        WebSheet.openTab(menu, tab);
        WebSheet.image(menu, WebSheet.gameImage(this, gameDir));
        sheet.show(menu, a -> {
            String id = a.optString("id"), value = a.optString("value");
            if (id.startsWith("plugin:") && !a.optBoolean("closed")) {
                if (!new PluginStore(gameDir).setEnabled(id.substring(7), a.optBoolean("value"))) sheet.toast(T("No se pudo guardar el cambio", "The change could not be saved"));
                return;
            }
            switch (id) {
                case "scope": case "speed": case "playerVersion": case "scale": case "filter": case "position": case "brightness": case "contrast":
                case "saturation": case "scanlines": case "fps": case "font": case "textSize": case "lineSpacing": case "letterSpacing":
                case "textShadow": case "musicVolume": case "ambienceVolume": case "soundVolume": settingsMenu.change(id, a.opt("value")); return;
                case "style": pad.setStyle(value); return;
                case "opacity": pad.setOpacity(Integer.parseInt(value)); return;
                case "vibrate": display.edit().putBoolean("vibrate", a.optBoolean("value")).apply(); return;
                case "touch": pad.setTouchMode(value); return;
                case "cursor": pad.setCursor(a.optBoolean("value")); return;
            }
            if (!a.optBoolean("closed")) return;
            uiBlocked = false;
            switch (id) {
                case "reset": settingsMenu.reset(); options("display"); break;
                case "title": restart(); break;
                case "exit": confirmExit(); break;
                case "edit": heldX = heldY = 0; pad.startEditing(); break;
                case "shareButtons": pad.shareButtons(); sheet.toast(T("Botones guardados para todos los juegos", "Buttons saved for every game")); break;
                case "screenshot": handler.postDelayed(this::screenshot, 250); break;
                case "map": chooseMap(); break;
                case "issues": showIssues(); break;
                case "check": showCheck(); break;
                case "log": saveLog(); break;
            }
            immersive();
        });
    }

    /** One switch per installed plugin. They are read again here because the player may have changed them in this session. */
    JSONObject[] pluginItems() {
        if (plugins.isEmpty()) return new JSONObject[]{WebSheet.note("plugin:none", T("Este juego no tiene plugins. Se instalan desde la biblioteca, en el menú del juego.", "This game has no plugins. They are installed from the library, in the game's menu."))};
        java.util.Set<String> off = new PluginStore(gameDir).disabled();
        ArrayList<JSONObject> items = new ArrayList<>();
        items.add(WebSheet.note("plugin:note", T("Los cambios se aplican al volver a abrir el juego.", "Changes apply the next time the game is opened.")));
        for (PluginStore.Installed p : plugins)
            items.add(WebSheet.toggle("plugin:" + p.manifest.id, "plugin", p.manifest.name, p.manifest.detail(), !off.contains(p.manifest.id)));
        return items.toArray(new JSONObject[0]);
    }

    static JSONObject danger(JSONObject item) { try { item.put("style", "danger"); } catch (Exception ignored) {} return item; }
    static JSONObject counted(JSONObject item, int n) { try { item.put("count", n); } catch (Exception ignored) {} return item; }

    /** Where screenshot() writes: the gallery, or before Android 10 the app's own folder. */
    String screenshotPlace() {
        return Build.VERSION.SDK_INT >= 29 ? T("Imágenes › Wolfrium", "Pictures › Wolfrium") : "Android/data/" + getPackageName() + "/files/Pictures/Wolfrium";
    }

    /** Saves the game screen (without the touch controls) to {@link #screenshotPlace}. */
    void screenshot() {
        try {
            Bitmap full = game.captureScene();
            if (full == null) throw new IllegalStateException("No screen");
            int[] r = game.place.crop(); // the visible picture
            Bitmap shot = Bitmap.createBitmap(full, r[0], r[1], r[2], r[3]);
            if (shot != full) full.recycle();
            String name = "Wolfrium_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT).format(new java.util.Date()) + ".png";
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
                v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                v.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Wolfrium");
                android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) { shot.compress(Bitmap.CompressFormat.PNG, 100, out); }
            } else {
                File dir = new File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "Wolfrium");
                dir.mkdirs();
                try (java.io.OutputStream out = new java.io.FileOutputStream(new File(dir, name))) { shot.compress(Bitmap.CompressFormat.PNG, 100, out); }
            }
            shot.recycle();
            sheet.toast(T("Captura guardada en ", "Screenshot saved to ") + screenshotPlace());
        } catch (Exception e) { Log.e(TAG, "Screenshot", e); sheet.toast(T("No se pudo guardar la captura", "The screenshot could not be saved")); }
    }

    void chooseMap() {
        try {
            JSONArray settings = rows(0);
            JSONArray items = new JSONArray();
            for (int i = 0; i < settings.length(); i++)
                items.put(new JSONObject().put("id", String.valueOf(i)).put("num", i).put("label", settings.getJSONArray(i).getString(0).replace("MapData/", "")));
            JSONObject spec = new JSONObject().put("type", "list").put("icon", "map").put("title", T("Explorar mapa", "Explore map"))
                .put("subtitle", settings.length() + T(" mapas", " maps")).put("search", true).put("searchHint", T("Buscar por nombre o número", "Search by name or number")).put("items", items);
            sheet.show(spec, pick -> {
                if (!pick.optBoolean("closed") || pick.optString("id").startsWith("__")) { immersive(); return; }
                int w = Integer.parseInt(pick.optString("id"));
                try {
                    if (main != null) main.abort();
                    main = null; mainCommon = mainAutorun = -1; message = null; msgLayout = null; choiceItems = null; pics.clear(); zoomFrom = zoomTo = 1;
                    loadMap(w);
                    for (Actor a : actors.values()) if (a.page != null && a.page.optInt("trigger") == 1) haltedMap.add(a.id);
                    findSpawn();
                } catch (Exception e) { fatal(e); }
                immersive();
            });
        } catch (Exception e) { fatal(e); }
    }

    /** Nearest passable, unoccupied tile to the map centre. */
    void findSpawn() {
        for (int radius = 0; radius < mapW + mapH; radius++)
            for (int y = 0; y < mapH; y++) for (int x = 0; x < mapW; x++)
                if (Math.abs(x - mapW / 2) + Math.abs(y - mapH / 2) == radius && pass(x, y, 15) && blocker(hero, x * 2, y * 2) == null) {
                    hero.x = x * 2; hero.y = y * 2; hero.oldX = hero.x; hero.oldY = hero.y; hero.movedAt = 0; hero.resetMotion(); gatherParty();
                    return;
                }
    }

    // ---------------------------------------------------------------- Check game

    /** The check of this session, while it runs and after. */
    private GameCheck check;

    /** What GameCheck reads, copied here on the main thread. */
    private GameCheck.Game checkedGame() throws Exception {
        GameCheck.Game g = new GameCheck.Game();
        g.dir = gameDir;
        g.config = new JSONObject(config.toString());
        g.sys115 = compatibility.sys115;
        g.oldEngine = oldEngine();
        g.userDb = userDb; g.changeableDb = changeableDb; g.systemDb = systemDb;
        g.commonEvents = commonEvents; g.maps = maps; // never written after loading
        g.assets = new HashMap<>(assetPaths);
        g.overlay = overlay;
        g.version = engineVersion();
        StringBuilder names = new StringBuilder();
        for (PluginStore.Installed p : plugins)
            if (p.enabled) names.append(names.length() == 0 ? "" : ", ").append(p.manifest.name).append(' ').append(p.manifest.version);
        g.plugins = names.toString();
        return g;
    }

    private String checkKey() throws Exception {
        List<File> enabled = new ArrayList<>();
        for (PluginStore.Installed p : plugins) if (p.enabled) enabled.add(p.folder);
        return GameCheck.key(getPackageManager().getPackageInfo(getPackageName(), 0).versionCode, gameDir, enabled);
    }

    /** automatic: after the game opened, when there is no report for this app, data and plugins. */
    private void startCheck(boolean automatic) {
        if (gameDir == null || check != null && check.running()) return;
        try {
            String key = checkKey();
            if (automatic && !GameCheck.wanted(GameCheck.Status.of(gameDir), key)) return;
            GameCheck run = new GameCheck(checkedGame(), key);
            check = run;
            // A few seconds first, so that it does not slow the opening of the game.
            run.start(automatic ? 5000 : 0, () -> { if (automatic) runOnUiThread(this::checkEnded); });
        } catch (Exception e) { // never an error of the game
            Log.w(TAG, "Game check", e);
            if (!automatic) android.widget.Toast.makeText(this, T("No se pudo comprobar el juego", "The game could not be checked"), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void checkEnded() {
        GameCheck.Status s = GameCheck.Status.of(gameDir);
        if (destroyed || s == null || !s.done()) return;
        int n = s.problems();
        android.widget.Toast.makeText(this, n == 0 ? T("Juego comprobado: sin problemas", "Game checked: no problems found")
                : T("Juego comprobado, problemas: ", "Game checked, problems: ") + n + T(". Ver en Herramientas › Comprobar juego", ". See Tools › Check game"),
                android.widget.Toast.LENGTH_LONG).show();
    }

    /** The line under "Check game" in the menu. */
    private String checkState() {
        if (check != null && check.running()) return T("Comprobando… ", "Checking… ") + check.percent() + " %";
        GameCheck.Status s = gameDir == null ? null : GameCheck.Status.of(gameDir);
        if (check != null && check.failed()) return T("No se pudo comprobar", "Could not be checked");
        if (s == null || "unfinished".equals(s.state)) return T("Sin comprobar", "Not checked");
        if (!s.done()) return T("No se pudo comprobar", "Could not be checked");
        int n = s.problems();
        return n == 0 ? T("Sin problemas", "No problems found") : n == 1 ? T("1 problema", "1 problem") : n + T(" problemas", " problems");
    }

    void showCheck() {
        if (gameDir == null) { sheet.toast(T("Este juego no se puede comprobar", "This game cannot be checked")); return; }
        if (check != null && check.running()) {
            WebSheet.Answer closed = a -> immersive();
            sheet.show(dismissible(WebSheet.notice("info", T("Comprobando el juego", "Checking the game"),
                    check.percent() + " %. " + T("Puedes cerrar y seguir jugando.", "You can close this and keep playing."),
                    null, T("ok|Cerrar|primary", "ok|Close|primary"))), closed);
            showResultWhenDone(closed);
            return;
        }
        GameCheck.Status s = GameCheck.Status.of(gameDir);
        boolean failed = check != null && check.failed() || s != null && !s.done() && !"unfinished".equals(s.state);
        if (!failed && (s == null || "unfinished".equals(s.state))) { startCheck(false); if (check != null && (check.running() || check.failed())) showCheck(); return; }
        String report = null;
        if (s != null && failed == "failed".equals(s.state)) try { // not an older report, nor one without its end
            report = new String(java.nio.file.Files.readAllBytes(GameLog.checkOf(gameDir).toPath()), java.nio.charset.StandardCharsets.UTF_8);
            // The lists, without the header lines meant for Wolfrium.
            int lists = report.indexOf("\n== ");
            report = report.substring(lists >= 0 ? lists + 1 : report.indexOf("\n\n") + 2);
            if (report.length() > 12000) report = report.substring(0, 12000) + "…";
        } catch (Exception e) { Log.w(TAG, "Game check", e); }
        String message = failed ? T("No se pudo comprobar el juego. La partida no se ve afectada.", "The game could not be checked. Your game is not affected.")
                : s.problems() == 0 ? T("No se ha encontrado ningún problema.", "No problems were found.")
                : T("Cosas que Wolfrium no puede ejecutar: ", "Things Wolfrium cannot run: ") + s.cannotRun
                        + T("\nErrores del propio juego: ", "\nMistakes in the game itself: ") + s.mistakes
                        + T("\n\nEl registro que se guarda los incluye.", "\n\nThe saved log includes them.");
        JSONObject spec = dismissible(WebSheet.notice(failed || s.problems() > 0 ? "warning" : "success", T("Comprobar juego", "Check game"), message,
                !failed && s.problems() == 0 ? null : report,
                "log|" + logLabel() + "|ghost", T("again|Comprobar de nuevo|ghost", "again|Check again|ghost"), T("ok|Cerrar|primary", "ok|Close|primary")));
        try { spec.put("traceLabel", T("Lista", "List")); } catch (Exception ignored) {}
        sheet.show(spec, a -> {
            String id = a.optString("id");
            if ("log".equals(id)) { showCheck(); saveLog(); return; }
            if ("again".equals(id)) { startCheck(false); showCheck(); return; }
            immersive();
        });
    }

    /** The progress notice gives way to the result, unless it was closed or another screen took its place. */
    private void showResultWhenDone(WebSheet.Answer progress) {
        handler.postDelayed(() -> {
            if (destroyed || !sheet.showing(progress)) return;
            if (check.running()) showResultWhenDone(progress); else showCheck();
        }, 500);
    }

    private static JSONObject dismissible(JSONObject notice) {
        try { notice.put("dismissible", true); } catch (Exception ignored) {}
        return notice;
    }

    void showIssues() {
        StringBuilder s = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, Integer> e : issues.entrySet()) { if (n++ == 60) { s.append("…"); break; } s.append(e.getKey()).append(e.getValue() > 1 ? " ×" + e.getValue() : "").append('\n'); }
        JSONObject spec = issues.isEmpty()
            ? WebSheet.notice("success", T("Todo en orden", "All good"), T("Ninguna instrucción de esta partida se ha aproximado ni omitido.", "No instruction in this session was approximated or skipped."), null, T("ok|Cerrar|primary", "ok|Close|primary"))
            : WebSheet.notice("warning", T("Estado de compatibilidad", "Compatibility status"),
                AppLanguage.es()
                    ? issues.size() + (issues.size() == 1 ? " aviso" : " avisos") + " en esta sesión. Wolfrium sigue el comportamiento del Game.exe original; estos puntos aún se aproximan."
                    : issues.size() + (issues.size() == 1 ? " warning" : " warnings") + " in this session. Wolfrium follows the original Game.exe; these points are still approximated.",
                s.toString().trim(), T("ok|Cerrar|primary", "ok|Close|primary"));
        try { spec.put("dismissible", true).put("traceOpen", true).put("traceLabel", T("Avisos", "Warnings")); } catch (Exception ignored) {}
        sheet.show(spec, a -> immersive());
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) { immersive(); if (audioFocus != null) audioFocus.retry(); }
        // A dialog or another window can take the finger's UP event; release everything so no button stays held.
        else releaseInputs();
    }
    @Override protected void onPause() {
        super.onPause();
        paused = true;
        releaseInputs();
        android.view.Choreographer.getInstance().removeFrameCallback(tick);
        pauseTracks();
        audioFocus.abandon();
        logState();
        if (watch != null) watch.stop();
        log.flush(); // Android may end the app from here on
        if (savePush != null) savePush.now();
    }
    /** In the background the decoded images are the bulk of the memory; they are read again when drawn. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) images.evictAll();
    }
    /** The manifest keeps the activity through these changes: recreating it would lose the game in progress. */
    @SuppressWarnings("deprecation")
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        // Android puts the phone's language back as the default, and the resources of the wrapped context
        // (AppLanguage) do not follow the change (dark mode, density).
        AppLanguage.wrap(this);
        android.content.res.Configuration own = new android.content.res.Configuration(config);
        own.setLocale(Locale.getDefault());
        getResources().updateConfiguration(own, null);
        if (game == null) return;
        immersive();
        game.requestLayout();
        game.post(game::relayout);
    }
    void startLoop() {
        if (paused || manualFrames) return;
        android.view.Choreographer.getInstance().removeFrameCallback(tick);
        android.view.Choreographer.getInstance().postFrameCallback(tick);
    }
    @Override protected void onResume() {
        super.onResume();
        // A 60 Hz panel mode keeps one presentation deadline per WOLF tick.
        // Request it for this game window only. Do not switch resolution.
        android.view.Display panel = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode current = panel.getMode();
        for (android.view.Display.Mode mode : panel.getSupportedModes()) {
            if (mode.getPhysicalWidth() == current.getPhysicalWidth() &&
                mode.getPhysicalHeight() == current.getPhysicalHeight() &&
                Math.abs(mode.getRefreshRate() - 60f) < 0.1f) {
                android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = mode.getModeId();
                lp.preferredRefreshRate = 60f;
                getWindow().setAttributes(lp);
                break;
            }
        }
        paused = false; clock.reset();
        if (watch == null) watch = FreezeWatch.of(log, this::frozenAt);
        watch.start();
        audioFocus.request();
        resumeTracks();
        if (game != null && !manualFrames) {
            android.view.Choreographer choreographer = android.view.Choreographer.getInstance();
            choreographer.removeFrameCallback(tick);
            choreographer.postFrameCallback(tick);
        }
    }
    @Override protected void onDestroy() { destroyed = true; if (savePush != null) savePush.close(); if (check != null) check.stop(); GameLog.unwatch(log); if (watch != null) watch.stop(); handler.removeCallbacksAndMessages(null); for (MediaPlayer p : new MediaPlayer[]{music, ambience, musicOld, ambienceOld}) if (p != null) p.release(); if (sounds != null) sounds.release(); if (speech != null) speech.shutdown(); super.onDestroy(); }

    // ---------------------------------------------------------------- rendering

    /** Part of the step under way already walked (1 when standing), from the units left to the target. */
    /** Interpolated position in tiles. */
    float tileX(Actor a) { sync(a); return a.ux / (4f * TS); }
    float tileY(Actor a) { sync(a); return a.uy / (4f * TS); }
    float heroX() { return tileX(hero); }
    float heroY() { return tileY(hero); }
    // Scroll Screen (281): pixel offset from the hero-centred camera, animated; lock freezes the camera.
    float scrollFromX, scrollFromY, scrollToX, scrollToY, lockX, lockY;
    long scrollStart, scrollEnd;
    boolean scrollLocked;
    float scrollT() { return scrollEnd <= scrollStart ? 1 : Math.min(1, Math.max(0, (frameCount - scrollStart) / (float) (scrollEnd - scrollStart))); }
    float scrollX() { return scrollFromX + (scrollToX - scrollFromX) * scrollT(); }
    float scrollY() { return scrollFromY + (scrollToY - scrollFromY) * scrollT(); }
    float cameraX() { return scrollLocked ? lockX : Math.max(0, Math.min(heroX() * TS + TS / 2f - SW / 2f + scrollX(), mapW * TS - SW)); }
    float cameraY() { return scrollLocked ? lockY : Math.max(0, Math.min(heroY() * TS + TS / 2f - SH / 2f + scrollY(), mapH * TS - SH)); }

    /** 281: low nibble 0 move by args[1..2] tiles, 1 back to hero, 2 lock, 3 unlock; bits 4-7 speed, bit 8 wait, bit 9 pixel units. */
    @Override public int scroll(int flags, int dx, int dy) {
        int op = CommandOptions.scrollOperation(flags), unit = CommandOptions.scrollUnit(flags, TS);
        float x = scrollX(), y = scrollY();
        scrollFromX = x; scrollFromY = y;
        if (op == 0) { scrollToX = x + dx * unit; scrollToY = y + dy * unit; }
        else if (op == 1) { scrollToX = 0; scrollToY = 0; }
        else if (op == 2) { lockX = cameraX(); lockY = cameraY(); scrollLocked = true; return 0; }
        else if (op == 3) {
            if (scrollLocked) {
                scrollFromX = scrollToX = lockX - (heroX() * TS + TS / 2f - SW / 2f);
                scrollFromY = scrollToY = lockY - (heroY() * TS + TS / 2f - SH / 2f);
                scrollStart = scrollEnd = frameCount;
            }
            scrollLocked = false; return 0;
        }
        else { approximate(281, T("Desplazamiento de pantalla ", "Screen scroll ") + op); return 0; }
        if (scrollLocked) { scrollLocked = false; }
        float distance = Math.max(Math.abs(scrollToX - x), Math.abs(scrollToY - y));
        int frames = CommandOptions.scrollFrames(flags, distance);
        scrollStart = frameCount; scrollEnd = frameCount + frames;
        return CommandOptions.scrollWait(flags) ? frames : 0;
    }

    /**
     * Character pattern: walking alternates 0/2 per step with 1 in the second half (tied to move speed);
     * idle animation cycles 1,2,1,0 at the page's animation frequency.
     */
    class GameView extends View implements GroundWindow.Target {
        final Paint paint = new Paint(); final Rect src = new Rect(); final RectF dst = new RectF();
        final java.util.regex.Pattern fontSize = java.util.regex.Pattern.compile("\\\\f\\[(\\d+)\\]");
        /** Horizontal and vertical zoom of the game image (equal unless the player picked "Estirar"). */
        float scale = 1, scaleY = 1, offsetX, offsetY;
        /** The placement the fields above come from; null before layout. */
        ScreenPlacement place;
        /** "Suavizado" (options): every bitmap drawn filtered; null keeps the original sharp pixels. */
        android.graphics.DrawFilter smooth;

        GameView() { super(MainActivity.this); setContentDescription(T("Pantalla del juego", "Game screen")); paint.setFilterBitmap(false); setFocusable(true);
            setDefaultFocusHighlightEnabled(false); // after a keyboard or gamepad key Android whitened the whole screen
            applyFilter(); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { relayout(); }

        /** Zoom and position from the player's scale mode and position (ScreenPlacement). */
        void relayout() {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            place = ScreenPlacement.of(settings.text(GameSettings.SCALE), settings.text(GameSettings.POSITION), w, h, SW, SH);
            scale = place.scale; scaleY = place.scaleY; offsetX = place.offsetX; offsetY = place.offsetY;
            pad.layout(w, h, offsetX, offsetX + SW * scale);
            invalidate();
        }

        void applyFilter() {
            smooth = settings.on(GameSettings.SMOOTH) ? new android.graphics.PaintFlagsDrawFilter(0, Paint.FILTER_BITMAP_FLAG) : null;
            invalidate();
        }

        /** View coordinates to game pixels, or null outside the game image. */
        float[] toGame(float x, float y) { return place == null ? null : place.toGame(x, y); }

        @Override public boolean onTouchEvent(MotionEvent e) { return pad.touch(e); }
        @Override public boolean onHoverEvent(MotionEvent e) { return pad.hover(e) || super.onHoverEvent(e); }

        void blit(Canvas c, Bitmap b, int sx, int sy, int sw, int sh, float x, float y, float w, float h) {
            if (b == null || sx < 0 || sy < 0 || sx + sw > b.getWidth() || sy + sh > b.getHeight()) return;
            src.set(sx, sy, sx + sw, sy + sh); dst.set(x, y, x + w, y + h); c.drawBitmap(b, src, dst, paint);
        }

        void tile(Canvas c, int id, float x, float y, JSONObject ts) throws Exception {
            int h = TS / 2;
            if (id < 100000) { Bitmap b = bitmap(ts.getString("base")); if (b != null) blit(c, b, (id % 8) * TS, (id / 8) * TS, TS, TS, x, y, TS, TS); return; }
            int index = id / 100000 - 2;
            if (index < 0 || index >= 31) return;
            Bitmap b = bitmap(ts.getJSONArray("auto").getString(index));
            if (b == null) return;
            if (buildingGround && b.getWidth() / TS > 1)
                groundWindow.animated.set((int)(y/TS)*groundWindow.cols+(int)(x/TS));
            int anim = (int) (animationClock / 240) % Math.max(1, b.getWidth() / TS), modes = id % 10000;
            for (int q = 0, divisor = 1000; q < 4; q++, divisor /= 10)
                blit(c, b, anim * TS + (q % 2) * h, (modes / divisor % 10) * TS + (q / 2) * h, h, h, x + (q % 2) * h, y + (q / 2) * h, h, h);
        }

        void sprite(Canvas c, Actor actor, String name, float x, float y, int direction, int pattern, int alpha, boolean moving) {
            Bitmap b = bitmap(name);
            if (b == null) return;
            SpriteLayout layout = new SpriteLayout(name, config.optInt("animationPatterns", 3), config.optInt("spriteDirections", 8));
            int cw = b.getWidth() / layout.columns(), ch = b.getHeight() / 4;
            int row = layout.row(direction), column = layout.column(direction, pattern, moving);
            paint.setAlpha(alpha);
            ColorFilter previous = paint.getColorFilter();
            float flash = WolfEffects.characterFlash(actor.flashDuration, frameCount - actor.flashStart);
            float blink = actor.blinkKind == 2 ? WolfEffects.characterBlinkA(actor.blinkInterval, frameCount - actor.blinkStart)
                : actor.blinkKind == 3 ? WolfEffects.characterBlinkB(actor.blinkInterval, frameCount - actor.blinkStart) : 0;
            if (flash != 0 || blink != 0) {
                ColorMatrix color = new ColorMatrix();
                color.setScale(WolfEffects.colorScale(100 + actor.flashRgb[0] * flash + actor.blinkRgb[0] * blink) * screenTone.multiply(0, frameCount),
                    WolfEffects.colorScale(100 + actor.flashRgb[1] * flash + actor.blinkRgb[1] * blink) * screenTone.multiply(1, frameCount),
                    WolfEffects.colorScale(100 + actor.flashRgb[2] * flash + actor.blinkRgb[2] * blink) * screenTone.multiply(2, frameCount), 1);
                paint.setColorFilter(new ColorMatrixColorFilter(color));
            }
            blit(c, b, column * cw, row * ch, cw, ch, x * TS + TS / 2f - cw / 2f, y * TS + TS - ch, cw, ch);
            paint.setColorFilter(previous);
            paint.setAlpha(255);
        }

        void drawActor(Canvas c, Actor a, JSONObject ts) throws Exception {
            JSONObject p = a.page;
            // An event without an active page still exists: a sprite set by a route is drawn (Yukino's intro gives
            // the park's Ev13 Shuuhei, whose page needs later-game variables, a sprite and moves it; PC shows him).
            if (a.erased || p == null && (a.graphic == null || a.graphic.isEmpty())) return;
            int[] shake = WolfEffects.shake(a.shakeX, a.shakeY, a.shakeDuration, a.shakeTimes, frameCount - a.shakeStart - 1);
            float x = tileX(a) + shake[0] / (float) TS, y = tileY(a) + shake[1] / (float) TS;
            int flags = a.flags();
            if ((flags & 64) != 0) y -= .5f;
            if ((flags & 128) != 0) x -= .5f;
            y -= a.elevation(TS) / (float) TS;
            String graphic = graphicOf(a);
            if (!graphic.isEmpty()) {
                sprite(c, a, graphic, x, y, a.direction, pose(a), a.opacity, a.walk.walking());
            } else if (p != null && p.getLong("chip") != NO_CHIP) {
                // Map event graphic chip is a zero-based BaseChip cell, as are decoded map tile cells.
                // tileBase is the offset in chip commands/queries, not in this stored graphic index.
                tile(c, p.getInt("chip"), x * TS, y * TS, ts);
            }
        }

        void drawDialogs(Canvas c) {
            ui.paint.setTextSize(ui.font);
            if (message != null && msgLayout != null) {
                // Text only, at system variables 1/2; the pause cursor (upper-center) at 5/6 once typing stops.
                Memory.Ctx ctx = eventCtx(-1);
                float ox = msgX == -1 ? SW / 16f : msgX;
                float oy = msgY == -1 ? SH - msgLayout.height - SH / 12f : msgY;
                WolfText.draw(c, msgLayout, msgShown, ox, oy, ui.paint, textEnv, 255, true);
                if (msgPaused || msgDone()) {
                    int px = memory.get(9000005, ctx), py = memory.get(9000006, ctx);
                    float cx = px == -1 ? ox + msgLayout.width / 2 : px;
                    float cy = py == -1 ? oy + msgLayout.height + 4 : compatibility.pauseTop(oy, py, SH);
                    ui.pauseIcon(c, cx, cy + (ui.pause == null ? 0 : ui.pause.getHeight() / Math.max(1, ui.pauseFrames)), animationClock);
                }
            }
            if (choiceItems != null) {
                RectF r = choiceRect();
                ui.window(c, r.left, r.top, r.width(), r.height());
                if (compatibility.classicChoices) {
                    float tx = r.left + 14, ty = r.top + choiceTextTop();
                    ui.cursor(c, tx - 4, ty + choiceIndex * ui.line - 2, r.width() - 22, ui.font + 3, animationClock);
                    for (int i = 0; i < choiceItems.length; i++) {
                        String item = choiceItems[i];
                        float lx = item.contains("<C>") ? tx + (r.width() - 29 - ui.width(item)) / 2 : tx;
                        ui.text(c, item, lx, ty + i * ui.line + Math.round(ui.font * .9f), new int[]{0}, 255);
                    }
                } else if (choiceLayout3()) {
                    // 3.69 FUN_00968d60: the cursor covers the option's row (font high) plus min(Sys26, 4) / scale at the
                    // sides and 3 / scale above and below (Chamber 3.271: 2 and 1 units; Vampire Diary 3.248: 4 and 3 px).
                    int mx = choiceMargin(26), my = choiceMargin(27), s = choiceScale(), cx = Math.min(mx, 4) / s, cy = 3 / s;
                    float tx = r.left + mx, ty = r.top + my, tw = r.width() - 2 * mx;
                    ui.cursor(c, tx - cx, ty + choiceIndex * ui.line - cy, tw + 2 * cx, ui.font + 2 * cy, animationClock);
                    for (int i = 0; i < choiceItems.length; i++) {
                        String item = choiceItems[i];
                        float lx = item.contains("<C>") ? tx + (tw - ui.width(item)) / 2 : tx;
                        // Chamber 3.271 (Courier New 24 px at 2x): text top 14 px under the frame, baseline 19 px lower.
                        ui.text(c, item, lx, ty + i * ui.line + ui.font * 0.78f, new int[]{0}, 255);
                    }
                } else {
                    ui.cursor(c, r.left + 12, r.top + CHOICE_TOP + choiceIndex * ui.line, r.width() - 23, ui.line, animationClock);
                    for (int i = 0; i < choiceItems.length; i++) {
                        String item = choiceItems[i];
                        float lx = item.contains("<C>") ? r.left + (r.width() - ui.width(item)) / 2 : r.left + CHOICE_LEFT;
                        // Baseline: glyphs centred in the cursor row (PC: 29 px text, 36 px row, baseline 25 px down).
                        ui.text(c, item, lx, r.top + CHOICE_TOP + i * ui.line + (ui.line - ui.font) / 2f + ui.font * 0.78f, new int[]{0}, 255);
                    }
                }
            }
        }

        @Override protected void onDraw(Canvas c) {
            long beforeDraw = System.nanoTime();
            super.onDraw(c);
            effects.begin(c, place);
            drawGame(c);
            effects.end(c, place);
            if (pad.showsCursor(input.mouseSeen)) pad.drawCursor(c, offsetX + (input.mouseSeen ? input.mouseX : SW / 2) * scale, offsetY + (input.mouseSeen ? input.mouseY : SH / 2) * scaleY);
            pad.draw(c);
            effects.counter(c, place, getResources().getDisplayMetrics().density);
            draws++; drawNs += System.nanoTime() - beforeDraw;
            if (System.nanoTime() - beforeDraw > 700_000_000L) log.step("SLOW " + (System.nanoTime() - beforeDraw) / 1000000 + " ms to draw the screen");
        }

        void drawGame(Canvas c) {
            if (transition.frozen && !transition.running && frozenScreen != null) {
                c.drawBitmap(frozenScreen, 0, 0, null);
                return;
            }
            if (transition.toBlack(frameCount)) c.drawColor(Color.BLACK);
            else drawScene(c);
            int opacity = transition.opacity(frameCount);
            boolean black = transition.fromBlack(frameCount);
            if (transition.running && opacity > 0 && (black || frozenScreen != null))
                TransitionPainter.drawFrozen(c, frozenScreen, transitionMask, opacity, black,
                        SW, SH, offsetX, offsetY, scale, scaleY);
        }

        /** Current screen at the game's resolution (177 still scene, 1000 screenshots); null before layout. */
        Bitmap captureGameScreen() {
            // "fill" leaves part of the picture off the view: compose the whole game screen instead of reading it back.
            if (place != null && place.cropped() && !(transition.frozen && !transition.running && frozenScreen != null)) {
                Bitmap whole = Bitmap.createBitmap(SW, SH, Bitmap.Config.ARGB_8888);
                float x = offsetX, y = offsetY, sx = scale, sy = scaleY;
                offsetX = offsetY = 0; scale = scaleY = 1;
                try {
                    if (transition.toBlack(frameCount)) whole.eraseColor(Color.BLACK);
                    else drawScene(new Canvas(whole));
                } finally { offsetX = x; offsetY = y; scale = sx; scaleY = sy; }
                return whole;
            }
            Bitmap view = captureScene();
            if (view == null) return null;
            Bitmap out = Bitmap.createBitmap(SW, SH, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.scale(1f / scale, 1f / scaleY); c.translate(-offsetX, -offsetY);
            c.drawBitmap(view, 0, 0, new Paint(Paint.FILTER_BITMAP_FLAG));
            view.recycle();
            return out;
        }

        /** Current screen in view pixels (for Prepare Transition); null before the view is laid out. */
        Bitmap captureScene() {
            if (getWidth() <= 0 || getHeight() <= 0) return null;
            Bitmap b = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            drawGame(c);
            return b;
        }

        /** Map, pictures, dialogs and screen effects in view pixels (letterboxed to the game screen). */
        void drawScene(Canvas c) {
            c.drawColor(Color.BLACK);
            if (map == null) return;
            if (buffer == null || buffer.getWidth() != SW || buffer.getHeight() != SH) { buffer = Bitmap.createBitmap(SW, SH, Bitmap.Config.ARGB_8888); bufferCanvas = new Canvas(buffer); }
            // Screen colour (ScreenTone, measured): below 100 multiplies the map layer only (tiles and characters,
            // through `paint` in drawMap); above 100 adds to everything drawn so far (background, map, negative pictures).
            if (screenTone.multiplies(frameCount)) {
                ColorMatrix m = new ColorMatrix();
                m.setScale(screenTone.multiply(0, frameCount), screenTone.multiply(1, frameCount), screenTone.multiply(2, frameCount), 1);
                paint.setColorFilter(new ColorMatrixColorFilter(m));
            }
            long beforeMap = System.nanoTime();
            if (stillScene != null) { bufferCanvas.drawBitmap(stillScene, 0, 0, null); paint.setColorFilter(null); }
            else try { drawMap(bufferCanvas); } catch (Exception ex) { drawingError("Draw map", ex); } finally { paint.setColorFilter(null); }
            mapNs += System.nanoTime()-beforeMap;
            if (screenTone.adds(frameCount)) {
                Paint add = new Paint();
                add.setColor(Color.rgb(Math.round(screenTone.add(0, frameCount)), Math.round(screenTone.add(1, frameCount)), Math.round(screenTone.add(2, frameCount))));
                add.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
                bufferCanvas.drawRect(0, 0, SW, SH, add);
            }
            // The player composes the frame at the game's resolution and scales the finished screen to the window
            // (Aika: a portrait built from a body and face-part pictures shows no seams on PC). Scaling each picture
            // to the view on its own put the parts' edges on different view pixels and let the body show through.
            // On a hardware canvas the scene is recorded into a RenderNode with its own SW x SH layer (GPU), drawn
            // scaled once; software canvases (captures) keep drawing directly.
            if (Build.VERSION.SDK_INT >= 29 && c.isHardwareAccelerated()) {
                if (sceneNode == null) sceneNode = new RenderNode("WolfriumScene");
                if (sceneLayerPaint == null) sceneLayerPaint = new Paint();
                sceneLayerPaint.setFilterBitmap(smooth != null || scale != Math.round(scale) || scaleY != Math.round(scaleY));
                sceneNode.setUseCompositingLayer(true, sceneLayerPaint);
                sceneNode.setPosition(0, 0, SW, SH);
                RecordingCanvas rc = sceneNode.beginRecording(SW, SH);
                try { composeScene(rc); } finally { sceneNode.endRecording(); }
                c.save();
                c.translate(offsetX, offsetY); c.scale(scale, scaleY);
                c.drawRenderNode(sceneNode);
                c.restore();
                return;
            }
            c.save();
            try {
                c.translate(offsetX, offsetY); c.scale(scale, scaleY);
                composeScene(c);
            } finally { c.restore(); }
        }

        RenderNode sceneNode;
        Paint sceneLayerPaint;

        /** Background, pictures, dialogs and flash in game coordinates (0..SW, 0..SH). */
        void composeScene(Canvas c) {
            c.save();
            try {
                c.clipRect(0, 0, SW, SH);
                if (smooth != null) c.setDrawFilter(smooth);
                float zoom = zoomFrom + (zoomTo - zoomFrom) * zoomT();
                c.save(); c.scale(zoom, zoom, zoomCx, zoomCy);
                c.drawBitmap(buffer, 0, 0, paint); c.restore();
                pics.draw(c, 0, 99999, frameCount, ui);
                drawDialogs(c);
                pics.draw(c, 100000, Integer.MAX_VALUE, frameCount, ui);
                // Flash: the whole screen blends towards the flash colour (positive pictures included).
                TransitionPainter.flash(c, screenTone, frameCount, SW, SH);
            } catch (Exception ex) { drawingError("Draw", ex); } finally { c.setDrawFilter(null); c.restore(); }
        }

        Bitmap buffer;
        Canvas bufferCanvas;
        Bitmap ground;
        MapChips groundMap;
        int groundRevision;
        boolean buildingGround, disableGround;
        GroundWindow groundWindow;
        Canvas groundCanvas, copyTarget;
        JSONObject groundTileset;
        final Paint blackCell = new Paint();

        // Recompose a single cell from black so transparent/animated tiles cannot
        // leave behind pixels from an earlier use of the same slot.
        @Override public void cell(int x,int y,int sx,int sy) throws Exception {
            int px=sx*TS, py=sy*TS;
            groundCanvas.drawRect(px,py,px+TS,py+TS,blackCell);
            int index=x*mapH+y;
            for(int l=0;l<layers;l++,index+=mapW*mapH)
                tile(groundCanvas,tileData[index],px,py,groundTileset);
        }
        @Override public void copy(int sx,int sy,int w,int h,int x,int y) {
            blit(copyTarget,ground,sx*TS,sy*TS,w*TS,h*TS,x*TS,y*TS,w*TS,h*TS);
        }
        void paintTiles(Canvas c, JSONObject ts, int x0, int y0, int x1, int y1) throws Exception {
            for (int l = 0; l < layers; l++) for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++)
                tile(c, tileData[l * mapW * mapH + x * mapH + y], x * TS, y * TS, ts);
        }
        // Keep only the opaque layer under the actors. Scroll by recycling entire cells.
        // Negative background pictures and colour transforms require direct compositing.
        void groundTiles(Canvas c, JSONObject ts, int x0, int y0, int x1, int y1) throws Exception {
            // The cache composes cells over black: a panorama under the chips must stay visible.
            if (disableGround || panorama!=null || paint.getColorFilter()!=null || pics.map.floorKey(-100000)!=null ||
                    x1<=x0 || y1<=y0 || (long)(SW+10*TS)*(SH+10*TS)>4_000_000L) {
                paintTiles(c,ts,x0,y0,x1,y1);
                return;
            }
            int cols=(SW+TS-1)/TS+3, rows=(SH+TS-1)/TS+3;
            if (x1-x0>cols || y1-y0>rows) {
                paintTiles(c,ts,x0,y0,x1,y1);
                return;
            }
            if (ground==null || ground.getWidth()!=cols*TS || ground.getHeight()!=rows*TS ||
                    groundWindow.cols!=cols || groundWindow.rows!=rows) {
                try {
                    ground=Bitmap.createBitmap(cols*TS,rows*TS,Bitmap.Config.ARGB_8888);
                    ground.setHasAlpha(false);
                    groundCanvas=new Canvas(ground);
                    groundWindow=new GroundWindow(cols,rows);
                } catch (OutOfMemoryError ex) {
                    ground=null; groundCanvas=null; disableGround=true;
                    paintTiles(c,ts,x0,y0,x1,y1);
                    return;
                }
            }
            if (groundMap!=chips || groundRevision!=chips.revision || groundTileset!=ts) {
                groundWindow.clear();
                groundMap=chips;
                groundRevision=chips.revision;
                groundTileset=ts;
            }
            buildingGround=true;
            copyTarget=c;
            try { groundWindow.update(this,x0,y0,x1,y1,animationClock/240); }
            finally { buildingGround=false; copyTarget=null; }
        }

        /**
         * Map, characters and overlay tiles at native resolution; scaled once to avoid tile seams.
         * Order per the editor manual: ▲ chips hide characters whose Y is the same or smaller (drawn row by row),
         * ★ chips draw above every character; chips on higher layers inherit ▲/★ from lower ones.
         */
        void drawMap(Canvas c) throws Exception {
            c.drawColor(Color.BLACK);
            drawPanorama(c);
            pics.draw(c, Integer.MIN_VALUE, -100000, frameCount, ui);
            float hx = heroX(), hy = heroY(), ox = Math.round(cameraX()), oy = Math.round(cameraY());
            int sx = shakeX.pixels(TS), sy = shakeY.pixels(TS);
            c.save(); c.translate(-ox + sx, -oy + sy);
            JSONObject ts = tilesets.getJSONObject(tilesetId);
            int x0 = Math.max(0, (int) (ox - sx) / TS - 1), y0 = Math.max(0, (int) (oy - sy) / TS - 1);
            int x1 = Math.min(mapW, (int) (ox - sx + SW) / TS + 2), y1 = Math.min(mapH, (int) (oy - sy + SH) / TS + 2);
            groundTiles(c,ts,x0,y0,x1,y1);
            // The original player shakes map/characters but leaves pictures at fixed screen coordinates.
            c.save(); c.translate(ox - sx, oy - sy); pics.draw(c, -99999, -1, frameCount, ui); c.restore();
            ArrayList<Actor> sorted = new ArrayList<>();
            for (Actor a : actors.values()) if (!a.erased && (a.page != null || a.graphic != null && !a.graphic.isEmpty())) sorted.add(a);
            if (!heroGraphic.isEmpty()) sorted.add(hero);
            for (int k = 0; k < party.length && k < followers.size(); k++) if (!followers.get(k).isEmpty()) sorted.add(party[k]);
            sorted.sort(Comparator.comparingDouble(a -> drawY(a) + ((a.flags() & 16) != 0 ? 100000 : 0)));
            int next = 0;
            for (int row = y0; row < y1 + 2; row++) {
                while (next < sorted.size() && (sorted.get(next).flags() & 16) == 0 && Math.round(drawY(sorted.get(next))) <= row) drawCharacter(c, sorted.get(next++), ts, hx, hy);
                if (row >= y0 && row < y1) for (int x = x0; x < x1; x++) overlay(c, x, row, TileRules.TRIANGLE, ts);
            }
            while (next < sorted.size()) drawCharacter(c, sorted.get(next++), ts, hx, hy);
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) overlay(c, x, y, TileRules.STAR, ts);
            c.restore();
        }

        /**
         * The panorama as the 3.69 player draws it: one rectangle of the image's
         * size at the screen origin; inside it the image wraps, offset by the camera when linked to the map, fixed
         * otherwise. A 512x384 image on a 320x240 screen with the camera at (320,240) showed image (320,240) at the
         * origin and wrapped at 512/384; a 200x150 image covered only screen (0..199, 0..149).
         */
        private final Matrix panoramaMatrix = new Matrix();
        void drawPanorama(Canvas c) {
            if (panorama == null) return;
            int w = panorama.getWidth(), h = panorama.getHeight();
            int ox = panoramaLinked ? Math.floorMod(Math.round(cameraX()), w) : 0, oy = panoramaLinked ? Math.floorMod(Math.round(cameraY()), h) : 0;
            panoramaMatrix.setTranslate(-ox, -oy);
            panoramaPaint.getShader().setLocalMatrix(panoramaMatrix);
            c.drawRect(0, 0, Math.min(w, SW), Math.min(h, SH), panoramaPaint);
        }

        /** Redraws a cell from the first layer carrying the given property upward (inherited by higher layers). */
        void overlay(Canvas c, int x, int y, int property, JSONObject ts) throws Exception {
            boolean on = false;
            for (int l = 0; l < layers; l++) {
                int id = tileData[l * mapW * mapH + x * mapH + y];
                if (TileRules.empty(id)) continue;
                int f = TileRules.flag(id, tileFlags, tileBase);
                if (property == TileRules.TRIANGLE && (f & TileRules.STAR) != 0) return;
                on |= (f & property) != 0;
                if (on) tile(c, id, x * TS, y * TS, ts);
            }
        }

        float drawY(Actor a) { return tileY(a); }

        void drawCharacter(Canvas c, Actor a, JSONObject ts, float hx, float hy) throws Exception {
            if (a == hero) {
                int[] shake = WolfEffects.shake(hero.shakeX, hero.shakeY, hero.shakeDuration, hero.shakeTimes, frameCount - hero.shakeStart - 1);
                sprite(c, hero, heroGraphic, hx + shake[0] / (float) TS, hy + (shake[1] - hero.elevation(TS)) / (float) TS, hero.direction,
                    pose(hero), hero.opacity, hero.walk.walking());
            }
            else if (a.id <= -3 && a.id >= -7) {
                int k = -3 - a.id;
                sprite(c, a, followers.get(k), tileX(a), tileY(a) - a.elevation(TS) / (float) TS, a.direction,
                    pose(a), followerOpacity, a.walk.walking());
            }
            else drawActor(c, a, ts);
        }
    }
}
