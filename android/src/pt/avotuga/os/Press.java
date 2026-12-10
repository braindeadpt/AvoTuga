package pt.avotuga.os;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * The press machinery behind every key (used through Ui): the Raku-Raku palm filter, the delayed
 * pressed look, the per-view repeat guard, the GuardedRoot lock, click plus haptic, and onClick
 * for TalkBack. State lives in a tag on the view, so it dies with the view.
 */
final class Press {
    private Press() {}

    /** Per-view press state: kept across restyles, so the repeat guard survives a key being redrawn. */
    private static final class State {
        Drawable rest;
        Drawable pressed;
        float restTranslation;
        /** False for an unavailable key: it shows no travel when pressed. */
        boolean sinks = true;
        /** True while the key must not answer at all (a pager waiting for its page): no click, no look. */
        boolean inert;
        long guardMs = Ui.REPEAT_GUARD_MS;
        Runnable onPress;
        long downAt;
        long lastFire = Long.MIN_VALUE / 2;
        boolean down;
        Runnable showPressed;
    }

    private static State state(View v) {
        Object tag = v.getTag(R.id.kit_press);
        if (tag instanceof State) return (State) tag;
        State s = new State();
        v.setTag(R.id.kit_press, s);
        return s;
    }

    @SuppressLint("ClickableViewAccessibility")
    static void bind(View v, Drawable rest, Drawable pressed, float restTranslation, Runnable onPress) {
        Context c = v.getContext();
        State s = state(v);
        if (s.showPressed != null) v.removeCallbacks(s.showPressed);
        s.rest = rest;
        s.pressed = pressed;
        s.restTranslation = restTranslation;
        s.onPress = onPress;
        s.down = false;
        showRest(v, s);
        v.setClickable(true);
        v.setFocusable(true);
        FitCheck.watchOnAttachOnce(v);

        final int slop = Ui.dp(c, Ui.RELEASE_SLOP_DP);
        v.setOnTouchListener((view, event) -> {
            State st = state(view);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (st.inert || GuardedRoot.isLocked(view)) return true;
                st.down = true;
                st.downAt = SystemClock.uptimeMillis();
                st.showPressed = () -> {
                    if (st.down) showPressed(view, st);
                };
                view.postDelayed(st.showPressed, Ui.RAKU_MIN_PRESS_MS);
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                boolean wasDown = st.down;
                releaseLook(view, st);
                long held = SystemClock.uptimeMillis() - st.downAt;
                if (wasDown && inside(view, event, slop) && held >= Ui.RAKU_MIN_PRESS_MS) fire(view, st);
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                releaseLook(view, st);
                return true;
            }
            return true; // the whole gesture is ours, so a finger tap never also reaches onClick
        });
        // TalkBack, Switch Access and the keyboard "click" through performClick(), not touches,
        // and their synthetic tap is shorter than the 55 ms palm filter: answer them here.
        v.setOnClickListener(view -> fire(view, state(view)));
    }

    static void updateLook(View v, Drawable rest, Drawable pressed, float restTranslation, boolean sinks) {
        State s = state(v);
        s.rest = rest;
        s.pressed = pressed;
        s.restTranslation = restTranslation;
        s.sinks = sinks;
        if (!s.down) showRest(v, s);
    }

    static void setRepeatGuardMs(View v, long ms) {
        state(v).guardMs = Math.max(0L, ms);
    }

    static void setInert(View v, boolean inert) {
        State s = state(v);
        s.inert = inert;
        if (inert && s.down) releaseLook(v, s);
    }

    @SuppressLint("ClickableViewAccessibility")
    static void onTap(View v, Runnable onTap) {
        State s = state(v);
        s.onPress = onTap;
        final int slop = Ui.dp(v.getContext(), Ui.RELEASE_SLOP_DP);
        v.setClickable(true);
        v.setOnTouchListener((view, event) -> {
            State st = state(view);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (st.inert || GuardedRoot.isLocked(view)) return true;
                st.down = true;
                st.downAt = SystemClock.uptimeMillis();
            } else if (action == MotionEvent.ACTION_UP) {
                if (st.down && inside(view, event, slop)
                        && SystemClock.uptimeMillis() - st.downAt >= Ui.RAKU_MIN_PRESS_MS) {
                    fire(view, st);
                }
                st.down = false;
            } else if (action == MotionEvent.ACTION_CANCEL) {
                st.down = false;
            }
            return true;
        });
        v.setOnClickListener(view -> fire(view, state(view)));
    }

    private static boolean inside(View view, MotionEvent event, int slop) {
        return event.getX() >= -slop && event.getX() <= view.getWidth() + slop
                && event.getY() >= -slop && event.getY() <= view.getHeight() + slop;
    }

    private static void fire(View view, State st) {
        if (st.inert || GuardedRoot.isLocked(view)) return;
        long now = SystemClock.uptimeMillis();
        if (now - st.lastFire < st.guardMs) return;
        st.lastFire = now;
        feedback(view);
        if (st.onPress != null) st.onPress.run();
    }

    static void feedback(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        AudioManager am = (AudioManager) v.getContext().getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                am.playSoundEffect(AudioManager.FX_KEY_CLICK, 1.0f);
            } catch (RuntimeException ignored) {
                // no click sound on this device: the vibration still confirms the press
            }
        }
    }

    private static void releaseLook(View view, State st) {
        st.down = false;
        if (st.showPressed != null) view.removeCallbacks(st.showPressed);
        st.showPressed = null;
        showRest(view, st);
    }

    private static void showRest(View v, State s) {
        v.setBackground(s.rest);
        v.setTranslationY(s.restTranslation);
        v.setElevation(Ui.dp(v.getContext(), Ui.KEY_ELEVATION_DP));
    }

    private static void showPressed(View v, State s) {
        v.setBackground(s.pressed);
        if (s.sinks) {
            v.setTranslationY(Ui.pressedTravelPx(v.getContext()));
            v.setElevation(Ui.dp(v.getContext(), Ui.KEY_ELEVATION_DP * 0.3f));
        }
    }
}
