package org.wolfnative.sample;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Text replacement of the enabled plugins, for messages, choices and string pictures. An exact original (tried before
 * the variables are expanded, then after) comes first; every regex then runs on the expanded text. Game thread only.
 */
final class PluginText {
    static final int MAX_INPUT = 4096, MAX_OUTPUT = 16384, CACHED = 512;
    /** Regex steps for one text: one rule, and all rules together. A rule over either limit is switched off. */
    static final int RULE_STEPS = 200000, TEXT_STEPS = 1000000;

    private static final class Active {
        final String plugin;
        final PluginManifest.Rule rule;
        Active(String plugin, PluginManifest.Rule rule) { this.plugin = plugin; this.rule = rule; }
    }

    private final Map<String, String> exact = new HashMap<>();
    private final List<Active> rules = new ArrayList<>();
    private final Consumer<String> record;
    private final LinkedHashMap<String, String> done = new LinkedHashMap<String, String>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > CACHED; }
    };

    /** Null when no plugin replaces text. plugins: enabled ones, highest priority first (it wins for the same text). */
    static PluginText of(List<PluginManifest> plugins, Consumer<String> record) {
        PluginText t = new PluginText(plugins, record);
        return t.exact.isEmpty() && t.rules.isEmpty() ? null : t;
    }

    private PluginText(List<PluginManifest> plugins, Consumer<String> record) {
        this.record = record;
        int dropped = 0;
        for (PluginManifest p : plugins) {
            for (Map.Entry<String, String> e : p.text.entrySet()) exact.putIfAbsent(e.getKey(), e.getValue());
            for (PluginManifest.Rule r : p.rules) {
                if (r.regex == null) record.accept(AppLanguage.tr("Plugin " + p.name + ": expresión no válida: ", "Plugin " + p.name + ": invalid expression: ") + PluginManifest.cut(r.find, 80));
                else if (rules.size() < PluginManifest.MAX_RULES) rules.add(new Active(p.name, r));
                else dropped++;
            }
        }
        if (dropped > 0) record.accept(AppLanguage.tr("Plugins: reglas de texto de más, sin usar: ", "Plugins: text rules over the limit, not used: ") + dropped);
    }

    /** The text to show for a game string; expand is the engine's variable expansion. */
    String show(String raw, UnaryOperator<String> expand) {
        String found = find(raw);
        String text = expand.apply(found != null ? found : raw);
        if (found == null && (found = find(text)) != null) text = expand.apply(found);
        return rules.isEmpty() || text.isEmpty() || text.length() > MAX_INPUT ? text : filtered(text);
    }

    /**
     * The options of a Show Choices command. raw: its strings; shown: the ones on screen, expanded (empty ones are not
     * shown, see Interpreter case 102). The number of options never changes.
     */
    String[] choices(String[] raw, String[] shown, UnaryOperator<String> expand) {
        String[] out = shown.clone();
        int k = 0;
        for (String r : raw) if (k < out.length && !expand.apply(r).isEmpty()) out[k++] = show(r, expand);
        return out;
    }

    /** Keys are stored without carriage returns: the game's line breaks may be \r\n. */
    private String find(String s) { return exact.isEmpty() ? null : exact.get(s.indexOf('\r') < 0 ? s : s.replace("\r", "")); }

    private String filtered(String text) {
        String cached = done.get(text);
        if (cached != null) return cached;
        String out = text;
        int left = TEXT_STEPS, most = 0;
        Active slowest = null;
        for (int i = 0; i < rules.size(); i++) {
            Active a = rules.get(i);
            if (out.length() > MAX_INPUT) break;
            boolean over = false;
            try { out = a.rule.regex.replaceAll(out, Math.min(RULE_STEPS, left), MAX_OUTPUT); }
            catch (SafeRegex.LimitException e) { over = true; }
            int used = a.rule.regex.used;
            left -= used;
            if (used > most) { most = used; slowest = a; }
            if (left <= 0) { disable(slowest); break; }
            if (over) { disable(a); i--; }
        }
        done.put(text, out);
        return out;
    }

    private void disable(Active a) {
        rules.remove(a);
        record.accept(AppLanguage.tr("Plugin " + a.plugin + ": regla de texto desactivada por ser demasiado lenta: ", "Plugin " + a.plugin + ": text rule turned off because it is too slow: ") + PluginManifest.cut(a.rule.find, 80));
    }
}
