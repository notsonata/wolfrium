package org.wolfnative.sample;

import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * Keys held on a physical keyboard or gamepad, as WOLF's basic inputs. Assignments of the official manual ("Operation"):
 * Confirm Enter, Space, Z; Cancel Esc, X, numpad 0, Backspace, Insert (and Delete, "Input Key" page); Sub Shift, C;
 * directions arrows and numpad 8/2/4/6. Several keys may give the same input: it lasts until the last one is released.
 */
final class HardwareKeys {
    /** Android key codes, oldest first. */
    private final List<Integer> held = new ArrayList<>();

    /** Input.OK, CANCEL or SUB, or 0. */
    static int basic(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_Z: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_BUTTON_A: return Input.OK;
            case KeyEvent.KEYCODE_X: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_DEL: case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_INSERT: case KeyEvent.KEYCODE_NUMPAD_0: case KeyEvent.KEYCODE_BUTTON_B: return Input.CANCEL;
            case KeyEvent.KEYCODE_C: case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT: case KeyEvent.KEYCODE_BUTTON_X: return Input.SUB;
            default: return 0;
        }
    }

    /** Input.LEFT, RIGHT, UP or DOWN, or 0. */
    static int direction(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_NUMPAD_4: return Input.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_NUMPAD_6: return Input.RIGHT;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_NUMPAD_8: return Input.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_NUMPAD_2: return Input.DOWN;
            default: return 0;
        }
    }

    void down(int key) { if (!held.contains(key)) held.add(key); }
    void up(int key) { held.remove((Integer) key); }
    void clear() { held.clear(); }

    /** The basic inputs held now. */
    int basicHeld() { int bits = 0; for (int key : held) bits |= basic(key); return bits; }

    /** The last direction pressed among those still held, or 0: releasing Left while Right is down keeps going right. */
    int directionHeld() {
        for (int i = held.size() - 1; i >= 0; i--) { int d = direction(held.get(i)); if (d != 0) return d; }
        return 0;
    }
}
