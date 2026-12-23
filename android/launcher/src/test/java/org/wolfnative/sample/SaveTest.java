package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Save files: the write that never loses the previous game, and the fields older saves do not have. */
public class SaveTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static String text(File f) throws Exception { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
    private static void write(File f, String s) throws Exception { Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8)); }

    private static JSONObject database() throws Exception { return new JSONObject().put("types", new JSONArray()); }

    /** The engine with an empty game, as far as the JVM runs it (no views, no sound). */
    static MainActivity engine() throws Exception {
        MainActivity a = new MainActivity();
        a.config = new JSONObject().put("formatFamily", "wolf3");
        a.compatibility = new WolfCompatibility(a.config);
        a.memory = new Memory(false);
        a.memory.live = a;
        for (int i = 0; i < 3; i++) a.memory.db[i] = new Memory.Database(database(), i == 1);
        return a;
    }

    @Test public void failedSaveKeepsTheOldFileAndIsReported() throws Exception {
        File file = new File(folder.getRoot(), "Save/SaveData01.sav");
        assertTrue(new File(file.getParentFile(), "." + file.getName() + ".tmp/blocked").mkdirs()); // the new file cannot be written
        write(file, "old");
        MainActivity a = engine();
        a.saveGame(file);
        assertEquals("old", text(file));
        assertTrue(a.issues.toString(), a.issues.containsKey("Game not saved: SaveData01.sav"));
    }

    @Test public void saveIsWrittenBesideTheOldFile() throws Exception {
        File file = new File(folder.getRoot(), "Save/SaveData01.sav"), link = new File(folder.getRoot(), "old");
        SaveFile.replace(file, "one".getBytes(StandardCharsets.UTF_8));
        Files.createLink(link.toPath(), file.toPath());
        SaveFile.replace(file, "two".getBytes(StandardCharsets.UTF_8));
        assertEquals("two", text(file));
        assertEquals("the old bytes were written over", "one", text(link));
        assertArrayEquals(new String[]{"SaveData01.sav"}, file.getParentFile().list());
    }

    @Test public void savedGameKeepsPartySoundAndColour() throws Exception {
        MainActivity a = engine();
        a.followers.addAll(Arrays.asList("CharaChip/b.png", "", "CharaChip/d.png"));
        a.savedParty.addAll(Arrays.asList("CharaChip/a.png", "CharaChip/b.png"));
        a.partyFlag3 = true; a.partyFlag9 = false;
        a.musicFile = "BGM/town.ogg"; a.musicNumber = 4; a.musicPitch = 1.2f; a.musicFade.set(70);
        a.ambienceFile = "BGS/rain.ogg"; a.ambienceNumber = -1; a.ambiencePitch = .8f; a.ambienceFade.set(35);
        a.screenTone.command(50 | 100 << 8 | 200 << 16, 60, 10); // still changing: the save has where it ends
        a.frameCount = 12;
        File file = new File(folder.getRoot(), "SaveData02.sav");
        a.saveGame(file);

        JSONObject state = new JSONObject(text(file)).getJSONObject("state");
        assertEquals("BGM/town.ogg", state.getString("bgm")); // earlier builds read this one
        SaveState s = SaveState.read(state);
        assertEquals(Arrays.asList("CharaChip/b.png", "", "CharaChip/d.png"), s.followers);
        assertEquals(Arrays.asList("CharaChip/a.png", "CharaChip/b.png"), s.remembered);
        assertTrue(s.together); assertFalse(s.following);
        assertEquals("BGM/town.ogg", s.music.file); assertEquals(4, s.music.number); assertEquals(70, s.music.volume); assertEquals(1.2f, s.music.pitch, .001f);
        assertEquals("BGS/rain.ogg", s.ambience.file); assertEquals(-1, s.ambience.number); assertEquals(35, s.ambience.volume); assertEquals(.8f, s.ambience.pitch, .001f);
        assertArrayEquals(new int[]{50, 100, 200}, s.tone);
    }

    @Test public void savesWithoutTheNewFieldsUseTheOldBehaviour() throws Exception {
        SaveState s = SaveState.read(new JSONObject("{\"map\":3,\"x\":8,\"y\":6,\"direction\":2,\"bgm\":\"BGM/a.ogg\",\"heroGraphic\":\"h.png\",\"pictures\":[]}"));
        assertNull(s.music); assertNull(s.ambience); assertNull(s.tone);
        assertTrue(s.followers.isEmpty()); assertTrue(s.remembered.isEmpty());
        assertFalse(s.together); assertTrue(s.following);
    }

    @Test public void damagedFieldsStayInRange() throws Exception {
        SaveState s = SaveState.read(new JSONObject("{\"music\":{\"file\":\"a.ogg\",\"volume\":900,\"pitch\":0},\"tone\":[-5,400]}"));
        assertEquals(100, s.music.volume); assertEquals(.5f, s.music.pitch, 0); assertEquals(-1, s.music.number);
        assertArrayEquals(new int[]{0, 200, 100}, s.tone);
    }

    @Test public void loadedColourShowsAtOnce() {
        ScreenTone tone = new ScreenTone();
        tone.command(50 | 100 << 8 | 200 << 16, 0, 99); // as loadGame, at frame 100
        assertEquals(50, tone.tone(0, 100), 0); assertEquals(100, tone.tone(1, 100), 0); assertEquals(200, tone.tone(2, 100), 0);
    }

    @Test public void saveEditorReadsAndEditsNewSaves() throws Exception {
        MainActivity a = engine();
        a.memory.set(2000005, 7, a.eventCtx(-1));
        a.followers.add("CharaChip/b.png");
        File root = folder.newFolder("saves"), file = new File(root, "Save/SaveData03.sav");
        a.saveGame(file);
        String state = new JSONObject(text(file)).getJSONObject("state").toString();

        SaveEditor editor = new SaveEditor(root, a.memory, 932);
        JSONObject spec = editor.open(1);
        assertFalse(spec.toString(), spec.has("error"));
        assertTrue(spec.getJSONArray("variables").toString().contains("[\"2000005\",\"\",7]"));
        editor.apply(new JSONObject().put("n2000005", 99));

        JSONObject edited = new JSONObject(text(file));
        assertEquals(99, edited.getJSONObject("numbers").getInt("2000005"));
        assertEquals(new JSONObject(state).toString(), new JSONObject(edited.getJSONObject("state").toString()).toString());
        Memory loaded = new Memory(false);
        loaded.db[1] = new Memory.Database(database(), true);
        loaded.restore(edited);
        assertEquals(99, loaded.get(2000005, new Memory.Ctx(0, -1, -1)));
    }
}
