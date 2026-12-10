package pt.avotuga.os;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.util.Log;

/**
 * Who may make sound over whom.
 * - Speech (the voice): transient focus that lets music duck, released when the voice ends.
 * - Alarm (a reminder screen's chime and family recording): its own transient may-duck request
 *   per screen, so speech ending never releases it and it never releases speech.
 * - Media (the radio): full focus; it ducks to DUCK_VOLUME on a duck event and pauses on a
 *   transient loss (a ringing or active call), then resumes.
 */
public final class AudioFocus {
    private static final String TAG = "AbueloFocus";
    /** Volume the radio keeps while the voice talks over it. */
    public static final float DUCK_VOLUME = 0.3f;

    private static AudioFocusRequest speechRequest;

    private AudioFocus() {}

    /** Takes transient, may-duck focus for an utterance or chime (idempotent). Pair with releaseSpeech. */
    public static synchronized boolean speech(Context c) {
        AudioManager am = audio(c);
        if (am == null) return false;
        if (speechRequest == null) {
            speechRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setOnAudioFocusChangeListener(change -> { })
                    .build();
        }
        try {
            return am.requestAudioFocus(speechRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (RuntimeException e) {
            Log.w(TAG, "speech focus refused", e);
            return false;
        }
    }

    /** Gives speech focus back. Safe to call more than once. */
    public static synchronized void releaseSpeech(Context c) {
        if (speechRequest == null) return;
        AudioManager am = audio(c);
        if (am == null) return;
        try {
            am.abandonAudioFocusRequest(speechRequest);
        } catch (RuntimeException e) {
            Log.w(TAG, "speech focus release failed", e);
        }
    }

    /**
     * Transient, may-duck focus for one reminder screen (its chime and the family recording).
     * Each call makes its own request, so the shared speech focus ending (or another screen
     * ending) never gives the radio its volume back while this one still sounds. Returns the
     * request to pass to abandon, or null.
     */
    public static AudioFocusRequest requestAlarm(Context c) {
        AudioManager am = audio(c);
        if (am == null) return null;
        AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .setOnAudioFocusChangeListener(change -> { })
                .build();
        try {
            return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? req : null;
        } catch (RuntimeException e) {
            Log.w(TAG, "alarm focus refused", e);
            return null;
        }
    }

    /** Full focus for a music stream such as the radio. Returns the request to pass to abandon, or null. */
    public static AudioFocusRequest requestMedia(Context c, AudioManager.OnAudioFocusChangeListener listener) {
        AudioManager am = audio(c);
        if (am == null) return null;
        AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(listener)
                .build();
        try {
            return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_FAILED ? null : req;
        } catch (RuntimeException e) {
            Log.w(TAG, "media focus refused", e);
            return null;
        }
    }

    public static void abandon(Context c, AudioFocusRequest request) {
        AudioManager am = audio(c);
        if (am == null || request == null) return;
        try {
            am.abandonAudioFocusRequest(request);
        } catch (RuntimeException e) {
            Log.w(TAG, "focus release failed", e);
        }
    }

    private static AudioManager audio(Context c) {
        return (AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
    }
}
