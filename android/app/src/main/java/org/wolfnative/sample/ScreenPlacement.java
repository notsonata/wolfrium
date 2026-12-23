package org.wolfnative.sample;

/**
 * Where the game screen (gameWidth x gameHeight) is drawn in the view: its zoom and top-left corner, the inverse mapping
 * for touches and the visible part for screenshots. No Android types.
 */
final class ScreenPlacement {
    final int viewWidth, viewHeight, gameWidth, gameHeight;
    /** Horizontal and vertical zoom (equal unless the picture is stretched or forced to another aspect). */
    final float scale, scaleY;
    /** Top-left corner of the picture in the view; negative when "fill" crops it. */
    final float offsetX, offsetY;

    private ScreenPlacement(int viewWidth, int viewHeight, int gameWidth, int gameHeight, float scale, float scaleY, float offsetX, float offsetY) {
        this.viewWidth = viewWidth; this.viewHeight = viewHeight; this.gameWidth = gameWidth; this.gameHeight = gameHeight;
        this.scale = scale; this.scaleY = scaleY; this.offsetX = offsetX; this.offsetY = offsetY;
    }

    /**
     * mode: fit (largest whole image), integer (largest whole multiple), stretch (fills the view), fill (covers the view
     * keeping the aspect, centred, overflow cropped), 4:3 or 16:9 (largest picture of that aspect). position: left,
     * center or right, used when the picture is narrower than the view.
     */
    static ScreenPlacement of(String mode, String position, int w, int h, int sw, int sh) {
        float scale = Math.min(w / (float) sw, h / (float) sh);
        if ("integer".equals(mode) && scale >= 1) scale = (float) Math.floor(scale);
        float scaleY = scale;
        if ("stretch".equals(mode)) { scale = w / (float) sw; scaleY = h / (float) sh; }
        else if ("fill".equals(mode)) scale = scaleY = Math.max(w / (float) sw, h / (float) sh);
        else if ("4:3".equals(mode) || "16:9".equals(mode)) {
            float aspect = "4:3".equals(mode) ? 4f / 3 : 16f / 9;
            float width = Math.min(w, h * aspect);
            scale = width / sw; scaleY = width / aspect / sh;
        }
        float offsetX = (w - sw * scale) / 2;
        if (offsetX > 0.5f) {
            if ("left".equals(position)) offsetX = 0;
            else if ("right".equals(position)) offsetX = w - sw * scale;
        }
        return new ScreenPlacement(w, h, sw, sh, scale, scaleY, offsetX, (h - sh * scaleY) / 2);
    }

    /** View coordinates to game pixels, or null outside the visible picture. */
    float[] toGame(float x, float y) {
        if (x < 0 || y < 0 || x > viewWidth || y > viewHeight) return null;
        float gx = (x - offsetX) / scale, gy = (y - offsetY) / scaleY;
        return gx < 0 || gy < 0 || gx > gameWidth || gy > gameHeight ? null : new float[]{gx, gy};
    }

    /** The visible picture in view pixels: x, y, width, height. */
    int[] crop() {
        int x = Math.max(0, Math.round(offsetX)), y = Math.max(0, Math.round(offsetY));
        return new int[]{x, y, Math.min(viewWidth - x, Math.round(gameWidth * scale)), Math.min(viewHeight - y, Math.round(gameHeight * scaleY))};
    }

    /** Whether part of the picture is off screen. */
    boolean cropped() { return offsetX < -0.5f || offsetY < -0.5f; }

    /** Game rows per scanline: one, or more when a game pixel is under 2 view pixels high (the lines would blur). */
    static int scanlineRows(float scaleY) { return Math.max(1, (int) Math.ceil(2 / scaleY - 0.001f)); }
}
