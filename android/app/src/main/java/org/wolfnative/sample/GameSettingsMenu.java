package org.wolfnative.sample;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

/** The player settings in the game's options sheet: what it shows and what a choice changes. */
final class GameSettingsMenu {
    private static String T(String es, String en) { return AppLanguage.tr(es, en); }

    private final MainActivity host;
    private final GameSettings settings;
    /** "Apply changes to": this game, or all games. */
    private boolean thisGame;

    GameSettingsMenu(MainActivity host, GameSettings settings) {
        this.host = host;
        this.settings = settings;
        thisGame = settings.overridden();
    }

    /** The settings kept in SharedPreferences "display". */
    static GameSettings settings(Context context, File gameDir) {
        SharedPreferences prefs = context.getSharedPreferences("display", Context.MODE_PRIVATE);
        return new GameSettings(new GameSettings.Store() {
            public Object get(String key) { return prefs.getAll().get(key); }
            public void put(String key, Object value) {
                SharedPreferences.Editor edit = prefs.edit();
                if (value instanceof Integer) edit.putInt(key, (Integer) value);
                else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
                else edit.putString(key, String.valueOf(value));
                edit.apply();
            }
            public void remove(String key) { prefs.edit().remove(key).apply(); }
        }, GameSettings.id(gameDir));
    }

    private JSONObject choice(String key, String icon, String label, String detail, String... options) {
        String value = GameSettings.SMOOTH.equals(key) ? (settings.on(key) ? "smooth" : "sharp")
                : GameSettings.SCALE.equals(key) || GameSettings.POSITION.equals(key) || GameSettings.SCANLINES.equals(key)
                || GameSettings.FONT.equals(key) || GameSettings.TEXT_SHADOW.equals(key) ? settings.text(key)
                : String.valueOf(settings.number(key));
        return WebSheet.choice(key, icon, label, detail, value, options);
    }

    private static String[] percents(int... values) {
        String[] out = new String[values.length];
        for (int i = 0; i < values.length; i++) out[i] = values[i] + "|" + values[i] + " %";
        return out;
    }

    private static String[] steps(int... values) {
        String[] out = new String[values.length];
        for (int i = 0; i < values.length; i++) out[i] = values[i] + "|" + (values[i] > 0 ? "+" : "") + values[i];
        return out;
    }

    JSONObject speed() {
        return choice(GameSettings.SPEED, "fast", T("Velocidad", "Speed"), T("Acelera textos, animaciones y combates", "Speeds up text, animations and battles"),
                "1|1×", "2|2×", "3|3×", "4|4×", "8|8×");
    }

    JSONObject playerVersion(boolean wolf3) {
        String label = T("Versión del reproductor", "Player version");
        String detail = T("Solo este juego. Se aplica al volver a abrirlo", "This game only. Applies after reopening the game");
        return wolf3 ? choice(GameSettings.PLAYER_VERSION, "code", label, detail, "0|Auto", "327|3.27", "350|3.50", "369|3.69", "373|3.73")
                : choice(GameSettings.PLAYER_VERSION, "code", label, detail, "0|Auto", "220|2.20", "222|2.22");
    }

    JSONObject display() {
        return WebSheet.section(T("Pantalla", "Display"),
                WebSheet.choice("scope", "settings", T("Aplicar cambios a", "Apply changes to"), T("Pantalla, texto, sonido y velocidad", "Display, text, sound and speed"),
                        thisGame ? "game" : "all", T("all|Todos los juegos", "all|All games"), T("game|Este juego", "game|This game")),
                WebSheet.item("reset", "refresh", T("Restablecer este juego", "Reset this game's settings"), T("Vuelve a los ajustes de todos los juegos", "Back to the settings for all games")),
                choice(GameSettings.SCALE, "screen", T("Escala", "Scale"), null, T("fit|Ajustar", "fit|Fit"), T("integer|Píxel exacto", "integer|Pixel-exact"),
                        T("stretch|Estirar", "stretch|Stretch"), T("fill|Llenar", "fill|Fill"), "4:3", "16:9"),
                choice(GameSettings.POSITION, "screen", T("Posición", "Position"), T("Cuando sobra espacio a los lados", "When there is room at the sides"),
                        T("left|Izquierda", "left|Left"), T("center|Centro", "center|Centre"), T("right|Derecha", "right|Right")),
                choice(GameSettings.SMOOTH, "sparkle", T("Filtro", "Filter"), null, T("sharp|Nítido", "sharp|Sharp"), T("smooth|Suavizado", "smooth|Smooth")),
                choice(GameSettings.BRIGHTNESS, "sun", T("Brillo", "Brightness"), null, percents(80, 90, 100, 110, 125)),
                choice(GameSettings.CONTRAST, "opacity", T("Contraste", "Contrast"), null, percents(80, 90, 100, 110, 125)),
                choice(GameSettings.SATURATION, "palette", T("Saturación", "Saturation"), null, percents(0, 50, 100, 125, 150)),
                choice(GameSettings.SCANLINES, "screen", T("Líneas de barrido", "Scanlines"), null, T("off|No", "off|Off"), T("light|Suaves", "light|Light"), T("strong|Fuertes", "strong|Strong")),
                WebSheet.toggle(GameSettings.FPS, "fast", T("Contador de FPS", "FPS counter"), null, settings.on(GameSettings.FPS)));
    }

    JSONObject text() {
        List<String> fonts = new ArrayList<>();
        fonts.add(T("game|Del juego", "game|Game's fonts"));
        fonts.add(T("builtin|Integrada", "builtin|Built-in"));
        for (Map.Entry<String, String> font : GameFonts.imported(new File(host.getFilesDir(), "fonts")).entrySet())
            fonts.add(font.getKey() + "|" + font.getValue());
        return WebSheet.section(T("Texto", "Text"),
                choice(GameSettings.FONT, "font", T("Fuente", "Font"), T("Importa más en los ajustes de la biblioteca", "Import more in the library's settings"), fonts.toArray(new String[0])),
                choice(GameSettings.TEXT_SIZE, "font", T("Tamaño del texto", "Text size"), null, percents(80, 90, 100, 110, 120)),
                choice(GameSettings.LINE_SPACING, "font", T("Interlineado", "Line spacing"), T("Píxeles del juego", "Game pixels"), steps(-4, -2, 0, 2, 4, 6, 8)),
                choice(GameSettings.LETTER_SPACING, "font", T("Espacio entre letras", "Letter spacing"), T("Píxeles del juego", "Game pixels"), steps(-2, -1, 0, 1, 2, 3, 4)),
                choice(GameSettings.TEXT_SHADOW, "font", T("Sombra del texto", "Text shadow"), null, T("auto|Auto", "auto|Auto"), T("off|No", "off|Off"), T("on|Sí", "on|On")));
    }

    JSONObject sound() {
        return WebSheet.section(T("Sonido", "Sound"),
                choice(GameSettings.MUSIC_VOLUME, "bell", T("Música", "Music"), null, percents(0, 25, 50, 75, 100)),
                choice(GameSettings.AMBIENCE_VOLUME, "bell", T("Ambiente", "Ambience"), null, percents(0, 25, 50, 75, 100)),
                choice(GameSettings.SOUND_VOLUME, "bell", T("Efectos de sonido", "Sound effects"), null, percents(0, 25, 50, 75, 100)));
    }

    /** A choice or toggle of the sheet (value: its option id, or the toggle's state). */
    void change(String id, Object value) {
        if ("scope".equals(id)) { thisGame = "game".equals(value); return; }
        String key = "filter".equals(id) ? GameSettings.SMOOTH : id;
        if ("filter".equals(id) || GameSettings.SMOOTH.equals(id)) value = "smooth".equals(value);
        settings.set(key, value, thisGame || GameSettings.PLAYER_VERSION.equals(key));
        host.applySettings();
    }

    void reset() {
        settings.reset();
        thisGame = false;
        host.applySettings();
        host.sheet.toast(T("Ajustes de este juego restablecidos", "This game's settings were reset"));
    }
}
