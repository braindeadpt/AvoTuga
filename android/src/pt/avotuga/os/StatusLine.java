package pt.avotuga.os;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A fixed two-line status box (80 | 72 dp, never changes height): a state icon and two explicit
 * lines that never wrap. Optionally spoken, always a polite live region; a tap repeats it aloud.
 */
public final class StatusLine extends LinearLayout {
    public enum State { INFO, OK, WARN, ALERT }

    private final ImageView icon;
    private final TextView line1;
    private final TextView line2;
    private State idleState;
    private CharSequence idle1;
    private CharSequence idle2;
    private String lastSentence = "";
    private boolean autoReset;
    private final Runnable resetToIdle = this::showIdle;

    public StatusLine(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int pad = Ui.dp(c, 12);
        setPadding(pad, 0, pad, 0);
        setMinimumHeight(heightPx(c));
        setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        icon = new ImageView(c);
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams ilp = new LayoutParams(Ui.dp(c, 32), Ui.dp(c, 32));
        ilp.setMarginEnd(Ui.dp(c, 12));
        addView(icon, ilp);

        LinearLayout lines = new LinearLayout(c);
        lines.setOrientation(VERTICAL);
        lines.setGravity(Gravity.CENTER_VERTICAL);
        line1 = line(c);
        line2 = line(c);
        lines.addView(line1, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        lines.addView(line2, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(lines, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        Ui.onRakuTap(this, () -> {
            if (!lastSentence.isEmpty()) VoiceSpeaker.speak(getContext(), lastSentence);
        });
        apply(State.INFO, "", "");
    }

    public static int heightPx(Context c) {
        return Ui.dp(c, 80, 72);
    }

    private static TextView line(Context c) {
        TextView t = Ui.text(c, "", Ui.Type.BODY, R.color.ink);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.textPx(c, Ui.isCompact(c) ? 22 : 24, false));
        t.setMaxLines(1);
        t.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    /** The text shown when nothing is happening; also what auto-reset returns to. */
    public void setIdle(State state, CharSequence l1, CharSequence l2) {
        idleState = state;
        idle1 = l1;
        idle2 = l2;
        showIdle();
    }

    /** When on, every set() returns to the idle text after RADIO_STATUS_RESET_MS. */
    public void setAutoReset(boolean on) {
        autoReset = on;
        if (!on) removeCallbacks(resetToIdle);
    }

    /** Shows two explicit lines (line2 may be empty); speaks them joined when asked. */
    public void set(State state, CharSequence l1, CharSequence l2, boolean speak) {
        set(state, 0, l1, l2, speak);
    }

    /** set() with a specific icon instead of the state's default one. */
    public void set(State state, int iconRes, CharSequence l1, CharSequence l2, boolean speak) {
        removeCallbacks(resetToIdle);
        apply(state, iconRes, l1, l2);
        Ui.crossfadeIn(this);
        if (speak && !lastSentence.isEmpty()) VoiceSpeaker.speak(getContext(), lastSentence);
        if (autoReset && idle1 != null) postDelayed(resetToIdle, Ui.RADIO_STATUS_RESET_MS);
    }

    public String lastSentence() {
        return lastSentence;
    }

    private void showIdle() {
        if (idle1 == null) return;
        apply(idleState == null ? State.INFO : idleState, 0, idle1, idle2);
    }

    private void apply(State state, CharSequence l1, CharSequence l2) {
        apply(state, 0, l1, l2);
    }

    private void apply(State state, int iconRes, CharSequence l1, CharSequence l2) {
        Context c = getContext();
        int bg;
        int ink;
        int defaultIcon;
        switch (state) {
            case OK:
                bg = R.color.ok_bg;
                ink = R.color.ok_ink;
                defaultIcon = R.drawable.ic_check;
                break;
            case WARN:
                bg = R.color.attention_bg;
                ink = R.color.attention_ink;
                defaultIcon = R.drawable.ic_warning;
                break;
            case ALERT:
                bg = R.color.danger_soft_bg;
                ink = R.color.danger_soft_ink;
                defaultIcon = R.drawable.ic_error;
                break;
            default:
                bg = R.color.info_bg;
                ink = R.color.info_ink;
                defaultIcon = R.drawable.ic_info;
                break;
        }
        GradientDrawable d = new GradientDrawable();
        d.setColor(c.getColor(bg));
        d.setCornerRadius(Ui.dp(c, Ui.RADIUS_PILL_DP));
        setBackground(d);
        icon.setImageDrawable(Ui.icon(c, iconRes != 0 ? iconRes : defaultIcon, ink, 32));
        line1.setTextColor(c.getColor(ink));
        line2.setTextColor(c.getColor(ink));
        line1.setText(l1 == null ? "" : l1);
        boolean two = l2 != null && l2.length() > 0;
        line2.setText(two ? l2 : "");
        line2.setVisibility(two ? VISIBLE : GONE);
        String s1 = l1 == null ? "" : l1.toString().trim();
        String s2 = two ? l2.toString().trim() : "";
        lastSentence = (s1 + " " + s2).trim();
        setContentDescription(lastSentence);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(heightPx(getContext()), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(resetToIdle);
        super.onDetachedFromWindow();
    }
}
