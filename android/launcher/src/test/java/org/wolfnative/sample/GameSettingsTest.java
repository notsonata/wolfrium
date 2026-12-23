package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class GameSettingsTest {
    private final Map<String, Object> values = new HashMap<>();
    private final GameSettings.Store store = new GameSettings.Store() {
        public Object get(String key) { return values.get(key); }
        public void put(String key, Object value) { values.put(key, value); }
        public void remove(String key) { values.remove(key); }
    };
    private GameSettings game(String id) { return new GameSettings(store, id); }

    @Test public void defaultsAreTodaysBehaviour() {
        GameSettings s = game("a");
        assertEquals(1, s.number(GameSettings.SPEED));
        assertEquals("fit", s.text(GameSettings.SCALE));
        assertFalse(s.on(GameSettings.SMOOTH));
        assertEquals("center", s.text(GameSettings.POSITION));
        assertEquals("game", s.text(GameSettings.FONT));
        assertEquals(100, s.number(GameSettings.TEXT_SIZE));
        assertEquals(0, s.number(GameSettings.LINE_SPACING));
        assertEquals(0, s.number(GameSettings.LETTER_SPACING));
        assertEquals("auto", s.text(GameSettings.TEXT_SHADOW));
        assertEquals("off", s.text(GameSettings.SCANLINES));
        assertFalse(s.on(GameSettings.FPS));
        assertEquals(0, s.number(GameSettings.PLAYER_VERSION));
        assertEquals(0.37f, s.volume(GameSettings.MUSIC_VOLUME, 0.37f), 0);
        assertNull(GameSettings.colorMatrix(s.number(GameSettings.BRIGHTNESS), s.number(GameSettings.CONTRAST), s.number(GameSettings.SATURATION)));
        assertTrue(values.isEmpty());
    }

    @Test public void gameOverridesGlobalOverridesDefault() {
        values.put("speed", 2);
        values.put("smooth", true);
        values.put("scale", "stretch");
        assertEquals(2, game("a").number(GameSettings.SPEED));
        assertTrue(game("a").on(GameSettings.SMOOTH));
        game("a").set(GameSettings.SPEED, "8", true);
        game("a").set(GameSettings.SCALE, "fill", true);
        assertEquals(8, game("a").number(GameSettings.SPEED));
        assertEquals("fill", game("a").text(GameSettings.SCALE));
        assertEquals(2, game("b").number(GameSettings.SPEED));
        assertEquals("stretch", game("b").text(GameSettings.SCALE));
        assertEquals(Integer.valueOf(2), values.get("speed"));
    }

    @Test public void writingForAllGamesDropsThisGamesValue() {
        GameSettings a = game("a"), b = game("b");
        a.set(GameSettings.SPEED, 4, true);
        b.set(GameSettings.SPEED, 3, true);
        a.set(GameSettings.SPEED, 2, false);
        assertEquals(2, a.number(GameSettings.SPEED));
        assertEquals(3, game("b").number(GameSettings.SPEED));
        assertFalse(a.overridden());
    }

    @Test public void resetRemovesOnlyThisGamesValues() {
        values.put("speed", 2);
        GameSettings a = game("a");
        a.set(GameSettings.SPEED, 4, true);
        a.set(GameSettings.FPS, true, true);
        a.set(GameSettings.PLAYER_VERSION, "350", true);
        game("a.b").set(GameSettings.SPEED, 3, true); // an id that starts like "a."
        assertTrue(a.overridden());
        a.reset();
        assertFalse(a.overridden());
        assertEquals(2, a.number(GameSettings.SPEED));
        assertFalse(a.on(GameSettings.FPS));
        assertEquals(0, a.number(GameSettings.PLAYER_VERSION));
        assertEquals(3, game("a.b").number(GameSettings.SPEED));
    }

    @Test public void playerVersionAloneIsNotAnOverride() {
        game("a").set(GameSettings.PLAYER_VERSION, "222", true);
        assertFalse(game("a").overridden());
        assertEquals(222, game("a").number(GameSettings.PLAYER_VERSION));
    }

    @Test public void invalidStoredValuesFallBack() {
        values.put("speed", "fast");
        values.put("scale", 7);
        values.put("smooth", "yes");
        values.put("textSize", 500);
        values.put("font", "../../x.ttf");
        values.put("playerVersion", 999);
        values.put("game.a.brightness", -1);
        values.put("brightness", 110);
        GameSettings s = game("a");
        assertEquals(1, s.number(GameSettings.SPEED));
        assertEquals("fit", s.text(GameSettings.SCALE));
        assertFalse(s.on(GameSettings.SMOOTH));
        assertEquals(100, s.number(GameSettings.TEXT_SIZE));
        assertEquals("game", s.text(GameSettings.FONT));
        assertEquals(0, s.number(GameSettings.PLAYER_VERSION));
        assertEquals(110, s.number(GameSettings.BRIGHTNESS)); // the game's bad value: the one for all games
    }

    @Test public void invalidChoicesAreNotStored() {
        GameSettings s = game("a");
        s.set(GameSettings.SPEED, "5", true);
        s.set(GameSettings.SPEED, "x", true);
        s.set(GameSettings.SCALE, "zoom", true);
        s.set(GameSettings.SMOOTH, "true", true);
        s.set("unknown", "1", true);
        s.set(GameSettings.FPS, null, true);
        assertTrue(values.isEmpty());
    }

    @Test public void refreshReadsTheStoreAgain() {
        GameSettings s = game("a");
        assertEquals(1, s.number(GameSettings.SPEED));
        values.put("speed", 4);
        s.refresh();
        assertEquals(4, s.number(GameSettings.SPEED));
    }

    @Test public void idComesFromTheGameFolder() {
        assertEquals("Yukino_2", GameSettings.id(new File("/x/games/Yukino_2")));
        assertEquals("apk", GameSettings.id(null));
    }

    @Test public void playerVersionFollowsTheFormatFamily() {
        assertTrue(GameSettings.playerVersionFits(350, true));
        assertFalse(GameSettings.playerVersionFits(350, false));
        assertTrue(GameSettings.playerVersionFits(222, false));
        assertFalse(GameSettings.playerVersionFits(221, false));
        assertFalse(GameSettings.playerVersionFits(0, true));
        assertFalse(GameSettings.playerVersionFits(400, true));
    }

    @Test public void volumeScalesTheGamesOwn() {
        GameSettings s = game("a");
        s.set(GameSettings.SOUND_VOLUME, "50", true);
        assertEquals(0.4f, s.volume(GameSettings.SOUND_VOLUME, 0.8f), 1e-6);
        assertEquals(1f, s.volume(GameSettings.MUSIC_VOLUME, 3f), 0);
        s.set(GameSettings.AMBIENCE_VOLUME, "0", true);
        assertEquals(0f, s.volume(GameSettings.AMBIENCE_VOLUME, 1f), 0);
    }

    private static float[] apply(float[] m, float r, float g, float b) {
        float[] out = new float[3];
        for (int i = 0; i < 3; i++) out[i] = m[i * 5] * r + m[i * 5 + 1] * g + m[i * 5 + 2] * b + m[i * 5 + 4];
        return out;
    }

    @Test public void colorMatrix() {
        assertArrayEquals(new float[]{120, 60, 0}, apply(GameSettings.colorMatrix(120, 100, 100), 100, 50, 0), 0.01f);
        assertArrayEquals(new float[]{128, 128, 128}, apply(GameSettings.colorMatrix(100, 80, 100), 128, 128, 128), 0.01f);
        assertArrayEquals(new float[]{208, 48, 128}, apply(GameSettings.colorMatrix(100, 80, 100), 228, 28, 128), 0.01f);
        float[] gray = apply(GameSettings.colorMatrix(100, 100, 0), 200, 100, 50);
        assertEquals(gray[0], gray[1], 0.01f);
        assertEquals(gray[1], gray[2], 0.01f);
        assertEquals(0.213f * 200 + 0.715f * 100 + 0.072f * 50, gray[0], 0.01f);
    }
}
