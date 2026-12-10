package pt.avotuga.os;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.text.Layout;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Dev-only fit checker (DEV_LOCAL=1 builds), used through Ui.debugCheckFits. After every layout of
 * a window it logs «FIT:» for any TextView that is ellipsized, has more lines than allowed or is
 * wider or taller than its box; for any clickable view smaller than MIN_TOUCH_DP; for any view cut
 * off by its parent or pushed off the screen; and for any box squeezed to zero that has content.
 * Each problem is logged once per view position (the «@0/1/2» child path at the end of the line).
 * Family-only screens are not elder screens: their scrolling panel is skipped, but a family
 * screen without a scroll (the secret-number gate) is checked like any other.
 */
final class FitCheck {
    private static final String TAG = "FIT";
    private static final long SETTLE_MS = 400L;
    private static final int MAX_LABEL_CHARS = 40;
    /** Screens only the family uses (technical mode): the elder laws do not apply there. */
    private static final Set<String> EXEMPT_SCREENS = new HashSet<>();
    static {
        EXEMPT_SCREENS.add(FamilyActivity.class.getSimpleName());
    }
    private static final Set<String> SEEN = new HashSet<>();
    private static Boolean devBuild;

    private FitCheck() {}

    static boolean isDevBuild(Context c) {
        if (devBuild == null) {
            boolean dev;
            try {
                ApplicationInfo ai = c.getPackageManager().getApplicationInfo(c.getPackageName(), PackageManager.GET_META_DATA);
                dev = ai.metaData != null && ai.metaData.getBoolean("dev_local", false);
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                dev = false;
            }
            devBuild = dev;
        }
        return devBuild;
    }

    static void watch(View root) {
        if (root == null || !isDevBuild(root.getContext())) return;
        View top = root.getRootView() != null && root.isAttachedToWindow() ? root.getRootView() : root;
        if (top.getTag(R.id.kit_fit_watched) != null) return;
        top.setTag(R.id.kit_fit_watched, Boolean.TRUE);
        final Runnable check = () -> {
            String screen = screenName(top);
            if (top.getWidth() == 0 || top.getHeight() == 0) return;
            if (EXEMPT_SCREENS.contains(screen) && containsScrollView(top)) return;
            int[] counted = new int[2];
            walk(top, screen, "0", false, counted);
            Log.d("FitCheck", screen + ": checked " + counted[0] + " views, " + counted[1] + " texts");
        };
        top.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                top.removeCallbacks(check);
                top.postDelayed(check, SETTLE_MS);
            }
        });
        top.postDelayed(check, SETTLE_MS);
    }

    /** Hooks the checker onto a key's window when it is attached (old screens get it this way). */
    static void watchOnAttachOnce(View v) {
        if (v.getTag(R.id.kit_fit_hooked) != null) return;
        v.setTag(R.id.kit_fit_hooked, Boolean.TRUE);
        if (!isDevBuild(v.getContext())) return;
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                watch(view.getRootView());
            }

            @Override
            public void onViewDetachedFromWindow(View view) {}
        });
    }

    /** The family panel scrolls (allowed there); the gate in front of it does not. */
    private static boolean containsScrollView(View v) {
        if (v instanceof ScrollView) return true;
        if (!(v instanceof ViewGroup)) return false;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            if (containsScrollView(g.getChildAt(i))) return true;
        }
        return false;
    }

    /** path: the child indexes from the window root, a stable key for de-duplication. */
    private static void walk(View v, String screen, String path, boolean parentCut, int[] counted) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v.getWidth() == 0 || v.getHeight() == 0) {
            // A view not laid out yet (just added) is 0x0 for a moment: only a settled layout counts.
            boolean settled = v.isLaidOut() && !v.isLayoutRequested();
            if (settled && hasContent(v) && v.isShown()) report(screen, path, "squeezed", "squeezed to 0 ("
                    + dpSize(v) + ")", v);
            return;
        }
        counted[0]++;
        boolean cut = parentCut;
        if (!parentCut && v.isShown() && isCutOff(v)) {
            cut = true;
            report(screen, path, "cut", "cut off or off screen (" + dpSize(v) + ", visible "
                    + visibleDp(v) + ")", v);
        }
        if (v instanceof TextView) {
            counted[1]++;
            checkText((TextView) v, screen, path);
        }
        if (v.isClickable() && v.isShown()) {
            int min = Ui.dp(v.getContext(), Ui.MIN_TOUCH_DP);
            if (v.getWidth() < min || v.getHeight() < min) {
                report(screen, path, "tap", "tap target under " + Ui.MIN_TOUCH_DP + " dp (" + dpSize(v) + ")", v);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), screen, path + "/" + i, cut, counted);
        }
    }

    /** A zero-size box matters only when something should have been seen in it. */
    private static boolean hasContent(View v) {
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            return t != null && t.length() > 0;
        }
        if (v.isClickable()) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (g.getChildAt(i).getVisibility() == View.VISIBLE) return true;
            }
        }
        return false;
    }

    /** Clipped by a parent or by the window; a pressed or selected key may sink its travel. */
    private static boolean isCutOff(View v) {
        Rect r = new Rect();
        if (!v.getGlobalVisibleRect(r)) return true;
        float travel = Ui.pressedTravelPx(v.getContext());
        return r.height() < v.getHeight() - travel - 1 || r.width() < v.getWidth() - 1;
    }

    private static void checkText(TextView t, String screen, String path) {
        Layout layout = t.getLayout();
        CharSequence text = t.getText();
        if (layout == null || text == null || text.length() == 0 || !t.isShown()) return;
        int lines = layout.getLineCount();
        for (int i = 0; i < lines; i++) {
            if (layout.getEllipsisCount(i) > 0) {
                report(screen, path, "ellipsized", "ellipsized", t);
                return;
            }
        }
        int max = t.getMaxLines();
        if (max > 0 && lines > max) {
            report(screen, path, "lines", lines + " lines, " + max + " allowed", t);
            return;
        }
        int availW = t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight();
        for (int i = 0; i < lines; i++) {
            // getLineMax leaves out the trailing space a wrapped line keeps; getLineWidth counts it,
            // which flagged two-line names whose glyphs fit («Paco y Pilar » at 360 dp).
            if (layout.getLineMax(i) > availW + 1) {
                report(screen, path, "wide", "wider than its box (" + Math.round(layout.getLineMax(i))
                        + " > " + availW + " px)", t);
                return;
            }
        }
        int availH = t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom();
        int shown = max > 0 ? Math.min(lines, max) : lines;
        int needH = layout.getLineTop(shown);
        if (needH > availH + 1) {
            report(screen, path, "tall", "taller than its box (" + needH + " > " + availH + " px)", t);
        }
    }

    private static String dpSize(View v) {
        float d = v.getResources().getDisplayMetrics().density;
        return String.format(Locale.ROOT, "%.1fx%.1f", v.getWidth() / d, v.getHeight() / d);
    }

    private static String visibleDp(View v) {
        Rect r = new Rect();
        if (!v.getGlobalVisibleRect(r)) return "none";
        float d = v.getResources().getDisplayMetrics().density;
        return String.format(Locale.ROOT, "%.1fx%.1f", r.width() / d, r.height() / d);
    }

    /** The key leaves out the text, so a changing clock does not log a new line every minute. */
    private static void report(String screen, String path, String kind, String problem, View v) {
        synchronized (SEEN) {
            if (!SEEN.add(screen + "|" + path + "|" + kind)) return;
        }
        CharSequence label = v instanceof TextView ? ((TextView) v).getText() : v.getContentDescription();
        String text = label == null ? "" : label.toString().replace('\n', ' ').replace("￼", "");
        if (text.length() > MAX_LABEL_CHARS) text = text.substring(0, MAX_LABEL_CHARS) + "…";
        Log.w(TAG, "FIT: " + screen + " | " + v.getClass().getSimpleName() + " «" + text + "» | " + problem + " @" + path);
    }

    private static String screenName(View v) {
        Activity a = findActivity(v);
        return a != null ? a.getClass().getSimpleName() : "window";
    }

    /** The decor view's own context is not the activity: look for the first view that has it. */
    private static Activity findActivity(View v) {
        Activity a = Ui.activityOf(v.getContext());
        if (a != null) return a;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                Activity found = findActivity(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
