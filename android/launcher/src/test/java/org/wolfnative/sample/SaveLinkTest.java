package org.wolfnative.sample;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The saves of a game and of the Save folder it is linked to: which side decides, and that no failure loses a save. */
public class SaveLinkTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    /** The app is closed: nothing after it runs. */
    private static final class Killed extends Error { }

    /** A plain folder in the place of the provider, with its failures. */
    private static final class Disk implements SaveLink.Folder {
        final File root;
        boolean away, saveAway, failWrites, killWrites, emptyList, renames;
        int calls, reads;
        Runnable afterList;
        Disk(File root) { this.root = root; }
        private static SaveLink.Entry entry(File f) { return new SaveLink.Entry(f.getPath(), f.getName(), f.isDirectory(), f.length(), f.lastModified()); }
        @Override public List<SaveLink.Entry> list(String id) throws IOException {
            calls++;
            if (away || saveAway && id != null) throw new IOException("away");
            List<SaveLink.Entry> out = new ArrayList<>();
            File[] list = (id == null ? root : new File(id)).listFiles();
            if (!emptyList) for (File f : list) out.add(entry(f));
            if (id != null && afterList != null) { Runnable r = afterList; afterList = null; r.run(); }
            return out;
        }
        @Override public byte[] read(SaveLink.Entry e, int limit) throws IOException { reads++; return Files.readAllBytes(new File(e.id).toPath()); }
        @Override public SaveLink.Entry create(String parent, String name, boolean dir) throws IOException {
            File f = new File(parent == null ? root : new File(parent), renames ? name + " (1)" : name);
            assertTrue(dir ? f.mkdir() : f.createNewFile());
            return entry(f);
        }
        @Override public void write(SaveLink.Entry e, byte[] content) throws IOException {
            Files.write(new File(e.id).toPath(), failWrites || killWrites ? Arrays.copyOf(content, content.length / 2) : content);
            if (killWrites) throw new Killed();
            if (failWrites) throw new IOException("card removed");
        }
        @Override public void delete(SaveLink.Entry e) throws IOException { Files.delete(new File(e.id).toPath()); }
    }

    private File game, pc;
    private Disk disk;

    @Before public void folders() throws Exception {
        game = temp.newFolder("games", "Game");
        pc = temp.newFolder("Download", "Game");
        assertTrue(new File(pc, "Data").mkdir());
        assertTrue(new File(pc, "Save").mkdir());
        disk = new Disk(pc);
    }

    private static String save(int n) { return "{\"numbers\":{\"1\":" + n + "},\"strings\":{}}"; }
    private static void write(File f, String s) throws Exception { f.getParentFile().mkdirs(); Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8)); }
    private static String text(File f) throws Exception { return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null; }
    private File there(String name) { return new File(pc, "Save/" + name); }
    private File here(String name) { return new File(game, "saves/Save/" + name); }
    private File undo(String name) { return new File(game, ".saves-undo/Save/" + name + ".bak"); }
    private SaveLink link() { return new SaveLink(game, "tree game", disk); }
    private SaveLink.Result open() throws Exception { return link().sync(Collections.emptySet()); }
    /** While playing, after the game was opened with its folder. */
    private SaveLink.Result push() throws Exception { return link().push(Collections.emptySet()); }
    private void linked(String... names) throws Exception {
        for (String n : names) write(there(n), save(1));
        open();
        for (String n : names) assertEquals(save(1), text(here(n)));
    }
    private void unavailable() throws Exception {
        try { open(); fail("the folder was believed"); } catch (SaveLink.Unavailable expected) { }
    }

    // ---------------------------------------------------------------- opening: the table of what each side holds

    @Test public void aSaveDeletedInTheFolderLeavesTheGame() throws Exception {
        linked("SaveData01.sav", "SaveData02.sav");
        assertTrue(there("SaveData01.sav").delete());
        SaveLink.Result r = open();
        assertFalse("the deleted save is still in the game", here("SaveData01.sav").exists());
        assertEquals(save(1), text(undo("SaveData01.sav")));
        assertEquals(Collections.singletonList("SaveData01.sav"), r.removed);
        assertTrue(here("SaveData02.sav").isFile());
        assertFalse("and does not come back", there("SaveData01.sav").exists());
    }

    @Test public void deletingTheWholeSaveFolderDeletesAllSaves() throws Exception {
        linked("SaveData01.sav");
        there("SaveData01.sav").delete();
        assertTrue(new File(pc, "Save").delete());
        open();
        assertFalse(here("SaveData01.sav").exists());
        write(here("SaveData02.sav"), save(2)); // the folder is made again when there is something to write
        push();
        assertEquals(save(2), text(there("SaveData02.sav")));
    }

    @Test public void newAndReplacedSavesComeFromTheFolder() throws Exception {
        linked("SaveData01.sav");
        write(there("SaveData01.sav"), save(22));
        write(there("SaveData03.sav"), save(3));
        write(there(".hidden.sav"), save(3));
        write(there("x.TMP"), "x");
        open();
        assertEquals(save(22), text(here("SaveData01.sav")));
        assertEquals("the replaced one can be put back", save(1), text(undo("SaveData01.sav")));
        assertEquals(save(3), text(here("SaveData03.sav")));
        assertEquals(2, here("x").getParentFile().list().length);
    }

    @Test public void aSaveMissingInTheGameComesBackUnlessTheGameDeletedIt() throws Exception {
        linked("SaveData01.sav", "SaveData02.sav", "SaveData03.sav", "SaveData04.sav");
        assertTrue(here("SaveData01.sav").delete()); // not by the game
        assertTrue(SaveLink.delete(game, here("SaveData02.sav")));
        assertTrue(SaveLink.delete(game, here("SaveData03.sav")));
        write(there("SaveData03.sav"), save(33)); // but the player changed it in the folder
        assertTrue(SaveLink.delete(game, here("SaveData04.sav")));
        write(here("SaveData04.sav"), save(4)); // and saved again
        SaveLink.Result r = open();
        assertEquals(save(1), text(here("SaveData01.sav")));
        assertFalse(there("SaveData02.sav").exists());
        assertEquals(save(1), text(undo("SaveData02.sav")));
        assertEquals(Collections.singletonList("SaveData02.sav"), r.deleted);
        assertEquals(save(33), text(here("SaveData03.sav")));
        assertEquals(save(4), text(there("SaveData04.sav")));
        assertEquals("nothing left to do", "", open().toString());
    }

    @Test public void progressIsNeverTakenForADeletion() throws Exception {
        linked("SaveData01.sav");
        write(here("SaveData01.sav"), save(5));
        there("SaveData01.sav").delete();
        write(here("SaveData02.sav"), save(6)); // never in the folder
        open();
        assertEquals(save(5), text(there("SaveData01.sav")));
        assertEquals(save(6), text(there("SaveData02.sav")));
        assertEquals(save(5), text(here("SaveData01.sav")));
    }

    @Test public void onlyTheGamesChangeGoesToTheFolderAndTheFolderWinsWhenBothChanged() throws Exception {
        linked("SaveData01.sav", "SaveData02.sav");
        write(here("SaveData01.sav"), save(5));
        write(here("SaveData02.sav"), save(6));
        write(there("SaveData02.sav"), save(7));
        open();
        assertEquals(save(5), text(there("SaveData01.sav")));
        assertEquals(save(7), text(here("SaveData02.sav")));
        assertEquals(save(7), text(there("SaveData02.sav")));
        assertEquals(save(6), text(undo("SaveData02.sav")));
    }

    @Test public void namesIgnoreCase() throws Exception {
        write(there("system.sav"), save(1));
        write(here("System.sav"), save(1));
        open();
        assertArrayEquals(new String[]{"System.sav"}, new File(game, "saves/Save").list());
        write(here("System.sav"), save(2));
        push();
        assertArrayEquals(new String[]{"system.sav"}, new File(pc, "Save").list());
        assertEquals(save(2), text(there("system.sav")));
    }

    @Test public void aFileThatIsNotASaveIsToldOnceAndNothingIsWrittenOver() throws Exception {
        linked("SaveData01.sav");
        write(there("SaveData01.sav"), "damaged");
        write(there("SaveData02.sav"), "encrypted");
        write(here("SaveData01.sav"), save(5));
        SaveLink.Result r = open();
        assertEquals(r.toString(), 2, r.unreadable.size());
        assertEquals(save(5), text(here("SaveData01.sav")));
        assertFalse(here("SaveData02.sav").exists());
        assertEquals("", open().toString());
        assertEquals("", push().toString());
        assertEquals("damaged", text(there("SaveData01.sav")));
        // Saving on it in the game is the player's decision; what was there is kept.
        write(here("SaveData02.sav"), save(8));
        push();
        assertEquals(save(8), text(there("SaveData02.sav")));
        assertEquals("encrypted", text(undo("SaveData02.sav")));
    }

    @Test public void unchangedFilesAreNotReadAgain() throws Exception {
        linked("SaveData01.sav");
        assertTrue(there("SaveData01.sav").setLastModified(System.currentTimeMillis() - 60000));
        open();
        disk.reads = 0;
        open();
        assertEquals(0, disk.reads);
        assertTrue(there("SaveData01.sav").setLastModified(System.currentTimeMillis() - 30000));
        open();
        assertEquals(1, disk.reads);
        disk.calls = 0;
        push();
        assertEquals("nothing changed in the game: the folder is left alone", 0, disk.calls);
    }

    // ---------------------------------------------------------------- the folder is not there, or writes fail

    @Test public void anUnavailableFolderChangesNothing() throws Exception {
        linked("SaveData01.sav");
        disk.away = true; unavailable(); disk.away = false;       // access lost, no answer
        disk.saveAway = true; unavailable(); disk.saveAway = false; // the game is listed and its Save is not
        disk.emptyList = true; unavailable(); disk.emptyList = false; // a card that was taken out
        assertTrue(there("SaveData01.sav").delete());
        assertTrue(new File(pc, "Data").delete()); unavailable();   // moved: something else is there now
        assertEquals(save(1), text(here("SaveData01.sav")));
        assertFalse(undo("SaveData01.sav").exists());
        Files.write(new File(pc, "DATA.WOLF").toPath(), new byte[1]);
        open();
        assertFalse(here("SaveData01.sav").exists());
    }

    @Test public void aFileBackBeforeItIsRemovedIsNotDeleted() throws Exception {
        linked("SaveData01.sav");
        assertTrue(there("SaveData01.sav").delete());
        disk.afterList = () -> { try { write(there("SaveData01.sav"), save(1)); } catch (Exception e) { throw new AssertionError(e); } };
        open();
        assertEquals(save(1), text(here("SaveData01.sav")));
    }

    @Test public void aFolderThatAnswersTooLateChangesNothing() throws Exception {
        linked("SaveData01.sav");
        write(there("SaveData01.sav"), save(2));
        SaveLink late = link();
        disk.afterList = late::cancel;
        try { late.sync(Collections.emptySet()); fail("went on"); } catch (SaveLink.Unavailable expected) { }
        assertEquals(save(1), text(here("SaveData01.sav")));
        assertNull("the game was not opened with its folder", SaveLink.opened(game));
    }

    @Test public void aFailedPushIsDoneWhenTheGameOpens() throws Exception {
        linked("SaveData01.sav");
        write(here("SaveData01.sav"), save(5));
        write(here("SaveData02.sav"), save(6));
        disk.away = true;
        try { push(); fail(); } catch (SaveLink.Unavailable expected) { }
        disk.away = false;
        open();
        assertEquals(save(5), text(there("SaveData01.sav")));
        assertEquals(save(6), text(there("SaveData02.sav")));
    }

    @Test public void aWriteCutShortIsWrittenAgainAndNeverReachesTheGame() throws Exception {
        for (boolean killed : new boolean[]{false, true}) for (boolean opening : new boolean[]{true, false}) {
            String a = "A" + killed + opening + ".sav", b = "B" + killed + opening + ".dat";
            write(there(a), save(1));
            open();
            write(here(a), save(5));
            disk.failWrites = !killed; disk.killWrites = killed;
            if (killed) try { push(); fail(); } catch (Killed expected) { }
            else assertEquals(1, push().failed.size());
            assertNotEquals(save(5), text(there(a)));
            write(here(b), "not a save, so the half cannot be told by reading it");
            if (killed) try { push(); fail(); } catch (Killed expected) { }
            else push();
            disk.failWrites = disk.killWrites = false;
            if (opening) open(); else push();
            assertEquals(save(5), text(here(a)));
            assertEquals(save(5), text(there(a)));
            assertEquals(text(here(b)), text(there(b)));
            there(a).delete(); // and from there it is a save like any other
            open();
            assertFalse(here(a).exists());
        }
    }

    @Test public void aSaveWhoseFirstWriteFailedIsNotADeletedOne() throws Exception {
        linked("SaveData01.sav");
        write(here("SaveData01.sav"), save(5));
        disk.failWrites = true;
        push();
        disk.failWrites = false;
        there("SaveData01.sav").delete();
        write(here("SaveData01.sav"), save(1)); // even with what both held before (put back in the cheat editor)
        open();
        assertEquals(save(1), text(here("SaveData01.sav")));
        assertEquals(save(1), text(there("SaveData01.sav")));
    }

    @Test public void aFileMadeWithAnotherNameIsNotLeftThere() throws Exception {
        linked("SaveData01.sav");
        write(here("SaveData02.sav"), save(2));
        disk.renames = true;
        assertEquals(1, push().failed.size());
        assertArrayEquals(new String[]{"SaveData01.sav"}, new File(pc, "Save").list());
        disk.renames = false;
        open();
        assertEquals(save(2), text(there("SaveData02.sav")));
    }

    // ---------------------------------------------------------------- while it is played

    @Test public void playingOnlyTakesChangesToTheFolder() throws Exception {
        linked("SaveData01.sav", "SaveData02.sav", "SaveData03.sav");
        there("SaveData01.sav").delete();
        write(there("SaveData02.sav"), save(7));
        write(there("SaveData09.sav"), save(9));
        write(here("SaveData03.sav"), save(5));
        SaveLink.delete(game, here("SaveData02.sav")); // changed in the folder: not deleted there
        SaveLink.Result r = push();
        assertEquals(Collections.singletonList("SaveData03.sav"), r.pushed);
        assertEquals("[]" + "[]", r.deleted + "" + r.removed);
        assertEquals(save(1), text(here("SaveData01.sav")));
        assertFalse(here("SaveData09.sav").exists());
        assertEquals(save(7), text(there("SaveData02.sav")));
        SaveLink.delete(game, here("SaveData03.sav"));
        push();
        assertFalse(there("SaveData03.sav").exists());
    }

    @Test public void savingOverAChangedFileKeepsItOrWaits() throws Exception {
        linked("SaveData01.sav");
        Set<String> opened = SaveLink.opened(game);
        assertEquals(Collections.emptySet(), opened);
        write(there("SaveData01.sav"), save(7));
        write(here("SaveData01.sav"), save(5));
        link().push(null); // the folder was not read when the game opened: the next opening decides
        assertEquals(save(7), text(there("SaveData01.sav")));
        link().push(opened);
        assertEquals(save(5), text(there("SaveData01.sav")));
        assertEquals(save(7), text(undo("SaveData01.sav")));
    }

    // ---------------------------------------------------------------- linking a game imported earlier

    @Test public void theFirstLinkAsksAndDoesAsAnswered() throws Exception {
        for (boolean remove : new boolean[]{true, false}) {
            String only = "Only" + remove + ".sav", both = "Both" + remove + ".sav";
            WolfImporter.delete(new File(game, SaveLink.DIR));
            write(here(only), save(1)); write(here(both), save(2)); write(there(both), save(3));
            if (remove) { write(here("Same.sav"), save(4)); write(there("Same.sav"), save(4)); write(here("Bad.sav"), save(4)); write(there("Bad.sav"), "bad"); }
            SaveLink.Doubt doubt = link().inspect();
            assertEquals(Collections.singletonList(only), doubt.onlyHere);
            assertEquals(Collections.singletonList(both), doubt.different);
            assertEquals("asking changes nothing", save(1), text(here(only)));
            assertFalse(there(only).exists());
            link().sync(remove ? doubt.onlyHere : Collections.emptyList());
            assertEquals(remove ? null : save(1), text(here(only)));
            assertEquals(remove ? null : save(1), text(there(only)));
            if (remove) assertEquals(save(1), text(undo(only)));
            assertEquals(save(3), text(here(both)));
            assertEquals(save(2), text(undo(both)));
        }
        write(here("Later.sav"), save(1));
        assertTrue("the same folder again: nothing to ask", link().inspect().onlyHere.isEmpty());
        assertEquals("another folder", Collections.singletonList("Later.sav"), new SaveLink(game, "tree other", disk).inspect().onlyHere);
    }

    @Test public void theAnswerHoldsWhenTheFirstLinkIsCutShort() throws Exception {
        write(here("Old.sav"), save(1)); write(here("Played.sav"), save(1));
        List<String> remove = link().inspect().onlyHere;
        disk.away = true;
        try { link().sync(remove); fail(); } catch (SaveLink.Unavailable expected) { }
        assertEquals("nothing goes without the folder", save(1), text(here("Old.sav")));
        write(here("Played.sav"), save(2)); // played meanwhile: progress, which nobody chose to lose
        disk.away = false;
        open();
        assertFalse(here("Old.sav").exists());
        assertFalse(there("Old.sav").exists());
        assertEquals(save(1), text(undo("Old.sav")));
        assertEquals(save(2), text(there("Played.sav")));
    }

    @Test public void aFilePutInTheFolderAfterACutWriteIsKept() throws Exception {
        for (boolean opening : new boolean[]{true, false}) {
            String name = "SaveData" + opening + ".sav";
            linked(name);
            write(here(name), save(2));
            open(); write(there(name), save(3)); open(); // the undo copy holds 2
            write(here(name), save(5));
            disk.failWrites = true; push(); disk.failWrites = false;
            write(there(name), "encrypted by the PC player");
            if (opening) open(); else push();
            assertEquals(save(5), text(there(name)));
            assertEquals("encrypted by the PC player", text(undo(name + ".folder")));
            assertEquals("the other copy stays", save(2), text(undo(name)));
        }
    }

    @Test public void aGameOpenedAgainByAndroidReadsItsFolder() throws Exception {
        linked("SaveData01.sav");
        SaveLink.opened(game);
        assertTrue(there("SaveData01.sav").delete());
        assertEquals("removed from the game: SaveData01.sav", link().syncWithin(10000, () -> { }));
        assertFalse(here("SaveData01.sav").exists());
        assertNotNull(SaveLink.opened(game));
        // A folder that does not answer is given up, and its late answer changes nothing.
        write(there("SaveData02.sav"), save(2));
        java.util.concurrent.CountDownLatch answer = new java.util.concurrent.CountDownLatch(1), gaveUp = new java.util.concurrent.CountDownLatch(1);
        disk.afterList = () -> { try { answer.await(); } catch (InterruptedException e) { throw new AssertionError(e); } };
        assertTrue(link().syncWithin(100, gaveUp::countDown).startsWith("FAILED"));
        assertTrue(gaveUp.await(10, java.util.concurrent.TimeUnit.SECONDS));
        answer.countDown();
        SaveLink.exclusive(game, () -> { }); // the late one has ended
        assertFalse(here("SaveData02.sav").exists());
        assertNull(SaveLink.opened(game));
    }

    @Test public void withoutItsRecordNothingIsDeleted() throws Exception {
        linked("SaveData01.sav");
        there("SaveData01.sav").delete();
        write(new File(game, SaveLink.DIR + "/base.json"), "{\"folder\":");
        open();
        assertEquals(save(1), text(here("SaveData01.sav")));
        assertEquals(save(1), text(there("SaveData01.sav")));
    }

    // ---------------------------------------------------------------- the engine

    @Test public void theEngineTellsOfItsSavesAndDeletions() throws Exception {
        linked("SaveData01.sav");
        MainActivity a = SaveTest.engine();
        a.gameDir = game;
        java.util.concurrent.Semaphore pushed = new java.util.concurrent.Semaphore(0);
        List<String> log = Collections.synchronizedList(new ArrayList<>());
        a.savePush = new SavePush(() -> { try { return push(); } finally { pushed.release(); } }, log::add, 1);
        a.saveGame(a.saveFile("Save/SaveData02.sav"));
        assertTrue(pushed.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(text(here("SaveData02.sav")), text(there("SaveData02.sav")));
        a.fileCommand(3, "Save/SaveData01.sav", "");
        assertTrue(pushed.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS));
        assertFalse(there("SaveData01.sav").exists());
        disk.away = true;
        a.saveGame(a.saveFile("Save/SaveData03.sav"));
        a.savePush.close();
        assertTrue(pushed.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS));
        for (int i = 0; i < 100 && !log.toString().contains("FAILED"); i++) Thread.sleep(20);
        assertTrue(log.toString(), log.toString().contains("FAILED"));
    }
}
