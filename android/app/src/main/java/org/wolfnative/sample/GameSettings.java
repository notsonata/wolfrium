package org.wolfnative.sample;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Player settings, each resolved as: this game's value, else the value for all games, else the default. The defaults are
 * Wolfrium's behaviour without the setting. A stored value of the wrong type or out of range is ignored. No Android
 * types: the store is SharedPreferences "display" in the app, whose older keys (speed, scale, smooth) stay valid.
 */
final class GameSettings {
    /** Integer, Boolean or String values by key; null when absent. */
    interface Store {
        Object get(String key);
        void put(String key, Object value);
        void remove(String key);
    }

    static final String SPEED = "speed", SCALE = "scale", SMOOTH = "smooth", POSITION = "position",
            BRIGHTNESS = "brightness", CONTRAST = "contrast", SATURATION = "saturation", SCANLINES = "scanlines", FPS = "fps",
            FONT = "font", TEXT_SIZE = "textSize", LINE_SPACING = "lineSpacing", LETTER_SPACING = "letterSpacing",
            TEXT_SHADOW = "textShadow", MUSIC_VOLUME = "musicVolume", AMBIENCE_VOLUME = "ambienceVolume",
            SOUND_VOLUME = "soundVolume", PLAYER_VERSION = "playerVersion";

    private static final class Option {
        final Object fallback;
        final Predicate<Object> valid;
        Option(Object fallback, Predicate<Object> valid) { this.fallback = fallback; this.valid = valid; }
    }

    private static final Map<String, Option> OPTIONS = new LinkedHashMap<>();
    private static void number(String key, int fallback, int min, int max) {
        OPTIONS.put(key, new Option(fallback, v -> v instanceof Integer && (Integer) v >= min && (Integer) v <= max));
    }
    private static void word(String key, String... allowed) {
        OPTIONS.put(key, new Option(allowed[0], v -> v instanceof String && java.util.Arrays.asList(allowed).contains(v)));
    }
    private static void flag(String key) { OPTIONS.put(key, new Option(false, v -> v instanceof Boolean)); }
    static {
        OPTIONS.put(SPEED, new Option(1, v -> v instanceof Integer && java.util.Arrays.asList(1, 2, 3, 4, 8).contains(v)));
        word(SCALE, "fit", "integer", "stretch", "fill", "4:3", "16:9");
        flag(SMOOTH);
        word(POSITION, "center", "left", "right");
        number(BRIGHTNESS, 100, 50, 150);
        number(CONTRAST, 100, 50, 150);
        number(SATURATION, 100, 0, 200);
        word(SCANLINES, "off", "light", "strong");
        flag(FPS);
        // "game", "builtin" or the file name of a font imported in the library's settings.
        OPTIONS.put(FONT, new Option("game", v -> v instanceof String
                && ("game".equals(v) || "builtin".equals(v) || ((String) v).matches("[^/\\\\]+\\.(?i:ttf|otf|ttc)"))));
        number(TEXT_SIZE, 100, 80, 120);
        number(LINE_SPACING, 0, -4, 8);
        number(LETTER_SPACING, 0, -2, 4);
        word(TEXT_SHADOW, "auto", "off", "on");
        number(MUSIC_VOLUME, 100, 0, 100);
        number(AMBIENCE_VOLUME, 100, 0, 100);
        number(SOUND_VOLUME, 100, 0, 100);
        // 0: automatic. Whether it suits the game's format family is checked by playerVersionFits.
        OPTIONS.put(PLAYER_VERSION, new Option(0, v -> v instanceof Integer
                && ((Integer) v == 0 || playerVersionFits((Integer) v, false) || playerVersionFits((Integer) v, true))));
    }

    private final Store store;
    private final String prefix;
    /** Resolved values: text layout and drawing read them often. */
    private final Map<String, Object> resolved = new HashMap<>();

    GameSettings(Store store, String gameId) {
        this.store = store;
        this.prefix = "game." + gameId + ".";
    }

    /** An imported game is known by its folder; a per-game APK has one game. */
    static String id(File gameDir) { return gameDir == null ? "apk" : gameDir.getName(); }

    /** The player builds loadData accepts for a format family (WOLF 3: 3.xx; WOLF 2: 2.20 and 2.22). */
    static boolean playerVersionFits(int build, boolean wolf3) {
        return wolf3 ? build >= 300 && build < 400 : build == 220 || build == 222;
    }

    private Object value(String key) {
        Object value = resolved.get(key);
        if (value != null) return value;
        Option option = OPTIONS.get(key);
        value = store.get(prefix + key);
        if (value == null || !option.valid.test(value)) value = store.get(key);
        if (value == null || !option.valid.test(value)) value = option.fallback;
        resolved.put(key, value);
        return value;
    }

    int number(String key) { return (Integer) value(key); }
    boolean on(String key) { return (Boolean) value(key); }
    String text(String key) { return (String) value(key); }

    /**
     * Stores a choice: a value of the key's type, or its text. For all games it also drops this game's own value, so the
     * new one is what the player sees. Anything invalid is not stored.
     */
    void set(String key, Object value, boolean thisGame) {
        Option option = OPTIONS.get(key);
        if (option == null) return;
        if (option.fallback instanceof Integer && value instanceof String)
            try { value = Integer.valueOf((String) value); } catch (NumberFormatException e) { return; }
        if (value == null || !option.valid.test(value)) return;
        if (thisGame) store.put(prefix + key, value);
        else { store.put(key, value); store.remove(prefix + key); }
        resolved.remove(key);
    }

    /** Drops every value of this game: it follows the settings for all games again. */
    void reset() {
        for (String key : OPTIONS.keySet()) store.remove(prefix + key);
        resolved.clear();
    }

    /** Whether this game has values of its own. The player version is always per game and does not count. */
    boolean overridden() {
        for (String key : OPTIONS.keySet()) if (!PLAYER_VERSION.equals(key) && store.get(prefix + key) != null) return true;
        return false;
    }

    /** Reads the store again (the library's settings write the values for all games). */
    void refresh() { resolved.clear(); }

    /** A game's own volume (0..1) scaled by the player's volume setting. */
    float volume(String key, float game) { return Math.max(0, Math.min(1, game)) * (number(key) / 100f); }

    /**
     * Android ColorMatrix (4x5) for brightness, contrast and saturation in percent, applied in the order saturation,
     * contrast, brightness. Null when all are 100: nothing to apply.
     */
    static float[] colorMatrix(int brightness, int contrast, int saturation) {
        if (brightness == 100 && contrast == 100 && saturation == 100) return null;
        float b = brightness / 100f, c = contrast / 100f, s = saturation / 100f;
        float[] luma = {0.213f, 0.715f, 0.072f};
        float[] matrix = new float[20];
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++)
                matrix[row * 5 + column] = b * c * ((1 - s) * luma[column] + (row == column ? s : 0));
            matrix[row * 5 + 4] = b * 128 * (1 - c);
        }
        matrix[18] = 1;
        return matrix;
    }
}
