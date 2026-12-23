package org.wolfnative.sample;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Sound, screen colour and party in a save's "state" object. Null after {@link #read}: the save is older than the field
 * and the caller keeps what it did before ("bgm", the music's file name, is still written for those builds).
 */
final class SaveState {
    static final class Track {
        /** Game-relative file ("" none), its row in the system database (-1 played by file name) and volume in percent. */
        final String file;
        final int number, volume;
        final float pitch;
        Track(String file, int number, int volume, float pitch) { this.file = file; this.number = number; this.volume = volume; this.pitch = pitch; }

        private JSONObject json() throws JSONException {
            return new JSONObject().put("file", file).put("number", number).put("volume", volume).put("pitch", Math.round(pitch * 100));
        }
        private static Track of(JSONObject o) {
            if (o == null) return null;
            return new Track(o.optString("file"), o.optInt("number", -1), Math.max(0, Math.min(100, o.optInt("volume", 100))),
                Math.max(50, Math.min(200, o.optInt("pitch", 100))) / 100f);
        }
    }

    Track music, ambience;
    /** Red, green and blue of command 151, 0..200 (100 normal). */
    int[] tone;
    /** Graphics of members 2..6, and those kept by 270 special 0x70. */
    final List<String> followers = new ArrayList<>(), remembered = new ArrayList<>();
    /** 270 special 0x30/0x40 and 0x90/0xa0. */
    boolean together, following = true;

    void writeTo(JSONObject state) throws JSONException {
        state.put("music", music.json()).put("ambience", ambience.json()).put("tone", new JSONArray(tone))
            .put("followers", new JSONArray(followers)).put("rememberedParty", new JSONArray(remembered))
            .put("partyTogether", together).put("partyFollows", following);
    }

    static SaveState read(JSONObject state) {
        SaveState s = new SaveState();
        s.music = Track.of(state.optJSONObject("music"));
        s.ambience = Track.of(state.optJSONObject("ambience"));
        JSONArray tone = state.optJSONArray("tone");
        if (tone != null) {
            s.tone = new int[3];
            for (int i = 0; i < 3; i++) s.tone[i] = Math.max(0, Math.min(200, tone.optInt(i, 100)));
        }
        names(state.optJSONArray("followers"), s.followers, 5);
        names(state.optJSONArray("rememberedParty"), s.remembered, 6);
        s.together = state.optBoolean("partyTogether", false);
        s.following = state.optBoolean("partyFollows", true);
        return s;
    }

    private static void names(JSONArray from, List<String> to, int most) {
        for (int i = 0; from != null && i < from.length() && i < most; i++) to.add(from.optString(i));
    }
}
