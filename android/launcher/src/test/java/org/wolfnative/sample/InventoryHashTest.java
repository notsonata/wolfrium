package org.wolfnative.sample;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Random;

import static org.junit.Assert.assertEquals;

/** inventory.json must not change now that files are hashed in pieces instead of read whole. */
public class InventoryHashTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void sameEntryAsHashingTheWholeFile() throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[1 << 16];
        for (int size : new int[]{0, 1, 65535, 65536, 65537, 200_000}) {
            byte[] bytes = new byte[size];
            new Random(size).nextBytes(bytes);
            File file = temp.newFile();
            Files.write(file.toPath(), bytes);
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) hex.append(String.format("%02x", b));
            JSONObject entry = WolfConverter.inventoryEntry("Data/x", file, sha, buffer);
            assertEquals("Data/x", entry.getString("path"));
            assertEquals(size, entry.getInt("bytes"));
            assertEquals(hex.toString(), entry.getString("sha256"));
        }
    }
}
