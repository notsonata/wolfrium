package org.wolfnative.sample;

import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Archives over 2 GB, without a 2 GB file: a ver8 archive (no key, plain tables) served from three pieces. */
public class WolfArchiveOffsetTest {
    private static final byte[] CONTENT = "beyond two gigabytes".getBytes(StandardCharsets.UTF_8);
    private static final long DATA_START = (1L << 31) + 100, TABLES = 3L << 30;

    private static WolfArchive.Src archive(long entrySize) {
        ByteBuffer table = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
        // Name table: one entry (length/4, parity, upper-cased name, name).
        table.putShort(0, (short) 2).position(4);
        table.put("A.TXT\0\0\0".getBytes(StandardCharsets.US_ASCII)).put("a.txt\0".getBytes(StandardCharsets.US_ASCII));
        int fileTable = 32, dirTable = 160;
        // File head (72 bytes): name, attributes, three times, data address, size, packed, Huffman packed.
        table.putLong(fileTable, 0).putLong(fileTable + 40, 0).putLong(fileTable + 48, entrySize)
             .putLong(fileTable + 56, -1).putLong(fileTable + 64, -1);
        // Root directory: its file head, parent, number of files, address of the first file head.
        table.putLong(dirTable, 0).putLong(dirTable + 8, -1).putLong(dirTable + 16, 1).putLong(dirTable + 24, 0);
        byte[] tables = table.array();
        ByteBuffer head = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        head.put((byte) 'D').put((byte) 'X').putShort((short) 8).putInt(tables.length)
            .putLong(DATA_START).putLong(TABLES).putLong(fileTable).putLong(dirTable).putInt(65001).putInt(3);
        return new WolfArchive.Src() {
            public long length() { return TABLES + tables.length; }
            public void read(long position, byte[] into, int offset, int length) throws IOException {
                byte[] piece = position >= TABLES ? tables : position >= DATA_START ? CONTENT : head.array();
                long base = position >= TABLES ? TABLES : position >= DATA_START ? DATA_START : 0;
                System.arraycopy(piece, (int) (position - base), into, offset, length);
            }
        };
    }

    @Test public void readsTablesAndDataPastTwoGigabytes() throws IOException {
        List<WolfArchive.Entry> entries = new ArrayList<>();
        WolfArchive.read(archive(CONTENT.length), entries::add);
        assertEquals(1, entries.size());
        assertEquals("a.txt", entries.get(0).path);
        assertArrayEquals(CONTENT, entries.get(0).data);
    }

    @Test public void oneEntryOverTwoGigabytesSaysSo() {
        try {
            WolfArchive.read(archive(3L << 30), e -> { });
            fail("read an entry that does not fit in memory");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("2 GB"));
        }
    }
}
