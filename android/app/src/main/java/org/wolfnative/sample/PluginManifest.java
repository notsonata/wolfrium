package org.wolfnative.sample;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** plugin.json, read as untrusted input: anything of the wrong type is left out; only a bad file or id is an error. */
public final class PluginManifest {
    static final int MAX_RULES = 200;
    private static final Pattern ID = Pattern.compile("[a-z0-9._-]{1,64}");

    /** One "textRegex" entry; regex is null when the pattern is not valid. */
    static final class Rule {
        final String find, replace;
        final SafeRegex regex;
        Rule(String find, String replace, SafeRegex regex) { this.find = find; this.replace = replace; this.regex = regex; }
    }

    public final String id, name, version, author, description;
    public final int priority;
    /** Allow-listed settings with valid values, in game.json's own form. */
    final Map<String, Object> config = new LinkedHashMap<>();
    final Map<String, String> text;
    final List<Rule> rules = new ArrayList<>();
    /** Left out while reading: names of settings, and number of text rules. */
    final List<String> ignoredConfig = new ArrayList<>();
    int ignoredRules;

    static boolean validId(String id) { return id != null && ID.matcher(id).matches() && !id.equals(".") && !id.equals(".."); }

    static PluginManifest parse(byte[] bytes) throws PluginException {
        String source = new String(bytes, StandardCharsets.UTF_8);
        if (source.startsWith("\uFEFF")) source = source.substring(1);
        JSONObject o;
        try { o = new JSONObject(source); }
        catch (JSONException e) { throw new PluginException(PluginException.Kind.BAD_MANIFEST, cut(e.getMessage(), 200), e); }
        catch (StackOverflowError e) { throw new PluginException(PluginException.Kind.BAD_MANIFEST, null, e); } // thousands of nested brackets
        Object id = o.opt("id");
        if (!(id instanceof String) || !validId((String) id)) throw new PluginException(PluginException.Kind.BAD_ID, id == null ? null : cut(id.toString(), 80));
        return new PluginManifest((String) id, o);
    }

    /** Line under the name in the lists: version, author and description. */
    public String detail() {
        StringBuilder s = new StringBuilder();
        for (String part : new String[]{version, author, description}) if (!part.isEmpty()) s.append(s.length() == 0 ? "" : " · ").append(part);
        return s.length() == 0 ? null : s.toString();
    }

    /** An installed plugin whose plugin.json can no longer be read: listed (so it can be removed), but does nothing. */
    static PluginManifest unreadable(String id) { return new PluginManifest(id, new JSONObject()); }

    private PluginManifest(String id, JSONObject o) {
        this.id = id;
        String title = string(o, "name", 100);
        name = title.isEmpty() ? id : title;
        version = string(o, "version", 40); author = string(o, "author", 100); description = string(o, "description", 500);
        priority = o.opt("priority") instanceof Integer ? (Integer) o.opt("priority") : 0;
        JSONObject settings = o.optJSONObject("config");
        if (settings != null) for (Iterator<String> it = settings.keys(); it.hasNext(); ) {
            String key = it.next();
            Object value = setting(key, settings.opt(key));
            if (value == null) ignoredConfig.add(cut(key, 40)); else config.put(key, value);
        }
        JSONObject strings = o.optJSONObject("text");
        Map<String, String> exact = strings == null ? Collections.emptyMap() : new LinkedHashMap<>();
        if (strings != null) for (Iterator<String> it = strings.keys(); it.hasNext(); ) {
            String key = it.next();
            Object value = strings.opt(key);
            if (key.isEmpty() || !(value instanceof String) || ((String) value).length() > PluginText.MAX_OUTPUT) ignoredRules++;
            else exact.put(key.replace("\r", ""), (String) value);
        }
        text = exact;
        JSONArray list = o.optJSONArray("textRegex");
        if (list != null) for (int i = 0; i < list.length(); i++) {
            JSONObject r = i < MAX_RULES ? list.optJSONObject(i) : null;
            Object find = r == null ? null : r.opt("find"), replace = r == null ? null : r.opt("replace");
            if (!(find instanceof String) || !(replace instanceof String)) { ignoredRules++; continue; }
            SafeRegex regex = null;
            try { regex = SafeRegex.compile((String) find, (String) replace); }
            catch (SafeRegex.SyntaxException e) { ignoredRules++; }
            rules.add(new Rule((String) find, (String) replace, regex));
        }
    }

    /**
     * The value of an allowed game.json setting, or null. Only settings read once at load that cannot break the
     * converted data; screen and tile size are not here on purpose.
     */
    private static Object setting(String key, Object value) {
        switch (key) {
            case "textPadding": case "lineSpacing": // one byte each in Game.dat
                return integer(value, 0, 255) ? value : null;
            case "textCodePage":
                return integer(value, 932, 932) || integer(value, 1252, 1252) || integer(value, 65001, 65001) ? value : null;
            case "playerVersion": // the builds loadData accepts; the family is checked in apply()
                return integer(value, 220, 220) || integer(value, 222, 222) || integer(value, 300, 399) ? value : null;
            case "fonts": {
                if (!(value instanceof JSONArray)) return null;
                JSONArray a = (JSONArray) value;
                if (a.length() < 1 || a.length() > 4) return null;
                for (int i = 0; i < a.length(); i++) if (!(a.opt(i) instanceof String) || ((String) a.opt(i)).length() > 200) return null;
                return a;
            }
            case "moveSpeeds": { // seven pairs, as MoveUnits.table reads them
                if (!(value instanceof JSONArray)) return null;
                JSONArray a = (JSONArray) value;
                if (a.length() != 14) return null;
                for (int i = 0; i < 14; i++) if (!integer(a.opt(i), 1, 65535)) return null;
                return a;
            }
            default: return null;
        }
    }

    /** Writes this plugin's settings over game.json's. An empty font name keeps the game's font of that slot. */
    void apply(JSONObject game) {
        for (Map.Entry<String, Object> e : config.entrySet()) try {
            Object value = e.getValue();
            if (e.getKey().equals("playerVersion") && ((Integer) value >= 300) != "wolf3".equals(game.optString("formatFamily"))) continue;
            if (e.getKey().equals("fonts")) {
                JSONArray own = game.optJSONArray("fonts"), mine = (JSONArray) value, merged = new JSONArray();
                for (int i = 0; i < Math.max(own == null ? 0 : own.length(), mine.length()); i++)
                    merged.put(!mine.optString(i, "").trim().isEmpty() ? mine.optString(i) : own == null ? "" : own.optString(i, ""));
                value = merged;
            }
            game.put(e.getKey(), value);
        } catch (JSONException ignored) { /* the values were checked when read */ }
    }

    private static boolean integer(Object v, int min, int max) { return v instanceof Integer && (Integer) v >= min && (Integer) v <= max; }
    private static String string(JSONObject o, String key, int max) { return o.opt(key) instanceof String ? cut(((String) o.opt(key)).trim(), max) : ""; }
    static String cut(String s, int max) { return s == null || s.length() <= max ? s : s.substring(0, max) + "…"; }
}
