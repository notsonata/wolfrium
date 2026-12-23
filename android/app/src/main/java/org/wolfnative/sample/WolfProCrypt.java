package org.wolfnative.sample;

/**
 * WOLF RPG 3.31+ and WOLF Pro archive cryptography ("new crypt": crypt versions 331-999 and 1010+), pure Java.
 *
 * Port of UberWolf (WolfCrypt.hpp, WolfAes.hpp, WolfRng.hpp, WolfDxArcKey.hpp, WolfCryptUtils.hpp and the new-crypt
 * branch of DXArchive::DecodeArchive; MIT License, Copyright (c) 2023-2026 Sinflower,
 * https://github.com/Sinflower/UberWolf). Every stream here is a position-dependent XOR, so archives are decoded
 * piece by piece without holding the whole file.
 */
final class WolfProCrypt {
    private WolfProCrypt() {}

    /** utils::isV35. */
    static boolean isV35(int v) { return (v >= 0x15E && v < 0x3E8) || v >= 0x3FC; }

    /** DXArchive's g_newCrypt condition. */
    static boolean isNewCrypt(int v) { return (v >= 331 && v < 1000) || v >= 1010; }

    // ------------------------------------------------------------------ MSVC rand

    /** The MSVC C runtime rand(): what the player and UberWolf call through srand/rand. */
    static final class MsvcRand {
        private int state;
        MsvcRand(int seed) { state = seed; }
        int next() { state = state * 214013 + 2531011; return (state >>> 16) & 0x7FFF; }
    }

    // ------------------------------------------------------------------ Pro key (Game.wolf / Data2 / List ...)

    /** WolfUtils SPECIAL_FILES x POSSIBLE_EXTENSIONS: the Pro key file sits among the archives under one of these names. */
    static final String[] KEY_NAMES = {"Game", "List", "Data2", "GameFile", "BasicData2"};
    static final String[] KEY_EXTENSIONS = {".wolf", ".data", ".pak", ".bin", ".assets", ".content", ".res", ".resource"};

    static boolean isKeyFileName(String fileName) {
        for (String n : KEY_NAMES) for (String e : KEY_EXTENSIONS) if (fileName.equalsIgnoreCase(n + e)) return true;
        return false;
    }

    /**
     * WolfPro::findDxArcKey: the archive key string derived from the key file. First byte 0xA0: v1 (crypt 1000);
     * 0xF1: ChaCha20 (0xC8, unsupported); otherwise v2 (crypt 1010+): key string, NUL, four "pro key" bytes.
     */
    static byte[] archiveKey(byte[] keyFile) throws WolfArchive.UnsupportedArchive {
        if (keyFile.length == 0) throw new WolfArchive.UnsupportedArchive(AppLanguage.tr("Archivo de clave vacío", "Empty key file"));
        int first = keyFile[0] & 0xFF;
        if (first == 0xA0) return keyV1(keyFile.clone());
        if (first == 0xF1) throw new WolfArchive.UnsupportedArchive(AppLanguage.tr("Clave ChaCha20 de WOLF Pro: todavía no compatible", "WOLF Pro ChaCha20 key: not supported yet"));
        return keyV2(keyFile);
    }

    /** WolfPro::findDxArcKeyV1 (MIN_FILESIZE 0x5CB8, seed at 4, XOR from 20 with rand() >> 12, key every 0x58B1/len from 30). */
    private static byte[] keyV1(byte[] b) throws WolfArchive.UnsupportedArchive {
        if (b.length < 0x5CB8) throw new WolfArchive.UnsupportedArchive(AppLanguage.tr("Archivo de clave Pro demasiado corto", "Pro key file too short"));
        MsvcRand r = new MsvcRand(b[4] & 0xFF);
        for (int j = 20; j < b.length; j++) b[j] ^= (byte) (r.next() >> 12);
        int len = b[19] & 0xFF, steps = len == 0 ? 0 : 0x58B1 / len, offset = 30;
        byte[] key = new byte[len + 1]; // the key string always ends with NUL
        for (int i = 0; i < len; i++) { key[i] = b[offset]; offset += steps; }
        return key;
    }

    /** dxarckey::v2::calcKey. */
    private static byte[] keyV2(byte[] file) throws WolfArchive.UnsupportedArchive {
        if (file.length < 64) throw new WolfArchive.UnsupportedArchive(AppLanguage.tr("Archivo de clave Pro demasiado corto", "Pro key file too short"));
        byte[] g = file.clone();
        int dataSize = g.length - 31;
        int sizeDiv = Integer.divideUnsigned(dataSize, 3);
        int val1 = sizeDiv + 71 + (sizeDiv >>> 31);
        int val2 = dataSize ^ 0x70;
        int val3 = Integer.remainderUnsigned(dataSize, 1200) + 152;
        int val4 = dataSize + 2 * dataSize + 85;
        byte[] keyBytes = {(byte) (val4 ^ val1), (byte) (val3 + val2), (byte) (val2 - val4), (byte) (val2 * val4)};
        int[] seedBytes = {(val1 + (g[3] & 0xFF)) & 0xFF, (val3 + (g[7] & 0xFF)) & 0xFF, (val2 + (g[5] & 0xFF)) & 0xFF, (val4 + (g[6] & 0xFF)) & 0xFF};
        Rng rd = new Rng();
        rd.runChain(val1, val3);
        byte[] aesKey = new byte[16], aesIv = new byte[16];
        aesKeyGen(seedBytes, rd, aesKey, aesIv);
        byte[] roundKey = new byte[ROUND_KEY_SIZE];
        keyExpansion(roundKey, aesKey);
        System.arraycopy(aesIv, 0, roundKey, KEY_EXP_SIZE, 16);
        aesCtrXCrypt(g, 30, roundKey, dataSize);

        int k = (g[4] & 0xFF) + (((g[3] & 0xFF) * (g[6] & 0xFF)) & 0x3FF);
        int keyLen = g[19] & 0xFF;
        for (;; k++) {
            int v1 = dataSize, v2 = k, v3;
            if (k != 0) do { v3 = v1 % v2; v1 = v2; v2 = v3; } while (v3 != 0);
            if (v1 <= 1) break;
        }
        byte[] key = new byte[keyLen + 1 + 4];
        int base = 30 + (g[7] & 0xFF);
        for (int i = 0; i < keyLen; i++) {
            int at = (int) (((long) i * k) % dataSize) + base;
            if (at >= g.length) throw new WolfArchive.UnsupportedArchive(AppLanguage.tr("Archivo de clave Pro no válido", "Invalid Pro key file"));
            key[i] = g[at];
        }
        key[keyLen] = 0;
        System.arraycopy(keyBytes, 0, key, keyLen + 1, 4);
        return key;
    }

    /** WolfCrypt.hpp aesKeyGen. */
    private static void aesKeyGen(int[] seedBytes, Rng rd, byte[] aesKey, byte[] aesIv) {
        rd.runChain(seedBytes[0], seedBytes[1]);
        byte[] cryptData = new byte[Rng.DATA_VEC_LEN];
        for (int i = 0; i < Rng.DATA_VEC_LEN; i++) rd.aLotOfRngStuff(i + seedBytes[3], seedBytes[2] - i, i, cryptData);
        int seed = (seedBytes[1] ^ seedBytes[2]) & 0xFF;
        int[] indexes = new int[Rng.DATA_VEC_LEN];
        for (int i = 0; i < indexes.length; i++) indexes[i] = i;
        MsvcRand r = new MsvcRand(seed);
        for (int i = 0; i < Rng.DATA_VEC_LEN; i++) {
            int rn = r.next() % Rng.DATA_VEC_LEN, old = indexes[i];
            indexes[i] = indexes[rn];
            indexes[rn] = old;
        }
        byte[] res = new byte[Rng.DATA_VEC_LEN];
        for (int i = 0; i < res.length; i++) res[i] = cryptData[indexes[i]];
        System.arraycopy(res, 0, aesKey, 0, 16);
        System.arraycopy(res, 16, aesIv, 0, 16);
    }

    /** WolfRng.hpp: the custom generators behind the v2 key file decryption. */
    private static final class Rng {
        static final int OUTER = 0x20, INNER = 0x100, DATA_VEC_LEN = 0x30;
        int seed1, seed2, counter;
        final int[][] data = new int[OUTER][INNER];

        int rng1() {
            int s1 = seed1;
            int seedP1 = s1 ^ (((s1 << 11) ^ s1) >>> 8);
            int seed = (s1 << 11) ^ seedP1;
            int state = 1664525 * seed + 1013904223, mod;
            if (((13 * seedP1 + 95) & 1) == 0) mod = state >>> 3; else mod = state * 4;
            state ^= mod;
            if ((state & 0x400) != 0) { state ^= state << 21; mod = state >>> 9; }
            else { state ^= state * 4; mod = state >>> 22; }
            state ^= mod;
            if ((state & 0xFFFFF) == 0) state += 256;
            seed1 = state;
            return state;
        }

        int rng2() {
            int seed = seed1;
            int state = 1664525 * seed + 1013904223, mod = (seed & 7) + 1;
            int m3 = Integer.remainderUnsigned(state, 3);
            if (m3 != 0) {
                if (m3 == 1) state ^= state >>> mod; else state = ~state + (state << mod);
            } else state ^= state << mod;
            if (state != 0) { if ((state & 0xFFFF) == 0) state ^= 0x55AA55AA; }
            else state = 0x173BEF;
            seed1 = state;
            return state;
        }

        int rng3() {
            int seed = seed2;
            int state = (1566083941 * seed) ^ (292331520 * seed);
            state ^= (state >>> 17) ^ (32 * (state ^ (state >>> 17)));
            state = 69069 * (state ^ (state ^ (state >>> 11)) & 0x3FFFFFFF);
            if (state != 0) {
                if ((state & 0xFFFF) == 0) state ^= 0x59A6F141;
                if ((state & 0xFFFFF) == 0) state += 256;
            } else state = 1566083941;
            seed2 = state;
            return state;
        }

        void chain(int[] d) {
            for (int i = 0; i < d.length; i++) {
                int rn = rng2();
                int v = rn ^ rng3();
                if ((++counter & 1) == 0) v += rng3();
                int c = counter;
                if (Integer.remainderUnsigned(c, 3) == 0) v ^= rng1() + 3;
                if (Integer.remainderUnsigned(c, 7) == 0) v += rng3() + 1;
                if ((c & 7) == 0) v *= rng1();
                if (Integer.remainderUnsigned(i + seed1, 5) == 0) v ^= rng1();
                if (Integer.remainderUnsigned(c, 9) == 0) v += rng2() + 4;
                if (Integer.remainderUnsigned(c, 0x18) == 0) v += rng2() + 7;
                if (Integer.remainderUnsigned(c, 0x1F) == 0) v += 3 * rng3();
                if (Integer.remainderUnsigned(c, 0x3D) == 0) v += rng3() + 1;
                if (Integer.remainderUnsigned(c, 0xA1) == 0) v += rng2();
                if ((rn & 0xFFFF) == 256) v += 3 * rng3();
                d[i] = v;
            }
        }

        void aLotOfRngStuff(int a2, int a3, int idx, byte[] cryptData) {
            int itrs = 20;
            for (int i = 0; i < itrs; i++) {
                int idx1 = (a2 ^ rng1()) & 0x1F;
                int idx2 = (a3 ^ rng2()) & 0xFF;
                a3 = data[idx1][idx2];
                switch (Integer.remainderUnsigned(a2 + counter, 0x14)) {
                    case 1: chain(data[(a2 + 5) & 0x1F]); break;
                    case 2: a3 ^= rng1(); break;
                    case 5: if ((a2 & 0xFFFFF) == 0) cryptData[idx] ^= (byte) rng3(); break;
                    case 9: case 0xE: { int at = Integer.remainderUnsigned(rng2(), 0x30); cryptData[at] += (byte) a3; break; }
                    case 0xB: cryptData[idx] ^= (byte) rng1(); break;
                    case 0x11: itrs++; break;
                    case 0x13: if ((a2 & 0xFFFF) == 0) cryptData[idx] ^= (byte) rng2(); break;
                    default: break;
                }
                a2 += rng3();
                if (itrs > 50) itrs = 50;
            }
            cryptData[idx] += (byte) a3;
        }

        void runChain(int s1, int s2) {
            seed1 = s1; seed2 = s2; counter = 0;
            for (int[] d : data) chain(d);
        }
    }

    // ------------------------------------------------------------------ AES-128 CTR with WOLF's key expansion

    static final int KEY_EXP_SIZE = 176, ROUND_KEY_SIZE = KEY_EXP_SIZE + 16, PW_SIZE = 15;

    private static final int[] SBOX = {
        0x63, 0x7C, 0x77, 0x7B, 0xF2, 0x6B, 0x6F, 0xC5, 0x30, 0x01, 0x67, 0x2B, 0xFE, 0xD7, 0xAB, 0x76, 0xCA, 0x82, 0xC9, 0x7D, 0xFA, 0x59, 0x47, 0xF0, 0xAD, 0xD4, 0xA2, 0xAF, 0x9C, 0xA4, 0x72, 0xC0,
        0xB7, 0xFD, 0x93, 0x26, 0x36, 0x3F, 0xF7, 0xCC, 0x34, 0xA5, 0xE5, 0xF1, 0x71, 0xD8, 0x31, 0x15, 0x04, 0xC7, 0x23, 0xC3, 0x18, 0x96, 0x05, 0x9A, 0x07, 0x12, 0x80, 0xE2, 0xEB, 0x27, 0xB2, 0x75,
        0x09, 0x83, 0x2C, 0x1A, 0x1B, 0x6E, 0x5A, 0xA0, 0x52, 0x3B, 0xD6, 0xB3, 0x29, 0xE3, 0x2F, 0x84, 0x53, 0xD1, 0x00, 0xED, 0x20, 0xFC, 0xB1, 0x5B, 0x6A, 0xCB, 0xBE, 0x39, 0x4A, 0x4C, 0x58, 0xCF,
        0xD0, 0xEF, 0xAA, 0xFB, 0x43, 0x4D, 0x33, 0x85, 0x45, 0xF9, 0x02, 0x7F, 0x50, 0x3C, 0x9F, 0xA8, 0x51, 0xA3, 0x40, 0x8F, 0x92, 0x9D, 0x38, 0xF5, 0xBC, 0xB6, 0xDA, 0x21, 0x10, 0xFF, 0xF3, 0xD2,
        0xCD, 0x0C, 0x13, 0xEC, 0x5F, 0x97, 0x44, 0x17, 0xC4, 0xA7, 0x7E, 0x3D, 0x64, 0x5D, 0x19, 0x73, 0x60, 0x81, 0x4F, 0xDC, 0x22, 0x2A, 0x90, 0x88, 0x46, 0xEE, 0xB8, 0x14, 0xDE, 0x5E, 0x0B, 0xDB,
        0xE0, 0x32, 0x3A, 0x0A, 0x49, 0x06, 0x24, 0x5C, 0xC2, 0xD3, 0xAC, 0x62, 0x91, 0x95, 0xE4, 0x79, 0xE7, 0xC8, 0x37, 0x6D, 0x8D, 0xD5, 0x4E, 0xA9, 0x6C, 0x56, 0xF4, 0xEA, 0x65, 0x7A, 0xAE, 0x08,
        0xBA, 0x78, 0x25, 0x2E, 0x1C, 0xA6, 0xB4, 0xC6, 0xE8, 0xDD, 0x74, 0x1F, 0x4B, 0xBD, 0x8B, 0x8A, 0x70, 0x3E, 0xB5, 0x66, 0x48, 0x03, 0xF6, 0x0E, 0x61, 0x35, 0x57, 0xB9, 0x86, 0xC1, 0x1D, 0x9E,
        0xE1, 0xF8, 0x98, 0x11, 0x69, 0xD9, 0x8E, 0x94, 0x9B, 0x1E, 0x87, 0xE9, 0xCE, 0x55, 0x28, 0xDF, 0x8C, 0xA1, 0x89, 0x0D, 0xBF, 0xE6, 0x42, 0x68, 0x41, 0x99, 0x2D, 0x0F, 0xB0, 0x54, 0xBB, 0x16};
    private static final int[] RCON = {0x8D, 0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36};

    private static int rotr8(int v, int n) { v &= 0xFF; return ((v >>> n) | (v << (8 - n))) & 0xFF; }

    /** keyExpansion: AES-128 except the four changed tempa steps. */
    static void keyExpansion(byte[] rk, byte[] key) {
        System.arraycopy(key, 0, rk, 0, 16);
        int[] t = new int[4];
        for (int i = 4; i < 44; i++) {
            int k = (i - 1) * 4;
            for (int n = 0; n < 4; n++) t[n] = rk[k + n] & 0xFF;
            if (i % 4 == 0) {
                int u = t[0]; t[0] = t[1]; t[1] = t[2]; t[2] = t[3]; t[3] = u;
                t[0] = SBOX[t[0]] ^ RCON[i / 4];
                t[1] = SBOX[t[1]] >> 4;
                t[2] = ~SBOX[t[2]] & 0xFF;
                t[3] = rotr8(SBOX[t[3]], 7);
            }
            int j = i * 4;
            k = (i - 4) * 4;
            for (int n = 0; n < 4; n++) rk[j + n] = (byte) (rk[k + n] ^ t[n]);
        }
    }

    /** initAES128: round key and IV (in roundKey[176..191]) from the archive password and the pro key. */
    static byte[] initAes128(byte[] pwd, byte[] proKey, int v) {
        int[] pk = new int[4];
        if (proKey != null) for (int i = 0; i < 4; i++) pk[i] = proKey[i] & 0xFF;
        int[] p = new int[PW_SIZE];
        for (int i = 0; i < PW_SIZE; i++) p[i] = pwd[i] & 0xFF;
        int[] key = new int[16], iv = new int[16];
        if (isV35(v)) {
            for (int i = 0; i < PW_SIZE; i++) {
                int e = pk[i % 4];
                int idxKey = ((i * (e % 5 + 7)) ^ (3 * p[i])) % PW_SIZE;
                int idxIv = ((i * ((pk[(i + 1) % 4] % 7) + 0xB)) ^ (5 * p[(i + 3) % 15])) % PW_SIZE;
                key[i] ^= (((i ^ e) + (p[idxKey] << (i % 3))) % 0xFB) & 0xFF;
                iv[i] ^= (((p[idxIv] >> (i % 2)) + ((i * i) ^ pk[(i + 2) % 4])) % 0xF6) & 0xFF;
                key[15] ^= ((7 * (p[i] + ((i + 1) ^ e))) % 0xFD) & 0xFF;
                iv[15] ^= ((11 * ((p[i] - ((i * 2) ^ pk[(i + 2) % 4])) & 0xFFFF)) % 0x100) & 0xFF;
            }
        } else if (v == 0x3F2) {
            for (int i = 0; i < PW_SIZE; i++) {
                key[i] ^= ((p[(i * 7) % 15] + pk[i & 3]) * i * i) & 0xFF;
                iv[i] ^= ((p[(i * 11) % 15] + pk[(i + 2) % 4]) - i * i) & 0xFF;
                key[15] ^= ((i * 3) + p[i] + pk[i & 3]) & 0xFF;
                iv[15] ^= ((i * 5) + p[i] + pk[(i + 2) % 4]) & 0xFF;
            }
        } else {
            for (int i = 0; i < PW_SIZE; i++) {
                key[i] ^= (p[(i * 7) % 15] + i * i) & 0xFF;
                iv[i] ^= (p[(i * 11) % 15] - i * i) & 0xFF;
                key[15] ^= (p[i] + i * 3) & 0xFF;
                iv[15] ^= (p[i] + i * 5) & 0xFF;
            }
        }
        key[0] ^= pk[0]; iv[10] ^= pk[0];
        key[4] ^= pk[1]; iv[1] ^= pk[1];
        key[8] ^= pk[2]; iv[4] ^= pk[2];
        key[12] ^= pk[3]; iv[7] ^= pk[3];
        byte[] k = new byte[16], rk = new byte[ROUND_KEY_SIZE];
        for (int i = 0; i < 16; i++) { k[i] = (byte) key[i]; rk[KEY_EXP_SIZE + i] = (byte) iv[i]; }
        keyExpansion(rk, k);
        return rk;
    }

    private static int xtime(int x) { return ((x << 1) ^ (((x >> 7) & 1) * 0x1b)) & 0xFF; }

    private static void cipher(int[] s, byte[] rk) {
        addRoundKey(s, 0, rk);
        for (int round = 1; round < 10; round++) { subShift(s); mix(s); addRoundKey(s, round, rk); }
        subShift(s);
        addRoundKey(s, 10, rk);
    }

    private static void addRoundKey(int[] s, int round, byte[] rk) { for (int i = 0; i < 16; i++) s[i] ^= rk[round * 16 + i] & 0xFF; }

    private static void subShift(int[] s) {
        for (int i = 0; i < 16; i++) s[i] = SBOX[s[i]];
        int t = s[1]; s[1] = s[5]; s[5] = s[9]; s[9] = s[13]; s[13] = t;
        t = s[2]; s[2] = s[10]; s[10] = t;
        t = s[6]; s[6] = s[14]; s[14] = t;
        t = s[3]; s[3] = s[15]; s[15] = s[11]; s[11] = s[7]; s[7] = t;
    }

    private static void mix(int[] s) {
        for (int c = 0; c < 16; c += 4) {
            int t = s[c], tmp = s[c + 1] ^ s[c] ^ s[c + 2] ^ s[c + 3];
            s[c] ^= tmp ^ xtime(s[c + 1] ^ s[c]);
            s[c + 1] ^= tmp ^ xtime(s[c + 2] ^ s[c + 1]);
            s[c + 2] ^= tmp ^ xtime(s[c + 2] ^ s[c + 3]);
            s[c + 3] ^= tmp ^ xtime(s[c + 3] ^ t);
        }
    }

    /** aesCtrXCrypt: XORs `size` bytes; the IV in rk[176..191] advances (big-endian) once per block used. */
    static void aesCtrXCrypt(byte[] data, int offset, byte[] rk, int size) {
        int[] state = new int[16];
        int bi = 16;
        for (int i = 0; i < size; i++, bi++) {
            if (bi == 16) {
                for (int n = 0; n < 16; n++) state[n] = rk[KEY_EXP_SIZE + n] & 0xFF;
                cipher(state, rk);
                for (int b = 15; b >= 0; b--) {
                    if ((rk[KEY_EXP_SIZE + b] & 0xFF) == 0xFF) { rk[KEY_EXP_SIZE + b] = 0; continue; }
                    rk[KEY_EXP_SIZE + b]++;
                    break;
                }
                bi = 0;
            }
            data[offset + i] ^= (byte) state[bi];
        }
    }

    // ------------------------------------------------------------------ WOLF XOR stream

    /**
     * initWolfCrypt: the 768-byte key table. other=false gives the key every read is XORed with; other=true the key of
     * the whole-file pass, mixed with a salt made from the key string. For V35 the table is returned already folded
     * (wolfCrypt's moddedKey in the first 512 bytes, zeros after), so {@link #xor} serves both layouts.
     */
    static byte[] initWolfCrypt(int v, byte[] pw, byte[] key2, boolean other, byte[] keyString) {
        int[] fac = new int[3];
        int s0 = pw[2] & 0xFF, s1 = pw[5] & 0xFF, s2 = pw[12] & 0xFF, s3 = 0;
        if (!other) {
            int len = (pw[11] & 0xFF) / 3;
            for (int i = 0; i < len; i++) s3 = (i ^ rotr8(s3 ^ (pw[i % 15] & 0xFF), 3)) & 0xFF;
        } else {
            int len = (pw[8] & 0xFF) / 4;
            for (int i = 0; i < len; i++) s3 = (i ^ rotr8(s3 ^ (pw[i % 15] & 0xFF), 2)) & 0xFF;
        }
        MsvcRand r = new MsvcRand(s0 * s1 + s2 + s3);
        fac[s3 % 3] = r.next() % 256;
        if (!other && isV35(v)) fac[1] = r.next() % 0xFB;
        int[] k = new int[768];
        for (int i = 0; i < 256; i++) {
            int rn = r.next() & 0xFFFF;
            k[i] = (fac[0] ^ (r.next() & 0xFF)) & 0xFF;
            k[i + 256] = (fac[1] ^ (rn >> 8)) & 0xFF;
            k[i + 512] = (fac[2] ^ rn) & 0xFF;
        }
        if (key2 != null) {
            for (int j = 0; j < 128; j++) {
                int rn = r.next() & 0xFFFF;
                k[j] = (k[j] ^ s3 ^ (key2[2] & 0xFF) ^ (rn >> 8)) & 0xFF;
                k[j + 256] = (k[j + 256] ^ s3 ^ (key2[0] & 0xFF) ^ rn) & 0xFF;
            }
        }
        if (other) {
            int[] salt = new int[128];
            byte[] str = v == 0x15E ? "958".getBytes(java.nio.charset.StandardCharsets.US_ASCII) : keyString;
            int len = 0;
            while (len < str.length && str[len] != 0) len++;
            if (len > 0) for (int i = 0; i < 128; i++) salt[i] = (i / len + str[i % len]) & 0xFF;
            int modFactor = 7;
            if (isV35(v)) { s3 = (s3 + 0x22) & 0xFF; modFactor = 16; }
            for (int i = 0; i < 3; i++) {
                int t = s3;
                for (int j = 0; j < 256; j++) {
                    boolean skip = false;
                    int curS = salt[j & 0x7F], curS2 = salt[(j + i) % 0x80], curK = k[i * 256 + j];
                    int sXk = curS ^ curK;
                    int round = ((curS2 | (curS << 8)) % modFactor) & 0xFF;
                    int newK = sXk;
                    switch (round) {
                        case 1: if (curS2 % 0xB == 0) newK = curK; break;
                        case 2: if (curS % 0x1D == 0) newK = ~sXk & 0xFF; break;
                        case 3: if ((round + j) % 0x25 == 0) newK = curS2 ^ sXk; break;
                        case 4: if ((curS + curS2) % 97 == 0) newK = (curS + sXk) & 0xFF; break;
                        case 5: if ((j * round) % 0x7B == 0) newK = (sXk ^ t) & 0xFF; break;
                        case 6: if (curS == 0xFF && curS2 == 0) { newK = 0; skip = true; } break;
                        case 7:
                            if (v < 0x154 || (v > 0x3E8 && v < 0x3FC)) break;
                            if ((round + j) % 0x33 == 0 || v >= 0x3FC) newK ^= curS;
                            break;
                        case 8:
                            if (v < 0x154 || (v > 0x3E8 && v < 0x3FC)) break;
                            if (curS % 0x1D == 0 || v >= 0x3FC) newK ^= curS;
                            break;
                        default: break;
                    }
                    if ((j + i) % (curS % 5 + 1) == 0) newK ^= t;
                    else if (skip) newK = ~sXk;
                    k[i * 256 + j] = newK & 0xFF;
                    t += i;
                }
            }
        }
        byte[] out = new byte[768];
        if (isV35(v)) for (int i = 0; i < 512; i++) out[i] = (byte) (k[i % 256] ^ (7 * i));
        else for (int i = 0; i < 768; i++) out[i] = (byte) k[i];
        return out;
    }

    /** wolfCrypt from absolute stream position `position` (V35 tables come folded, see initWolfCrypt). */
    static void xor(byte[] key, byte[] data, int offset, int length, long position) {
        for (int i = 0; i < length; i++) {
            long p = position + i;
            data[offset + i] ^= (byte) (key[(int) (p & 255)] ^ key[256 + (int) ((p >> 8) & 255)] ^ key[512 + (int) ((p >> 16) & 255)]);
        }
    }

    /**
     * cryptAddresses: decrypts the DARC_HEAD address fields (bytes 8-39) in place with the archive password
     * (head[49..63]).
     */
    static void cryptAddresses(byte[] head, int v) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int pw3 = head[49 + 3] & 0xFF, pw9 = head[49 + 9] & 0xFF, pw10 = head[49 + 10] & 0xFF;
        if (isV35(v)) {
            MsvcRand r = new MsvcRand(0xC + pw9 * pw10 + pw3);
            int at = 8;
            for (int i = 0; i < 2; i++) {
                for (int j = 3; j >= 0; j--) b.putShort(at + 2 * j, (short) (b.getShort(at + 2 * j) ^ r.next()));
                at += 8;
            }
            long r0 = (long) r.next() << 17, r1 = (long) r.next() << 31;
            int v0 = (int) ((r0 & 0xFFFFFFFFL) | (r1 & 0xFFFFFFFFL) | r.next());
            int v1 = (int) ((r0 >>> 32) | (r1 >>> 32));
            b.putInt(at, b.getInt(at) ^ v0);
            b.putInt(at + 4, b.getInt(at + 4) ^ v1);
            at += 8;
            for (int i = 3; i >= 0; i--) b.putShort(at + 2 * i, (short) (b.getShort(at + 2 * i) ^ r.next()));
        } else {
            MsvcRand r = new MsvcRand((head[49] & 0xFF) + (head[49 + 7] & 0xFF) * (head[49 + 12] & 0xFF));
            int at = 8;
            for (int i = 0; i < 4; i++) {
                for (int j = 3; j >= 0; j--) b.putShort(at + 2 * j, (short) (b.getShort(at + 2 * j) ^ r.next()));
                at += 8;
            }
        }
    }

    // ------------------------------------------------------------------ decoded archive view

    /**
     * The new-crypt branch of DXArchive::DecodeArchive as a lazy view of the archive: header addresses decrypted,
     * the whole-file XOR pass over [64, size - 64), AES-CTR over the first body bytes and over the tables (name table
     * to end). `readKey` is the key every later read is XORed with (KeyConv).
     */
    static final class Decoded implements WolfArchive.Src {
        final WolfArchive.Src raw;
        final byte[] head, readKey, fileKey, bodyStream, tableStream;
        final long size, tableStart;

        Decoded(WolfArchive.Src raw, byte[] head, byte[] keyString, int v) throws java.io.IOException {
            this.raw = raw;
            this.size = raw.length();
            this.head = head.clone();
            byte[] pwd = java.util.Arrays.copyOfRange(head, 49, 64);
            cryptAddresses(this.head, v);
            tableStart = java.nio.ByteBuffer.wrap(this.head).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(16);
            if (tableStart < 64 || tableStart > size || size - tableStart > Integer.MAX_VALUE - 16)
                throw new java.io.IOException(AppLanguage.tr("tablas cifradas fuera del archivo", "encrypted tables outside the file"));
            fileKey = initWolfCrypt(v, pwd, null, true, keyString);
            int ksLen = Math.min(strlen(keyString), 63);
            byte[] key2 = null;
            if (v >= 1010) {
                if (keyString.length < ksLen + 5) throw new WolfArchive.UnsupportedArchive(AppLanguage.tr("Clave Pro sin bytes finales", "Pro key without its final bytes"));
                key2 = java.util.Arrays.copyOfRange(keyString, ksLen + 1, ksLen + 5);
            }
            byte[] rk = initAes128(pwd, key2, v);
            if (size - 64 < 0x400) throw new java.io.IOException(AppLanguage.tr("archivo cifrado demasiado corto", "encrypted archive too short"));
            long bodySize = 0x400;
            if (isV35(v)) {
                int seed = v >= 1020 ? (key2[0] & 0xFF) * (key2[1] & 0xFF) + (pwd[2] & 0xFF) * (pwd[4] & 0xFF) + (pwd[11] & 0xFF)
                                     : (pwd[2] & 0xFF) * (pwd[4] & 0xFF) + (pwd[12] & 0xFF);
                XorShift x = new XorShift(seed == 0 ? 1 : seed);
                x.next(); // xorshift32(seed) seeds and advances
                if (size >= Integer.remainderUnsigned(x.next(), 500) + 800) x.next();
                bodySize = size - 64;
                if (Long.compareUnsigned(bodySize, Integer.remainderUnsigned(x.next(), 500) + 800) >= 0)
                    bodySize = Integer.remainderUnsigned(x.next(), 500) + 800;
            }
            bodyStream = new byte[(int) bodySize];
            aesCtrXCrypt(bodyStream, 0, rk, bodyStream.length);
            tableStream = new byte[(int) (size - tableStart)];
            aesCtrXCrypt(tableStream, 0, rk, tableStream.length);
            readKey = initWolfCrypt(v, pwd, key2, false, null);
        }

        public long length() { return size; }

        public void read(long position, byte[] into, int offset, int length) throws java.io.IOException {
            raw.read(position, into, offset, length);
            long end = position + length;
            for (long p = Math.max(position, 0); p < Math.min(end, 64); p++) into[offset + (int) (p - position)] = head[(int) p];
            long a = Math.max(position, 64), b = Math.min(end, size - 64);
            if (a < b) xor(fileKey, into, offset + (int) (a - position), (int) (b - a), a);
            a = Math.max(position, 64); b = Math.min(end, 64 + bodyStream.length);
            for (long p = a; p < b; p++) into[offset + (int) (p - position)] ^= bodyStream[(int) (p - 64)];
            a = Math.max(position, tableStart); b = end;
            for (long p = a; p < b; p++) into[offset + (int) (p - position)] ^= tableStream[(int) (p - tableStart)];
        }
    }

    // ------------------------------------------------------------------ WOLF Pro 3.5 data protection (BasicData)

    /** WolfDataDecrypt v3_5 PRO_MAGIC: per file type, static salt and the header that replaces the 143 protected bytes. */
    private static final Object[][] PRO_MAGIC = {
        {"game.dat", "basicD1", new int[]{0x00, 0x57, 0x00, 0x00, 0x4F, 0x4C, 0x00, 0x46, 0x4D, 0x55}, new int[]{0, 8, 6}},
        {"commonevent.dat", "Commo2", new int[]{0x00, 0x57, 0x00, 0x00, 0x4F, 0x4C, 0x55, 0x46, 0x43, 0x00}, new int[]{0, 3, 9}},
        {"database.dat", "DBase4", new int[]{0x00, 0x57, 0x00, 0x00, 0x4F, 0x4C, 0x55, 0x46, 0x4D, 0x00}, new int[]{0, 3, 9}},
        {"cdatabase.dat", "DBase4", new int[]{0x00, 0x57, 0x00, 0x00, 0x4F, 0x4C, 0x55, 0x46, 0x4D, 0x00}, new int[]{0, 3, 9}},
        {"sysdatabase.dat", "DBase4", new int[]{0x00, 0x57, 0x00, 0x00, 0x4F, 0x4C, 0x55, 0x46, 0x4D, 0x00}, new int[]{0, 3, 9}},
        {"tilesetdata.dat", "TilesetA", new int[]{0x00, 0x57, 0x00, 0x00, 0x4F, 0x4C, 0x55, 0x46, 0x4D, 0x00}, new int[]{0, 3, 9}},
    };
    private static final int PRO_SPECIAL_SIZE = 143; // 15-byte header + 128-byte hash

    /** WOLF Pro 3.5 protected data file: byte 1 is 0x50 and byte 5 at least 0x57. */
    static boolean isProtectedData(byte[] d) { return d.length >= PRO_SPECIAL_SIZE && (d[1] & 0xFF) == 0x50 && (d[5] & 0xFF) >= 0x57; }

    /**
     * wolf::unprotect::v3_5 for one BasicData file (decryptData + gameDatUpdateSize). Files of other names or without
     * the protection are returned unchanged. Not ported: FixPro35*Descriptions (drops control characters from common
     * event and database type descriptions).
     */
    static byte[] unprotectData(String fileName, byte[] in) {
        Object[] magic = null;
        for (Object[] m : PRO_MAGIC) if (fileName.equalsIgnoreCase((String) m[0])) magic = m;
        if (magic == null || !isProtectedData(in)) return in;
        byte[] d = in.clone();
        int[] idx = (int[]) magic[3];
        XorShift x = new XorShift((0xB << 24) | ((d[idx[0]] & 0xFF) << 16) | ((d[idx[1]] & 0xFF) << 8) | (d[idx[2]] & 0xFF));
        int rn = x.next();
        for (int i = 0xA; i < d.length; i++) {
            int v1 = (((rn << 0xF) ^ rn) >> 0x15) ^ (rn << 0xF) ^ rn;
            rn = (v1 << 9) ^ v1;
            d[i] ^= (byte) (rn % 0xF9);
        }
        MsvcRand r = new MsvcRand(d[12] & 0xFF);
        long aesSize = d.length - 20;
        if (aesSize >= r.next() % 126 + 200) {
            int newSize = r.next() % 126 + 200;
            if (aesSize > newSize) aesSize = newSize;
        }
        int d0 = d[7] & 0xFF, d1 = d[11] & 0xFF, d2 = d[13] & 0xFF;
        int[] dyn = {((d0 + 2 * d1) % 0xF6) & 0xFF, (d2 ^ (d[14] & 0xFF)) & 0xFF, (d0 ^ (d[12] & 0xFF)) & 0xFF, (d0 + d2 - d1) & 0xFF};
        byte[] salt = ((String) magic[1]).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] pwd = new byte[4 + salt.length];
        for (int i = 0; i < 4; i++) pwd[i] = (byte) (dyn[i] != 0 ? dyn[i] : 1);
        System.arraycopy(salt, 0, pwd, 4, salt.length);
        byte[] hex = sha512Hex(pwd).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] rk = new byte[ROUND_KEY_SIZE];
        keyExpansion(rk, java.util.Arrays.copyOfRange(hex, 12, 28));
        System.arraycopy(hex, 73, rk, KEY_EXP_SIZE, 16);
        aesCtrXCrypt(d, 20, rk, (int) aesSize);
        int[] head = (int[]) magic[2];
        byte[] out = new byte[d.length - PRO_SPECIAL_SIZE + head.length];
        for (int i = 0; i < head.length; i++) out[i] = (byte) head[i];
        System.arraycopy(d, PRO_SPECIAL_SIZE, out, head.length, d.length - PRO_SPECIAL_SIZE);
        if (fileName.equalsIgnoreCase("game.dat")) gameDatUpdateSize(out, in.length);
        return out;
    }

    /** gameDatUpdateSize: the u32 that held the protected file size - 1 now holds the new size - 1. */
    private static void gameDatUpdateSize(byte[] b, int oldSize) {
        java.nio.ByteBuffer g = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        try {
            int at = 10;
            at += g.getInt(at) + 4; // bytes
            at += 4;
            for (int i = 0; i < 4; i++) at += g.getInt(at) + 4; // title, number, decrypt key, font
            while (g.getInt(at) != oldSize - 1) at += g.getInt(at) + 4;
            g.putInt(at, b.length - 1);
        } catch (RuntimeException ignored) { // malformed: leave as decrypted
        }
    }

    /** unprotectProject: a DataBase .project whose .dat was protected is XORed with rand() after srand(0). */
    static byte[] unprotectProject(byte[] in) {
        byte[] d = in.clone();
        MsvcRand r = new MsvcRand(0);
        for (int i = 0; i < d.length; i++) d[i] ^= (byte) r.next();
        return d;
    }

    private static final long[] SHA_H = {0x123456789ABCDEF0L, 0xFEDCBA9876543210L, 0x0F1E2D3C4B5A6978L, 0x89ABCDEF01234567L,
        0x13579BDF02468ACEL, 0xF0E1D2C3B4A59687L, 0x5A6B7C8D9E0F1A2BL, 0x1A2B3C4D5E6F7890L};
    private static final long[] SHA_K = {
        0x428a2f98d728ae22L, 0x7137449123ef65cdL, 0xb5c0fbcfec4d3b2fL, 0xe9b5dba58189dbbcL, 0x3956c25bf348b538L, 0x59f111f1b605d019L, 0x923f82a4af194f9bL, 0xab1c5ed5da6d8118L,
        0xd807aa98a3030242L, 0x12835b0145706fbeL, 0x243185be4ee4b28cL, 0x550c7dc3d5ffb4e2L, 0x72be5d74f27b896fL, 0x80deb1fe3b1696b1L, 0x9bdc06a725c71235L, 0xc19bf174cf692694L,
        0xe49b69c19ef14ad2L, 0xefbe4786384f25e3L, 0x0fc19dc68b8cd5b5L, 0x240ca1cc77ac9c65L, 0x2de92c6f592b0275L, 0x4a7484aa6ea6e483L, 0x5cb0a9dcbd41fbd4L, 0x76f988da831153b5L,
        0x983e5152ee66dfabL, 0xa831c66d2db43210L, 0xb00327c898fb213fL, 0xbf597fc7beef0ee4L, 0xc6e00bf33da88fc2L, 0xd5a79147930aa725L, 0x06ca6351e003826fL, 0x142929670a0e6e70L,
        0x27b70a8546d22ffcL, 0x2e1b21385c26c926L, 0x4d2c6dfc5ac42aedL, 0x53380d139d95b3dfL, 0x650a73548baf63deL, 0x766a0abb3c77b2a8L, 0x81c2c92e47edaee6L, 0x92722c851482353bL,
        0xa2bfe8a14cf10364L, 0xa81a664bbc423001L, 0xc24b8b70d0f89791L, 0xc76c51a30654be30L, 0xd192e819d6ef5218L, 0xd69906245565a910L, 0xf40e35855771202aL, 0x106aa07032bbd1b8L,
        0x19a4c116b8d2d0c8L, 0x1e376c085141ab53L, 0x2748774cdf8eeb99L, 0x34b0bcb5e19b48a8L, 0x391c0cb3c5c95a63L, 0x4ed8aa4ae3418acbL, 0x5b9cca4f7763e373L, 0x682e6ff3d6b2b8a3L,
        0x748f82ee5defb2fcL, 0x78a5636f43172f60L, 0x84c87814a1f0ab72L, 0x8cc702081a6439ecL, 0x90befffa23631e28L, 0xa4506cebde82bde9L, 0xbef9a3f7b2c67915L, 0xc67178f2e372532bL,
        0xca273eceea26619cL, 0xd186b8c721c0c207L, 0xeada7dd6cde0eb1eL, 0xf57d4f7fee6ed178L, 0x06f067aa72176fbaL, 0x0a637dc5a2c898a6L, 0x113f9804bef90daeL, 0x1b710b35131c471bL,
        0x28db77f523047d84L, 0x32caab7b40c72493L, 0x3c9ebe0a15c9bebcL, 0x431d67c49c100d4cL, 0x4cc5d4becb3e42b6L, 0x597f299cfc657e2aL, 0x5fcb6fab3ad6faecL, 0x6c44198c4a475817L};

    /** WolfSha512: SHA-512 with WOLF's initial values, an extra (e >> 3) XOR in temp1 and h += s ^ 0x123456789ABCDEF0. */
    static String sha512Hex(byte[] pwd) {
        long len = pwd.length, l = len * 8;
        long nBuffer = Long.divideUnsigned(Long.remainderUnsigned(895 - l, 1024) + l + 129, 1024);
        long[] in = new long[(int) nBuffer * 16];
        int index = 0;
        for (int i = 0; i < in.length; i++) {
            long chunk = 0;
            for (int j = 0; j < 8; j++) {
                chunk <<= 8;
                if (index < len) chunk |= pwd[index] & 0xFF;
                else if (index == len) chunk |= 0x80;
                index++;
            }
            in[i] = chunk;
        }
        in[in.length - 2] = 0;
        in[in.length - 1] = l;
        long[] h = SHA_H.clone(), w = new long[80], s = new long[8];
        for (int blk = 0; blk < nBuffer; blk++) {
            System.arraycopy(in, blk * 16, w, 0, 16);
            for (int j = 16; j < 80; j++) {
                long x = w[j - 15], y = w[j - 2];
                long sig0 = Long.rotateRight(x, 1) ^ Long.rotateRight(x, 8) ^ (x >>> 7);
                long sig1 = Long.rotateRight(y, 19) ^ Long.rotateRight(y, 61) ^ (y >>> 6);
                w[j] = w[j - 16] + sig0 + w[j - 7] + sig1;
            }
            System.arraycopy(h, 0, s, 0, 8);
            for (int j = 0; j < 80; j++) {
                long e = s[4];
                long bigSig1 = Long.rotateRight(e, 14) ^ Long.rotateRight(e, 18) ^ Long.rotateRight(e, 41);
                long ch = (e & s[5]) ^ (~e & s[6]);
                long t1 = s[7] + bigSig1 + ((e >>> 3) ^ ch) + SHA_K[j] + w[j];
                long a = s[0];
                long bigSig0 = Long.rotateRight(a, 28) ^ Long.rotateRight(a, 34) ^ Long.rotateRight(a, 39);
                long maj = (a & s[1]) ^ (a & s[2]) ^ (s[1] & s[2]);
                long t2 = bigSig0 + maj;
                s[7] = s[6]; s[6] = s[5]; s[5] = s[4]; s[4] = s[3] + t1; s[3] = s[2]; s[2] = s[1]; s[1] = s[0]; s[0] = t1 + t2;
            }
            for (int i = 0; i < 8; i++) h[i] += s[i] ^ 0x123456789ABCDEF0L;
        }
        StringBuilder b = new StringBuilder();
        for (long v : h) b.append(String.format("%016x", v));
        return b.toString();
    }

    /** xorshift32 (its state is a static in UberWolf; one generator per archive here). */
    private static final class XorShift {
        int state;
        XorShift(int seed) { state = seed; }
        int next() { state ^= state << 11; state ^= state >>> 19; state ^= state << 7; return state; }
    }

    private static int strlen(byte[] s) { int n = 0; while (n < s.length && s[n] != 0) n++; return n; }
}
