package pt.avotuga.os;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A home tile (§5.3): a white key (3 dp ink edge, 6 dp ink lip) holding the photoreal art on white
 * and a blue pill with the label (red only for URGENCIA). An optional green chip («SUENA») sits in
 * the art's top-right corner. The pill text is fixed chrome: it never follows the font scale.
 */
final class TileView extends LinearLayout {
    private static final int INNER_PAD_DP = 4;
    private static final int PILL_PAD_DP = 4;
    private static final int PILL_GAP_DP = 4;
    private static final int APP_ICON_PAD_DP = 14;
    private static final int ART_PAD_DP = 2;
    private static final float PILL_SP = 26f;
    private static final float PILL_FLOOR_SP = 22f;
    private static final float PILL_FLOOR_TINY_SP = 20f;
    private static final float CHIP_SP = 20f;

    /** The installed app's own icon, or null when none of the tile's packages is installed. */
    private static Drawable installedIcon(Context c, Tile tile) {
        for (String pkg : tile.externalPackages) {
            try {
                return c.getPackageManager().getApplicationIcon(pkg);
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                // try the next package
            }
        }
        return null;
    }

    /** chip: a short word on green over the art («SUENA»), or null for none. */
    TileView(Context c, Tile tile, CharSequence chip, Runnable onTap) {
        super(c);
        setOrientation(VERTICAL);
        int pad = Ui.dp(c, INNER_PAD_DP);
        setPadding(pad, pad, pad, pad + Ui.dp(c, Ui.LIP_DP));
        String label = tile.label(c);

        FrameLayout artBox = new FrameLayout(c);
        artBox.addView(art(c, tile), new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (chip != null && chip.length() > 0) {
            artBox.addView(chip(c, chip), new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        }
        addView(artBox, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        LayoutParams plp = new LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 54, 48));
        plp.topMargin = Ui.dp(c, PILL_GAP_DP);
        addView(pill(c, label, tile.stop), plp);

        Ui.setDescription(this, label);
        if (chip != null && chip.length() > 0) Ui.setState(this, chip.toString().toLowerCase(java.util.Locale.ROOT));
        int surface = c.getColor(R.color.surface);
        int ink = c.getColor(R.color.ink);
        Ui.bindPress(this,
                Ui.keyDrawable(c, surface, ink, Ui.EDGE_DP, ink, Ui.RADIUS_KEY_DP, false, false),
                Ui.keyDrawable(c, surface, ink, Ui.EDGE_DP, ink, Ui.RADIUS_KEY_DP, true, false),
                0f, onTap);
    }

    /** The art always sits on white (the nb_* files are opaque). Apps show their own launcher icon. */
    private static View art(Context c, Tile tile) {
        ImageView img = new ImageView(c);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int padDp = ART_PAD_DP;
        if (tile.iconRes != 0) {
            img.setImageResource(tile.iconRes);
        } else {
            Drawable installed = installedIcon(c, tile);
            if (installed != null) {
                img.setImageDrawable(installed);
                padDp = APP_ICON_PAD_DP;
            } else if (tile.externalPackages.length == 0) {
                // A family web button.
                img.setImageResource(R.drawable.nb_tile_web_tv);
            } else {
                // An app that is not on the phone (the tap explains it): the phone art, as before.
                img.setImageResource(R.drawable.nb_tile_phone);
            }
        }
        int p = Ui.dp(c, padDp);
        img.setPadding(p, p, p, p);
        return img;
    }

    private static TextView pill(Context c, String label, boolean stop) {
        TextView pill = Ui.text(c, label, Ui.Type.LABEL, R.color.on_action);
        float max = Ui.textPx(c, PILL_SP, false);
        float floor = Ui.textPx(c, Ui.isTiny(c) ? PILL_FLOOR_TINY_SP : PILL_FLOOR_SP, false);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_PX, max);
        pill.setMaxLines(1);
        // A family label too wide even at the floor ends in «…»; a word break would hide the rest
        // and «RADIO NACIONAL» would read «RADIO», like the radio tile.
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setAutoSizeTextTypeUniformWithConfiguration(Math.round(floor), Math.round(max), 1,
                TypedValue.COMPLEX_UNIT_PX);
        pill.setGravity(Gravity.CENTER);
        int side = Ui.dp(c, PILL_PAD_DP);
        pill.setPadding(side, 0, side, 0);
        pill.setBackground(Ui.rounded(c, stop ? R.color.action_stop : R.color.action_open, Ui.RADIUS_PILL_DP));
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return pill;
    }

    private static TextView chip(Context c, CharSequence word) {
        TextView chip = Ui.text(c, word, Ui.Type.MICRO, R.color.on_action);
        chip.setTypeface(Ui.font(c, Ui.WEIGHT_HEAVY));
        chip.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(c, CHIP_SP, false));
        chip.setMaxLines(1);
        int h = Ui.dp(c, 10);
        int v = Ui.dp(c, 4);
        chip.setPadding(h, v, h, v);
        chip.setBackground(Ui.rounded(c, R.color.action_go, Ui.RADIUS_PILL_DP));
        chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return chip;
    }
}
