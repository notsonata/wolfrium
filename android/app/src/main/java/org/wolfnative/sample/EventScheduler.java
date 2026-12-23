package org.wolfnative.sample;

import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

/** Event phases shared between the Android player and the desktop replay. */
final class EventScheduler {
    private boolean opening;

    void reset(boolean newGame) { opening = newGame; }

    void step(Map<Integer, Interpreter> maps, Runnable mapPass, Runnable mainPass,
              Map<Integer, Interpreter> commons, Runnable commonPass) {
        boolean mapOnly = opening;
        opening = false;
        for (Interpreter in : maps.values()) in.frame();
        mapPass.run();
        // Fresh start only. Recorded S1 begins 22, then 13 or 43.
        // No evidence for replaying the opening pass on transfers or restored saves.
        if (mapOnly) return;
        mainPass.run();
        for (Interpreter in : commons.values()) in.frame();
        commonPass.run();
    }

    static boolean active(JSONObject ce, Memory memory, int mapId) {
        Memory.Ctx ctx = new Memory.Ctx(mapId, -1, ce.optInt("id"));
        return Memory.compare(memory.get(ce.optInt("variable"), ctx), memory.get(ce.optInt("value"), ctx),
                ce.optInt("condition") >> 4);
    }

    interface Runner { void run(Interpreter in); }

    /** Sample every common trigger before any common executes. An inactive waiting event is cancelled. */
    static void parallelCommons(Interpreter.Host host, Memory memory, int mapId, JSONArray events,
                                Map<Integer, Interpreter> running, Set<Integer> halted, Runner runner) throws JSONException {
        boolean[] eligible = new boolean[events.length()];
        for (int i = 0; i < eligible.length; i++) {
            JSONObject ce = events.getJSONObject(i);
            int trigger = ce.optInt("condition") & 15, id = ce.getInt("id");
            // Trigger 3 is unconditional, even if an old comparison is still stored.
            eligible[i] = trigger == 3 || (trigger == 2 && active(ce, memory, mapId));
            if (!eligible[i]) {
                Interpreter old = running.remove(id);
                if (old != null) old.abort();
            }
        }
        for (int i = 0; i < eligible.length; i++) {
            if (!eligible[i]) continue;
            JSONObject ce = events.getJSONObject(i);
            int id = ce.getInt("id");
            if (halted.contains(id)) continue;
            Interpreter in = running.get(id);
            if (in == null) {
                in = new Interpreter(host, AppLanguage.tr("Común paralelo ", "Parallel common ") + id + " " + ce.optString("name"), true,
                        ce.getJSONArray("commands"), new Memory.Ctx(mapId, -1, id));
                running.put(id, in);
            }
            runner.run(in);
            if (in.finished()) running.remove(id);
        }
    }
}
