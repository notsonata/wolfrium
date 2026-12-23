package org.wolfnative.sample;

import android.media.MediaPlayer;
import android.media.SoundPool;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The player's volumes on top of the game's own: remembers the volume the game gave each track and effect stream, so a
 * changed setting applies at once, also in the middle of a fade.
 */
final class SoundMix {
    private final GameSettings settings;
    private final Map<MediaPlayer, Float> tracks = new WeakHashMap<>();
    private final Map<Integer, Float> streams = new HashMap<>();

    SoundMix(GameSettings settings) { this.settings = settings; }

    /** The game sets a track's volume (0..1); key: MUSIC_VOLUME or AMBIENCE_VOLUME. */
    void set(MediaPlayer player, float game, String key) {
        tracks.put(player, game);
        apply(player, key);
    }

    /** A track the game never gave a volume plays at its full volume. */
    void apply(MediaPlayer player, String key) {
        if (player == null) return;
        Float game = tracks.get(player);
        float v = settings.volume(key, game == null ? 1 : game);
        try { player.setVolume(v, v); } catch (IllegalStateException ignored) {}
    }

    int play(SoundPool pool, int sound, float game, float pitch) {
        float v = settings.volume(GameSettings.SOUND_VOLUME, game);
        int stream = pool.play(sound, v, v, 0, 0, pitch);
        streams.put(stream, game);
        return stream;
    }

    /** New settings for what is playing now. */
    void apply(MediaPlayer music, MediaPlayer musicOld, MediaPlayer ambience, MediaPlayer ambienceOld, SoundPool pool, Iterable<Integer> playing) {
        apply(music, GameSettings.MUSIC_VOLUME); apply(musicOld, GameSettings.MUSIC_VOLUME);
        apply(ambience, GameSettings.AMBIENCE_VOLUME); apply(ambienceOld, GameSettings.AMBIENCE_VOLUME);
        if (pool == null) return;
        for (int stream : playing) {
            Float game = streams.get(stream);
            if (game == null) continue;
            float v = settings.volume(GameSettings.SOUND_VOLUME, game);
            pool.setVolume(stream, v, v);
        }
    }
}
