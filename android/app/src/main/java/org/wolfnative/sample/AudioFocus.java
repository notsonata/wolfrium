package org.wolfnative.sample;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;

/** The phone's sound shared with other apps: the game asks for it while it is in front and pauses its music when it loses it. */
final class AudioFocus {
    private final AudioManager manager;
    private final AudioFocusRequest request;
    private final Runnable onGain;
    /** wanted: the game is in front; gone: another app kept the sound, so Android will not give it back by itself. */
    private boolean wanted, lost, gone;

    AudioFocus(Context context, Runnable onLoss, Runnable onGain) {
        this.onGain = onGain;
        manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAcceptsDelayedFocusGain(true) // opened during a call: the music starts when it ends
            .setOnAudioFocusChangeListener(change -> {
                if (!wanted) return;
                if (change == AudioManager.AUDIOFOCUS_GAIN) { lost = gone = false; onGain.run(); }
                else if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    lost = true; gone = change == AudioManager.AUDIOFOCUS_LOSS;
                    onLoss.run();
                } // "can duck": Android lowers the volume itself
            }).build();
    }

    boolean lost() { return lost; }

    void request() {
        wanted = true;
        int result = manager.requestAudioFocus(request);
        lost = result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        gone = result == AudioManager.AUDIOFOCUS_REQUEST_FAILED;
    }

    void abandon() {
        wanted = lost = gone = false;
        manager.abandonAudioFocusRequest(request);
    }

    /** The player is back at the game (window focus) after another app took the sound for good. */
    void retry() {
        if (!wanted || !gone) return;
        request();
        if (!lost) onGain.run();
    }
}
