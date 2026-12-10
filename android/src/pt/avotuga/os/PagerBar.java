package pt.avotuga.os;

import android.app.Activity;
import android.widget.LinearLayout;

/**
 * «ANTERIOR» / «VER MÁS»: two white half keys for zero-scroll paging. No wrap-around: the key at
 * either end is unavailable and says «Es la primera» / «No hay más». Both keys are inert from a
 * tap until the caller has drawn the new page and called setPage again.
 * Reading mode: each page is one utterance; when it ends, the next page is drawn and read.
 */
public final class PagerBar extends LinearLayout {
    /** Draws page index (0-based), then calls setPage(index, count). */
    public interface Listener {
        void onPage(int index);
    }

    /** The text to read aloud for a page (reading mode). */
    public interface PageText {
        String textOf(int index);
    }

    private final Activity activity;
    private final Key prev;
    private final Key next;
    private final Listener listener;
    private int index = 0;
    private int count = 1;
    private boolean busy = false;
    private PageText reader;
    private boolean reading = false;

    /** inCard: the 64 dp, 24 sp variant used inside answer and SMS cards. */
    public PagerBar(Activity a, boolean inCard, Listener listener) {
        super(a);
        this.activity = a;
        this.listener = listener;
        setOrientation(HORIZONTAL);
        Key.Size size = inCard ? Key.Size.CARD : Key.Size.HALF;
        boolean icons = !inCard && !Ui.isCompact(a);
        prev = Ui.key(a, Key.Kind.NEUTRAL, size, icons ? R.drawable.ic_arrow_back : 0,
                a.getString(R.string.kit_prev), null, () -> go(-1));
        next = Ui.key(a, Key.Kind.NEUTRAL, size, icons ? R.drawable.ic_arrow_forward : 0,
                a.getString(R.string.kit_next), null, () -> go(+1));
        next.setIconAtEnd(true);
        LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        addView(prev, lp);
        LayoutParams rp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        rp.setMarginStart(Ui.gapPx(a));
        addView(next, rp);
        setPage(0, 1);
    }

    /** Height of the bar: 80 | 72 dp, or 64 dp in a card. */
    public static int heightPx(Activity a, boolean inCard) {
        return (inCard ? Key.Size.CARD : Key.Size.HALF).heightPx(a);
    }

    /** Call after the page is drawn: updates the ends and makes the keys live again. */
    public void setPage(int index, int count) {
        this.count = Math.max(1, count);
        this.index = Math.max(0, Math.min(index, this.count - 1));
        setBusy(false);
        if (this.index == 0) {
            prev.setUnavailable(activity.getString(R.string.kit_first_page_spoken));
        } else {
            prev.setAvailable();
        }
        if (this.index >= this.count - 1) {
            next.setUnavailable(activity.getString(R.string.kit_no_more_spoken));
        } else {
            next.setAvailable();
        }
        if (reading) readCurrent();
    }

    public int index() {
        return index;
    }

    public int count() {
        return count;
    }

    /** Starts reading from the current page; each finished page advances to the next one. */
    public void startReading(PageText text) {
        reader = text;
        reading = text != null;
        if (reading) readCurrent();
    }

    /** Stops advancing by itself (the current sentence is not cut). */
    public void stopReading() {
        reading = false;
    }

    private void readCurrent() {
        if (reader == null) return;
        String text = reader.textOf(index);
        if (text == null || text.trim().isEmpty()) return;
        final int page = index;
        VoiceSpeaker.speakThen(activity, text, () -> {
            if (reading && page == index && index < count - 1 && !busy) go(+1);
        });
    }

    private void go(int delta) {
        if (busy) return;
        int target = index + delta;
        if (target < 0 || target >= count) return;
        setBusy(true);
        if (listener != null) listener.onPage(target);
    }

    /** While the next page is drawn both keys are inert: no click, no vibration, no pressed look. */
    private void setBusy(boolean b) {
        busy = b;
        Ui.setInert(prev, b);
        Ui.setInert(next, b);
    }
}
