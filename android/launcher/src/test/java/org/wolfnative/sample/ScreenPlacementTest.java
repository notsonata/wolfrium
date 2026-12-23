package org.wolfnative.sample;

import static org.junit.Assert.*;

import org.junit.Test;

public class ScreenPlacementTest {
    private static final String[] MODES = {"fit", "integer", "stretch", "fill", "4:3", "16:9"};
    private static final String[] POSITIONS = {"left", "center", "right"};
    /** View sizes: wide, narrow (taller than the game), exact multiple, smaller than the game. */
    private static final int[][] VIEWS = {{2400, 1080}, {1000, 2000}, {1280, 960}, {200, 150}};
    private static final int[][] GAMES = {{320, 240}, {640, 480}, {1280, 720}};

    private static ScreenPlacement of(String mode, String position, int w, int h) {
        return ScreenPlacement.of(mode, position, w, h, 320, 240);
    }

    private static void assertPlaced(ScreenPlacement p, float scale, float scaleY, float x, float y) {
        assertEquals(scale, p.scale, 0.001f);
        assertEquals(scaleY, p.scaleY, 0.001f);
        assertEquals(x, p.offsetX, 0.001f);
        assertEquals(y, p.offsetY, 0.001f);
    }

    @Test public void centredModesInAWideView() {
        assertPlaced(of("fit", "center", 2400, 1080), 4.5f, 4.5f, 480, 0);
        assertPlaced(of("integer", "center", 2400, 1080), 4, 4, 560, 60);
        assertPlaced(of("stretch", "center", 2400, 1080), 7.5f, 4.5f, 0, 0);
        assertPlaced(of("fill", "center", 2400, 1080), 7.5f, 7.5f, 0, -360);
        assertPlaced(of("4:3", "center", 2400, 1080), 4.5f, 4.5f, 480, 0);
        assertPlaced(of("16:9", "center", 2400, 1080), 6, 4.5f, 240, 0);
    }

    @Test public void modesInANarrowView() {
        assertPlaced(of("fit", "center", 1000, 2000), 3.125f, 3.125f, 0, 625);
        assertPlaced(of("integer", "center", 1000, 2000), 3, 3, 20, 640);
        assertPlaced(of("fill", "center", 1000, 2000), 25f / 3, 25f / 3, -(8000f / 3 - 1000) / 2, 0);
        assertPlaced(of("4:3", "center", 1000, 2000), 3.125f, 3.125f, 0, 625);
        assertPlaced(of("16:9", "center", 1000, 2000), 3.125f, 2.34375f, 0, 718.75f);
    }

    @Test public void positionMovesOnlyWhenThereIsRoom() {
        assertEquals(0, of("fit", "left", 2400, 1080).offsetX, 0);
        assertEquals(960, of("fit", "right", 2400, 1080).offsetX, 0.001f);
        assertEquals(480, of("16:9", "right", 2400, 1080).offsetX, 0.001f);
        for (String position : POSITIONS) {
            assertEquals(0, of("stretch", position, 2400, 1080).offsetX, 0.001f);
            assertEquals(0, of("fill", position, 2400, 1080).offsetX, 0.001f);
            assertEquals(-(8000f / 3 - 1000) / 2, of("fill", position, 1000, 2000).offsetX, 0.001f);
            assertEquals(0, of("fit", position, 1000, 2000).offsetX, 0.001f);
        }
    }

    /** The default placement is exactly what the player computed before these settings. */
    @Test public void fitCentredIsUnchanged() {
        for (int[] v : VIEWS) for (int[] g : GAMES) {
            ScreenPlacement p = ScreenPlacement.of("fit", "center", v[0], v[1], g[0], g[1]);
            float scale = Math.min(v[0] / (float) g[0], v[1] / (float) g[1]);
            assertEquals(scale, p.scale, 0);
            assertEquals(scale, p.scaleY, 0);
            assertEquals((v[0] - g[0] * scale) / 2, p.offsetX, 0);
            assertEquals((v[1] - g[1] * scale) / 2, p.offsetY, 0);
            assertFalse(p.cropped());
        }
    }

    @Test public void toGameInvertsThePlacement() {
        for (String mode : MODES) for (String position : POSITIONS) for (int[] v : VIEWS) for (int[] g : GAMES) {
            ScreenPlacement p = ScreenPlacement.of(mode, position, v[0], v[1], g[0], g[1]);
            String where = mode + " " + position + " " + v[0] + "x" + v[1] + " " + g[0] + "x" + g[1];
            for (int i = 0; i <= 8; i++) for (int j = 0; j <= 8; j++) {
                float gx = g[0] * (0.001f + i * 0.12475f), gy = g[1] * (0.001f + j * 0.12475f);
                float x = p.offsetX + gx * p.scale, y = p.offsetY + gy * p.scaleY;
                float[] back = p.toGame(x, y);
                if (x < 0 || y < 0 || x > v[0] || y > v[1]) assertNull(where, back); // cropped away
                else {
                    assertNotNull(where, back);
                    assertEquals(where, gx, back[0], 0.01f);
                    assertEquals(where, gy, back[1], 0.01f);
                }
            }
            // Just outside each edge of the visible picture.
            int[] r = p.crop();
            float midX = r[0] + r[2] / 2f, midY = r[1] + r[3] / 2f;
            float left = Math.max(0, p.offsetX), right = Math.min(v[0], p.offsetX + g[0] * p.scale);
            float top = Math.max(0, p.offsetY), bottom = Math.min(v[1], p.offsetY + g[1] * p.scaleY);
            assertNull(where, p.toGame(left - 0.5f, midY));
            assertNull(where, p.toGame(right + 0.5f, midY));
            assertNull(where, p.toGame(midX, top - 0.5f));
            assertNull(where, p.toGame(midX, bottom + 0.5f));
        }
    }

    @Test public void cropIsTheVisiblePicture() {
        assertArrayEquals(new int[]{480, 0, 1440, 1080}, of("fit", "center", 2400, 1080).crop());
        assertArrayEquals(new int[]{0, 0, 1440, 1080}, of("fit", "left", 2400, 1080).crop());
        assertArrayEquals(new int[]{960, 0, 1440, 1080}, of("fit", "right", 2400, 1080).crop());
        assertArrayEquals(new int[]{0, 0, 2400, 1080}, of("fill", "center", 2400, 1080).crop());
        assertArrayEquals(new int[]{0, 0, 1000, 2000}, of("fill", "right", 1000, 2000).crop());
        assertArrayEquals(new int[]{240, 0, 1920, 1080}, of("16:9", "center", 2400, 1080).crop());
        for (String mode : MODES) for (String position : POSITIONS) for (int[] v : VIEWS) {
            int[] r = of(mode, position, v[0], v[1]).crop();
            assertTrue(r[0] >= 0 && r[1] >= 0 && r[2] > 0 && r[3] > 0 && r[0] + r[2] <= v[0] && r[1] + r[3] <= v[1]);
        }
        assertTrue(of("fill", "center", 2400, 1080).cropped());
        assertFalse(of("stretch", "center", 2400, 1080).cropped());
    }

    @Test public void scanlinesNeverRepeatUnderTwoViewPixels() {
        assertEquals(1, ScreenPlacement.scanlineRows(4.5f));
        assertEquals(1, ScreenPlacement.scanlineRows(2));
        assertEquals(2, ScreenPlacement.scanlineRows(1.125f));
        assertEquals(4, ScreenPlacement.scanlineRows(0.625f));
    }
}
