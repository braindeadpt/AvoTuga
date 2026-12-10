package pt.avotuga.os;

import android.content.Context;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import java.util.Locale;

/**
 * PREGUNTAR: the torch (camera flash as a lamp) and a slower voice for «repite».
 * The slow voice is its own TextToSpeech so the shared speaker keeps its normal pace.
 */
final class AskDevice {
    /** «repite»: noticeably slower than the normal 0.91. */
    private static final float SLOW_RATE = 0.7f;
    private static boolean torchOn;
    private static TextToSpeech slowTts;
    private static boolean slowReady;
    private static String slowPending;

    private AskDevice() {}

    // ---- Torch ----

    /** Switches the torch; false when this phone has no flash or the camera is busy. */
    static synchronized boolean setTorch(Context c, boolean on) {
        CameraManager cm = c.getSystemService(CameraManager.class);
        if (cm == null) return false;
        try {
            for (String id : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(flash)) {
                    cm.setTorchMode(id, on);
                    torchOn = on;
                    return true;
                }
            }
        } catch (CameraAccessException | RuntimeException e) {
            Log.w(AskWeb.TAG, "torch failed: " + e.getClass().getSimpleName());
        }
        return false;
    }

    static synchronized boolean isTorchOn() {
        return torchOn;
    }

    // ---- Slow voice ----

    /** Says the text slowly, interrupting the normal voice. Main thread. */
    static synchronized void speakSlowly(Context c, String text) {
        if (text == null || text.trim().isEmpty()) return;
        VoiceSpeaker.stop();
        String spoken = VoiceSpeaker.humanizePhoneNumbersForSpeech(text);
        if (slowTts == null) {
            slowPending = spoken;
            slowTts = new TextToSpeech(c.getApplicationContext(), status -> {
                synchronized (AskDevice.class) {
                    if (status != TextToSpeech.SUCCESS || slowTts == null) return;
                    slowTts.setLanguage(new Locale("es", "ES"));
                    slowTts.setSpeechRate(SLOW_RATE);
                    slowReady = true;
                    if (slowPending != null) say(slowPending);
                    slowPending = null;
                }
            });
        } else if (slowReady) {
            say(spoken);
        } else {
            slowPending = spoken;
        }
    }

    private static void say(String text) {
        slowTts.speak(text, TextToSpeech.QUEUE_FLUSH, new Bundle(), "ask_slow");
    }

    static synchronized void stopSlow() {
        slowPending = null;
        if (slowTts != null && slowReady) slowTts.stop();
    }
}
