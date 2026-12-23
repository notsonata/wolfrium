package org.wolfnative.sample;

import static org.wolfnative.sample.AppLanguage.tr;

import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The control editor's panel (ui-web PadPicker.jsx): what a new button does, and the hidden controls to bring back. */
final class PadSheets {
    private PadSheets() {}

    /** Prefix of the answer that shows a hidden control; without it the answer is a new button's action. */
    static final String SHOW = "show:";

    /** The keyboard as it is drawn: letters block, function keys, the rest. Every key of WolfKeys.named() once. */
    static final int[][][] KEYBOARD = {
        {{102, 103, 104, 105, 106, 107, 108, 109, 110, 111}, {116, 117, 118, 119, 120, 121, 122, 123, 124, 125},
            {130, 131, 132, 133, 134, 135, 136, 137, 138}, {142, 144, 145, 146, 147, 148, 149, 150, 114}, {101, 115, 129, 156, 157, 128}},
        {{159, 160, 161, 162, 163, 164}, {165, 166, 167, 168, 187, 188}},
        {{112, 126, 127, 143, 139, 151, 152, 153}, {158, 297, 299, 154}},
    };
    private static final int SPACE = 157, ENTER = 128, SHIFT = 142, BACK = 114, RIGHT_SHIFT = 154;

    static String name(String action) {
        switch (action) {
            case "ok": return tr("Confirmar", "Confirm");
            case "cancel": return tr("Cancelar", "Cancel");
            case "sub": return tr("Secundaria", "Sub");
            case "menu": return tr("Menú", "Menu");
            case "up": return tr("Arriba", "Up");
            case "down": return tr("Abajo", "Down");
            case "left": return tr("Izquierda", "Left");
            case "right": return tr("Derecha", "Right");
            case "mouse0": return tr("Clic izquierdo", "Left click");
            case "mouse1": return tr("Clic derecho", "Right click");
            case "mouse2": return tr("Clic central", "Middle click");
            case "fast": return tr("Avance rápido", "Fast-forward");
            case "others": return tr("Ocultar controles", "Hide controls");
            default: {
                int code = PadButtons.keyCode(action);
                return tr("Tecla ", "Key ") + (code == RIGHT_SHIFT ? tr("Shift derecha", "right Shift") : WolfKeys.label(code));
            }
        }
    }

    /** placed: actions with a button on the pad; hidden: id to name; showHidden: opens on the hidden controls. */
    static JSONObject picker(Set<String> placed, int count, Map<String, String> hidden, boolean showHidden, String style) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", "padpicker").put("title", tr("Añadir botón", "Add button"))
                .put("subtitle", tr("Elige qué hace. Después podrás moverlo.", "Pick what it does, then drag it into place.")
                    + (count > 0 ? "  " + count + "/" + PadButtons.LIMIT : ""))
                .put("style", style).put("tab", showHidden && !hidden.isEmpty() ? "hidden" : "actions");
            o.put("actions", new JSONArray()
                .put(group(tr("Juego", "Game"), placed, "ok", "cancel", "sub", "menu"))
                .put(group(tr("Direcciones", "Directions"), placed, "up", "down", "left", "right"))
                .put(group(tr("Ratón", "Mouse"), placed, "mouse0", "mouse1", "mouse2"))
                .put(group(tr("Reproductor", "Player"), placed, "fast", "others").put("wide", true)));
            String[] titles = {null, tr("Teclas de función", "Function keys"), tr("Otras teclas", "Other keys")};
            JSONArray keyboard = new JSONArray();
            for (int g = 0; g < KEYBOARD.length; g++) {
                JSONArray rows = new JSONArray();
                for (int[] row : KEYBOARD[g]) {
                    JSONArray keys = new JSONArray();
                    for (int code : row) keys.put(item("key:" + code, name("key:" + code), placed)
                        .put("wide", code == SPACE ? 4.4 : code == ENTER ? 1.6 : code == SHIFT || code == BACK ? 1.5 : 1));
                    rows.put(keys);
                }
                JSONObject group = new JSONObject().put("rows", rows);
                if (titles[g] != null) group.put("title", titles[g]);
                keyboard.put(group);
            }
            o.put("keyboard", keyboard);
            JSONArray back = new JSONArray();
            for (Map.Entry<String, String> e : hidden.entrySet()) back.put(item(e.getKey(), e.getValue(), placed).put("id", SHOW + e.getKey()).put("on", false));
            o.put("hidden", back);
        } catch (JSONException ignored) { }
        return o;
    }

    private static JSONObject group(String title, Set<String> placed, String... actions) throws JSONException {
        JSONArray items = new JSONArray();
        for (String a : actions) {
            JSONObject it = item(a, name(a), placed);
            if ("fast".equals(a)) it.put("detail", tr("Mientras lo mantienes", "While you hold it"));
            if ("others".equals(a)) it.put("detail", tr("Deja la pantalla libre", "Clears the screen"));
            items.put(it);
        }
        return new JSONObject().put("title", title).put("items", items);
    }

    private static JSONObject item(String id, String label, Set<String> placed) throws JSONException {
        JSONObject it = new JSONObject().put("id", id).put("label", label).put("on", placed.contains(id));
        int code = PadButtons.keyCode(id);
        if (code != 0) it.put("cap", code == RIGHT_SHIFT ? tr("Shift der.", "R Shift") : WolfKeys.label(code));
        return it;
    }
}
