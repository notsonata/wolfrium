package org.wolfnative.library;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class GameImportTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private File picked;

    private void file(String path) throws IOException {
        File f = new File(picked, path);
        f.getParentFile().mkdirs();
        f.createNewFile();
    }

    /** The names of the game folders found, "" for a picked Data folder. */
    private List<String> games() throws Exception {
        GameImport.FileTree tree = new GameImport.FileTree(picked);
        List<String> names = new ArrayList<>();
        for (Object[] g : GameImport.locate(tree, tree.root())) names.add(g[0] == null ? "" : ((GameImport.Node) g[0]).name);
        Collections.sort(names);
        return names;
    }

    @Test public void aDataFolderWithoutGameDataIsNotAGame() throws Exception {
        picked = temp.newFolder("Download");
        file("SomeApp/Data/cache.bin");
        assertEquals(Collections.emptyList(), games());
    }

    @Test public void findsTheGameInAnExtraFolder() throws Exception {
        picked = temp.newFolder("Download");
        file("Data/cache.bin");                  // not a game's Data: the search goes on
        file("zip/Game/Data/BasicData/Game.dat");
        assertEquals(Collections.singletonList("Game"), games());
    }

    @Test public void reportsEveryGameOfAFolderOfGames() throws Exception {
        picked = temp.newFolder("Games");
        file("One/Data.wolf");
        file("Two/Data/BasicData.wolf");
        file("Three/Data/BasicData/Game.dat");
        assertEquals(java.util.Arrays.asList("One", "Three", "Two"), games());
    }

    @Test public void acceptsThePickedDataFolder() throws Exception {
        picked = temp.newFolder("Data");
        file("MapData.wolf");
        assertEquals(Collections.singletonList(""), games());
    }

    /** The Save folder beside Data comes with the game; a file that cannot be read is named and the rest go in. */
    @Test public void takesTheSavesOfTheFolder() throws Exception {
        picked = temp.newFolder("Game");
        file("Data/BasicData/Game.dat");
        file("save/SaveData01.sav");
        file("save/SaveData02.sav");
        file("save/readme.txt");
        java.nio.file.Files.write(new File(picked, "save/SaveData01.sav").toPath(), "{\"numbers\":{},\"strings\":{}}".getBytes("UTF-8"));
        File game = temp.newFolder("imported");
        GameImport.FileTree tree = new GameImport.FileTree(picked);
        org.wolfnative.sample.SaveImport saves = GameImport.saves(tree, tree.children(tree.root()), game);
        assertEquals(1, saves.written());
        assertEquals(saves.unread.toString(), 1, saves.unread.size());
        assertTrue(saves.unread.get(0).startsWith("SaveData02.sav: "));
        assertTrue(new File(game, "saves/Save/SaveData01.sav").isFile());

        picked = temp.newFolder("Without");
        file("Data/BasicData/Game.dat");
        tree = new GameImport.FileTree(picked);
        assertEquals(null, GameImport.saves(tree, tree.children(tree.root()), game));
    }

    @Test public void spaceNeededLeavesRoomForExtractionAndConversion() {
        long mb = 1 << 20;
        assertEquals((100 + 128) * mb, GameImport.spaceNeeded(100 * mb, 0));
        assertTrue(GameImport.spaceNeeded(2000 * mb, 1000 * mb) >= (2000 + 1500 + 200) * mb);
        assertTrue(org.wolfnative.sample.WolfImporter.noSpace(
                new RuntimeException(new IOException("write failed: ENOSPC (No space left on device)"))));
        assertEquals(false, org.wolfnative.sample.WolfImporter.noSpace(new IOException("other")));
    }
}
