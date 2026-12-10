package pt.avotuga.os;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.TelecomManager;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * «LLAMAR»: the family as cards, 4 per page, paged with ANTERIOR / VER MÁS (never scrolled, never
 * wrapping). A tap on a card calls once and says «Llamando a Paco.».
 * «MARCAR»: a 12-key pad. Every key is spoken, the number shows in 3-3-3 groups as she types,
 * BORRAR takes the last one off. LLAMAR AHORA needs at least 3 symbols (never 9, so 061 or 016 work),
 * reads the number back in the groups it shows and then calls; 112, 061 and 091 call at once.
 * Call-forwarding set-up codes are refused, and no call starts while another one is ringing or active.
 */
public final class DialerActivity extends Activity {
    private static final String TAG = "AbueloDialer";
    private static final int PAGE_SIZE = 4;
    /** Fewest keypad symbols LLAMAR AHORA accepts: 3, so short service numbers work. */
    static final int MIN_SYMBOLS = 3;
    /** A full international number with its 00 prefix; longer input is refused with a shake. */
    private static final int MAX_SYMBOLS = 17;
    /** Called at once, without reading the number back. */
    static final Set<String> CALL_AT_ONCE = new HashSet<>(Arrays.asList("112", "061", "091"));
    /** Backstop when the voice never reports the end of the read-back (no engine). */
    private static final long READBACK_MAX_MS = 10000L;
    /** While the voice still talks at the backstop, the call waits in steps of this long... */
    private static final long READBACK_POLL_MS = 500L;
    /** ...but never longer than this from the tap. */
    private static final long READBACK_HARD_CAP_MS = 30000L;
    /**
     * Call-forwarding set-up codes (**21*, *61*, *62*, *67*, *002*, *004* and their «#» forms):
     * the «marca asterisco asterisco 21…» scam sends her calls to a stranger. Checking (*#21#) and
     * cancelling (#21#, ##002#) start differently and stay allowed.
     */
    static final Pattern FORWARDING_CODE = Pattern.compile("^\\*{1,2}(21|61|62|67|002|004)[*#]");
    /** After a call is placed, more call taps are ignored this long (a tremor's second tap). */
    private static final long CALL_DEBOUNCE_MS = Ui.HOME_LAUNCH_DEBOUNCE_MS;

    private static final int DELETE_KEY_DP_REGULAR = 136;
    private static final int DELETE_KEY_DP_COMPACT = 120;
    private static final float DIGIT_SP_REGULAR = 40f;
    private static final float DIGIT_SP_COMPACT = 36f;
    private static final float DIGIT_FLOOR_SP = 28f;
    private static final int DIGIT_PAD_VERTICAL_DP = 4;
    private static final float DISPLAY_SP = 36f;
    private static final float DISPLAY_FLOOR_SP = 24f;
    private static final int DISPLAY_PAD_DP = 6;
    private static final float SHAKE_DP = 6f;
    private static final long SHAKE_MS = 300L;
    private static final String ELLIPSIS = "\u2026";

    private static final int CARD_AVATAR_DP = 72;
    private static final int CARD_PAD_DP = 8;
    // Tiny mode (Display size "Large", D20): cards are about 80 dp tall, so the art drops to the
    // 56 dp tiny minimum and the padding and call icon shrink to keep the green block whole.
    private static final int CARD_AVATAR_TINY_DP = 56;
    private static final int CARD_PAD_TINY_DP = 4;
    private static final int CARD_GO_ICON_TINY_DP = 24;
    private static final int CARD_GO_WIDTH_DP = 96;
    private static final int CARD_GO_ICON_DP = 28;
    private static final float CARD_GO_LABEL_SP = 20f;
    private static final float NAME_SP = 26f;
    private static final float NAME_FLOOR_SP = 22f;
    private static final float RELATION_SP = 22f;
    private static final float RELATION_FLOOR_SP = 20f;
    private static final float SLACK = 0.95f;

    private static final String[][] KEYPAD = {
            {"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "#"}};
    private static final String STATE_KEYPAD = "dialer_keypad";
    private static final String STATE_PAGE = "dialer_page";
    private static final String STATE_DIALED = "dialer_dialed";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final StringBuilder dialed = new StringBuilder();
    private boolean keypadMode = false;
    private int page = 0;
    private long lastCallAt = Long.MIN_VALUE / 2;
    private PendingCall pendingCall;

    // List mode
    private List<AbueloStore.ContactItem> people = new ArrayList<>();
    private LinearLayout cardsBox;
    private PagerBar pager;
    // Keypad mode
    private TextView display;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            keypadMode = savedInstanceState.getBoolean(STATE_KEYPAD, false);
            page = savedInstanceState.getInt(STATE_PAGE, 0);
            String saved = savedInstanceState.getString(STATE_DIALED, "");
            dialed.append(saved == null ? "" : saved);
        } else {
            String fromIntent = numberFromDialIntent(getIntent());
            if (!fromIntent.isEmpty()) {
                dialed.append(fromIntent);
                keypadMode = true;
            }
        }
        Ui.onBack(this, this::onBackKey);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    @Override
    protected void onPause() {
        // Leaving during the read-back (home key, screen off, a call coming in) never calls unseen.
        cancelPendingCall();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        cancelPendingCall();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(STATE_KEYPAD, keypadMode);
        out.putInt(STATE_PAGE, page);
        out.putString(STATE_DIALED, dialed.toString());
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }

    private void onBackKey() {
        if (keypadMode) {
            openList();
        } else {
            finish();
        }
    }

    private void render() {
        if (keypadMode) {
            renderKeypad();
        } else {
            renderList();
        }
    }

    // =============================================================================================
    // LLAMAR: the list
    // =============================================================================================

    private void renderList() {
        display = null;
        LinearLayout content = Ui.screen(this, R.string.dialer_title_list, false);
        people = callablePeople(AbueloStore.contacts(this));
        int gap = Ui.gapPx(this);

        cardsBox = new LinearLayout(this);
        cardsBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(cardsBox, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        pager = new PagerBar(this, false, this::showPage);
        content.addView(pager, rowParams(PagerBar.heightPx(this, false), gap));

        Key dial = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY, R.drawable.ic_dialpad,
                getString(R.string.dialer_dial_number), null, this::openKeypad);
        content.addView(dial, rowParams(Key.Size.SECONDARY.heightPx(this), gap));
        content.addView(Ui.buildHomeButton(this), rowParams(LinearLayout.LayoutParams.WRAP_CONTENT, gap));
        fillPage();
    }

    private void showPage(int index) {
        page = index;
        fillPage();
        // The cards under her finger just changed: a tremor's second tap must not call someone new.
        GuardedRoot.lock(this, Ui.LOCK_AFTER_REBUILD_MS);
    }

    private void fillPage() {
        int pages = pageCount(people.size());
        page = Math.max(0, Math.min(page, pages - 1));
        cardsBox.removeAllViews();
        int gap = Ui.gapPx(this);
        if (people.isEmpty()) {
            cardsBox.addView(noNumbersCard(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            int start = page * PAGE_SIZE;
            for (int slot = 0; slot < PAGE_SIZE; slot++) {
                int i = start + slot;
                // Empty slots stay as space, so the cards keep one size on every page.
                View v = i < people.size() ? contactCard(people.get(i)) : new Space(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
                if (slot > 0) lp.topMargin = gap;
                cardsBox.addView(v, lp);
            }
        }
        pager.setVisibility(pages > 1 ? View.VISIBLE : View.INVISIBLE);
        pager.setPage(page, pages);
        TitleBar bar = TitleBar.find(this);
        if (bar != null) {
            bar.setSubtitle(pages > 1 ? getString(R.string.kit_page_of, page + 1, pages) : null);
        }
    }

    static int pageCount(int peopleCount) {
        return Math.max(1, (peopleCount + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    /** Only people with a number: a card that cannot call would be a silent tap. */
    private static List<AbueloStore.ContactItem> callablePeople(List<AbueloStore.ContactItem> all) {
        List<AbueloStore.ContactItem> out = new ArrayList<>();
        for (AbueloStore.ContactItem c : all) {
            if (c.phone != null && c.phone.matches(".*[0-9].*")) out.add(c);
        }
        return out;
    }

    /** One white card: avatar, name (and relation when the name takes one line), green LLAMAR block. */
    private View contactCard(AbueloStore.ContactItem person) {
        String shownName = displayName(person.name);
        final String name = shownName.isEmpty() ? PhoneFormat.display(person.phone) : shownName;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        boolean tiny = Ui.isTiny(this);
        int pad = Ui.dp(this, tiny ? CARD_PAD_TINY_DP : CARD_PAD_DP);
        card.setPadding(Ui.dp(this, 12), pad, pad, pad + Ui.dp(this, Ui.LIP_DP));
        int avatarDp = tiny ? CARD_AVATAR_TINY_DP : CARD_AVATAR_DP;

        ImageView avatar = new ImageView(this);
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatar.setImageDrawable(Ui.avatarDrawableForName(this, person.name, person.photoPath,
                person.initials(), person.colorHex, avatarDp));
        int av = Ui.dp(this, avatarDp);
        card.addView(avatar, new LinearLayout.LayoutParams(av, av));

        String relation = person.relation == null ? "" : person.relation.trim();
        NameBlock names = new NameBlock(this, name, relation);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        nlp.setMarginStart(Ui.dp(this, 10));
        nlp.setMarginEnd(Ui.dp(this, 8));
        card.addView(names, nlp);

        card.addView(goBlock(), new LinearLayout.LayoutParams(Ui.dp(this, CARD_GO_WIDTH_DP),
                LinearLayout.LayoutParams.MATCH_PARENT));

        String description = getString(R.string.dialer_card_description, name)
                + (relation.isEmpty() ? "" : ", " + relation);
        Ui.setDescription(card, description);
        Ui.bindPress(card, neutralFace(false), neutralFace(true), 0f, () -> callPerson(person, name));
        return card;
    }

    private Drawable neutralFace(boolean pressed) {
        return Ui.keyDrawable(this, getColor(R.color.surface), getColor(R.color.ink), Ui.EDGE_DP,
                getColor(R.color.ink), Ui.RADIUS_KEY_DP, pressed, false);
    }

    /** The green «LLAMAR» block on the right of a card: part of the card, not a key of its own. */
    private View goBlock() {
        LinearLayout go = new LinearLayout(this);
        go.setOrientation(LinearLayout.VERTICAL);
        go.setGravity(Gravity.CENTER);
        go.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        go.setBackground(Ui.rounded(this, R.color.action_go, Ui.RADIUS_PILL_DP));
        int side = Ui.dp(this, 4);
        go.setPadding(side, side, side, side);

        ImageView icon = new ImageView(this);
        int iconDp = Ui.isTiny(this) ? CARD_GO_ICON_TINY_DP : CARD_GO_ICON_DP;
        icon.setImageDrawable(Ui.icon(this, R.drawable.ic_call, R.color.on_action, iconDp));
        int ip = Ui.dp(this, iconDp);
        go.addView(icon, new LinearLayout.LayoutParams(ip, ip));

        TextView label = Ui.text(this, getString(R.string.dialer_card_call), Ui.Type.MICRO, R.color.on_action);
        label.setTypeface(Ui.font(this, Ui.WEIGHT_HEAVY));
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(this, CARD_GO_LABEL_SP, false));
        label.setMaxLines(1);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.topMargin = Ui.dp(this, 4);
        go.addView(label, llp);
        return go;
    }

    /** Fills the list area when nobody has a number yet; a tap says it again. */
    private View noNumbersCard() {
        TextView card = Ui.autoText(this, getString(R.string.dialer_no_numbers), Ui.Type.LABEL, R.color.ink, 3);
        card.setGravity(Gravity.CENTER);
        int pad = Ui.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.surface));
        bg.setStroke(Ui.dp(this, Ui.EDGE_DP), getColor(R.color.ink));
        bg.setCornerRadius(Ui.dp(this, Ui.RADIUS_KEY_DP));
        card.setBackground(bg);
        Ui.onRakuTap(card, () -> VoiceSpeaker.speak(this, getString(R.string.dialer_no_numbers_spoken)));
        return card;
    }

    private void callPerson(AbueloStore.ContactItem person, String name) {
        if (!callAllowedNow()) return;
        if (refuseWhileInCall()) return;
        markCallPlaced();
        VoiceSpeaker.speak(this, getString(R.string.dialer_calling_spoken, name));
        TelecomHelper.placeDirectCall(this, person.phone);
    }

    /** People's names in Title case: «PACO» from the family app shows as «Paco». */
    static String displayName(String raw) {
        String name = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (name.isEmpty() || !name.equals(name.toUpperCase(Locale.ROOT))) return name;
        StringBuilder out = new StringBuilder(name.length());
        boolean start = true;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            out.append(start ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
            start = ch == ' ' || ch == '-';
        }
        return out.toString();
    }

    private void openKeypad() {
        keypadMode = true;
        render();
    }

    // =============================================================================================
    // MARCAR: the keypad
    // =============================================================================================

    private void renderKeypad() {
        cardsBox = null;
        pager = null;
        LinearLayout content = Ui.screen(this, R.string.dialer_title_keypad, false);
        boolean compact = Ui.isCompact(this);
        int gap = Ui.gapPx(this);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        display = buildDisplay();
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        dlp.bottomMargin = Ui.dp(this, Ui.LIP_DP); // the card has no lip: its bottom lines up with BORRAR's face
        top.addView(display, dlp);
        Key delete = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, R.drawable.ic_backspace,
                getString(R.string.dialer_delete), null, this::deleteLast);
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(
                Ui.dp(this, compact ? DELETE_KEY_DP_COMPACT : DELETE_KEY_DP_REGULAR),
                LinearLayout.LayoutParams.MATCH_PARENT);
        xlp.setMarginStart(gap);
        top.addView(delete, xlp);
        content.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Key.Size.HALF.heightPx(this)));

        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        glp.topMargin = gap;
        content.addView(buildKeyGrid(compact, gap), glp);

        Key call = Ui.key(this, Key.Kind.GO, Key.Size.PRIMARY, R.drawable.ic_call,
                getString(R.string.dialer_call_now), null, this::callDialed);
        content.addView(call, rowParams(Key.Size.PRIMARY.heightPx(this), gap));
        Key back = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY, R.drawable.ic_arrow_back,
                getString(R.string.dialer_back_to_list), null, this::openList);
        content.addView(back, rowParams(Key.Size.SECONDARY.heightPx(this), gap));
        content.addView(Ui.buildHomeButton(this), rowParams(LinearLayout.LayoutParams.WRAP_CONTENT, gap));
        refreshDisplay();
    }

    /** The 12-key pad: 1-9, *, 0, #, each key spoken, rows sharing the height left. */
    private LinearLayout buildKeyGrid(boolean compact, int gap) {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        // Tiny mode rows are about 54 dp: the digits take their floor size there, as on the call keypad.
        float digitSp = Ui.isTiny(this) ? DIGIT_FLOOR_SP : compact ? DIGIT_SP_COMPACT : DIGIT_SP_REGULAR;
        for (int r = 0; r < KEYPAD.length; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < KEYPAD[r].length; col++) {
                final String symbol = KEYPAD[r][col];
                Key k = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, 0, symbol, null, () -> press(symbol));
                k.setLabelSize(digitSp, DIGIT_FLOOR_SP);
                int v = Ui.dp(this, DIGIT_PAD_VERTICAL_DP);
                k.setPadding(k.getPaddingLeft(), v, k.getPaddingRight(), v + Ui.dp(this, Ui.LIP_DP));
                Ui.setDescription(k, spokenSymbol(symbol));
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                if (col > 0) klp.setMarginStart(gap);
                row.addView(k, klp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            if (r > 0) rlp.topMargin = gap;
            grid.addView(row, rlp);
        }
        return grid;
    }

    /** The white number card: 36 sp down to 24 sp on one line. A tap reads the number aloud. */
    private TextView buildDisplay() {
        TextView t = Ui.text(this, "", Ui.Type.HERO, R.color.ink);
        t.setMaxLines(1); // not setSingleLine: horizontal scrolling would switch the autosize off
        t.setGravity(Gravity.CENTER);
        int pad = Ui.dp(this, DISPLAY_PAD_DP);
        t.setPadding(pad, 0, pad, 0);
        float max = Ui.textPx(this, DISPLAY_SP, false);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, max);
        t.setAutoSizeTextTypeUniformWithConfiguration(Math.round(Ui.textPx(this, DISPLAY_FLOOR_SP, false)),
                Math.round(max), 1, TypedValue.COMPLEX_UNIT_PX);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.surface));
        bg.setStroke(Ui.dp(this, Ui.EDGE_DP), getColor(R.color.ink));
        bg.setCornerRadius(Ui.dp(this, Ui.RADIUS_KEY_DP));
        t.setBackground(bg);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        // The head cut depends on the card's width, which is only known after layout.
        t.addOnLayoutChangeListener((v, l, top, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) v.post(this::refreshDisplay);
        });
        Ui.onRakuTap(t, () -> {
            cancelPendingCall(); // reading the number again cuts the read-back: no call after it
            speakDisplay();
        });
        return t;
    }

    private void refreshDisplay() {
        if (display == null) return;
        String shown = shown(dialed.toString());
        display.setText(cutHead(shown));
        Ui.setDescription(display, shown.isEmpty()
                ? getString(R.string.dialer_display_empty_description) : spokenNumber(shown));
    }

    /**
     * A number too wide even at 24 sp loses its oldest symbols behind «…», never the newest ones she
     * just typed. TalkBack and the read-back still get the whole number.
     */
    private String cutHead(String shown) {
        int inner = display.getWidth() - display.getTotalPaddingLeft() - display.getTotalPaddingRight();
        if (inner <= 0 || shown.isEmpty()) return shown;
        TextPaint paint = new TextPaint(display.getPaint());
        paint.setTextSize(Ui.textPx(this, DISPLAY_FLOOR_SP, false));
        float avail = inner * SLACK;
        if (paint.measureText(shown) <= avail) return shown;
        String tail = shown;
        while (tail.length() > 1 && paint.measureText(ELLIPSIS + tail) > avail) {
            tail = tail.substring(1).trim();
        }
        return ELLIPSIS + tail;
    }

    private void speakDisplay() {
        String shown = shown(dialed.toString());
        VoiceSpeaker.speak(this, shown.isEmpty()
                ? getString(R.string.dialer_display_empty_description) + "." : spokenNumber(shown) + ".");
    }

    private void press(String symbol) {
        cancelPendingCall();
        if (dialed.length() >= MAX_SYMBOLS) {
            shakeDisplay();
            return;
        }
        dialed.append(symbol);
        refreshDisplay();
        VoiceSpeaker.speak(this, spokenSymbol(symbol));
    }

    /** BORRAR: takes the last symbol off and reads what is left, so she hears where she is. */
    private void deleteLast() {
        cancelPendingCall();
        if (dialed.length() == 0) {
            VoiceSpeaker.speak(this, getString(R.string.dialer_nothing_to_delete_spoken));
            return;
        }
        dialed.deleteCharAt(dialed.length() - 1);
        refreshDisplay();
        speakDisplay();
    }

    private void callDialed() {
        if (pendingCall != null) return; // already reading this number back
        final String number = dialed.toString();
        if (symbolCount(number) < MIN_SYMBOLS) {
            VoiceSpeaker.speak(this, getString(R.string.dialer_missing_digits_spoken));
            shakeDisplay();
            return;
        }
        if (FORWARDING_CODE.matcher(number).find()) {
            VoiceSpeaker.speak(this, getString(R.string.dialer_code_refused_spoken));
            shakeDisplay();
            return;
        }
        if (!callAllowedNow()) return;
        if (CALL_AT_ONCE.contains(number)) {
            placeNumber(number);
            return;
        }
        if (refuseWhileInCall()) return;
        String shown = shown(number);
        String spoken = getString(R.string.dialer_readback_spoken, spokenNumber(shown));
        if (isForeign(number)) spoken = getString(R.string.dialer_foreign_spoken) + " " + spoken;
        pendingCall = new PendingCall(number);
        handler.postDelayed(pendingCall, READBACK_MAX_MS);
        VoiceSpeaker.speakThen(this, spoken, pendingCall);
    }

    /** The read-back's end (or its backstop) places the call, once, if nothing cancelled it. */
    private final class PendingCall implements Runnable {
        private final String number;
        private final long startedAt = SystemClock.uptimeMillis();

        PendingCall(String number) {
            this.number = number;
        }

        @Override
        public void run() {
            if (pendingCall != this) return;
            handler.removeCallbacks(this);
            // A long read-back (a foreign number) may outlast the backstop: wait for the voice.
            if (VoiceSpeaker.isSpeaking() && SystemClock.uptimeMillis() - startedAt < READBACK_HARD_CAP_MS) {
                handler.postDelayed(this, READBACK_POLL_MS);
                return;
            }
            pendingCall = null;
            if (isFinishing() || isDestroyed() || !hasWindowFocus()) return;
            if (StatusCenter.isInCall(DialerActivity.this)) return; // never a second call on top
            placeNumber(number);
        }
    }

    private void cancelPendingCall() {
        if (pendingCall == null) return;
        handler.removeCallbacks(pendingCall);
        pendingCall = null;
        VoiceSpeaker.stop();
    }

    private void placeNumber(String number) {
        markCallPlaced();
        if (number.indexOf('*') >= 0 || number.indexOf('#') >= 0) {
            placeCode(number);
        } else {
            TelecomHelper.placeDirectCall(this, number);
        }
    }

    /**
     * Codes with * or # (operator services) keep those symbols: the shared call helper keeps only
     * digits and «+», which would turn a code into a different number.
     */
    private void placeCode(String code) {
        Uri uri = Uri.fromParts("tel", code, null);
        try {
            TelecomManager tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
            if (tm != null) {
                tm.placeCall(uri, null);
                return;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "placeCall refused a code, trying ACTION_CALL", e);
        }
        try {
            startActivity(new Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "no activity could call a code", e);
            VoiceSpeaker.speak(this, getString(R.string.dialer_call_failed_spoken));
        }
    }

    /** True (and says so) when a call is ringing or active: a second call would put hers on hold. */
    private boolean refuseWhileInCall() {
        if (!StatusCenter.isInCall(this)) return false;
        VoiceSpeaker.speak(this, getString(R.string.dialer_in_call_spoken));
        return true;
    }

    private boolean callAllowedNow() {
        return SystemClock.uptimeMillis() - lastCallAt >= CALL_DEBOUNCE_MS;
    }

    private void markCallPlaced() {
        lastCallAt = SystemClock.uptimeMillis();
        GuardedRoot.lock(this, Ui.LOCK_AFTER_CALL_STATE_MS);
    }

    /** «Faltan números»: the number card shakes 6 dp sideways (drawing only, the layout never moves). */
    private void shakeDisplay() {
        if (display == null) return;
        float d = Ui.dp(this, SHAKE_DP);
        ObjectAnimator shake = ObjectAnimator.ofFloat(display, View.TRANSLATION_X, 0f, d, -d, d, -d, 0f);
        shake.setDuration(SHAKE_MS);
        shake.start();
    }

    private void openList() {
        cancelPendingCall();
        keypadMode = false;
        render();
    }

    // =============================================================================================
    // Number logic (plain Java, no views)
    // =============================================================================================

    /** How many keypad symbols (digits, * and #) a number holds; «+» does not count. */
    static int symbolCount(String number) {
        int n = 0;
        for (int i = 0; i < number.length(); i++) {
            char ch = number.charAt(i);
            if ((ch >= '0' && ch <= '9') || ch == '*' || ch == '#') n++;
        }
        return n;
    }

    /** A number from outside Spain: PhoneFormat shows it with its «+» prefix. */
    static boolean isForeign(String number) {
        return PhoneFormat.display(number).startsWith("+");
    }

    /** What the number card shows: PhoneFormat's groups, or the raw input when that is empty («0034»). */
    static String shown(String number) {
        String formatted = PhoneFormat.display(number);
        return formatted.isEmpty() ? number.trim() : formatted;
    }

    /** One symbol as the voice says it: «seis», «asterisco», «almohadilla», «más». */
    private String spokenSymbol(String symbol) {
        char ch = symbol.charAt(0);
        if (ch >= '0' && ch <= '9') return getResources().getStringArray(R.array.dialer_digit_names)[ch - '0'];
        if (ch == '*') return getString(R.string.dialer_star_spoken);
        if (ch == '#') return getString(R.string.dialer_hash_spoken);
        return getString(R.string.dialer_plus_spoken);
    }

    /** The number read in the groups it is shown in: «seis cero cero, cero cero cero, cero cero uno». */
    private String spokenNumber(String shown) {
        List<String> groups = new ArrayList<>();
        for (String group : shown.trim().split(" +")) {
            if (group.isEmpty()) continue;
            List<String> words = new ArrayList<>();
            for (int i = 0; i < group.length(); i++) words.add(spokenSymbol(String.valueOf(group.charAt(i))));
            groups.add(TextUtils.join(" ", words));
        }
        return TextUtils.join(", ", groups);
    }

    /** «tel:» data of an ACTION_DIAL from another app: shown on the keypad, never called by itself. */
    static String numberFromDialIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return "";
        Uri data = intent.getData();
        if (!"tel".equalsIgnoreCase(data.getScheme())) return "";
        String raw = data.getSchemeSpecificPart();
        if (raw == null) return "";
        String trimmed = raw.trim();
        // A link must never pre-fill a * or # code: such a link opens an empty keypad.
        if (trimmed.indexOf('*') >= 0 || trimmed.indexOf('#') >= 0) return "";
        String kept = trimmed.replaceAll("[^0-9]", "");
        if (trimmed.startsWith("+")) kept = "+" + kept;
        return kept.length() > MAX_SYMBOLS ? "" : kept;
    }

    private LinearLayout.LayoutParams rowParams(int heightPx, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, heightPx);
        lp.topMargin = topMargin;
        return lp;
    }

    // =============================================================================================
    // Name and relation on a card
    // =============================================================================================

    /**
     * The name at 26 sp on one line, with the relation («tu hijo», 22 sp) under it; a longer name
     * takes two lines (26 sp down to 22) and the relation is left out. Sized by measuring, with 5 % slack.
     */
    private static final class NameBlock extends LinearLayout {
        private final TextView name;
        private final TextView relation;
        private final boolean hasRelation;
        private int fittedWidth = -1;

        NameBlock(Context c, String nameText, String relationText) {
            super(c);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            name = Ui.text(c, nameText, Ui.Type.LABEL, R.color.ink);
            name.setEllipsize(TextUtils.TruncateAt.END);
            relation = Ui.text(c, relationText, Ui.Type.CAPTION, R.color.ink_soft);
            relation.setMaxLines(1);
            relation.setEllipsize(TextUtils.TruncateAt.END);
            hasRelation = !relationText.isEmpty();
            addView(name, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            addView(relation, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && w != fittedWidth) {
                fit(w);
                fittedWidth = w;
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            // A short card (tiny mode) has no room for the relation under the name: it is left out,
            // like a relation that is too wide. TalkBack still reads it on the card.
            int room = getMeasuredHeight() - getPaddingTop() - getPaddingBottom();
            if (relation.getVisibility() == VISIBLE
                    && name.getMeasuredHeight() + relation.getMeasuredHeight() > room) {
                relation.setVisibility(GONE);
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        }

        private void fit(int width) {
            Context c = getContext();
            float max = Ui.textPx(c, NAME_SP, true);
            float floor = Ui.textPx(c, NAME_FLOOR_SP, false);
            String text = name.getText().toString();
            TextPaint paint = new TextPaint(name.getPaint());
            float avail = width * SLACK;

            paint.setTextSize(max);
            if (paint.measureText(text) <= avail) {
                apply(name, max, 1, width);
                relation.setVisibility(hasRelation ? VISIBLE : GONE);
                if (hasRelation) fitRelation(width);
                return;
            }
            relation.setVisibility(GONE);
            for (float px = max; px >= floor - 0.01f; px -= 1f) {
                paint.setTextSize(px);
                if (fitsTwoLines(text, paint, avail)) {
                    apply(name, px, 2, width);
                    return;
                }
            }
            apply(name, floor, 2, width); // still too long: ellipsized, and the fit checker reports it
        }

        private void fitRelation(int width) {
            Context c = getContext();
            Paint p = new Paint(relation.getPaint());
            String text = relation.getText().toString();
            float max = Ui.textPx(c, RELATION_SP, false);
            float floor = Ui.textPx(c, RELATION_FLOOR_SP, false);
            for (float px = max; px >= floor - 0.01f; px -= 1f) {
                p.setTextSize(px);
                if (p.measureText(text) <= width * SLACK) {
                    apply(relation, px, 1, width);
                    return;
                }
            }
            // Too long even at 20 sp: left out rather than cut (TalkBack still reads it on the card).
            relation.setVisibility(GONE);
        }

        /** Two lines at most, and no word broken in the middle. */
        private static boolean fitsTwoLines(String text, TextPaint paint, float avail) {
            for (String word : text.split(" ")) {
                if (paint.measureText(word) > avail) return false;
            }
            StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), paint, Math.max(1, (int) avail))
                    .setIncludePad(false).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
            return layout.getLineCount() <= 2;
        }

        private static void apply(TextView t, float px, int lines, int width) {
            if (t.getTextSize() != px) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
            t.setMaxLines(lines);
            if (t.getMaxWidth() != width) t.setMaxWidth(width);
        }
    }
}
