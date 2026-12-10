package pt.avotuga.os;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The family panel's views (FamilyActivity, RemoteFamilyPanel): kit font and colour tokens, text at
 * 22 sp, every key at least 64 dp tall. The panel is family-only, so its keys wrap long labels.
 */
final class FamilyPanelViews {
    static final int PAD_DP = 16;
    static final int GAP_DP = 10;
    private static final float RADIUS_DP = 16f;

    private FamilyPanelViews() {}

    static LinearLayout.LayoutParams params(Context c, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, topDp);
        return lp;
    }

    /** A white key with the ink edge and lip, wrapping text at 22 sp, at least 64 dp tall. */
    static TextView button(Activity a, CharSequence label, Runnable action) {
        TextView b = Ui.text(a, label, Ui.Type.CAPTION, R.color.ink);
        int pad = Ui.dp(a, PAD_DP);
        b.setPadding(pad, Ui.dp(a, 12), pad, Ui.dp(a, 12) + Ui.dp(a, Ui.LIP_DP));
        b.setMinHeight(Ui.dp(a, Ui.MIN_TOUCH_DP));
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        bindKey(b, action);
        return b;
    }

    static void bindKey(View v, Runnable action) {
        Context c = v.getContext();
        int face = c.getColor(R.color.surface);
        int ink = c.getColor(R.color.ink);
        Ui.bindPress(v, Ui.keyDrawable(c, face, ink, Ui.EDGE_DP, ink, Ui.RADIUS_KEY_DP, false, false),
                Ui.keyDrawable(c, face, ink, Ui.EDGE_DP, ink, Ui.RADIUS_KEY_DP, true, false), 0f, action);
    }

    static TextView sectionHeader(Context c, CharSequence title) {
        TextView t = Ui.text(c, title, Ui.Type.BODY, R.color.ink);
        t.setTypeface(Ui.font(c, Ui.WEIGHT_HEAVY));
        t.setPadding(0, Ui.dp(c, 24), 0, Ui.dp(c, 4));
        return t;
    }

    /** Family-facing paragraphs use weight 500 (§4.2). */
    static TextView paragraph(Context c, CharSequence text) {
        TextView t = Ui.text(c, text, Ui.Type.CAPTION, R.color.ink_soft);
        t.setTypeface(Ui.font(c, Ui.WEIGHT_MEDIUM));
        return t;
    }

    /** A coloured information card (state, warnings). */
    static TextView card(Context c, CharSequence text, int bgRes, int inkRes) {
        TextView t = Ui.text(c, text, Ui.Type.CAPTION, inkRes);
        int pad = Ui.dp(c, PAD_DP);
        t.setPadding(pad, pad, pad, pad);
        t.setBackground(Ui.rounded(c, bgRes, RADIUS_DP));
        return t;
    }
}
