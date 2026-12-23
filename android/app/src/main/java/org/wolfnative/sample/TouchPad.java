package org.wolfnative.sample;

import android.graphics.*;
import android.view.MotionEvent;

/**
 * Multitouch virtual gamepad laid out like an Xbox 360 controller.
 *
 * WOLF games are played with the directions plus Confirm, Cancel and the Sub-Key (editor manual, "Controls"); its pad
 * defaults are button 1 = Confirm, 2 = Cancel, 3 = Sub (System Strings 4-6), which XInput pads report as A, B and X.
 * So A (green) confirms, B (red) cancels and X (blue) is the Sub-Key; Y, like Start ("Menú"), sends Cancel, which
 * opens the base system menu. Keyboard keys the game itself reads (WolfKeys.used: Yukino U/Ctrl/S, My Cool Maid
 * Q/W/A/S/D/F) get key buttons with their real names in the free left margin, between Cheats and the stick (rows of
 * three; more keys continue above the face buttons). Cheats (left, text only) and Menú (right) are matching pills; options is
 * the gear in the top-right corner. Icons are the web UI's Streamline Flex set (PadIcons).
 *
 * Two looks share the layout: "mando" (solid dark buttons, Wolfrium/BoardUI colours, coloured face letters) and
 * "lemuroid" (translucent outlines). An editor moves, resizes (− / + or pinch) and hides the controls, places the key
 * buttons and adds the player's own buttons (PadButtons, saved per game; the four base controls are shared by all games).
 * Positions are fractions of the view and sizes multiples of a base unit (the shorter side), kept by the Store.
 * Fingers that are not on a control go to TouchGestures (the "touch screen" setting).
 */
final class TouchPad {
    interface Listener {
        void direction(int dx, int dy);
        void confirm();
        void cancel();
        void tools();
        /** Cheats button (top left). */
        default void cheats() { }
        /** A control (not the game image) went down: haptic feedback when the player turned it on. */
        default void pressed() { }
        /** Menu button: WOLF base systems open their menu with the Cancel key. */
        void menu();
        void tap(float x, float y);
        /** The finger that tapped the game moves (it drags the mouse) / leaves the screen. */
        default void drag(float x, float y) { }
        default void release() { }
        /** A keyboard key button (WOLF key code) went down / up. */
        default void keyDown(int code) { }
        default void keyUp(int code) { }
        /** Sub-Key button went down (subHeld tells how long). */
        default void sub() { }
        /** The mouse is at this place of the view; false outside the game picture. */
        default boolean mouseAt(float x, float y) { return false; }
        /** Trackpad: moves the cursor by this many view pixels. */
        default void mouseMove(float dx, float dy) { }
        /** Mouse button (0 left, 1 right, 2 middle) at the cursor. */
        default void mouseButton(int button, boolean down) { }
        default void fastForward(boolean on) { }
        /** Editor: choose what a new button does (then addButton) or a hidden control to bring back (then showControl). */
        default void pickControl(boolean hidden) { }
        /** The editor closed (Listo); the layout is already saved. */
        default void editorClosed() { }
    }

    /** Persistent settings (MainActivity: SharedPreferences "controls"). */
    interface Store {
        String get(String key, String fallback);
        void put(String key, String value);
    }

    /** Movable controls. FACE is the A/B/X/Y diamond, MENU the Start button. */
    static final int JOY = 0, DPAD = 1, FACE = 2, MENU = 3, COUNT = 4;
    private static final String[] NAMES = {"joy", "dpad", "face", "start"};
    /** Default centre (fractions of width/height), size and visibility. The D-pad starts hidden: the stick walks. */
    private static final float[][] DEFAULTS = {{0.10f, 0.70f, 1, 1}, {0.10f, 0.70f, 1, 0}, {0.90f, 0.70f, 1, 1}, {0.86f, 0.12f, 1, 1}};
    private static final int[][] PAD_DIR = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};

    /** Face buttons: A, B, X, Y, offsets in the diamond and Xbox 360 colours. */
    private static final int FA = 0, FB = 1, FX = 2, FY = 3;
    private static final String[] FACE_NAMES = {"A", "B", "X", "Y"};
    private static final float[][] FACE_POS = {{0, 1}, {1, 0}, {-1, 0}, {0, -1}};
    private static final int[] FACE_COLORS = {Color.rgb(92, 196, 73), Color.rgb(232, 72, 72), Color.rgb(64, 140, 240), Color.rgb(244, 196, 48)};
    private static final Path SETTINGS = SvgPath.parse(PadIcons.SETTINGS);

    // Wolfrium / BoardUI dark surfaces.
    private static final int SURFACE = Color.rgb(24, 24, 27), SURFACE_ON = Color.rgb(63, 63, 70), BORDER = Color.rgb(63, 63, 70),
        TEXT = Color.rgb(244, 244, 245), MUTED = Color.rgb(161, 161, 170), ACCENT = Color.rgb(255, 112, 32);

    private final Listener listener;
    private final Store store;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] fx = new float[COUNT], fy = new float[COUNT], size = new float[COUNT];
    private final boolean[] visible = new boolean[COUNT];
    private int w = 1, h = 1;
    private float unit = 1;
    private final RectF tools = new RectF();
    private String style = "mando";
    private int opacity = 75;
    private float knobX, knobY;
    private int joyPointer = -1, padPointer = -1, menuPointer = -1, cheatsPointer = -1;
    /** Direction of each source (the first one with a direction wins) and the one the game has. */
    private int padDX, padDY, joyDX, joyDY, swipeDX, swipeDY, dirX, dirY;
    /** Custom direction buttons held, last pressed last. */
    private final java.util.ArrayList<String> heldDirs = new java.util.ArrayList<>();
    private final int[] facePointer = {-1, -1, -1, -1};
    /** Fingers on the game itself. */
    private final TouchGestures touch;
    private boolean cursor;
    /** A real mouse is pressed on the game, and its buttons (bits as Input's). */
    private boolean realMouse;
    private int mouseButtons;
    /** The player's buttons and key places of this game. */
    final PadButtons buttons = new PadButtons(this::action);
    private String game;
    /** "Show/hide the other controls" button: only that button and the gear are left. */
    private boolean othersHidden;
    /** Keyboard keys the game reads, one key button each. */
    private int[] keyCodes = new int[0];
    private String[] keyLabels = new String[0];
    private RectF[] keyRects = new RectF[0];
    private int[] keyPointers = new int[0];

    void setKeys(java.util.List<Integer> codes) {
        keyCodes = new int[codes.size()]; keyLabels = new String[codes.size()]; keyRects = new RectF[codes.size()]; keyPointers = new int[codes.size()];
        for (int i = 0; i < keyCodes.length; i++) { keyCodes[i] = codes.get(i); keyLabels[i] = WolfKeys.label(keyCodes[i]); keyRects[i] = new RectF(); keyPointers[i] = -1; }
        layoutKeys();
    }

    /**
     * Key buttons in rows of three, centred under Cheats in the left margin and down to the stick (or D-pad); keys that
     * do not fit there continue in rows above the face buttons on the right.
     */
    private void layoutKeys() {
        if (keyRects.length == 0) return;
        float s = unit * 0.085f, gap = s * 0.28f;
        float leftX = cx(JOY), rightX = cx(FACE);
        float top = pillRect(true).bottom + gap * 1.5f;
        float walkTop = Math.min(visible[JOY] ? cy(JOY) - joyR() : h, visible[DPAD] ? cy(DPAD) - padR() : h);
        int leftRows = Math.max(0, (int) ((walkTop - gap - top + gap) / (s + gap)));
        int leftCount = Math.min(keyRects.length, leftRows * 3);
        for (int i = 0; i < keyRects.length; i++) {
            boolean left = i < leftCount;
            int k = left ? i : i - leftCount, n = left ? leftCount : keyRects.length - leftCount;
            int r = k / 3, c = k % 3, inRow = Math.min(3, n - r * 3);
            float rowW = inRow * s + (inRow - 1) * gap, x0 = (left ? leftX : rightX) - rowW / 2;
            float y = left ? top + r * (s + gap) : cy(FACE) - faceSpan() - gap - (r + 1) * (s + gap) + gap;
            keyRects[i].set(x0 + c * (s + gap), y, x0 + c * (s + gap) + s, y + s);
            PadButtons.Button o = buttons.keys.get(keyCodes[i]); // moved by the player; the others keep their places
            if (o != null && o.placed()) keyRects[i].set(square(o.x * w, o.y * h, s * o.size / 2));
        }
    }

    private static RectF square(float x, float y, float r) { return new RectF(x - r, y - r, x + r, y + r); }
    private boolean keyShown(int i) { PadButtons.Button o = buttons.keys.get(keyCodes[i]); return o == null || o.visible; }
    private RectF customRect(PadButtons.Button b) { return square(b.x * w, b.y * h, unit * 0.06f * b.size); }

    /** Custom button under (x, y), the one drawn last first; null for none. */
    private PadButtons.Button customAt(float x, float y) {
        for (int i = buttons.custom.size() - 1; i >= 0; i--) {
            PadButtons.Button b = buttons.custom.get(i);
            if (othersHidden && !"others".equals(b.action)) continue;
            RectF r = customRect(b); r.inset(-4 * density, -4 * density);
            if (r.contains(x, y)) return b;
        }
        return null;
    }

    private int keyAt(float x, float y) {
        for (int i = 0; i < keyRects.length; i++) { if (!keyShown(i)) continue; RectF r = new RectF(keyRects[i]); r.inset(-4 * density, -4 * density); if (r.contains(x, y)) return i; }
        return -1;
    }

    private void releaseKey(int i) { if (i >= 0 && i < keyPointers.length && keyPointers[i] >= 0) { keyPointers[i] = -1; if (!buttons.isOn("key:" + keyCodes[i])) listener.keyUp(keyCodes[i]); } }

    // Editor
    private boolean editing;
    /** Selected control: a base control, KEY0 + key button, CUSTOM0 + custom button; -1 none. */
    private static final int KEY0 = 100, CUSTOM0 = 200;
    private int selected = -1, dragPointer = -1;
    private float dragX, dragY, dragDX, dragDY, pinchStart, pinchSize;
    private boolean dragged;
    /** Toolbar buttons: the first row always, the second one for the selected control. */
    private static final int ADD = 0, HIDDEN = 1, RESET = 2, FLIP = 3, DONE = 4, MINUS = 5, PLUS = 6, SWAP = 7, MODE = 8, HIDE = 9;
    private final RectF[] editButtons = new RectF[10];
    { for (int i = 0; i < editButtons.length; i++) editButtons[i] = new RectF(); }
    private final RectF editBar = new RectF(), editBar2 = new RectF();
    private final android.graphics.PathEffect dashes;
    /** The toolbar is at the bottom, to reach the controls under it. */
    private boolean barLow;

    /** The labels' font (Inter, Wolfrium's UI font). */
    void setTypeface(Typeface face) { label.setTypeface(face); label.setFakeBoldText(false); }

    TouchPad(Listener listener, float density, Store store) {
        this.listener = listener;
        this.density = density;
        this.store = store;
        dashes = new android.graphics.DashPathEffect(new float[]{5 * density, 4 * density}, 0);
        stroke.setStyle(Paint.Style.STROKE);
        label.setTextAlign(Paint.Align.CENTER);
        label.setFakeBoldText(true);
        touch = new TouchGestures(new TouchGestures.Sink() {
            private boolean inside; // the finger went down on the picture, not on the margins
            public void press(float x, float y) { inside = listener.mouseAt(x, y); listener.tap(x, y); }
            public void drag(float x, float y) { listener.drag(x, y); }
            public void release() { listener.release(); }
            public void move(float dx, float dy) { listener.mouseMove(dx, dy); }
            public void button(int button, boolean down) { if (inside || touch.mode() != TouchGestures.DIRECT) listener.mouseButton(button, down); }
            public void confirm() { listener.confirm(); }
            public void cancel() { listener.cancel(); }
            public void direction(int dx, int dy) { swipeDX = dx; swipeDY = dy; updateDirection(); }
        }, density);
        load();
    }

    // ---------------------------------------------------------------- settings

    private void load() {
        style = store.get("style", "mando");
        try { opacity = Integer.parseInt(store.get("opacity", "75")); } catch (NumberFormatException e) { opacity = 75; }
        for (int i = 0; i < COUNT; i++) {
            fx[i] = DEFAULTS[i][0]; fy[i] = DEFAULTS[i][1]; size[i] = DEFAULTS[i][2]; visible[i] = DEFAULTS[i][3] != 0;
            // "v3" keys: layouts saved for the previous five-control pad do not fit this one.
            String[] v = store.get("v3." + NAMES[i], "").split(",");
            if (v.length == 4) try {
                float x = PadButtons.number(v[0]), y = PadButtons.number(v[1]), s = PadButtons.number(v[2]);
                fx[i] = clamp(x, 0, 1); fy[i] = clamp(y, 0, 1); size[i] = clamp(s, 0.5f, 2.5f); visible[i] = !"0".equals(v[3]);
            } catch (NumberFormatException ignored) { }
        }
        touch.setMode(TouchGestures.mode(store.get("touch", "direct")));
        cursor = "1".equals(store.get("cursor", "0"));
    }

    /** Loads the buttons the player made for this game (PadButtons.gameId). */
    void setGame(String id) {
        game = "game." + id + ".";
        buttons.load(store.get(game + "buttons", store.get(SHARED, "")), store.get(game + "keys", ""));
        layoutKeys();
    }

    /** The buttons of games without their own. */
    private static final String SHARED = "all.buttons";
    void shareButtons() { store.put(SHARED, buttons.saveCustom()); }

    private void save() {
        for (int i = 0; i < COUNT; i++) store.put("v3." + NAMES[i], fx[i] + "," + fy[i] + "," + size[i] + "," + (visible[i] ? 1 : 0));
        if (game == null) return;
        // Without changes of its own the game goes on with the buttons of all games.
        String own = buttons.saveCustom();
        if (!own.equals(store.get(game + "buttons", store.get(SHARED, "")))) store.put(game + "buttons", own);
        store.put(game + "keys", buttons.saveKeys());
    }

    String style() { return style; }
    void setStyle(String s) { style = s; store.put("style", s); }
    int opacity() { return opacity; }
    void setOpacity(int percent) { opacity = percent; store.put("opacity", String.valueOf(percent)); }

    String touchMode() { return TouchGestures.NAMES[touch.mode()]; }
    void setTouchMode(String name) { touch.setMode(TouchGestures.mode(name)); store.put("touch", touchMode()); }
    boolean cursorOn() { return cursor; }
    void setCursor(boolean on) { cursor = on; store.put("cursor", on ? "1" : "0"); }
    /** Whether the cursor is drawn: the setting once the mouse has been somewhere, or always as a trackpad. */
    boolean showsCursor(boolean mouseSeen) { return touch.mode() == TouchGestures.TRACKPAD || cursor && mouseSeen; }

    void startEditing() { reset(); editing = true; othersHidden = false; barLow = false; selected = -1; layoutEditBar(); }
    boolean editing() { return editing; }
    /** Ends the editor keeping the changes, as its Done button does (Back). */
    void finishEditing() { editAction(DONE); }

    private void resetLayout() {
        for (int i = 0; i < COUNT; i++) { fx[i] = DEFAULTS[i][0]; fy[i] = DEFAULTS[i][1]; size[i] = DEFAULTS[i][2]; visible[i] = DEFAULTS[i][3] != 0; }
        buttons.clear();
        layoutKeys();
    }

    // ---------------------------------------------------------------- geometry

    void layout(int w, int h, float gameLeft, float gameRight) {
        this.w = Math.max(1, w); this.h = Math.max(1, h);
        unit = Math.min(w, h);
        layoutGear();
        if (joyPointer < 0) { knobX = cx(JOY); knobY = cy(JOY); }
        layoutEditBar();
        layoutKeys();
    }

    // Editor access to a control by its selection number.
    private PadButtons.Button customOf(int i) { return i >= CUSTOM0 ? buttons.custom.get(i - CUSTOM0) : null; }
    /** The key button's own place, starting from where it is now. */
    private PadButtons.Button placedKey(int i) {
        PadButtons.Button o = buttons.key(keyCodes[i - KEY0]);
        if (!o.placed()) { RectF r = keyRects[i - KEY0]; o.x = clamp(r.centerX() / w, 0, 1); o.y = clamp(r.centerY() / h, 0, 1); }
        return o;
    }
    private float itemX(int i) { return i >= CUSTOM0 ? customOf(i).x * w : i >= KEY0 ? keyRects[i - KEY0].centerX() : cx(i); }
    private float itemY(int i) { return i >= CUSTOM0 ? customOf(i).y * h : i >= KEY0 ? keyRects[i - KEY0].centerY() : cy(i); }
    private float itemSize(int i) {
        if (i < KEY0) return size[i];
        PadButtons.Button b = i >= CUSTOM0 ? customOf(i) : buttons.keys.get(keyCodes[i - KEY0]);
        return b == null ? 1 : b.size;
    }
    private void moveItem(int i, float x, float y) {
        x = clamp(x, 0.02f, 0.98f); y = clamp(y, 0.04f, 0.98f);
        if (i < KEY0) { fx[i] = x; fy[i] = y; return; }
        PadButtons.Button b = i >= CUSTOM0 ? customOf(i) : placedKey(i);
        b.x = x; b.y = y;
    }
    private void sizeItem(int i, float s) {
        s = clamp(s, PadButtons.MIN_SIZE, PadButtons.MAX_SIZE);
        if (i < KEY0) size[i] = s; else (i >= CUSTOM0 ? customOf(i) : placedKey(i)).size = s;
    }

    boolean canAdd() { return buttons.custom.size() < PadButtons.LIMIT; }

    /** Editor: puts a new button of this action (PadButtons) in the middle, selected. */
    void addButton(String action) {
        if (buttons.add(action) != null) selected = CUSTOM0 + buttons.custom.size() - 1;
        layoutEditBar();
    }

    /** Hidden controls: id for showControl to name. */
    java.util.Map<String, String> hiddenControls() {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < COUNT; i++) if (!visible[i]) out.put(NAMES[i], baseName(i));
        for (int i = 0; i < keyCodes.length; i++) if (!keyShown(i)) out.put("key:" + keyCodes[i], PadSheets.name("key:" + keyCodes[i]));
        return out;
    }

    /** The panel to add a button or bring back a hidden control. */
    org.json.JSONObject picker(boolean showHidden) {
        java.util.Set<String> placed = new java.util.HashSet<>();
        for (PadButtons.Button b : buttons.custom) placed.add(b.action);
        for (int i = 0; i < keyCodes.length; i++) if (keyShown(i)) placed.add("key:" + keyCodes[i]);
        return PadSheets.picker(placed, buttons.custom.size(), hiddenControls(), showHidden, style);
    }

    void showControl(String id) {
        for (int i = 0; i < COUNT; i++) if (NAMES[i].equals(id)) {
            visible[i] = true; selected = i;
            // The stick and the D-pad share their default place: side by side when both are shown.
            int other = i == JOY ? DPAD : JOY;
            float apart = joyR() + padR() + 16 * density;
            if (i <= DPAD && visible[other] && dist(cx(i), cy(i), cx(other), cy(other)) < apart)
                fx[i] = clamp((cx(other) + (cx(other) < w / 2f ? apart : -apart)) / w, 0.02f, 0.98f);
        }
        for (int i = 0; i < keyCodes.length; i++) if (("key:" + keyCodes[i]).equals(id)) { buttons.key(keyCodes[i]).visible = true; selected = KEY0 + i; }
        knobX = cx(JOY); knobY = cy(JOY);
        layoutKeys(); layoutEditBar();
    }

    private String editLabel(int i) {
        switch (i) {
            case ADD: return "+  " + AppLanguage.tr("Añadir botón", "Add button");
            case HIDDEN: return AppLanguage.tr("Ocultos", "Hidden") + " · " + hiddenControls().size();
            case RESET: return AppLanguage.tr("Restablecer", "Reset");
            case DONE: return AppLanguage.tr("Listo", "Done");
            case MINUS: return "−";
            case PLUS: return "+";
            case SWAP: return selected == DPAD ? AppLanguage.tr("Usar joystick", "Use joystick") : AppLanguage.tr("Usar cruceta", "Use D-pad");
            case MODE: {
                int m = selected >= CUSTOM0 ? customOf(selected).mode : 0;
                return AppLanguage.tr("Modo: ", "Mode: ") + (m == PadButtons.TOGGLE ? AppLanguage.tr("Alternar", "Toggle") : m == PadButtons.TURBO ? "Turbo" : AppLanguage.tr("Mantener", "Hold"));
            }
            case HIDE: return selected >= CUSTOM0 ? AppLanguage.tr("Eliminar", "Delete") : AppLanguage.tr("Ocultar", "Hide");
            case FLIP: return barLow ? AppLanguage.tr("Barra arriba", "Bar to top") : AppLanguage.tr("Barra abajo", "Bar to bottom");
            default: return "";
        }
    }

    private boolean editShown(int i) {
        if (i == HIDDEN) return !hiddenControls().isEmpty();
        if (i <= DONE) return true;
        if (selected < 0) return false;
        if (i == SWAP) return selected == JOY && !visible[DPAD] || selected == DPAD && !visible[JOY];
        if (i == MODE) return selected >= CUSTOM0 && PadButtons.hasModes(customOf(selected).action);
        return true;
    }

    /** Editor toolbar: a bar with the general buttons and, while a control is selected, a second one with its own. */
    private void layoutEditBar() {
        float bar = 52 * density, edge = 14 * density;
        layoutRow(editBar, ADD, DONE, barLow ? h - edge - bar : edge);
        layoutRow(editBar2, MINUS, HIDE, barLow ? h - edge - bar * 2 - 6 * density : edge + bar + 6 * density);
    }

    /** Width of a toolbar text; the signs and arrows get a finger's width. */
    private float editText(int i) { return Math.max(18 * density, label.measureText(editLabel(i))); }

    /** One centred row; the space around the texts shrinks before the row gets wider than the screen. */
    private void layoutRow(RectF bar, int from, int to, float top) {
        float pad = 6 * density, gap = 4 * density, text = 0;
        int n = 0;
        label.setTextSize(14 * density);
        for (int i = from; i <= to; i++) if (editShown(i)) { n++; text += editText(i); }
        if (n == 0) { bar.setEmpty(); return; }
        float space = Math.min(28 * density, (w - 2 * pad - gap * (n - 1) - 8 * density - text) / n);
        float x = (w - (2 * pad + gap * (n - 1) + text + space * n)) / 2;
        bar.set(x, top, w - x, top + 40 * density + pad * 2);
        x += pad;
        for (int i = from; i <= to; i++) {
            if (!editShown(i)) { editButtons[i].setEmpty(); continue; }
            float bw = editText(i) + space;
            editButtons[i].set(x, top + pad, x + bw, top + pad + 40 * density);
            x += bw + gap;
        }
    }

    /** Options: a circle as tall as the pills, at their height, 28 dp from the right edge. */
    private void layoutGear() {
        RectF m = pillRect(false);
        float d = m.height(), right = w - 28 * density;
        tools.set(right - d, m.centerY() - d / 2, right, m.centerY() + d / 2);
    }

    private float cx(int i) { return fx[i] * w; }
    private float cy(int i) { return fy[i] * h; }
    private float joyR() { return unit * 0.17f * size[JOY]; }
    private float padR() { return unit * 0.15f * size[DPAD]; }
    private float buttonR() { return unit * 0.058f * size[FACE]; }
    /** Distance from the diamond's centre to each face button's centre. */
    private float faceOffset() { return buttonR() * 1.5f; }
    private float faceSpan() { return faceOffset() + buttonR(); }
    private float faceX(int b) { return cx(FACE) + FACE_POS[b][0] * faceOffset(); }
    private float faceY(int b) { return cy(FACE) + FACE_POS[b][1] * faceOffset(); }
    private boolean faceUsed(int b) { return true; }
    private RectF menuRect() { return pillRect(false); }
    /** Menú (right, movable) and Cheats (left: same height and size, over the stick's column like the key buttons). */
    private RectF pillRect(boolean cheatsPill) {
        float mw = unit * 0.21f * size[MENU], mh = unit * 0.085f * size[MENU];
        float x = cheatsPill ? cx(JOY) : cx(MENU), y = cy(MENU);
        return new RectF(x - mw / 2, y - mh / 2, x + mw / 2, y + mh / 2);
    }
    /** Hit radius of a control (generous: fingers are wider than the drawing). */
    private float reach(int i) {
        switch (i) {
            case JOY: return joyR() * 1.5f;
            case DPAD: return padR() * 1.2f;
            case MENU: return menuRect().width() * 0.65f;
            default: return faceSpan() * 1.15f;
        }
    }

    private int alpha(float a) { return Math.round(clamp(a * opacity / 100f, 0, 255)); }
    private int withAlpha(int color, float a) { return Color.argb(alpha(a), Color.red(color), Color.green(color), Color.blue(color)); }

    // ---------------------------------------------------------------- drawing

    void draw(Canvas c) {
        boolean mando = !"lemuroid".equals(style);
        if (editing) {
            fill.setColor(Color.argb(90, 0, 0, 0));
            c.drawRect(0, 0, w, h, fill);
        }
        if (!othersHidden) {
            if (visible[JOY]) stick(c, mando);
            if (visible[DPAD]) dpad(c, mando);
            if (visible[FACE]) for (int b = 0; b < 4; b++) if (faceUsed(b) || editing) faceButton(c, b, mando);
            if (visible[MENU]) menuButton(c, mando);
            keyButtons(c, mando);
            if (!editing) pill(c, mando, pillRect(true), cheatsPointer >= 0, null, "Cheats", false);
        }
        for (PadButtons.Button b : buttons.custom) if (!othersHidden || "others".equals(b.action)) customButton(c, b, mando);
        gear(c);
        if (editing) editorOverlay(c);
    }

    private void surface(Canvas c, boolean mando, boolean on, float dim, RectF r, float round) {
        fill.setColor(mando ? withAlpha(on ? SURFACE_ON : SURFACE, (on ? 250 : 215) * dim) : Color.argb(alpha((on ? 140 : 40) * dim), 255, 255, 255));
        c.drawRoundRect(r, round, round, fill);
        stroke.setStrokeWidth(1.5f * density);
        stroke.setColor(mando ? withAlpha(BORDER, 230 * dim) : Color.argb(alpha(180 * dim), 255, 255, 255));
        c.drawRoundRect(r, round, round, stroke);
    }

    private void stick(Canvas c, boolean mando) {
        float x = cx(JOY), y = cy(JOY), r = joyR(), dim = visible[JOY] ? 1 : 0.35f;
        surface(c, mando, false, dim, new RectF(x - r, y - r, x + r, y + r), r);
        stroke.setStrokeWidth(1.2f * density); stroke.setColor(mando ? withAlpha(BORDER, 160 * dim) : Color.argb(alpha(90 * dim), 255, 255, 255));
        c.drawCircle(x, y, r * 0.62f, stroke);
        for (int i = 0; i < 4; i++) arrow(c, x + PAD_DIR[i][0] * r * 0.82f, y + PAD_DIR[i][1] * r * 0.82f, PAD_DIR[i][0], PAD_DIR[i][1], r * 0.07f,
            joyPointer >= 0 && joyDX == PAD_DIR[i][0] && joyDY == PAD_DIR[i][1], mando ? withAlpha(MUTED, 200 * dim) : Color.argb(alpha(190 * dim), 255, 255, 255));
        float k = r * 0.44f;
        boolean on = joyPointer >= 0;
        if (mando) {
            fill.setColor(withAlpha(on ? Color.rgb(82, 82, 91) : Color.rgb(52, 52, 58), 250 * dim));
            c.drawCircle(knobX, knobY, k, fill);
            stroke.setStrokeWidth(2 * density); stroke.setColor(withAlpha(on ? ACCENT : Color.rgb(24, 24, 27), 240 * dim));
            c.drawCircle(knobX, knobY, k * 0.8f, stroke);
        } else {
            fill.setColor(Color.argb(alpha((on ? 200 : 120) * dim), 255, 255, 255));
            c.drawCircle(knobX, knobY, k, fill);
        }
    }

    private void dpad(Canvas c, boolean mando) {
        float x = cx(DPAD), y = cy(DPAD), r = padR(), arm = r * 0.36f, dim = visible[DPAD] ? 1 : 0.35f;
        Path cross = new Path();
        cross.addRoundRect(new RectF(x - arm, y - r, x + arm, y + r), arm * 0.35f, arm * 0.35f, Path.Direction.CW);
        cross.addRoundRect(new RectF(x - r, y - arm, x + r, y + arm), arm * 0.35f, arm * 0.35f, Path.Direction.CW);
        cross.setFillType(Path.FillType.WINDING);
        Path outline = new Path();
        outline.op(cross, new Path(), Path.Op.UNION);
        fill.setColor(mando ? withAlpha(SURFACE, 215 * dim) : Color.argb(alpha(40 * dim), 255, 255, 255));
        c.drawPath(outline, fill);
        stroke.setStrokeWidth(1.5f * density); stroke.setColor(mando ? withAlpha(BORDER, 230 * dim) : Color.argb(alpha(180 * dim), 255, 255, 255));
        c.drawPath(outline, stroke);
        for (int i = 0; i < 4; i++) {
            boolean on = padPointer >= 0 && padDX == PAD_DIR[i][0] && padDY == PAD_DIR[i][1];
            if (on) {
                fill.setColor(mando ? withAlpha(SURFACE_ON, 250) : Color.argb(alpha(140), 255, 255, 255));
                float ax = x + PAD_DIR[i][0] * r * 0.62f, ay = y + PAD_DIR[i][1] * r * 0.62f, half = arm * 0.95f;
                c.drawRoundRect(new RectF(ax - half, ay - half, ax + half, ay + half), arm * 0.3f, arm * 0.3f, fill);
            }
            arrow(c, x + PAD_DIR[i][0] * r * 0.66f, y + PAD_DIR[i][1] * r * 0.66f, PAD_DIR[i][0], PAD_DIR[i][1], arm * 0.38f, on,
                mando ? withAlpha(MUTED, 220 * dim) : Color.argb(alpha(210 * dim), 255, 255, 255));
        }
    }

    private void faceButton(Canvas c, int b, boolean mando) {
        float x = faceX(b), y = faceY(b), r = buttonR(), dim = faceUsed(b) ? 1 : 0.35f;
        boolean on = facePointer[b] >= 0;
        int color = FACE_COLORS[b];
        if (mando) {
            fill.setColor(on ? withAlpha(color, 255) : withAlpha(SURFACE, 220 * dim));
            c.drawCircle(x, y, r, fill);
            stroke.setStrokeWidth(2 * density); stroke.setColor(withAlpha(color, (on ? 255 : 200) * dim));
            c.drawCircle(x, y, r - density, stroke);
            label.setColor(on ? withAlpha(SURFACE, 255) : withAlpha(color, 255 * dim));
        } else {
            fill.setColor(Color.argb(alpha((on ? 140 : 40) * dim), 255, 255, 255));
            c.drawCircle(x, y, r, fill);
            stroke.setStrokeWidth(2 * density); stroke.setColor(Color.argb(alpha(180 * dim), 255, 255, 255));
            c.drawCircle(x, y, r, stroke);
            label.setColor(Color.argb(alpha(230 * dim), 255, 255, 255));
        }
        label.setTextSize(r * 0.9f);
        c.drawText(FACE_NAMES[b], x, y + r * 0.32f, label);
    }

    private void menuButton(Canvas c, boolean mando) { pill(c, mando, menuRect(), menuPointer >= 0, null, AppLanguage.tr("Menú", "Menu"), true); }

    /** Pill with an icon (null: the three-line menu glyph) and a label, centred together. */
    private void pill(Canvas c, boolean mando, RectF m, boolean on, Path icon, String text, boolean withIcon) {
        surface(c, mando, on, 1, m, m.height() / 2);
        int ink = mando ? withAlpha(TEXT, 245) : Color.argb(alpha(240), 255, 255, 255);
        label.setTextSize(m.height() * 0.38f);
        float is = withIcon ? m.height() * 0.42f : 0, gap = withIcon ? m.height() * 0.2f : 0, tw = label.measureText(text);
        float x0 = m.centerX() - (is + gap + tw) / 2;
        if (withIcon) icon(c, icon, x0, m.centerY() - is / 2, is, ink);
        label.setColor(ink);
        label.setTextAlign(Paint.Align.LEFT);
        c.drawText(text, x0 + is + gap, m.centerY() + m.height() * 0.13f, label);
        label.setTextAlign(Paint.Align.CENTER);
    }

    /** Draws a 14x14 Flex icon at (x, y) with side s; null draws three round lines (menu). */
    private void icon(Canvas c, Path icon, float x, float y, float s, int color) {
        if (icon == null) {
            stroke.setStrokeWidth(s * 0.13f); stroke.setStrokeCap(Paint.Cap.ROUND); stroke.setColor(color);
            for (int k = 0; k < 3; k++) { float ly = y + s * (0.2f + 0.3f * k); c.drawLine(x + s * 0.1f, ly, x + s * 0.9f, ly, stroke); }
            stroke.setStrokeCap(Paint.Cap.BUTT);
            return;
        }
        c.save(); c.translate(x, y); c.scale(s / 14f, s / 14f);
        fill.setColor(color); c.drawPath(icon, fill);
        c.restore();
    }

    /** Keyboard-key buttons: rounded squares with the key's name, like keycaps. */
    private void keyButtons(Canvas c, boolean mando) {
        for (int i = 0; i < keyRects.length; i++) {
            if (!keyShown(i)) continue;
            RectF r = keyRects[i];
            surface(c, mando, keyPointers[i] >= 0, 1, r, r.height() * 0.28f);
            label.setColor(mando ? withAlpha(TEXT, 245) : Color.argb(alpha(240), 255, 255, 255));
            label.setTextSize(r.height() * (keyLabels[i].length() > 2 ? 0.30f : 0.42f));
            c.drawText(keyLabels[i], r.centerX(), r.centerY() + r.height() * 0.15f, label);
        }
    }

    /** The player's own button: keycaps for keys, circles for the rest; a ring marks turbo and toggle. */
    private void customButton(Canvas c, PadButtons.Button b, boolean mando) {
        RectF r = customRect(b);
        float x = r.centerX(), y = r.centerY(), s = r.height() / 2;
        int key = PadButtons.keyCode(b.action), ink = mando ? withAlpha(TEXT, 245) : Color.argb(alpha(240), 255, 255, 255);
        surface(c, mando, b.on || b.pointer >= 0 || othersHidden, 1, r, key != 0 ? r.height() * 0.28f : s);
        if (b.mode != PadButtons.HOLD) {
            RectF ring = square(x, y, s - 3.5f * density);
            stroke.setStrokeWidth(1.5f * density); stroke.setColor(withAlpha(ACCENT, b.on ? 255 : 170));
            c.drawRoundRect(ring, key != 0 ? ring.height() * 0.24f : ring.height() / 2, key != 0 ? ring.height() * 0.24f : ring.height() / 2, stroke);
        }
        int face = "ok".equals(b.action) ? FA : "cancel".equals(b.action) ? FB : "sub".equals(b.action) ? FX : -1;
        if (face >= 0 && mando) { // the colours of the pad's own A, B and X
            boolean on = b.on || b.pointer >= 0;
            if (on) { fill.setColor(withAlpha(FACE_COLORS[face], 255)); c.drawCircle(x, y, s, fill); }
            stroke.setStrokeWidth(2 * density); stroke.setColor(withAlpha(FACE_COLORS[face], on ? 255 : 200));
            c.drawCircle(x, y, s - density, stroke);
            ink = on ? withAlpha(SURFACE, 255) : withAlpha(FACE_COLORS[face], 255);
        }
        String text = null;
        switch (b.action) {
            case "up": arrow(c, x, y, 0, -1, s * 0.4f, b.on, ink); return;
            case "down": arrow(c, x, y, 0, 1, s * 0.4f, b.on, ink); return;
            case "left": arrow(c, x, y, -1, 0, s * 0.4f, b.on, ink); return;
            case "right": arrow(c, x, y, 1, 0, s * 0.4f, b.on, ink); return;
            case "fast": arrow(c, x - s * 0.22f, y, 1, 0, s * 0.26f, b.on, ink); arrow(c, x + s * 0.3f, y, 1, 0, s * 0.26f, b.on, ink); return;
            case "menu": icon(c, null, x - s * 0.42f, y - s * 0.42f, s * 0.84f, ink); return;
            case "others": fill.setColor(ink); for (int k = -1; k <= 1; k++) c.drawCircle(x + k * s * 0.36f, y, s * 0.11f, fill); return;
            case "mouse0": case "mouse1": case "mouse2": mouseGlyph(c, x, y, s * 0.5f, b.action.charAt(5) - '0', ink); return;
            case "ok": text = "A"; break;
            case "cancel": text = "B"; break;
            case "sub": text = "X"; break;
            default: text = WolfKeys.label(key);
        }
        label.setColor(ink);
        label.setTextSize(r.height() * (text.length() > 2 ? 0.30f : 0.42f));
        c.drawText(text, x, y + r.height() * 0.15f, label);
    }

    /** A mouse with one button filled. */
    private void mouseGlyph(Canvas c, float x, float y, float s, int button, int ink) {
        RectF body = new RectF(x - s * 0.65f, y - s, x + s * 0.65f, y + s);
        fill.setColor(ink);
        c.save();
        if (button == 2) c.clipRect(x - s * 0.18f, y - s * 0.75f, x + s * 0.18f, y - s * 0.1f);
        else c.clipRect(button == 0 ? body.left : x, body.top, button == 0 ? x : body.right, y - s * 0.1f);
        c.drawRoundRect(body, s * 0.6f, s * 0.6f, fill);
        c.restore();
        stroke.setStrokeWidth(1.5f * density); stroke.setColor(ink);
        c.drawRoundRect(body, s * 0.6f, s * 0.6f, stroke);
    }

    /** The mouse cursor, its tip at (x, y) of the view. */
    void drawCursor(Canvas c, float x, float y) {
        float s = 18 * density;
        Path p = new Path();
        p.moveTo(x, y); p.lineTo(x, y + s); p.lineTo(x + s * 0.28f, y + s * 0.74f); p.lineTo(x + s * 0.7f, y + s * 0.7f); p.close();
        fill.setColor(Color.WHITE); c.drawPath(p, fill);
        stroke.setStrokeWidth(1.5f * density); stroke.setColor(Color.BLACK); c.drawPath(p, stroke);
    }

    /** Options: the Flex settings icon in a rounded square, top-right corner. */
    private void gear(Canvas c) {
        layoutGear();
        float round = tools.height() / 2;
        fill.setColor(withAlpha(SURFACE, 215));
        c.drawRoundRect(tools, round, round, fill);
        stroke.setStrokeWidth(1.5f * density); stroke.setColor(withAlpha(BORDER, 230));
        c.drawRoundRect(tools, round, round, stroke);
        float is = tools.height() * 0.42f;
        icon(c, SETTINGS, tools.centerX() - is / 2, tools.centerY() - is / 2, is, withAlpha(TEXT, 240));
    }

    /** Editor: an outline around each control (accent on the selected one), the toolbar and a one-line hint. */
    private void editorOverlay(Canvas c) {
        for (int i = 0; i < COUNT; i++) if (visible[i]) outline(c, i);
        for (int i = 0; i < keyRects.length; i++) if (keyShown(i)) outline(c, KEY0 + i);
        for (int i = 0; i < buttons.custom.size(); i++) outline(c, CUSTOM0 + i);
        if (dragPointer >= 0 && dragged) return; // nothing over the control while it moves
        layoutEditBar();
        for (RectF bar : new RectF[]{editBar, editBar2}) {
            if (bar.isEmpty()) continue;
            fill.setColor(Color.argb(245, 24, 24, 27));
            c.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, fill);
            stroke.setStrokeWidth(1.5f * density); stroke.setColor(Color.rgb(63, 63, 70));
            c.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, stroke);
        }
        for (int i = 0; i < editButtons.length; i++) {
            RectF r = editButtons[i];
            if (r.isEmpty()) continue;
            if (i == DONE) { fill.setColor(ACCENT); c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill); }
            boolean big = i == MINUS || i == PLUS;
            label.setColor(i == DONE ? Color.WHITE : i == HIDE && selected >= CUSTOM0 ? Color.rgb(248, 113, 113) : TEXT);
            label.setTextSize((big ? 22 : 14) * density);
            c.drawText(editLabel(i), r.centerX(), r.centerY() + (big ? 7.5f : 5) * density, label);
        }
        String hint = selected < 0 ? AppLanguage.tr("Toca un control y arrástralo · pellizca para el tamaño", "Touch a control and drag it · pinch to resize")
            : itemName(selected) + AppLanguage.tr(" · arrastra para mover, pellizca para el tamaño", " · drag to move, pinch to resize");
        label.setTextSize(13 * density);
        RectF last = editBar2.isEmpty() ? editBar : editBar2;
        float tw = label.measureText(hint), ch = 30 * density, top = barLow ? last.top - 8 * density - ch : last.bottom + 8 * density;
        RectF chip = new RectF(w / 2f - tw / 2 - 14 * density, top, w / 2f + tw / 2 + 14 * density, top + ch);
        fill.setColor(Color.argb(235, 24, 24, 27));
        c.drawRoundRect(chip, ch / 2, ch / 2, fill);
        label.setColor(Color.rgb(161, 161, 170));
        c.drawText(hint, w / 2f, chip.centerY() + 4.5f * density, label);
    }

    private void outline(Canvas c, int i) {
        boolean sel = i == selected;
        RectF r = bounds(i);
        boolean cap = i >= CUSTOM0 ? PadButtons.keyCode(customOf(i).action) != 0 : i >= KEY0;
        float round = cap ? r.height() * 0.3f : i == DPAD ? 16 * density : r.height() / 2; // follows the control's shape
        if (sel) { fill.setColor(Color.argb(40, 255, 112, 32)); c.drawRoundRect(r, round, round, fill); }
        else stroke.setPathEffect(dashes);
        stroke.setStrokeWidth((sel ? 2.5f : 1.25f) * density);
        stroke.setColor(sel ? ACCENT : Color.argb(170, 212, 212, 216));
        c.drawRoundRect(r, round, round, stroke);
        stroke.setPathEffect(null);
    }

    private String itemName(int i) {
        return i >= CUSTOM0 ? PadSheets.name(customOf(i).action) : i >= KEY0 ? PadSheets.name("key:" + keyCodes[i - KEY0]) : baseName(i);
    }
    private static String baseName(int i) {
        return i == JOY ? "Joystick" : i == DPAD ? AppLanguage.tr("Cruceta", "D-pad") : i == FACE ? "A / B / X / Y" : AppLanguage.tr("Menú", "Menu");
    }

    /** Square around a control (the pill's own rectangle for Menú). */
    private RectF bounds(int i) {
        if (i >= KEY0) { RectF r = i >= CUSTOM0 ? customRect(customOf(i)) : new RectF(keyRects[i - KEY0]); r.inset(-5 * density, -5 * density); return r; }
        if (i == MENU) { RectF m = menuRect(); m.inset(-6 * density, -6 * density); return m; }
        float r = i == JOY ? joyR() + 8 * density : i == DPAD ? padR() + 8 * density : faceSpan() + 8 * density;
        return new RectF(cx(i) - r, cy(i) - r, cx(i) + r, cy(i) + r);
    }

    private void arrow(Canvas c, float x, float y, float dx, float dy, float s, boolean on, int color) {
        Path p = new Path();
        p.moveTo(x + dx * s, y + dy * s);
        p.lineTo(x - dx * s + dy * s, y - dy * s + dx * s);
        p.lineTo(x - dx * s - dy * s, y - dy * s - dx * s);
        p.close();
        fill.setColor(on ? withAlpha(ACCENT, 255) : color);
        c.drawPath(p, fill);
    }

    // ---------------------------------------------------------------- input

    boolean confirmHeld() { return facePointer[FA] >= 0 || buttons.isOn("ok"); }
    boolean cancelHeld() { return facePointer[FB] >= 0 || buttons.isOn("cancel"); }
    boolean subHeld() { return facePointer[FX] >= 0 || buttons.isOn("sub"); }

    /** Once per game frame, before the input is read (turbo buttons). */
    void frame() { buttons.frame(); }

    /** A custom button's action goes down or up (PadButtons decides when). */
    private void action(String action, boolean down) {
        int key = PadButtons.keyCode(action);
        if (key != 0) {
            if (down) { listener.keyDown(key); return; }
            for (int i = 0; i < keyCodes.length; i++) if (keyCodes[i] == key && keyPointers[i] >= 0) return; // its automatic button still holds it
            listener.keyUp(key);
            return;
        }
        switch (action) {
            case "ok": if (down) listener.confirm(); break;
            case "cancel": if (down) listener.cancel(); break;
            case "sub": if (down) listener.sub(); break;
            case "menu": if (down) listener.menu(); break;
            case "up": case "down": case "left": case "right": heldDirs.remove(action); if (down) heldDirs.add(action); updateDirection(); break;
            case "mouse0": case "mouse1": case "mouse2": listener.mouseButton(action.charAt(5) - '0', down); break;
            case "fast": listener.fastForward(down); break;
            case "others": if (down) { othersHidden = !othersHidden; reset(); } break;
        }
    }

    /** Releases every control, toggled and turbo buttons too (focus loss, pause, a screen, the editor). */
    void reset() { releaseTouches(); buttons.reset(); }

    /** Releases what fingers hold (a new gesture with no finger left down): toggled buttons stay. */
    private void releaseTouches() {
        touch.cancel();
        realMouse = false;
        mouseTo(0);
        joyPointer = padPointer = menuPointer = cheatsPointer = -1;
        releaseFace(-2);
        for (int i = 0; i < keyPointers.length; i++) releaseKey(i);
        buttons.releaseAll(false);
        knobX = cx(JOY); knobY = cy(JOY);
        joyDX = joyDY = padDX = padDY = 0;
        updateDirection();
    }

    /** Releases face buttons held by finger id (-2: all). Y sends the game's first key. */
    private void releaseFace(int id) {
        for (int b = 0; b < 4; b++) if (facePointer[b] >= 0 && (id == -2 || facePointer[b] == id)) {
            facePointer[b] = -1;
        }
    }

    private static boolean holds(MotionEvent e, int id) {
        for (int i = 0; i < e.getPointerCount(); i++) if (e.getPointerId(i) == id) return true;
        return false;
    }

    /** Releases controls whose finger is no longer part of the event (a lost UP would otherwise leave A held). */
    private void prune(MotionEvent e) {
        for (int b = 0; b < 4; b++) if (facePointer[b] >= 0 && !holds(e, facePointer[b])) releaseFace(facePointer[b]);
        if (menuPointer >= 0 && !holds(e, menuPointer)) menuPointer = -1;
        for (int k = 0; k < keyPointers.length; k++) if (keyPointers[k] >= 0 && !holds(e, keyPointers[k])) releaseKey(k);
        if (joyPointer >= 0 && !holds(e, joyPointer)) releaseStick();
        if (padPointer >= 0 && !holds(e, padPointer)) releasePad();
        for (PadButtons.Button b : buttons.custom) if (b.pointer >= 0 && !holds(e, b.pointer)) buttons.release(b);
        for (int id : touch.fingers()) if (id >= 0 && !holds(e, id)) touch.lost(id);
    }

    private void releaseStick() { joyPointer = -1; knobX = cx(JOY); knobY = cy(JOY); setStick(0, 0); }
    private void releasePad() { padPointer = -1; setPad(0, 0); }

    /** Control under (x, y), nearest first among those within reach; -1 for none. */
    private int controlAt(float x, float y, boolean includeHidden) {
        int best = -1; float bestD = Float.MAX_VALUE;
        for (int i = 0; i < COUNT; i++) {
            if (!visible[i] && !includeHidden) continue;
            float d = dist(x, y, cx(i), cy(i));
            if (i == MENU) { RectF m = menuRect(); m.inset(-8 * density, -8 * density); if (!m.contains(x, y)) continue; }
            else if (d > reach(i)) continue;
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    /** Face button nearest to (x, y) inside the diamond's reach. */
    private int faceAt(float x, float y) {
        int best = -1; float bestD = Float.MAX_VALUE;
        for (int b = 0; b < 4; b++) {
            if (!faceUsed(b)) continue;
            float d = dist(x, y, faceX(b), faceY(b));
            if (d < bestD) { bestD = d; best = b; }
        }
        return bestD <= buttonR() * 1.45f ? best : -1;
    }

    boolean touch(MotionEvent e) {
        if (editing) return editTouch(e);
        if (mouseTouch(e)) return true;
        int action = e.getActionMasked(), index = e.getActionIndex();
        if (action == MotionEvent.ACTION_CANCEL) { reset(); return true; }
        if (action == MotionEvent.ACTION_DOWN) releaseTouches();
        else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_DOWN) prune(e);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                float x = e.getX(index), y = e.getY(index);
                int id = e.getPointerId(index);
                if (tools.contains(x, y)) { listener.pressed(); listener.tools(); return true; }
                PadButtons.Button own = customAt(x, y);
                if (own != null) { if (own.pointer < 0) { listener.pressed(); buttons.press(own, id); } return true; }
                if (othersHidden) { touch.down(id, x, y, e.getEventTime()); return true; }
                if (onCheats(x, y)) { listener.pressed(); cheatsPointer = id; listener.cheats(); return true; }
                int key = keyAt(x, y);
                if (key >= 0) { if (keyPointers[key] < 0) { keyPointers[key] = id; listener.pressed(); listener.keyDown(keyCodes[key]); } return true; }
                int face = visible[FACE] ? faceAt(x, y) : -1;
                if (face >= 0) {
                    listener.pressed();
                    facePointer[face] = id;
                    if (face == FA) listener.confirm();
                    else if (face == FB) listener.cancel();
                    else if (face == FY) listener.menu();
                    return true;
                }
                int control = controlAt(x, y, false);
                if (control == MENU || control == DPAD || control == JOY) listener.pressed();
                switch (control) {
                    case MENU: menuPointer = id; listener.menu(); break;
                    case DPAD: padPointer = id; padDirection(x, y); break;
                    case JOY: joyPointer = id; moveKnob(x, y); break;
                    case FACE: break; // between the buttons
                    default: touch.down(id, x, y, e.getEventTime());
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (e.getPointerId(i) == joyPointer) moveKnob(e.getX(i), e.getY(i));
                    else if (e.getPointerId(i) == padPointer) padDirection(e.getX(i), e.getY(i));
                    else touch.move(e.getPointerId(i), e.getX(i), e.getY(i));
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(index);
                if (id == joyPointer) releaseStick();
                if (id == padPointer) releasePad();
                if (id == menuPointer) menuPointer = -1;
                if (id == cheatsPointer) cheatsPointer = -1;
                touch.up(id, e.getEventTime());
                releaseFace(id);
                for (int k = 0; k < keyPointers.length; k++) if (id == keyPointers[k]) releaseKey(k);
                for (PadButtons.Button b : buttons.custom) if (id == b.pointer) buttons.release(b);
                if (action == MotionEvent.ACTION_UP) releaseTouches();
                return true;
            }
            default: return true;
        }
    }

    private boolean onCheats(float x, float y) { RectF r = pillRect(true); r.inset(-8 * density, -8 * density); return r.contains(x, y); }

    /**
     * A real mouse on the game picture: its buttons are the game's, whatever the touch setting. A left click on a
     * control goes on as a touch (false). Android gives the buttons in the order of Input's bits.
     */
    private boolean mouseTouch(MotionEvent e) {
        if (!e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) return false;
        int action = e.getActionMasked(), down = e.getButtonState() & 7;
        float x = e.getX(), y = e.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            if (down == 0) down = 1;
            boolean control = tools.contains(x, y) || customAt(x, y) != null
                || !othersHidden && (onCheats(x, y) || keyAt(x, y) >= 0 || controlAt(x, y, false) >= 0);
            if (control && down == 1) return false;
            releaseTouches();
            realMouse = !control;
            if (!realMouse) return true;
        }
        if (!realMouse) return false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) down = 0;
        boolean inside = listener.mouseAt(x, y);
        mouseTo(inside ? down : down & mouseButtons); // outside the picture buttons only go up
        if (action == MotionEvent.ACTION_CANCEL) reset(); else if (action == MotionEvent.ACTION_UP) realMouse = false;
        return true;
    }

    private void mouseTo(int down) {
        int changed = mouseButtons ^ down;
        mouseButtons = down;
        for (int b = 0; b < 3; b++) if ((changed >> b & 1) != 0) listener.mouseButton(b, (down >> b & 1) != 0);
    }

    /** A real mouse moves without buttons. */
    boolean hover(MotionEvent e) {
        if (editing || !e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) return false;
        listener.mouseAt(e.getX(), e.getY());
        return true;
    }

    /** Topmost control under (x, y) in the editor. */
    private int itemAt(float x, float y) {
        PadButtons.Button b = customAt(x, y);
        if (b != null) return CUSTOM0 + buttons.custom.indexOf(b);
        int key = keyAt(x, y);
        return key >= 0 ? KEY0 + key : controlAt(x, y, false);
    }

    private boolean editTouch(MotionEvent e) {
        int action = e.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                float x = e.getX(), y = e.getY();
                for (int i = 0; i < editButtons.length; i++) if (editButtons[i].contains(x, y)) { editAction(i); return true; }
                if (editBar.contains(x, y) || editBar2.contains(x, y)) return true;
                selected = itemAt(x, y);
                dragged = false;
                if (selected >= 0) { dragPointer = e.getPointerId(0); dragX = x; dragY = y; dragDX = itemX(selected) - x; dragDY = itemY(selected) - y; }
                layoutEditBar();
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
                if (selected >= 0 && e.getPointerCount() == 2) { pinchStart = spacing(e); pinchSize = itemSize(selected); dragPointer = -1; }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (selected < 0) return true;
                if (e.getPointerCount() >= 2 && pinchStart > 0) {
                    sizeItem(selected, pinchSize * spacing(e) / pinchStart);
                } else if (dragPointer >= 0) {
                    int i = e.findPointerIndex(dragPointer);
                    if (i >= 0 && dist(e.getX(i), e.getY(i), dragX, dragY) > 4 * density) dragged = true; // selecting does not move it
                    if (i >= 0 && dragged) moveItem(selected, (e.getX(i) + dragDX) / w, (e.getY(i) + dragDY) / h);
                }
                if (selected == JOY) { knobX = cx(JOY); knobY = cy(JOY); }
                layoutKeys();
                return true;
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (e.getPointerCount() <= 2) pinchStart = 0;
                if (action != MotionEvent.ACTION_POINTER_UP) dragPointer = -1;
                return true;
            default: return true;
        }
    }

    private void editAction(int i) {
        switch (i) {
            case ADD: listener.pickControl(false); break;
            case HIDDEN: listener.pickControl(true); break;
            case RESET: resetLayout(); selected = -1; break;
            case FLIP: barLow = !barLow; break;
            case DONE: save(); editing = false; selected = -1; reset(); listener.editorClosed(); break;
            case MINUS: sizeItem(selected, itemSize(selected) - 0.1f); break;
            case PLUS: sizeItem(selected, itemSize(selected) + 0.1f); break;
            case SWAP: { // stick and D-pad swap in the same place
                int from = selected, to = from == JOY ? DPAD : JOY;
                fx[to] = fx[from]; fy[to] = fy[from];
                visible[from] = false; visible[to] = true;
                selected = to;
            } break;
            case MODE: buttons.nextMode(customOf(selected)); break;
            case HIDE:
                if (selected >= CUSTOM0) buttons.remove(customOf(selected));
                else if (selected >= KEY0) buttons.key(keyCodes[selected - KEY0]).visible = false;
                else visible[selected] = false;
                selected = -1;
                break;
        }
        knobX = cx(JOY); knobY = cy(JOY);
        layoutKeys(); layoutEditBar();
    }

    private static float spacing(MotionEvent e) { return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); }

    /** D-pad: the sector of the touch (four quarters around the centre) gives the direction; near the centre none. */
    private void padDirection(float x, float y) {
        float dx = x - cx(DPAD), dy = y - cy(DPAD);
        if (Math.hypot(dx, dy) < padR() * 0.18f) return; // keep the last direction in the dead centre
        if (Math.abs(dx) > Math.abs(dy)) setPad(dx < 0 ? -1 : 1, 0); else setPad(0, dy < 0 ? -1 : 1);
    }

    private void moveKnob(float x, float y) {
        float jx = cx(JOY), jy = cy(JOY), r = joyR();
        float dx = x - jx, dy = y - jy, d = (float) Math.hypot(dx, dy), max = r * 0.6f;
        if (d > max) { dx = dx / d * max; dy = dy / d * max; }
        knobX = jx + dx; knobY = jy + dy;
        // Large dead zone, release only well inside it, and hysteresis: the held axis changes only when the other
        // axis clearly dominates, so small finger movements do not flip between directions.
        boolean held = joyDX != 0 || joyDY != 0;
        if (d < r * (held ? 0.35f : 0.45f)) { setStick(0, 0); return; }
        float ax = Math.abs(dx), ay = Math.abs(dy);
        boolean horizontal = held ? (joyDX != 0 ? ay < ax * 1.6f : ax > ay * 1.6f) : ax > ay;
        if (horizontal) setStick(dx < 0 ? -1 : 1, 0); else setStick(0, dy < 0 ? -1 : 1);
    }

    private void setPad(int dx, int dy) { padDX = dx; padDY = dy; updateDirection(); }
    private void setStick(int dx, int dy) { joyDX = dx; joyDY = dy; updateDirection(); }

    /** The game gets one direction: D-pad, stick, swipe or the last direction button pressed. */
    private void updateDirection() {
        if (padDX != 0 || padDY != 0) setDirection(padDX, padDY);
        else if (joyDX != 0 || joyDY != 0) setDirection(joyDX, joyDY);
        else if (swipeDX != 0 || swipeDY != 0) setDirection(swipeDX, swipeDY);
        else {
            String d = heldDirs.isEmpty() ? "" : heldDirs.get(heldDirs.size() - 1);
            setDirection("left".equals(d) ? -1 : "right".equals(d) ? 1 : 0, "up".equals(d) ? -1 : "down".equals(d) ? 1 : 0);
        }
    }

    private void setDirection(int dx, int dy) {
        if (dx == dirX && dy == dirY) return;
        dirX = dx; dirY = dy;
        listener.direction(dx, dy);
    }

    private static float dist(float x, float y, float cx, float cy) { return (float) Math.hypot(x - cx, y - cy); }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
