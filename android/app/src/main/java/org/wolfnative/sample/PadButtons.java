package org.wolfnative.sample;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The player's own on-screen buttons of one game and the places given to its automatic key buttons, with their saved
 * text form and the press logic (hold, toggle, turbo). No Android types: TouchPad draws them and feeds the fingers.
 *
 * Actions: "ok", "cancel", "sub", "menu", "up", "down", "left", "right", "mouse0" (left), "mouse1" (right),
 * "mouse2" (middle), "fast" (fast-forward while held), "others" (show/hide the other controls), "key:N" (WOLF code N).
 */
final class PadButtons {
    static final int LIMIT = 24, HOLD = 0, TOGGLE = 1, TURBO = 2;
    static final float MIN_SIZE = 0.5f, MAX_SIZE = 2.5f;
    static final String[] ACTIONS = {"ok", "cancel", "sub", "menu", "up", "down", "left", "right", "mouse0", "mouse1", "mouse2", "fast", "others"};
    /** Turbo: frames down and frames up at 60 Hz (7.5 presses per second). */
    private static final int TURBO_HALF = 4;

    interface Sink { void action(String action, boolean down); }

    static final class Button {
        final String action;
        /** Centre as fractions of the view; x < 0 on a key override: automatic position. */
        float x, y, size;
        int mode;
        boolean visible = true;
        /** Finger on the button (-1 none), pressed for the game now, and frames since a turbo press. */
        int pointer = -1;
        boolean on;
        private boolean turbo;
        private int frames;
        Button(String action, float x, float y, float size) { this.action = action; this.x = x; this.y = y; this.size = size; }
        boolean placed() { return x >= 0; }
    }

    final List<Button> custom = new ArrayList<>();
    /** Automatic key buttons the player moved, resized or hid, by WOLF code. */
    final Map<Integer, Button> keys = new TreeMap<>();
    private final Sink sink;

    PadButtons(Sink sink) { this.sink = sink; }

    // ---------------------------------------------------------------- model

    /** WOLF code of a "key:N" action, or 0. */
    static int keyCode(String action) {
        if (!action.startsWith("key:")) return 0;
        try { return Integer.parseInt(action.substring(4)); } catch (NumberFormatException e) { return 0; }
    }

    static boolean known(String action) {
        for (String a : ACTIONS) if (a.equals(action)) return true;
        return WolfKeys.named().contains(keyCode(action));
    }

    /** Actions that only do something at the press: latching or repeating them makes no sense. */
    static boolean hasModes(String action) { return !"menu".equals(action) && !"others".equals(action); }

    /** A new button in the first free place from the centre; null when the action is unknown or the pad is full. */
    Button add(String action) {
        if (custom.size() >= LIMIT || !known(action)) return null;
        float x = 0.5f, y = 0.5f;
        for (int i = 0; i < LIMIT && taken(x, y); i++) { x += 0.08f; if (x > 0.8f) { x = 0.26f; y += 0.16f; } }
        Button b = new Button(action, x, Math.min(y, 0.95f), 1);
        custom.add(b);
        return b;
    }

    private boolean taken(float x, float y) {
        for (Button b : custom) if (Math.abs(b.x - x) < 0.04f && Math.abs(b.y - y) < 0.08f) return true;
        return false;
    }

    void remove(Button b) { release(b, true); custom.remove(b); }

    /** The override of an automatic key button, created on first use. */
    Button key(int code) { return keys.computeIfAbsent(code, c -> new Button("key:" + c, -1, -1, 1)); }

    void nextMode(Button b) { release(b, true); b.mode = hasModes(b.action) ? (b.mode + 1) % 3 : HOLD; }

    void clear() { reset(); custom.clear(); keys.clear(); }

    // ---------------------------------------------------------------- saved form

    /** Per-game id for the settings keys: the game folder's name, or the fallback (the app's package) without one. */
    static String gameId(String folder, String fallback) { return folder == null || folder.trim().isEmpty() ? fallback : folder.trim(); }

    /** "action,x,y,size,mode;..." */
    String saveCustom() {
        StringBuilder s = new StringBuilder();
        for (Button b : custom) s.append(b.action).append(',').append(b.x).append(',').append(b.y).append(',').append(b.size).append(',').append(b.mode).append(';');
        return s.toString();
    }

    /** "code,x,y,size,visible;..." */
    String saveKeys() {
        StringBuilder s = new StringBuilder();
        for (Map.Entry<Integer, Button> e : keys.entrySet()) {
            Button b = e.getValue();
            s.append(e.getKey()).append(',').append(b.x).append(',').append(b.y).append(',').append(b.size).append(',').append(b.visible ? 1 : 0).append(';');
        }
        return s.toString();
    }

    /** Replaces everything with the saved text; entries that cannot be read are skipped. */
    void load(String savedCustom, String savedKeys) {
        clear();
        for (String entry : (savedCustom == null ? "" : savedCustom).split(";")) try {
            String[] v = entry.split(",");
            if (v.length != 5 || custom.size() >= LIMIT || !known(v[0])) continue;
            Button b = new Button(v[0], fraction(v[1]), fraction(v[2]), size(v[3]));
            int mode = Integer.parseInt(v[4]);
            b.mode = hasModes(b.action) && mode >= HOLD && mode <= TURBO ? mode : HOLD;
            custom.add(b);
        } catch (NumberFormatException ignored) { }
        for (String entry : (savedKeys == null ? "" : savedKeys).split(";")) try {
            String[] v = entry.split(",");
            if (v.length != 5 || !known("key:" + v[0])) continue;
            boolean placed = number(v[1]) >= 0;
            Button b = new Button("key:" + v[0], placed ? fraction(v[1]) : -1, placed ? fraction(v[2]) : -1, size(v[3]));
            b.visible = !"0".equals(v[4]);
            keys.put(Integer.parseInt(v[0]), b);
        } catch (NumberFormatException ignored) { }
    }

    /** A finite number (parseFloat also takes "NaN" and "Infinity"). */
    static float number(String s) {
        float v = Float.parseFloat(s);
        if (Float.isNaN(v) || Float.isInfinite(v)) throw new NumberFormatException(s);
        return v;
    }
    private static float fraction(String s) { return Math.max(0, Math.min(1, number(s))); }
    private static float size(String s) { return Math.max(MIN_SIZE, Math.min(MAX_SIZE, number(s))); }

    // ---------------------------------------------------------------- presses

    /** Whether any button of this action is pressed for the game now. */
    boolean isOn(String action) { for (Button b : custom) if (b.on && b.action.equals(action)) return true; return false; }

    /** A finger lands on the button. The sink may open a screen and reset() everything from inside. */
    void press(Button b, int pointer) {
        b.pointer = pointer;
        if (b.mode == TOGGLE && b.on) { set(b, false); return; }
        b.turbo = b.mode == TURBO; b.frames = 0;
        set(b, true);
    }

    /** The finger left: a toggled button stays pressed. */
    void release(Button b) { release(b, false); }

    private void release(Button b, boolean all) {
        b.pointer = -1; b.turbo = false;
        if (all || b.mode != TOGGLE) set(b, false);
    }

    /** Releases every finger; "all" also lets go the toggled buttons. */
    void releaseAll(boolean all) { for (Button b : custom) release(b, all); }
    void reset() { releaseAll(true); }

    /** Once per game frame, before the frame reads the input: turbo buttons go down and up. */
    void frame() {
        for (Button b : new ArrayList<>(custom)) if (b.turbo) set(b, ++b.frames / TURBO_HALF % 2 == 0);
    }

    /** Two buttons with one action are one key for the game: it goes up with the last of them. */
    private void set(Button b, boolean on) {
        if (b.on == on) return;
        b.on = on;
        if (on || !isOn(b.action)) sink.action(b.action, on);
    }
}
