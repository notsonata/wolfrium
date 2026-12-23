package org.wolfnative.sample;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Reader for WOLF RPG ".wolf" archives (DxLib "DX" archives). Pure Java, no Android types, so the same code runs in
 * PC tools and in the app.
 *
 * Port of the decoding parts of the DxLib archiver (DXArchive, DXArchiveVer5, DXArchiveVer6, Huffman; DX Library by
 * Takumi Yamada) and of the per-version keys and the anti-extraction prefix removal of UberWolf (WolfDec.cpp,
 * DXArchive.cpp; MIT License, Copyright (c) 2023 Sinflower, https://github.com/Sinflower/UberWolf). Only reading is
 * implemented. WOLF 3.31+ and Pro cryptography: WolfProCrypt. Not implemented (explicit UnsupportedArchive): ChaCha20.
 */
final class WolfArchive {
    /** A file inside the archive: path with '/' separators and its decoded bytes. */
    static final class Entry {
        final String path;
        final byte[] data;
        Entry(String path, byte[] data) { this.path = path; this.data = data; }
    }

    /** Thrown when the archive does not decode with any known key/format (e.g. WOLF Pro). */
    static final class UnsupportedArchive extends IOException {
        UnsupportedArchive(String m) { super(m); }
    }

    /** One file inside the archive does not fit in a Java array. */
    private static final class TooLarge extends IOException {
        TooLarge() { super(AppLanguage.tr("Un archivo de más de 2 GB dentro del .wolf no es compatible", "A file over 2 GB inside the .wolf archive is not supported")); }
    }

    /** A stored size as an array length. */
    private static int entrySize(long size) throws TooLarge {
        if (size < 0 || size > Integer.MAX_VALUE - 16) throw new TooLarge();
        return (int) size;
    }

    private static final int ATTR_DIRECTORY = 0x10;

    /** Windows code page 932 ("windows-31j"; the JDK also calls it MS932). */
    static final Charset CP932 = cp932();
    static Charset cp932() {
        for (String n : new String[]{"windows-31j", "MS932", "Shift_JIS"}) if (Charset.isSupported(n)) return Charset.forName(n);
        throw new IllegalStateException(AppLanguage.tr("Sin juego de caracteres Shift-JIS", "No Shift-JIS character set"));
    }

    /** UberWolf DEFAULT_CRYPT_MODES (WolfDec.cpp): name, archive format, crypt version (DARC_HEAD Flags >> 16), key. */
    private static final Object[][] MODES = {
        {"Wolf RPG v2.01", 5, 0, bytes(0x0f, 0x53, 0xe1, 0x3e, 0x04, 0x37, 0x12, 0x17, 0x60, 0x0f, 0x53, 0xe1)},
        {"Wolf RPG v2.10", 5, 0, bytes(0x4c, 0xd9, 0x2a, 0xb7, 0x28, 0x9b, 0xac, 0x07, 0x3e, 0x77, 0xec, 0x4c)},
        {"Wolf RPG v2.20", 6, 0, bytes(0x38, 0x50, 0x40, 0x28, 0x72, 0x4f, 0x21, 0x70, 0x3b, 0x73, 0x35, 0x38)},
        {"Wolf RPG v2.225", 8, 0, ascii("WLFRPrO!p(;s5((8P@((UFWlu$#5(=")},
        {"Wolf RPG v3.00", 8, 0x12C, bytes(0x0F, 0x53, 0xE1, 0x3E, 0x8E, 0xB5, 0x41, 0x91, 0x52, 0x16, 0x55, 0xAE, 0x34, 0xC9, 0x8F, 0x79, 0x59, 0x2F, 0x59, 0x6B, 0x95, 0x19, 0x9B, 0x1B, 0x35, 0x9A, 0x2F, 0xDE, 0xC9, 0x7C, 0x12, 0x96, 0xC3, 0x14, 0xB5, 0x0F, 0x53, 0xE1, 0x3E, 0x8E, 0x00)},
        {"Wolf RPG v3.14", 8, 0x13A, bytes(0x31, 0xF9, 0x01, 0x36, 0xA3, 0xE3, 0x8D, 0x3C, 0x7B, 0xC3, 0x7D, 0x25, 0xAD, 0x63, 0x28, 0x19, 0x1B, 0xF7, 0x8E, 0x6C, 0xC4, 0xE5, 0xE2, 0x76, 0x82, 0xEA, 0x4F, 0xED, 0x61, 0xDA, 0xE0, 0x44, 0x5B, 0xB6, 0x46, 0x3B, 0x06, 0xD5, 0xCE, 0xB6, 0x78, 0x58, 0xD0, 0x7C, 0x82, 0x00)},
        {"Wolf RPG v3.31", 8, 0x14B, bytes(0xCA, 0x08, 0x4C, 0x5D, 0x17, 0x0D, 0xDA, 0xA1, 0xD7, 0x27, 0xC8, 0x41, 0x54, 0x38, 0x82, 0x32, 0x54, 0xB7, 0xF9, 0x46, 0x8E, 0x13, 0x6B, 0xCA, 0xD0, 0x5C, 0x95, 0x95, 0xE2, 0xDC, 0x03, 0x53, 0x60, 0x9B, 0x4A, 0x38, 0x17, 0xF3, 0x69, 0x59, 0xA4, 0xC7, 0x9A, 0x43, 0x63, 0xE6, 0x54, 0xAF, 0xDB, 0xBB, 0x43, 0x58, 0x00)},
        {"Wolf RPG v3.50", 8, 0x15E, bytes(0xD2, 0x84, 0xCE, 0x28, 0xCE, 0x88, 0x82, 0xE4, 0x2A, 0x18, 0x2E, 0x4C, 0x06, 0xB4, 0xEA, 0x84, 0x06, 0xB8, 0xC6, 0x88, 0x5A, 0xA0, 0x9E, 0x7C, 0x56, 0x40, 0xBA, 0x34, 0x52, 0xCC, 0xC6, 0x7C, 0x2E, 0x14, 0x12, 0x68, 0xFE, 0x5C, 0x76, 0x94, 0x86, 0x78, 0x8E, 0x4C, 0xBE, 0x88, 0x66, 0x9C, 0x1E, 0xE0, 0x8E, 0x6C, 0x00)},
        {"One Way Heroics", 8, 0, ascii("nGui9('&1=@3#a")},
        {"One Way Heroics Plus", 8, 0, ascii("Ph=X3^]o2A(,1=@3#a")},
    };

    private static byte[] ascii(String s) { return s.getBytes(java.nio.charset.StandardCharsets.US_ASCII); }

    private static byte[] bytes(int... v) { byte[] b = new byte[v.length]; for (int i = 0; i < v.length; i++) b[i] = (byte) v[i]; return b; }

    /** Random-access archive contents: a byte array (tests) or a file read piece by piece (large games on the phone). */
    interface Src {
        long length() throws IOException;
        void read(long position, byte[] into, int offset, int length) throws IOException;
    }

    /** Receives each decoded file as soon as it is decoded. */
    interface Sink { void add(Entry e) throws IOException; }

    static Src of(byte[] a) {
        return new Src() {
            public long length() { return a.length; }
            public void read(long position, byte[] into, int offset, int length) { System.arraycopy(a, (int) position, into, offset, length); }
        };
    }

    static Src of(java.nio.channels.FileChannel ch) {
        return new Src() {
            public long length() throws IOException { return ch.size(); }
            public void read(long position, byte[] into, int offset, int length) throws IOException {
                ByteBuffer b = ByteBuffer.wrap(into, offset, length);
                while (b.hasRemaining()) if (ch.read(b, position + b.position() - offset) < 0) throw new EOFException();
            }
        };
    }

    /** Decodes every file of the archive, trying the known keys in UberWolf's order. */
    static List<Entry> read(byte[] archive) throws IOException {
        List<Entry> list = new ArrayList<>();
        read(of(archive), list::add);
        return list;
    }

    /**
     * Streams every file of the archive to `out`. A key that fails before any file was produced is followed by the next
     * one; a failure after files were produced is an error (those files cannot be taken back).
     */
    static void read(Src archive, Sink sink) throws IOException { read(archive, sink, null); }

    /**
     * As read(archive, sink); proKeyFile is the content of the game's Pro key file (Data/Game.wolf and the other
     * WolfProCrypt.KEY_NAMES), or null. Pro archives (crypt versions 1000 and 1010+) need it.
     */
    static void read(Src archive, Sink sink, byte[] proKeyFile) throws IOException {
        IOException last = null, tooLarge = null;
        int[] produced = {0};
        Sink out = e -> { produced[0]++; sink.add(e); };
        byte[] start = slice(archive, 0, (int) Math.min(64, archive.length()));
        // Version 8 headers are plain: a crypt version selects its key (WolfDec::detectCrypt); 0 tries the keys in order.
        int cryptVersion = -1;
        if (start.length >= 64 && start[0] == 'D' && start[1] == 'X' && start[2] == 8 && start[3] == 0) {
            cryptVersion = le(start).getInt(44) >>> 16;
            if (cryptVersion == 0xC8 || cryptVersion == 0x64) throw new UnsupportedArchive(AppLanguage.tr("Cifrado ChaCha20 de WOLF RPG (versión " + cryptVersion + "): todavía no compatible",
                    "WOLF RPG ChaCha20 encryption (version " + cryptVersion + "): not supported yet"));
            if (cryptVersion >= 1000) {
                if (proKeyFile == null) throw new UnsupportedArchive(AppLanguage.tr("Archivo de WOLF RPG Pro (versión de cifrado " + cryptVersion + ") sin su archivo de clave (Game.wolf)",
                    "WOLF RPG Pro archive (crypt version " + cryptVersion + ") without its key file (Game.wolf)"));
                byte[] key = WolfProCrypt.archiveKey(proKeyFile);
                if (cryptVersion < 1010) { readVer8(archive, key, null, out); return; }
                Src decoded = new WolfProCrypt.Decoded(archive, start, key, cryptVersion);
                readVer8(decoded, key, ((WolfProCrypt.Decoded) decoded).readKey, out);
                return;
            }
            if (WolfProCrypt.isNewCrypt(cryptVersion)) {
                for (Object[] mode : MODES) if ((Integer) mode[1] == 8 && (Integer) mode[2] == cryptVersion) {
                    WolfProCrypt.Decoded decoded = new WolfProCrypt.Decoded(archive, start, (byte[]) mode[3], cryptVersion);
                    readVer8(decoded, (byte[]) mode[3], decoded.readKey, out);
                    return;
                }
                throw new UnsupportedArchive(AppLanguage.tr("Cifrado de WOLF RPG 3.31 o posterior (versión " + cryptVersion + "): clave desconocida",
                    "WOLF RPG 3.31 or later encryption (version " + cryptVersion + "): unknown key"));
            }
        }
        for (Object[] mode : MODES) {
            try {
                int format = (Integer) mode[1];
                if (format == 8) {
                    if (cryptVersion < 0 || (Integer) mode[2] != cryptVersion) continue;
                    readVer8(archive, (byte[]) mode[3], null, out); return;
                }
                if (cryptVersion >= 0) continue;
                if (format == 6) { readVer6(archive, (byte[]) mode[3], out); return; }
                if (format == 5) { readVer5(archive, (byte[]) mode[3], out); return; }
            } catch (IOException | RuntimeException e) {
                last = e instanceof IOException ? (IOException) e : new IOException(e);
                if (produced[0] > 0) throw last;
                if (e instanceof TooLarge) tooLarge = last; // a later key may still be the right one
            }
        }
        if (tooLarge != null) last = tooLarge;
        throw new UnsupportedArchive(AppLanguage.tr("Formato de archivo .wolf no reconocido", "Unrecognised .wolf archive format") + (last == null ? "" : ": " + last.getMessage()));
    }

    // ------------------------------------------------------------------ format 6 (WOLF 2.20)

    private static final int KEY6 = 12;

    /** DXArchive_VER6::KeyCreate. */
    private static byte[] keyCreate6(byte[] source) {
        byte[] k = new byte[KEY6];
        if (source == null) java.util.Arrays.fill(k, (byte) 0xaa);
        else for (int i = 0; i < KEY6; i++) k[i] = source[i % source.length];
        k[0] = (byte) ~k[0];
        k[1] = (byte) rot(k[1], 4);
        k[2] = (byte) (k[2] ^ 0x8a);
        k[3] = (byte) ~rot(k[3], 4);
        k[4] = (byte) ~k[4];
        k[5] = (byte) (k[5] ^ 0xac);
        k[6] = (byte) ~k[6];
        k[7] = (byte) ~(((k[7] & 0xff) >> 3) | ((k[7] & 0xff) << 5));
        k[8] = (byte) (((k[8] & 0xff) >> 5) | ((k[8] & 0xff) << 3));
        k[9] = (byte) (k[9] ^ 0x7f);
        k[10] = (byte) (rot(k[10], 4) ^ 0xd6);
        k[11] = (byte) (k[11] ^ 0xcc);
        return k;
    }

    /** (b >> n) | (b << (8 - n)) on an unsigned byte. */
    private static int rot(byte b, int n) { int v = b & 0xff; return ((v >> n) | (v << (8 - n))) & 0xff; }

    /** DXArchive_VER6::KeyConv: XOR with the key starting at `position` modulo the key length. */
    private static void keyConv(byte[] data, int offset, int length, long position, byte[] key) {
        if (key.length == 768) { WolfProCrypt.xor(key, data, offset, length, position); return; } // new crypt (KeyConv)
        int j = (int) (position % key.length);
        for (int i = 0; i < length; i++) {
            data[offset + i] ^= key[j];
            if (++j == key.length) j = 0;
        }
    }

    private static void readVer6(Src arc, byte[] keyString, Sink out) throws IOException {
        byte[] key = keyCreate6(keyString);
        byte[] head = slice(arc, 0, 48);
        keyConv(head, 0, head.length, 0, key);
        ByteBuffer h = le(head);
        int magic = h.getShort(0) & 0xffff, version = h.getShort(2) & 0xffff;
        if (magic != ('D' | 'X' << 8) || version != 6) throw new IOException(AppLanguage.tr("cabecera ver6 no válida", "invalid ver6 header"));
        long headSize = h.getInt(4) & 0xffffffffL, dataStart = h.getLong(8), nameTable = h.getLong(16), fileTable = h.getLong(24), dirTable = h.getLong(32), codePage = h.getLong(40);
        if (nameTable < 0 || nameTable + headSize > arc.length() || fileTable > headSize || dirTable > headSize) throw new IOException(AppLanguage.tr("tablas ver6 fuera del archivo", "ver6 tables outside the file"));
        byte[] table = slice(arc, nameTable, entrySize(headSize));
        keyConv(table, 0, table.length, 0, key);
        Charset cs = charset(codePage);
        dir6(arc, table, (int) fileTable, (int) dirTable, 0, "", dataStart, key, cs, out, 0);
    }

    /** DXArchive_VER6::DirectoryDecode. DARC_DIRECTORY: 4 x u64; DARC_FILEHEAD: 8 x u64 (64 bytes). */
    private static void dir6(Src arc, byte[] t, int fileTable, int dirTable, int dirAddress, String prefix, long dataStart,
                             byte[] key, Charset cs, Sink out, int depth) throws IOException {
        if (depth > 64) throw new IOException(AppLanguage.tr("directorios demasiado anidados", "folders nested too deeply"));
        ByteBuffer b = le(t);
        int d = dirTable + dirAddress;
        long fileCount = b.getLong(d + 16), fileHeads = b.getLong(d + 24);
        for (long i = 0; i < fileCount; i++) {
            int f = (int) (fileTable + fileHeads + i * 64);
            long nameAddress = b.getLong(f), attributes = b.getLong(f + 8), dataAddress = b.getLong(f + 40), size = b.getLong(f + 48), packed = b.getLong(f + 56);
            String name = name(t, (int) nameAddress, cs);
            if ((attributes & ATTR_DIRECTORY) != 0) {
                dir6(arc, t, fileTable, dirTable, (int) dataAddress, prefix + name + "/", dataStart, key, cs, out, depth + 1);
                continue;
            }
            out.add(new Entry(prefix + name, fileData(arc, dataStart + dataAddress, size, packed, key)));
        }
    }

    /** File data: XOR starting at key position = file size (DirectoryDecode passes File->DataSize), then LZ if packed. */
    private static byte[] fileData(Src arc, long start, long size, long packed, byte[] key) throws IOException {
        if (size == 0) return new byte[0];
        int length = entrySize(size);
        if (packed != -1L) {
            byte[] src = slice(arc, start, entrySize(packed));
            keyConv(src, 0, src.length, size, key);
            return decodeLz(src, length);
        }
        byte[] data = slice(arc, start, length);
        keyConv(data, 0, data.length, size, key);
        return data;
    }

    /** DXArchive::Decode (LZ with a key byte; versions 5 and 6 share it). */
    static byte[] decodeLz(byte[] src, int expected) throws IOException {
        ByteBuffer s = le(src);
        int destSize = s.getInt(0), srcSize = s.getInt(4) - 9, keycode = src[8] & 0xff;
        if (destSize != expected || srcSize < 0 || srcSize + 9 > src.length) throw new IOException(AppLanguage.tr("datos comprimidos no válidos", "invalid compressed data"));
        byte[] dst = new byte[destSize];
        int sp = 9, dp = 0;
        while (srcSize > 0) {
            int c = src[sp] & 0xff;
            if (c != keycode) { dst[dp++] = (byte) c; sp++; srcSize--; continue; }
            if ((src[sp + 1] & 0xff) == keycode) { dst[dp++] = (byte) keycode; sp += 2; srcSize -= 2; continue; }
            int code = src[sp + 1] & 0xff;
            if (code > keycode) code--;
            sp += 2; srcSize -= 2;
            int conbo = code >> 3;
            if ((code & 4) != 0) { conbo |= (src[sp] & 0xff) << 5; sp++; srcSize--; }
            conbo += 4; // MIN_COMPRESS
            int index;
            switch (code & 3) {
                case 0: index = src[sp] & 0xff; sp++; srcSize--; break;
                case 1: index = (src[sp] & 0xff) | (src[sp + 1] & 0xff) << 8; sp += 2; srcSize -= 2; break;
                case 2: index = (src[sp] & 0xff) | (src[sp + 1] & 0xff) << 8 | (src[sp + 2] & 0xff) << 16; sp += 3; srcSize -= 3; break;
                default: throw new IOException(AppLanguage.tr("código LZ no válido", "invalid LZ code"));
            }
            index++;
            if (index > dp || dp + conbo > destSize) throw new IOException(AppLanguage.tr("referencia LZ fuera de rango", "LZ reference out of range"));
            // Overlapping copy byte by byte equals DxLib's doubling memcpy.
            for (int k = 0; k < conbo; k++, dp++) dst[dp] = dst[dp - index];
        }
        if (dp != destSize) throw new IOException(AppLanguage.tr("tamaño descomprimido distinto", "unpacked size does not match"));
        return dst;
    }

    // ------------------------------------------------------------------ format 5 (WOLF 2.01 / 2.10)

    /**
     * DXArchive_VER5::DecodeArchive. Head (28 bytes): u16 "DX", u16 version, u32 head size, data start, name table,
     * file table, directory table, code page. If the key does not give "DX", versions 2 and older use an all-0xFF key.
     * Version 5 starts the XOR of the tables at 0 and of each file at its size; older versions at the file position.
     */
    private static void readVer5(Src arc, byte[] keyString, Sink out) throws IOException {
        byte[] key = keyCreate6(keyString); // same key derivation as version 6 (DXArchive_VER5::KeyCreate)
        byte[] head = slice(arc, 0, 28);
        keyConv(head, 0, head.length, 0, key);
        if ((head[0] != 'D' || head[1] != 'X')) {
            key = new byte[KEY6];
            java.util.Arrays.fill(key, (byte) 0xff);
            head = slice(arc, 0, 28);
            keyConv(head, 0, head.length, 0, key);
            if (head[0] != 'D' || head[1] != 'X') throw new IOException(AppLanguage.tr("cabecera ver5 no válida", "invalid ver5 header"));
        }
        ByteBuffer h = le(head);
        int version = h.getShort(2) & 0xffff;
        if (version > 5 || version < 1) throw new IOException(AppLanguage.tr("versión ver5 no válida: ", "invalid ver5 version: ") + version);
        long headSize = h.getInt(4) & 0xffffffffL, dataStart = h.getInt(8) & 0xffffffffL, nameTable = h.getInt(12) & 0xffffffffL,
             fileTable = h.getInt(16) & 0xffffffffL, dirTable = h.getInt(20) & 0xffffffffL, codePage = version >= 4 ? h.getInt(24) & 0xffffffffL : 932;
        if (nameTable + headSize > arc.length() || fileTable > headSize || dirTable > headSize) throw new IOException(AppLanguage.tr("tablas ver5 fuera del archivo", "ver5 tables outside the file"));
        byte[] table = slice(arc, nameTable, entrySize(headSize));
        keyConv(table, 0, table.length, version >= 5 ? 0 : nameTable, key);
        dir5(arc, table, (int) fileTable, (int) dirTable, 0, "", dataStart, version, key, charset(codePage), out, 0);
    }

    /** DXArchive_VER5::DirectoryDecode. DARC_DIRECTORY_VER5: 4 x u32; DARC_FILEHEAD_VER5: 44 bytes (40 before version 2). */
    private static void dir5(Src arc, byte[] t, int fileTable, int dirTable, int dirAddress, String prefix, long dataStart, int version,
                             byte[] key, Charset cs, Sink out, int depth) throws IOException {
        if (depth > 64) throw new IOException(AppLanguage.tr("directorios demasiado anidados", "folders nested too deeply"));
        ByteBuffer b = le(t);
        int d = dirTable + dirAddress, headSize = version >= 2 ? 44 : 40;
        long fileCount = b.getInt(d + 8) & 0xffffffffL, fileHeads = b.getInt(d + 12) & 0xffffffffL;
        for (long i = 0; i < fileCount; i++) {
            int f = (int) (fileTable + fileHeads + i * headSize);
            long nameAddress = b.getInt(f) & 0xffffffffL, attributes = b.getInt(f + 4) & 0xffffffffL,
                 dataAddress = b.getInt(f + 32) & 0xffffffffL, size = b.getInt(f + 36) & 0xffffffffL;
            long packed = version >= 2 ? b.getInt(f + 40) & 0xffffffffL : 0xffffffffL;
            String name = name(t, (int) nameAddress, cs);
            if ((attributes & ATTR_DIRECTORY) != 0) {
                dir5(arc, t, fileTable, dirTable, (int) dataAddress, prefix + name + "/", dataStart, version, key, cs, out, depth + 1);
                continue;
            }
            long start = dataStart + dataAddress;
            if (size == 0) { out.add(new Entry(prefix + name, new byte[0])); continue; }
            long keyPos = version >= 5 ? size : start;
            if (packed != 0xffffffffL) {
                byte[] src = slice(arc, start, entrySize(packed));
                keyConv(src, 0, src.length, keyPos, key);
                out.add(new Entry(prefix + name, decodeLz(src, entrySize(size))));
            } else {
                byte[] data = slice(arc, start, entrySize(size));
                keyConv(data, 0, data.length, keyPos, key);
                out.add(new Entry(prefix + name, data));
            }
        }
    }

    // ------------------------------------------------------------------ format 8 (WOLF 2.225 / 3.00 / 3.14)

    private static final int KEY_STRING_LENGTH = 63, KEY_STRING_MAX = 2048;
    private static final int FLAG_NO_KEY = 1, FLAG_NO_HEAD_PRESS = 2;
    private static final byte[] DEFAULT_KEY_STRING = ascii("DXBDXARC"); // DXArchive.cpp DefaultKeyString

    /** C string length (DxLib receives the key strings as char*). */
    private static int strlen(byte[] s) { int n = 0; while (n < s.length && s[n] != 0) n++; return n; }

    /** DXArchive::KeyCreate: CRC32 of the even bytes and of the odd bytes of the first `bytes` bytes; 7 key bytes. */
    static byte[] keyCreate8(byte[] source, int bytes) {
        if (bytes < 4) {
            byte[] t = new byte[bytes + DEFAULT_KEY_STRING.length];
            System.arraycopy(source, 0, t, 0, bytes);
            System.arraycopy(DEFAULT_KEY_STRING, 0, t, bytes, DEFAULT_KEY_STRING.length);
            source = t; bytes = t.length;
        }
        java.util.zip.CRC32 even = new java.util.zip.CRC32(), odd = new java.util.zip.CRC32();
        for (int i = 0; i < bytes; i += 2) even.update(source[i]);
        for (int i = 1; i < bytes; i += 2) odd.update(source[i]);
        long c0 = even.getValue(), c1 = odd.getValue();
        return new byte[]{(byte) c0, (byte) (c0 >> 8), (byte) (c0 >> 16), (byte) (c0 >> 24), (byte) c1, (byte) (c1 >> 8), (byte) (c1 >> 16)};
    }

    /**
     * DXArchive::DecodeArchive. DARC_HEAD (64 bytes, not encrypted): u16 "DX", u16 version, u32 head size, u64 data
     * start, name table, file table, directory table, u32 code page, u32 flags (crypt version in the high 16 bits),
     * u8 Huffman KB, 15 reserved. The tables (name table to end of file) are XORed from position 0, Huffman- and then
     * LZ-coded unless DXA_FLAG_NO_HEAD_PRESS.
     */
    private static void readVer8(Src arc, byte[] keyString, byte[] special, Sink out) throws IOException {
        byte[] head = slice(arc, 0, 64);
        ByteBuffer h = le(head);
        long headSize = h.getInt(4) & 0xffffffffL, dataStart = h.getLong(8), nameTable = h.getLong(16), fileTable = h.getLong(24), dirTable = h.getLong(32);
        long codePage = h.getInt(40) & 0xffffffffL;
        int flags = h.getInt(44), huffKB = head[48] & 0xff;
        int keyBytes = Math.min(strlen(keyString), KEY_STRING_LENGTH);
        boolean useKey = (flags & FLAG_NO_KEY) == 0;
        byte[] key = useKey ? special != null ? special : keyCreate8(keyString, keyBytes) : null;
        if (nameTable < 64 || nameTable > arc.length() || headSize > Integer.MAX_VALUE || fileTable > headSize || dirTable > headSize) throw new IOException(AppLanguage.tr("tablas ver8 fuera del archivo", "ver8 tables outside the file"));
        byte[] table;
        if ((flags & FLAG_NO_HEAD_PRESS) != 0) {
            table = slice(arc, nameTable, (int) headSize);
            if (key != null) keyConv(table, 0, table.length, 0, key);
        } else {
            byte[] huff = slice(arc, nameTable, entrySize(arc.length() - nameTable));
            if (key != null) keyConv(huff, 0, huff.length, 0, key);
            table = decodeLz(huffmanDecode(huff, -1), (int) headSize);
        }
        dir8(arc, table, (int) fileTable, (int) dirTable, 0, "", dataStart, huffKB, keyString, keyBytes, useKey, special, charset(codePage), out, 0);
    }

    /** DXArchive::DirectoryDecode. DARC_DIRECTORY: 4 x u64; DARC_FILEHEAD (version 8): 9 x u64 (72 bytes). */
    private static void dir8(Src arc, byte[] t, int fileTable, int dirTable, int dirAddress, String prefix, long dataStart, int huffKB,
                             byte[] keyString, int keyBytes, boolean useKey, byte[] special, Charset cs, Sink out, int depth) throws IOException {
        if (depth > 64) throw new IOException(AppLanguage.tr("directorios demasiado anidados", "folders nested too deeply"));
        ByteBuffer b = le(t);
        int d = dirTable + dirAddress;
        long fileCount = b.getLong(d + 16), fileHeads = b.getLong(d + 24);
        if (fileCount < 0 || fileCount > t.length) throw new IOException(AppLanguage.tr("directorio ver8 no válido", "invalid ver8 directory"));
        for (long i = 0; i < fileCount; i++) {
            int f = (int) (fileTable + fileHeads + i * 72);
            long nameAddress = b.getLong(f), attributes = b.getLong(f + 8), dataAddress = b.getLong(f + 40), size = b.getLong(f + 48),
                 packed = b.getLong(f + 56), huffPacked = b.getLong(f + 64);
            String name = name(t, (int) nameAddress, cs);
            if ((attributes & ATTR_DIRECTORY) != 0) {
                dir8(arc, t, fileTable, dirTable, (int) dataAddress, prefix + name + "/", dataStart, huffKB, keyString, keyBytes, useKey, special, cs, out, depth + 1);
                continue;
            }
            byte[] key = null;
            if (useKey && special != null) key = special; // new crypt: one key for every read, from position = file size
            else if (useKey) {
                byte[] fileKey = fileKeyString(t, keyString, keyBytes, fileTable, dirTable, d, (int) nameAddress);
                key = keyCreate8(fileKey, fileKey.length);
            }
            out.add(new Entry(prefix + name, stripProtection(name, fileData8(arc, dataStart + dataAddress, size, packed, huffPacked, huffKB, key))));
        }
    }

    /**
     * DXArchive::CreateKeyFileString: key string, then the file's upper-cased name (name entry + 4), then the
     * upper-cased names of its folders up to the root (the root itself excluded), within DXA_KEY_STRING_MAXLENGTH - 8.
     */
    private static byte[] fileKeyString(byte[] t, byte[] keyString, int keyBytes, int fileTable, int dirTable, int dir, int nameAddress) {
        ByteArrayOutputStream s = new ByteArrayOutputStream();
        s.write(keyString, 0, keyBytes);
        int limit = KEY_STRING_MAX - 8;
        appendC(s, t, nameAddress + 4, limit);
        ByteBuffer b = le(t);
        while (b.getLong(dir + 8) != -1L) { // ParentDirectoryAddress
            int dirFile = (int) (fileTable + b.getLong(dir)); // DirectoryAddress: this folder's DARC_FILEHEAD
            appendC(s, t, (int) b.getLong(dirFile) + 4, limit);
            dir = (int) (dirTable + b.getLong(dir + 8));
        }
        return s.toByteArray();
    }

    /** CL_strcat_s for byte code pages: appends a NUL-ended string while the result (with its NUL) fits the buffer. */
    private static void appendC(ByteArrayOutputStream s, byte[] t, int at, int limit) {
        for (int i = at; i < t.length && t[i] != 0 && s.size() < limit - 1; i++) s.write(t[i]);
    }

    /**
     * DirectoryDecode's data branches. Every read is XORed with the file key from position = file size (the second
     * read of a head+tail Huffman file from file size + Huffman size). Huffman covers the whole data, or only the
     * first and last huffKB KiB when huffKB != 0xff and the data is longer than twice that; LZ follows if packed.
     */
    private static byte[] fileData8(Src arc, long start, long size, long packed, long huffPacked, int huffKB, byte[] key) throws IOException {
        if (size == 0) return new byte[0];
        int length = entrySize(size);
        if (huffPacked != -1L) {
            long plainSize = entrySize(packed != -1L ? packed : size); // size of the data before Huffman
            int part = huffKB * 1024;
            boolean partial = huffKB != 0xff && plainSize > part * 2L;
            byte[] huff = slice(arc, start, entrySize(huffPacked));
            if (key != null) keyConv(huff, 0, huff.length, size, key);
            byte[] plain = huffmanDecode(huff, partial ? part * 2 : (int) plainSize);
            if (partial) {
                byte[] whole = new byte[(int) plainSize];
                int middle = (int) plainSize - part * 2;
                System.arraycopy(plain, 0, whole, 0, part);
                System.arraycopy(plain, part, whole, (int) plainSize - part, part);
                byte[] mid = slice(arc, start + huffPacked, middle);
                if (key != null) keyConv(mid, 0, middle, size + huffPacked, key);
                System.arraycopy(mid, 0, whole, part, middle);
                plain = whole;
            }
            return packed != -1L ? decodeLz(plain, length) : plain;
        }
        if (packed != -1L) {
            byte[] src = slice(arc, start, entrySize(packed));
            if (key != null) keyConv(src, 0, src.length, size, key);
            return decodeLz(src, length);
        }
        byte[] data = slice(arc, start, length);
        if (key != null) keyConv(data, 0, data.length, size, key);
        return data;
    }

    /** UberWolf's "Remove Unpack Protection": this 62-byte prefix (with its NUL) is dropped from these files. */
    private static final byte[] ANTI_UNPACK = ascii("Extracting data from encrypted files violates the guidelines.\0");
    private static final String[] ANTI_UNPACK_FILES = {"game.dat", "cdatabase.dat", "database.dat", "commonevent.dat"};

    private static byte[] stripProtection(String name, byte[] data) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        boolean listed = false;
        for (String f : ANTI_UNPACK_FILES) if (n.endsWith(f)) listed = true;
        if (!listed || data.length < ANTI_UNPACK.length) return data;
        for (int i = 0; i < ANTI_UNPACK.length; i++) if (data[i] != ANTI_UNPACK[i]) return data;
        return java.util.Arrays.copyOfRange(data, ANTI_UNPACK.length, data.length);
    }

    /**
     * Huffman_Decode (DxLib Huffman.cpp). Header bit fields are read most significant bit first; the code stream least
     * significant bit first. The tree is rebuilt with the encoder's tie-breaking; walking it bit by bit gives the same
     * result as DxLib's 9-bit lookup table. expected: required output size, or -1 to accept the stored one.
     */
    static byte[] huffmanDecode(byte[] press, int expected) throws IOException {
        int[] pos = {0, 0}; // byte, bit
        long original = bits(press, pos, (int) bits(press, pos, 6) + 1);
        bits(press, pos, (int) bits(press, pos, 6) + 1); // packed size, unused by the decoder
        int[] weight = new int[256];
        for (int i = 0; i < 256; i++) {
            int n = ((int) bits(press, pos, 3) + 1) * 2;
            boolean minus = bits(press, pos, 1) == 1;
            int v = (int) bits(press, pos, n);
            weight[i] = i == 0 ? v : (minus ? weight[i - 1] - v : weight[i - 1] + v) & 0xffff; // u16 arithmetic
        }
        int head = pos[0] + (pos[1] != 0 ? 1 : 0);
        if (original > Integer.MAX_VALUE - 16 || expected >= 0 && original != expected) throw new IOException(AppLanguage.tr("tamaño Huffman no válido", "invalid Huffman size"));
        long[] w = new long[511];
        int[] parent = new int[511], child0 = new int[511], child1 = new int[511];
        java.util.Arrays.fill(parent, -1);
        for (int i = 0; i < 256; i++) w[i] = weight[i];
        int dataNum = 256, nodeNum = 256;
        while (dataNum > 1) {
            int min1 = -1, min2 = -1;
            for (int i = 0, n = 0; i < dataNum; n++) {
                if (parent[n] != -1) continue;
                i++;
                if (min1 == -1 || w[min1] > w[n]) { min2 = min1; min1 = n; }
                else if (min2 == -1 || w[min2] > w[n]) min2 = n;
            }
            w[nodeNum] = w[min1] + w[min2];
            child0[nodeNum] = min1; child1[nodeNum] = min2;
            parent[min1] = nodeNum; parent[min2] = nodeNum;
            nodeNum++; dataNum--;
        }
        byte[] out = new byte[(int) original];
        int bp = head, bit = 0;
        for (int k = 0; k < out.length; k++) {
            int node = 510;
            while (node > 255) {
                if (bp >= press.length) throw new IOException(AppLanguage.tr("datos Huffman truncados", "truncated Huffman data"));
                int b = (press[bp] >> bit) & 1;
                if (++bit == 8) { bit = 0; bp++; }
                node = b == 0 ? child0[node] : child1[node];
            }
            out[k] = (byte) node;
        }
        return out;
    }

    /** BitStream_Read: n bits, most significant first, taken from bit 7 down within each byte. */
    private static long bits(byte[] b, int[] pos, int n) throws IOException {
        long r = 0;
        for (int i = 0; i < n; i++) {
            if (pos[0] >= b.length) throw new IOException(AppLanguage.tr("cabecera Huffman truncada", "truncated Huffman header"));
            r |= (long) ((b[pos[0]] >> (7 - pos[1])) & 1) << (n - 1 - i);
            if (++pos[1] == 8) { pos[1] = 0; pos[0]++; }
        }
        return r;
    }

    // ------------------------------------------------------------------ helpers

    /** Name table entry: u16 length/4, u16 parity, upper-cased name (length bytes), then the original name (NUL-ended). */
    private static String name(byte[] t, int at, Charset cs) {
        int len = (t[at] & 0xff | (t[at + 1] & 0xff) << 8) * 4;
        int start = at + 4 + len, end = start;
        while (end < t.length && t[end] != 0) end++;
        return new String(t, start, end - start, cs);
    }

    private static Charset charset(long codePage) {
        try { return codePage == 0 || codePage == 932 ? CP932 : codePage == 65001 ? java.nio.charset.StandardCharsets.UTF_8 : Charset.forName("windows-" + codePage); }
        catch (Exception e) { return CP932; }
    }

    private static byte[] slice(Src a, long from, int length) throws IOException {
        if (from < 0 || length < 0 || from + (long) length > a.length()) throw new IOException(AppLanguage.tr("lectura fuera del archivo", "read outside the file"));
        byte[] b = new byte[length];
        a.read(from, b, 0, length);
        return b;
    }

    private static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }
}
