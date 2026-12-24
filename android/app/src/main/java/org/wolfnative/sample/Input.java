package org.wolfnative.sample;

import java.util.HashSet;
import java.util.Set;

/**
 * WOLF key state for "Input Key" (123), "Automatic-Keypress" (125) and "Input Enable/Disable" (126).
 * Command layouts: wolfrpg-map-parser extra/wolf/input_key.hexpat. Behavior: editor manual, Event Command "Input Key".
 * Basic bits (shared by 125/126): 1 Confirm, 2 Cancel, 4 Sub-Key, 16 Down, 32 Left, 64 Right, 128 Up.
 * Keyboard codes are 100 + DirectInput scan code (manual: Enter 128, PrtScr 283, Home 299).
 */
final class Input {
    static final int OK = 1, CANCEL = 2, SUB = 4, DOWN = 16, LEFT = 32, RIGHT = 64, UP = 128, DIRS = DOWN | LEFT | RIGHT | UP;
    /** Keyboard codes produced by the on-screen buttons and hardware keys (Enter/Space/Z, Esc/Backspace/X, Shift). */
    static final int[] OK_KEYS = {128, 157, 144}, CANCEL_KEYS = {101, 114, 145}, SUB_KEYS = {146, 142, 154};

    /** Physically held now; pressed since the last frame (taps shorter than a frame still count once). */
    int held, latched;
    /** State seen by the game this frame and the previous one. */
    int now, before;
    private int autoNext, auto;
    private final Set<Integer> autoKeysNext = new HashSet<>(), autoKeys = new HashSet<>();
    /** Per basic bit: 0 movement and key input OK, 1 movement NO, 2 movement and key input NO. */
    final int[] basicState = new int[8];
    boolean keyboardOff, mouseOff, padOff;
    final Set<Integer> keysOff = new HashSet<>();
    /** Keyboard keys held on the pad's key buttons or a physical keyboard (WOLF codes, UI thread), and quick taps. */
    final Set<Integer> keysHeld = java.util.concurrent.ConcurrentHashMap.newKeySet(), keysTapped = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Integer> keysNow = new HashSet<>(), keysBefore = new HashSet<>();

    /** Frame of the last press of each basic bit, for the wait-for-input repeat. */
    private final long[] pressFrame = new long[8];
    /** Frame in which each bit last fired a wait-for-input read: one press is delivered once, even if the game
     *  reads the key again in the same frame (menus that loop back to Input Key without a wait). */
    private final long[] firedFrame = {-1, -1, -1, -1, -1, -1, -1, -1};
    long frame;
    /** Mouse (touch or real): position in game pixels, buttons held/latched (bits: 0 left, 1 right, 2 middle). */
    int mouseX, mouseY;
    boolean mouseSeen;
    private int mouseHeld, mouseLatched;
    private int mouseMask, previousMouseMask, autoMouseNext;
    private final int[] heldFrames = new int[3];

    /** A click shorter than a frame still counts once. */
    void mousePress(int button) { mouseHeld |= 1 << button; mouseLatched |= 1 << button; }
    void mouseRelease(int button) { mouseHeld &= ~(1 << button); }

    /** 123 mouse modes as measured: buttons 20 left, 21 right, 22 middle. */
    int readMouse(int flags) {
        int mode = flags >>> 16, selected = (flags >>> 4) & 7;
        int active = mode == 2 ? mouseMask & ~previousMouseMask
                   : mode == 3 ? previousMouseMask & ~mouseMask : mouseMask;
        int button = Integer.numberOfTrailingZeros(active & selected);
        if (button >= 3) return 0;
        return mode == 4 ? heldFrames[button] : 20 + button;
    }

    /** 124 "Other" 7-9 (left, right, middle button, 2.22 FUN_00458580): 2 pressed this frame, 1 held, 0 up. */
    int mouseButton(int button) { return (mouseMask >> button & 1) == 0 ? 0 : (previousMouseMask >> button & 1) != 0 ? 1 : 2; }

    /** Basic bits whose current press was taken by an engine window (choice/message); hidden until released. */
    int consumed;

    void press(int bit) { held |= bit; latched |= bit; }
    void release(int bit) { held &= ~bit; }
    void consume(int bit) { consumed |= bit; latched &= ~bit; }

    /**
     * Another game starts (title, load): what 126 disabled works again, and presses or automatic keys (125) not read yet
     * are dropped. Keys physically held stay known as held, so they do not count as a new press.
     */
    void reset() {
        java.util.Arrays.fill(basicState, 0);
        keyboardOff = mouseOff = padOff = false;
        keysOff.clear();
        autoNext = auto = autoMouseNext = 0; autoKeysNext.clear(); autoKeys.clear();
        latched = mouseLatched = 0; keysTapped.clear();
    }

    /** Called once per logic frame before events run. */
    void frame(long frameCount) {
        frame = frameCount;
        before = now;
        auto = autoNext; autoNext = 0;
        autoKeys.clear(); autoKeys.addAll(autoKeysNext); autoKeysNext.clear();
        int physical = devicesOff() ? 0 : held | latched;
        consumed &= held; // released: the next press counts again
        now = ((physical & ~consumed) | auto) & ~disabled(2);
        for (int i = 0; i < 8; i++) if ((now & (1 << i)) != 0 && (before & (1 << i)) == 0) pressFrame[i] = frameCount;
        latched = 0;
        previousMouseMask = mouseMask;
        mouseMask = autoMouseNext | (mouseOff ? 0 : mouseHeld | mouseLatched);
        autoMouseNext = 0;
        for (int i = 0; i < 3; i++)
            heldFrames[i] = (mouseMask & (1 << i)) == 0 ? 0 : heldFrames[i]+1;
        mouseLatched = 0;
        keysBefore.clear(); keysBefore.addAll(keysNow);
        keysNow.clear();
        if (!keyboardOff) { keysNow.addAll(keysHeld); keysNow.addAll(keysTapped); }
        keysTapped.clear();
    }

    private boolean devicesOff() { return keyboardOff && padOff; }

    /** Bits whose state is at least the given level (1 movement NO, 2 key input NO). */
    int disabled(int level) { int m = 0; for (int i = 0; i < 8; i++) if (basicState[i] >= level) m |= 1 << i; return m; }

    boolean movementAllowed(int bit) { return basicState[Integer.numberOfTrailingZeros(bit)] == 0; }

    /** 125. args[0]: byte 3 type (0 basic, 0x10 keyboard, 0x20 mouse), low byte options; args[1] key code. */
    boolean automatic(int flags, int keyCode) {
        int type = (flags >>> 24) & 0xFF;
        if (type == 0) { autoNext |= flags & 0xF7; return true; }
        if (type == 0x20 && (flags & 0xffffff) <= 7) { autoMouseNext |= flags & 7; return true; }
        if (type == 0x10) {
            autoKeysNext.add(keyCode);
            for (int k : OK_KEYS) if (k == keyCode) autoNext |= OK;
            for (int k : CANCEL_KEYS) if (k == keyCode) autoNext |= CANCEL;
            for (int k : SUB_KEYS) if (k == keyCode) autoNext |= SUB;
            return true;
        }
        return false;
    }

    /** 126. args[0]: byte 3 type (0 basic, 0x10 device); basic: byte 0 inputs, byte 1 state; device: byte 0 which, byte 1 disable. */
    boolean toggle(int flags, int keyCode) {
        int type = (flags >>> 24) & 0xFF, b0 = flags & 0xFF, b1 = (flags >> 8) & 0xFF;
        if (type == 0) {
            if (b1 > 2) return false;
            for (int i = 0; i < 8; i++) if ((b0 & (1 << i)) != 0) basicState[i] = b1;
            return true;
        }
        if (type == 0x10) {
            boolean off = b1 != 0;
            switch (b0) {
                case 0: if (off) keysOff.add(keyCode); else keysOff.remove(keyCode); return true;
                case 1: mouseOff = off; return true;
                case 2: padOff = off; return true;
                case 3: keyboardOff = mouseOff = padOff = off; return true;
                default: return false;
            }
        }
        return false;
    }

    /** Whether the bit fires this frame in wait-for-input mode: on press, then repeating (frames first/next) if allowed. */
    boolean waitTrigger(int bit, boolean repeat, int first, int next) {
        if ((now & bit) == 0) return false;
        int i = Integer.numberOfTrailingZeros(bit);
        if (firedFrame[i] == frame) return false;
        long since = frame - pressFrame[i];
        boolean fire = since == 0 || repeat && since >= Math.max(1, first) && (since - Math.max(1, first)) % Math.max(1, next) == 0;
        if (fire) firedFrame[i] = frame;
        return fire;
    }

    /** Keyboard codes that went down this frame, for "wait for input": a key still held from before does not answer. */
    Set<Integer> newKeys() {
        Set<Integer> k = new HashSet<>(keysNow);
        k.removeAll(keysBefore);
        if (!keyboardOff) addBasic(k, now & ~before);
        k.removeAll(keysOff);
        return k;
    }

    private static void addBasic(Set<Integer> k, int bits) {
        if ((bits & OK) != 0) for (int c : OK_KEYS) k.add(c);
        if ((bits & CANCEL) != 0) for (int c : CANCEL_KEYS) k.add(c);
        if ((bits & SUB) != 0) for (int c : SUB_KEYS) k.add(c);
    }

    /** Keyboard codes held this frame (on-screen buttons map to their keyboard keys) plus automatic ones. */
    Set<Integer> keys() {
        Set<Integer> k = new HashSet<>(autoKeys);
        k.addAll(keysNow);
        if (!keyboardOff) addBasic(k, now);
        k.removeAll(keysOff);
        return k;
    }
}
