package org.wolfnative.sample;

import static org.junit.Assert.assertEquals;

import android.view.KeyEvent;
import org.junit.Test;

public class HardwareKeysTest {
    private final HardwareKeys keys = new HardwareKeys();

    @Test public void releasingOneDirectionKeepsTheOther() {
        keys.down(KeyEvent.KEYCODE_DPAD_LEFT);
        keys.down(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(Input.RIGHT, keys.directionHeld());
        keys.up(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals(Input.RIGHT, keys.directionHeld());
        keys.down(KeyEvent.KEYCODE_NUMPAD_8);
        assertEquals(Input.UP, keys.directionHeld());
        keys.up(KeyEvent.KEYCODE_NUMPAD_8);
        assertEquals(Input.RIGHT, keys.directionHeld());
        keys.up(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(0, keys.directionHeld());
    }

    @Test public void anInputLastsUntilItsLastKeyIsReleased() {
        keys.down(KeyEvent.KEYCODE_Z); keys.down(KeyEvent.KEYCODE_ENTER); keys.down(KeyEvent.KEYCODE_C);
        keys.up(KeyEvent.KEYCODE_Z);
        assertEquals(Input.OK | Input.SUB, keys.basicHeld());
        keys.up(KeyEvent.KEYCODE_ENTER);
        assertEquals(Input.SUB, keys.basicHeld());
        keys.clear();
        assertEquals(0, keys.basicHeld());
    }

    /** Codes of the manual's keyboard picture (Ev_key_getkey_nanami.png). */
    @Test public void keyboardCodesOfTheManual() {
        int[][] codes = {{KeyEvent.KEYCODE_CTRL_LEFT, 129}, {KeyEvent.KEYCODE_CTRL_RIGHT, 257}, {KeyEvent.KEYCODE_ALT_LEFT, 156},
            {KeyEvent.KEYCODE_CAPS_LOCK, 158}, {KeyEvent.KEYCODE_COMMA, 151}, {KeyEvent.KEYCODE_PERIOD, 152}, {KeyEvent.KEYCODE_SLASH, 153},
            {KeyEvent.KEYCODE_NUMPAD_7, 171}, {KeyEvent.KEYCODE_NUMPAD_5, 176}, {KeyEvent.KEYCODE_NUMPAD_3, 181}, {KeyEvent.KEYCODE_NUMPAD_0, 182},
            {KeyEvent.KEYCODE_A, 130}, {KeyEvent.KEYCODE_F12, 188}};
        for (int[] c : codes) assertEquals(c[1], WolfKeys.fromAndroid(c[0]));
    }
}
