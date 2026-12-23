package org.wolfnative.sample;

import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * WOLF keyboard key codes (official manual, Help/04ev_keyinput.html, image Ev_key_getkey_nanami.png) and the keys a
 * game reads with "Input Key: keyboard, specific key" (123 type 1, flag 0x1000). The on-screen pad shows a button
 * for each of those keys that Confirm, Cancel, Sub and the directions do not already give, so games driven by letter
 * keys (My Cool Maid: A/S/D/F/Q/W) can be played without a keyboard.
 */
final class WolfKeys {
    private static final Map<Integer, String> NAMES = new HashMap<>();
    private static final Map<Integer, Integer> ANDROID = new HashMap<>();

    static {
        String letters = "QWERTYUIOP";
        for (int i = 0; i < letters.length(); i++) name(116 + i, String.valueOf(letters.charAt(i)));
        letters = "ASDFGHJKL";
        for (int i = 0; i < letters.length(); i++) name(130 + i, String.valueOf(letters.charAt(i)));
        letters = "ZXCVBNM";
        for (int i = 0; i < letters.length(); i++) name(144 + i, String.valueOf(letters.charAt(i)));
        for (int i = 1; i <= 9; i++) name(101 + i, String.valueOf(i));
        name(111, "0");
        for (int i = 1; i <= 10; i++) name(158 + i, "F" + i);
        name(187, "F11"); name(188, "F12");
        name(101, "Esc"); name(114, "Back"); name(115, "Tab"); name(128, "Enter"); name(129, "Ctrl"); name(142, "Shift");
        name(154, "Shift"); name(156, "Alt"); name(157, "Space"); name(158, "Caps"); name(112, "-"); name(126, "["); name(127, "]");
        name(139, ";"); name(151, ","); name(152, "."); name(153, "/"); name(143, "\\"); name(297, "Pause"); name(299, "Home");
        for (int i = 0; i < 26; i++) {
            char c = (char) ('A' + i);
            for (Map.Entry<Integer, String> e : NAMES.entrySet()) if (e.getValue().equals(String.valueOf(c))) ANDROID.put(KeyEvent.KEYCODE_A + i, e.getKey());
        }
        for (int i = 1; i <= 9; i++) ANDROID.put(KeyEvent.KEYCODE_0 + i, 101 + i);
        ANDROID.put(KeyEvent.KEYCODE_0, 111);
        for (int i = 0; i < 10; i++) ANDROID.put(KeyEvent.KEYCODE_F1 + i, 159 + i);
        ANDROID.put(KeyEvent.KEYCODE_F11, 187); ANDROID.put(KeyEvent.KEYCODE_F12, 188);
        int[][] others = {
            {KeyEvent.KEYCODE_TAB, 115}, {KeyEvent.KEYCODE_CTRL_LEFT, 129}, {KeyEvent.KEYCODE_CTRL_RIGHT, 257},
            {KeyEvent.KEYCODE_ALT_LEFT, 156}, {KeyEvent.KEYCODE_ALT_RIGHT, 284}, {KeyEvent.KEYCODE_CAPS_LOCK, 158},
            {KeyEvent.KEYCODE_BREAK, 297}, {KeyEvent.KEYCODE_MOVE_HOME, 299}, {KeyEvent.KEYCODE_SCROLL_LOCK, 170}, {KeyEvent.KEYCODE_NUM_LOCK, 169},
            {KeyEvent.KEYCODE_MINUS, 112}, {KeyEvent.KEYCODE_LEFT_BRACKET, 126}, {KeyEvent.KEYCODE_RIGHT_BRACKET, 127},
            {KeyEvent.KEYCODE_SEMICOLON, 139}, {KeyEvent.KEYCODE_COMMA, 151}, {KeyEvent.KEYCODE_PERIOD, 152}, {KeyEvent.KEYCODE_SLASH, 153},
            {KeyEvent.KEYCODE_BACKSLASH, 143}, {KeyEvent.KEYCODE_NUMPAD_7, 171}, {KeyEvent.KEYCODE_NUMPAD_8, 172}, {KeyEvent.KEYCODE_NUMPAD_9, 173},
            {KeyEvent.KEYCODE_NUMPAD_SUBTRACT, 174}, {KeyEvent.KEYCODE_NUMPAD_4, 175}, {KeyEvent.KEYCODE_NUMPAD_5, 176}, {KeyEvent.KEYCODE_NUMPAD_6, 177},
            {KeyEvent.KEYCODE_NUMPAD_ADD, 178}, {KeyEvent.KEYCODE_NUMPAD_1, 179}, {KeyEvent.KEYCODE_NUMPAD_2, 180}, {KeyEvent.KEYCODE_NUMPAD_3, 181},
            {KeyEvent.KEYCODE_NUMPAD_0, 182}, {KeyEvent.KEYCODE_NUMPAD_DOT, 183}, {KeyEvent.KEYCODE_NUMPAD_DIVIDE, 281}, {KeyEvent.KEYCODE_NUMPAD_MULTIPLY, 155}};
        for (int[] o : others) ANDROID.put(o[0], o[1]);
    }

    private static void name(int code, String label) { NAMES.put(code, label); }

    static String label(int code) { String n = NAMES.get(code); return n != null ? n : String.valueOf(code); }

    /** Every key with a name, by code. */
    static java.util.Set<Integer> named() { return new TreeSet<>(NAMES.keySet()); }

    /** WOLF code of a physical key of an attached keyboard, or 0. */
    static int fromAndroid(int keyCode) { Integer c = ANDROID.get(keyCode); return c == null ? 0 : c; }

    /** Codes the game asks for one by one (123 keyboard + specific), minus those the pad already gives. */
    static List<Integer> used(JSONArray commonEvents, JSONArray maps) {
        TreeSet<Integer> codes = new TreeSet<>();
        if (commonEvents != null) for (int i = 0; i < commonEvents.length(); i++) scan(commonEvents.optJSONObject(i), codes);
        if (maps != null) for (int i = 0; i < maps.length(); i++) {
            JSONArray split = maps.optJSONObject(i) == null ? null : maps.optJSONObject(i).optJSONArray("keyCodes");
            for (int k = 0; split != null && k < split.length(); k++) codes.add(split.optInt(k)); // split map (WolfConverter)
            JSONArray events = maps.optJSONObject(i) == null ? null : maps.optJSONObject(i).optJSONArray("events");
            for (int e = 0; events != null && e < events.length(); e++) {
                JSONArray pages = events.optJSONObject(e) == null ? null : events.optJSONObject(e).optJSONArray("pages");
                for (int p = 0; pages != null && p < pages.length(); p++) scan(pages.optJSONObject(p), codes);
            }
        }
        for (int[] given : new int[][]{Input.OK_KEYS, Input.CANCEL_KEYS, Input.SUB_KEYS}) for (int c : given) codes.remove(c);
        codes.removeIf(c -> c >= 300 || !NAMES.containsKey(c)); // arrows (300-308), gamepad (301+) and unnamed keys
        return new ArrayList<>(codes);
    }

    private static void scan(JSONObject owner, TreeSet<Integer> codes) {
        JSONArray cmds = owner == null ? null : owner.optJSONArray("commands");
        for (int i = 0; cmds != null && i < cmds.length(); i++) {
            JSONObject c = cmds.optJSONObject(i);
            if (c == null || c.optInt("code") != 123) continue;
            JSONArray a = c.optJSONArray("args");
            int flags = a == null ? 0 : a.optInt(1, 0);
            if (((flags >> 8) & 15) == 1 && (flags & 0x1000) != 0 && a.length() > 2) codes.add(a.optInt(2));
        }
    }
}
