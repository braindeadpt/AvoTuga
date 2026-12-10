package pt.avotuga.os;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * «AvôTuga» over «Encendiendo tu teléfono…» on the light page, shown once after each power-on
 * (spec §6.20). No photo and no scrim: just the wordmark and one calm sentence.
 */
final class Splash {
    private static final String PREFS = "abuelo";
    private static final String KEY_BOOT = "splash_boot_count";
    private static final long SHOW_MS = 3400;
    private static final long FADE_MS = 400;
    private static final long DOT_MS = 450;
    private static final int DOTS = 3;
    private static final String ELLIPSIS = "…";
    private static final int SIDE_DP = 24;
    private static final int GAP_DP = 16;

    private Splash() {}

    /** True the first time the home screen opens after a power-on (uses the system boot counter). */
    static boolean firstTimeThisBoot(Context c) {
        int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return boot >= 0 && p.getInt(KEY_BOOT, -1) != boot;
    }

    static void markShown(Context c) {
        int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_BOOT, boot).apply();
    }

    /** Builds the overlay; it removes itself through onDone after SHOW_MS or on any tap. */
    static View build(Context c, Runnable onDone) {
        FrameLayout root = new FrameLayout(c);
        root.setClickable(true);
        root.setBackgroundColor(c.getColor(R.color.page));

        String sentence = c.getString(R.string.splash_starting);
        String base = sentence.endsWith(ELLIPSIS) ? sentence.substring(0, sentence.length() - 1) : sentence;
        String wordmark = c.getString(R.string.splash_company);
        root.setContentDescription(wordmark + ". " + sentence);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(Ui.dp(c, SIDE_DP), 0, Ui.dp(c, SIDE_DP), 0);
        col.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        TextView company = Ui.autoText(c, wordmark, Ui.Type.HERO, R.color.ink, 1);
        company.setGravity(Gravity.CENTER);
        col.addView(company, wrap());

        TextView starting = Ui.autoText(c, base + "...", Ui.Type.BODY, R.color.ink_soft, 1,
                Ui.Type.MICRO.regularSp);
        starting.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = wrap();
        slp.topMargin = Ui.dp(c, GAP_DP);
        col.addView(starting, slp);
        root.addView(col, match());

        Handler h = new Handler(Looper.getMainLooper());
        boolean motion = ValueAnimator.areAnimatorsEnabled();
        final boolean[] done = {false};
        Runnable finish = () -> {
            if (done[0]) {
                return;
            }
            done[0] = true;
            h.removeCallbacksAndMessages(null);
            if (motion) {
                root.animate().alpha(0f).setDuration(FADE_MS).withEndAction(onDone).start();
            } else {
                onDone.run();
            }
        };
        root.setOnClickListener(v -> finish.run());

        final boolean[] started = {false};
        Runnable start = () -> {
            if (started[0] || done[0]) {
                return;
            }
            started[0] = true;
            if (motion) {
                animateDots(h, starting, base, 0);
            }
            h.postDelayed(finish, SHOW_MS);
        };
        // The countdown starts once the splash is really on screen: right after a power-on the
        // window can stay hidden behind the unlock animation for over a second.
        root.getViewTreeObserver().addOnWindowFocusChangeListener(new ViewTreeObserver.OnWindowFocusChangeListener() {
            @Override
            public void onWindowFocusChanged(boolean hasFocus) {
                if (hasFocus) {
                    root.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
                    start.run();
                }
            }
        });
        root.post(() -> {
            if (root.hasWindowFocus()) {
                start.run();
            }
        });
        return root;
    }

    /** The three dots appear one by one; hidden dots stay as transparent text, so nothing shifts. */
    private static void animateDots(Handler h, TextView t, String base, int shown) {
        SpannableString s = new SpannableString(base + "...");
        s.setSpan(new ForegroundColorSpan(Color.TRANSPARENT), base.length() + shown, s.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setText(s);
        h.postDelayed(() -> animateDots(h, t, base, (shown + 1) % (DOTS + 1)), DOT_MS);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
    }
}
