package org.wolfnative.library;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class GameFilesTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static String text(File file) throws Exception { return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8); }

    @Test public void writingReplacesTheFileInsteadOfRewritingIt() throws Exception {
        File dir = temp.newFolder();
        File info = new File(dir, "wolfrium.json"), old = new File(dir, "old");
        Files.write(info.toPath(), "{\"name\":\"before\"}".getBytes(StandardCharsets.UTF_8));
        Files.createLink(old.toPath(), info.toPath()); // a second name for the old file's contents
        GameFiles.writeInfo(dir, new JSONObject().put("name", "after"));
        assertEquals("after", new JSONObject(text(info)).getString("name"));
        assertEquals("the old file was written over", "{\"name\":\"before\"}", text(old));
        assertEquals("no temporary file left", 2, dir.list().length);
    }

    @Test public void damagedInfoStillListsAnImportedGame() throws Exception {
        File dir = temp.newFolder("My_Game");
        new File(dir, "Data").mkdir();
        new File(dir, "json").mkdir();
        Files.write(new File(dir, "wolfrium.json").toPath(), "{\"name\":".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "json/game.json").toPath(), "{\"formatFamily\":\"wolf3\",\"screenWidth\":640}".getBytes(StandardCharsets.UTF_8));
        JSONObject info = GameFiles.readInfo(dir);
        assertNotNull("the game disappeared", info);
        assertEquals("My Game", info.getString("name"));
        assertEquals("wolf3", info.getString("formatFamily"));
        assertEquals(640, info.getInt("screenWidth"));
        assertFalse("must be converted again", info.has("converter"));
    }

    @Test public void folderWithoutGameDataIsNotListed() throws Exception {
        assertNull(GameFiles.readInfo(temp.newFolder()));
    }

    @Test public void retiredGameIsHiddenAndFoundAgain() throws Exception {
        File games = temp.newFolder("games"), dir = new File(games, "A");
        new File(dir, "Data").mkdirs();
        File hidden = GameFiles.retire(dir);
        assertFalse(dir.exists());
        assertTrue(hidden.getName().startsWith("."));
        assertEquals(hidden, GameFiles.retired(games)[0]);
    }

    @Test public void onlyThatGamesKeys() {
        assertTrue(GameFiles.isGameKey("game.Aika.speed", "Aika"));
        assertTrue(GameFiles.isGameKey("pad.game.Aika.v3.B", "Aika"));
        assertFalse(GameFiles.isGameKey("game.Aika_2.speed", "Aika"));
        assertFalse(GameFiles.isGameKey("speed", "Aika"));
        assertFalse(GameFiles.isGameKey("game.mygame.foo.x", "foo"));
    }

    @Test public void aFailedConversionKeepsTheOneInUse() throws Exception {
        File dir = java.nio.file.Files.createTempDirectory("reconvert").toFile();
        File json = new File(dir, "json"), kept = new File(json, "inventory.json");
        new File(dir, "Data").mkdir(); json.mkdir();
        java.nio.file.Files.write(kept.toPath(), "old".getBytes("UTF-8"));
        try { org.wolfnative.sample.WolfImporter.reconvert(dir); org.junit.Assert.fail("Data has no game"); }
        catch (java.io.IOException noGame) { }
        org.junit.Assert.assertEquals("old", new String(java.nio.file.Files.readAllBytes(kept.toPath()), "UTF-8"));
        org.junit.Assert.assertFalse(new File(dir, "json.new").exists());

        assertTrueRename(json, new File(dir, "json.old")); // killed in the middle of the swap
        org.junit.Assert.assertNotNull(GameFiles.readInfo(dir));
        org.junit.Assert.assertTrue(kept.isFile());
        org.wolfnative.sample.WolfImporter.delete(dir);
    }
    @Test public void whatAKilledConversionLeftIsRemoved() throws Exception {
        File dir = java.nio.file.Files.createTempDirectory("reconvert").toFile();
        File json = new File(dir, "json"), fresh = new File(dir, "json.new"), old = new File(dir, "json.old");
        for (File f : new File[]{new File(dir, "Data"), json, fresh, old}) f.mkdir();
        java.nio.file.Files.write(new File(fresh, "maps.json").toPath(), new byte[1]);
        java.nio.file.Files.write(new File(old, "maps.json").toPath(), new byte[1]);
        GameFiles.readInfo(dir);
        org.junit.Assert.assertTrue(json.isDirectory());
        org.junit.Assert.assertFalse("json.new stays", fresh.exists());
        org.junit.Assert.assertFalse("json.old stays", old.exists());
        org.wolfnative.sample.WolfImporter.delete(dir);
    }

    @Test public void aBackupThatCannotBeRestoredIsKept() throws Exception {
        File dir = java.nio.file.Files.createTempDirectory("reconvert").toFile();
        File kept = new File(dir, "json.old/inventory.json");
        new File(dir, "Data").mkdir(); kept.getParentFile().mkdir();
        java.nio.file.Files.write(kept.toPath(), "old".getBytes("UTF-8"));
        org.junit.Assume.assumeTrue(dir.setWritable(false)); // no renames in it
        try {
            GameFiles.readInfo(dir);
            org.junit.Assert.assertTrue(kept.isFile());
            try { org.wolfnative.sample.WolfImporter.reconvert(dir); org.junit.Assert.fail("the backup is the only conversion"); }
            catch (java.io.IOException e) { org.junit.Assert.assertTrue(e.getMessage(), e.getMessage().startsWith("json.old")); }
            org.junit.Assert.assertTrue(kept.isFile());
        } finally { dir.setWritable(true); org.wolfnative.sample.WolfImporter.delete(dir); }
    }

    private static void assertTrueRename(File from, File to) { org.junit.Assert.assertTrue(from.renameTo(to)); }

    // ---------------------------------------------------------------- importing again (swap)

    private static void write(File file, String s) throws Exception { file.getParentFile().mkdirs(); Files.write(file.toPath(), s.getBytes(StandardCharsets.UTF_8)); }

    /** {games, the game with all the player has in it, the new copy}. */
    private File[] imported() throws Exception {
        File games = temp.newFolder(), game = new File(games, "Game"), fresh = new File(games, ".importing-1");
        for (File dir : new File[]{game, fresh}) {
            String which = dir == game ? "old" : "new";
            write(new File(dir, "Data/a.txt"), which);
            write(new File(dir, "json/game.json"), "{}");
            write(new File(dir, "root/f.ttf"), which);
            write(new File(dir, "wolfrium.json"), "{\"name\":\"" + which + "\"}");
        }
        write(new File(game, "saves/Save/SaveData01.sav"), "mine");
        write(new File(game, ".saves-undo/Save/SaveData01.sav.bak"), "undo");
        write(new File(game, ".saves-link/base.json"), "base");
        write(new File(game, "plugins/p/plugin.json"), "{}");
        write(new File(game, "cover.jpg"), "photo");
        write(new File(game, "log.txt"), "log");
        return new File[]{games, game, fresh};
    }

    private static void hasAllOfThePlayers(File game) throws Exception {
        assertEquals("mine", text(new File(game, "saves/Save/SaveData01.sav")));
        assertEquals("undo", text(new File(game, ".saves-undo/Save/SaveData01.sav.bak")));
        assertEquals("base", text(new File(game, ".saves-link/base.json")));
        assertTrue(new File(game, "plugins/p/plugin.json").isFile());
        assertEquals("photo", text(new File(game, "cover.jpg")));
        assertEquals("log", text(new File(game, "log.txt")));
        assertNotNull(GameFiles.readInfo(game));
        assertEquals("Data and wolfrium.json of one copy", text(new File(game, "Data/a.txt")), GameFiles.readInfo(game).getString("name"));
        assertEquals(text(new File(game, "Data/a.txt")), text(new File(game, "root/f.ttf")));
    }

    @Test public void importingAgainChangesTheDataAndKeepsTheRest() throws Exception {
        File[] f = imported();
        File old = GameFiles.swap(f[1], f[2]);
        hasAllOfThePlayers(f[1]);
        assertEquals("new", text(new File(f[1], "Data/a.txt")));
        assertEquals("old", text(new File(old, "Data/a.txt")));
        assertEquals("deleted at the next start if not now", old, GameFiles.retired(f[0])[0]);
        assertEquals(0, GameFiles.recover(f[0]).length);
    }

    @Test public void aSwapCutAtAnyStepIsEndedWithoutLosingSaves() throws Exception {
        final class Killed extends Error { }
        int steps = 0;
        for (boolean ended = false; !ended; steps++) {
            File[] f = imported();
            int[] left = {steps};
            try {
                GameFiles.swap(f[1], f[2], (from, to) -> { if (left[0]-- == 0) throw new Killed(); return from.renameTo(to); });
                ended = true;
            } catch (Killed e) { }
            // What the start-up removes without looking must not hold the saves at any moment.
            for (File doomed : f[0].listFiles((d, n) -> n.startsWith(".importing") || n.startsWith(".deleting-")))
                assertFalse("step " + steps, new File(doomed, "saves").exists());
            for (File rest : GameFiles.recover(f[0])) assertFalse("step " + steps, new File(rest, "saves").exists());
            hasAllOfThePlayers(f[1]);
            assertEquals("recovered once and for all", 0, GameFiles.recover(f[0]).length);
        }
        assertTrue("steps " + steps, steps > 8);
    }

    @Test public void aStepThatFailsLeavesTheGameAsItWas() throws Exception {
        int steps = 0;
        for (boolean ended = false; !ended; steps++) {
            File[] f = imported();
            int[] left = {steps};
            try {
                GameFiles.swap(f[1], f[2], (from, to) -> left[0]-- != 0 && from.renameTo(to));
                ended = true;
            } catch (java.io.IOException e) {
                assertEquals("step " + steps, "old", text(new File(f[1], "Data/a.txt")));
                assertEquals(0, GameFiles.recover(f[0]).length);
            }
            hasAllOfThePlayers(f[1]);
        }
        assertTrue("steps " + steps, steps > 8);
    }

    @Test public void infoOfAnImportedAgainGameKeepsWhatIsThePlayers() throws Exception {
        JSONObject old = new JSONObject("{\"name\":\"Mine\",\"cover\":\"cover.jpg\",\"status\":\"complete\",\"link\":{\"tree\":\"t\"},\"imported\":1,\"title\":\"a\",\"converter\":3,\"playerVersion\":220}");
        JSONObject info = GameFiles.mergeInfo(old, new JSONObject("{\"name\":\"Folder\",\"imported\":2,\"title\":\"b\",\"converter\":4}"));
        assertEquals("Mine cover.jpg complete t 1", info.getString("name") + " " + info.getString("cover") + " " + info.getString("status") + " " + info.getJSONObject("link").getString("tree") + " " + info.getInt("imported"));
        assertEquals("b 4", info.getString("title") + " " + info.getInt("converter"));
        assertFalse("read from a Game.exe that is not there now", info.has("playerVersion"));
    }
}
