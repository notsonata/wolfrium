package org.wolfnative.sample;

import android.graphics.*;

/**
 * The player's screen effects, applied to the finished frame on screen only (captures, and so screenshots and
 * transitions, do not carry them): one colour matrix, scanlines and an FPS counter. With the default settings nothing
 * is drawn here.
 */
final class ScreenEffects {
    private Paint color, lines, text;
    private final Matrix matrix = new Matrix();
    private final RectF visible = new RectF();
    private String scanlines = "off";
    private boolean fps;
    private long since;
    private int frames, rate;
    private int layer;

    void configure(GameSettings settings) {
        float[] m = GameSettings.colorMatrix(settings.number(GameSettings.BRIGHTNESS), settings.number(GameSettings.CONTRAST),
                settings.number(GameSettings.SATURATION));
        color = null;
        if (m != null) { color = new Paint(); color.setColorFilter(new ColorMatrixColorFilter(m)); }
        scanlines = settings.text(GameSettings.SCANLINES);
        lines = null;
        if (!"off".equals(scanlines)) {
            // Two texels per period: clear, then dark.
            Bitmap tile = Bitmap.createBitmap(1, 2, Bitmap.Config.ARGB_8888);
            tile.setPixel(0, 1, Color.argb("strong".equals(scanlines) ? 110 : 50, 0, 0, 0));
            lines = new Paint();
            lines.setShader(new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            lines.setFilterBitmap(false);
        }
        fps = settings.on(GameSettings.FPS);
        since = 0; frames = rate = 0;
    }

    private void visible(ScreenPlacement place) {
        visible.set(Math.max(0, place.offsetX), Math.max(0, place.offsetY),
                Math.min(place.viewWidth, place.offsetX + place.gameWidth * place.scale),
                Math.min(place.viewHeight, place.offsetY + place.gameHeight * place.scaleY));
    }

    /** Before the game is drawn: the layer that the colour matrix is applied to. */
    void begin(Canvas c, ScreenPlacement place) {
        layer = -1;
        if (color == null || place == null) return;
        visible(place);
        c.drawColor(Color.BLACK); // the bars outside the layer
        layer = c.saveLayer(visible, color);
    }

    /** After the game is drawn, under the touch controls. */
    void end(Canvas c, ScreenPlacement place) {
        if (layer != -1) { c.restoreToCount(layer); layer = -1; }
        if (lines == null || place == null) return;
        visible(place);
        matrix.setScale(1, ScreenPlacement.scanlineRows(place.scaleY) * place.scaleY / 2);
        matrix.postTranslate(0, place.offsetY);
        lines.getShader().setLocalMatrix(matrix);
        c.drawRect(visible, lines);
    }

    /** Frames drawn per second, over the top of the picture. */
    void counter(Canvas c, ScreenPlacement place, float density) {
        if (!fps || place == null) return;
        long now = System.nanoTime();
        if (since == 0) since = now;
        else {
            frames++;
            if (now - since >= 500_000_000L) { rate = Math.round(frames * 1e9f / (now - since)); since = now; frames = 0; }
        }
        if (text == null) { text = new Paint(Paint.ANTI_ALIAS_FLAG); text.setTypeface(Typeface.MONOSPACE); text.setTextAlign(Paint.Align.CENTER); }
        text.setTextSize(12 * density);
        visible(place);
        String label = rate + " FPS";
        float x = visible.centerX(), y = visible.top + 14 * density;
        text.setColor(Color.BLACK); c.drawText(label, x + density, y + density, text);
        text.setColor(Color.WHITE); c.drawText(label, x, y, text);
    }
}
